package fr.deckandroid.app

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class TaskConnection(val token:String,val view:String,val source:String,val revision:String=UUID.randomUUID().toString())
internal data class NotionTask(val id:String,val title:String,val status:String,val date:String){
    val url get() = "https://www.notion.so/"+id.replace("-","")
    fun json()=JSONObject().put("id",id).put("title",title).put("status",status).put("date",date)
}
internal data class TaskSnapshot(val rows:List<NotionTask> = emptyList(),val count:Int=0,val checked:Long=0,val error:String="",val limited:Boolean=false)
internal object TaskFormat {
    fun id(raw:String):String? {
        val s=raw.trim()
        val candidate=if(s.startsWith("https://")) {
            val u=Uri.parse(s)
            if(u.host !in setOf("www.notion.so","notion.so","app.notion.com"))return null
            u.getQueryParameter("v")?:return null
        }else s
        val compact=candidate.replace("-","").lowercase()
        if(!compact.matches(Regex("[0-9a-f]{32}")))return null
        return compact.substring(0,8)+"-"+compact.substring(8,12)+"-"+compact.substring(12,16)+"-"+compact.substring(16,20)+"-"+compact.substring(20)
    }
    fun task(page:JSONObject,source:String):NotionTask?{
        val pageId=id(page.optString("id"))?:return null
        val parent=page.optJSONObject("parent")?:return null
        if(id(parent.optString("data_source_id"))!=source)return null
        if(page.optBoolean("archived")||page.optBoolean("in_trash"))return null
        val properties=page.optJSONObject("properties")?:return null
        val names=properties.keys()
        var title=""
        while(names.hasNext()){
            val item=properties.optJSONObject(names.next())?:continue
            if(item.optString("type")=="title"){
                val parts=item.optJSONArray("title")?:JSONArray()
                title=(0 until parts.length()).joinToString(""){parts.optJSONObject(it)?.optString("plain_text").orEmpty()}
                break
            }
        }
        val status=properties.optJSONObject("Status")?.optJSONObject("status")?.optString("name").orEmpty()
        val date=properties.optJSONObject("Echéance")?.optJSONObject("date")?.optString("start").orEmpty().ifEmpty {
            properties.optJSONObject("Date")?.optJSONObject("date")?.optString("start").orEmpty()
        }
        return NotionTask(pageId,title.ifBlank{"Sans titre"}.take(250),status.take(80),date.take(10))
    }
}
internal object TaskVault {
    private const val ALIAS="coccinelle.notion.tasks.v1"
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun file(c:Context)=AtomicFile(java.io.File(c.noBackupFilesDir,"notion-tasks.enc"))
    private fun read(c:Context):JSONObject=runCatching {
        val bytes=file(c).readFully()
        require(bytes.size in 29..1000000)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
    }.getOrElse{JSONObject()}
    private fun write(c:Context,obj:JSONObject){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val bytes=cipher.iv+cipher.doFinal(obj.toString().toByteArray(Charsets.UTF_8))
        val f=file(c);val out=f.startWrite()
        try{out.write(bytes);f.finishWrite(out)}catch(e:Exception){f.failWrite(out);throw e}
    }
    @Synchronized fun connection(c:Context):TaskConnection?{
        val x=read(c).optJSONObject("connection")?:return null
        return TaskConnection(x.getString("token"),x.getString("view"),x.getString("source"),x.getString("revision"))
    }
    @Synchronized fun snapshot(c:Context):TaskSnapshot{
        val x=read(c).optJSONObject("snapshot")?:return TaskSnapshot()
        val a=x.optJSONArray("rows")?:JSONArray()
        val rows=(0 until a.length()).mapNotNull{a.optJSONObject(it)?.let{t->
            TaskFormat.id(t.optString("id"))?.let{id->NotionTask(id,t.optString("title"),t.optString("status"),t.optString("date"))}
        }}
        return TaskSnapshot(rows,x.optInt("count"),x.optLong("checked"),x.optString("error"),x.optBoolean("limited"))
    }
    @Synchronized fun save(c:Context,connection:TaskConnection,snapshot:TaskSnapshot){
        write(c,JSONObject().put("connection",JSONObject().put("token",connection.token).put("view",connection.view)
            .put("source",connection.source).put("revision",connection.revision)).put("snapshot",encode(snapshot)))
    }
    private fun encode(s:TaskSnapshot)=JSONObject().put("rows",JSONArray().apply{s.rows.forEach{put(it.json())}})
        .put("count",s.count).put("checked",s.checked).put("error",s.error).put("limited",s.limited)
    @Synchronized fun update(c:Context,revision:String,s:TaskSnapshot){
        val x=read(c)
        if(x.optJSONObject("connection")?.optString("revision")!=revision)return
        write(c,x.put("snapshot",encode(s)))
    }
    @Synchronized fun clear(c:Context){file(c).delete()}
}

internal class TaskApiException(val code:Int):Exception()
internal class TaskApi(private val connection:TaskConnection) {
    companion object {
        private var nextRequest=0L
        @Synchronized private fun pace(){
            val wait=nextRequest-android.os.SystemClock.elapsedRealtime()
            if(wait>2000)throw TaskApiException(429)
            if(wait>0)Thread.sleep(wait)
            nextRequest=android.os.SystemClock.elapsedRealtime()+400
        }
        @Synchronized private fun pause(seconds:Long){
            nextRequest=maxOf(nextRequest,android.os.SystemClock.elapsedRealtime()+seconds.coerceIn(1,3600)*1000)
        }
        fun message(e:Throwable)=when((e as? TaskApiException)?.code){
            401->"Jeton Notion invalide ou expiré."
            403,404->"Accès refusé : vérifie la connexion à la base et à la vue."
            429->"Notion limite les consultations. Réessaie plus tard."
            400->"Configuration incompatible avec cette vue Notion."
            else->"Actualisation impossible. Vérifie la connexion."
        }
        private const val PROPS="?filter_properties=Nom&filter_properties=Status&filter_properties=Date&filter_properties=%C3%89ch%C3%A9ance"
    }
    private fun call(path:String,body:JSONObject?=null):JSONObject{
        pace()
        val c=URL("https://api.notion.com/v1/"+path).openConnection() as HttpURLConnection
        try{
            c.instanceFollowRedirects=false;c.connectTimeout=10000;c.readTimeout=15000
            c.setRequestProperty("Authorization","Bearer "+connection.token)
            c.setRequestProperty("Notion-Version","2026-12-01")
            c.setRequestProperty("Accept","application/json")
            if(body!=null){
                c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json")
                c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
            }
            val code=c.responseCode
            if(code==429)pause(c.getHeaderField("Retry-After")?.toLongOrNull()?:60)
            if(code !in 200..299)throw TaskApiException(code)
            val bytes=c.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=2_000_000);out.write(buffer,0,n)}
                out.toByteArray()
            }
            return JSONObject(String(bytes,Charsets.UTF_8))
        }finally{c.disconnect()}
    }
    fun validateSource(){
        val source=call("data_sources/"+connection.source)
        val properties=source.optJSONObject("properties")?:throw TaskApiException(400)
        if(properties.optJSONObject("Nom")?.optString("type")!="title")throw TaskApiException(400)
    }
    fun today(stop:()->Boolean={false}):TaskSnapshot{
        if(stop())throw InterruptedException()
        val result=call("views/"+connection.view+"/queries",JSONObject().put("page_size",100))
        val entries=result.getJSONArray("results")
        val rows=mutableListOf<NotionTask>()
        for(i in 0 until entries.length()){
            if(stop())throw InterruptedException()
            val entry=entries.getJSONObject(i)
            val id=TaskFormat.id(entry.optString("id"))?:throw TaskApiException(400)
            val page=call("pages/"+id+PROPS)
            val task=TaskFormat.task(page,connection.source)?:throw TaskApiException(400)
            rows.add(task)
        }
        val count=result.optInt("total_count",rows.size)
        return TaskSnapshot(rows,count,System.currentTimeMillis(),limited=result.optBoolean("has_more")||result.optJSONObject("request_status")?.optString("type")=="incomplete")
    }
    fun search(query:String,cursor:String?=null):Pair<List<NotionTask>,String?>{
        val body=JSONObject().put("page_size",50).put("filter",JSONObject().put("property","Nom").put("title",JSONObject().put("contains",query)))
        if(cursor!=null)body.put("start_cursor",cursor)
        val result=call("data_sources/"+connection.source+"/query"+PROPS,body)
        val entries=result.getJSONArray("results")
        val rows=(0 until entries.length()).mapNotNull{TaskFormat.task(entries.getJSONObject(it),connection.source)}
        val next=if(result.optBoolean("has_more"))TaskFormat.id(result.optString("next_cursor")) else null
        return rows to next
    }
}
