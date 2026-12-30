package fr.deckandroid.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.KeyStore
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class WeightConnection(val token:String,val source:String,val template:String,val revision:String=UUID.randomUUID().toString())
internal data class WeightMeasure(val id:String,val tenths:Int,val date:String){
    fun json()=JSONObject().put("id",id).put("tenths",tenths).put("date",date)
}
internal data class WeightSnapshot(val latest:WeightMeasure?=null,val checked:Long=0,val error:String="",val pending:Boolean=false)
internal object WeightFormat{
    const val TITLE="Mesure du poids"
    const val NUMBER="Dosage (mg)"
    const val TYPE="⛑️ Santé"
    fun valid(tenths:Int)=tenths in 1..10000
    fun parse(raw:String):Int?=runCatching {
        val text=raw.trim().replace(',','.')
        if(!text.matches(Regex("[0-9]{1,4}(?:\\.[0-9])?")))return null
        BigDecimal(text).movePointRight(1).intValueExact().takeIf(::valid)
    }.getOrNull()
    fun number(value:Int)=BigDecimal.valueOf(value.toLong(),1)
    fun display(value:Int)=number(value).setScale(1).toPlainString().replace('.',',')
    fun fromNumber(value:Any?):Int?=runCatching{
        if(value !is Number)return null
        BigDecimal(value.toString()).movePointRight(1).setScale(0,RoundingMode.HALF_UP).intValueExact().takeIf(::valid)
    }.getOrNull()
    fun fromSlider(base:Int,progress:Int)= (base+progress.coerceIn(0,40)-20).coerceIn(1,10000)
    fun dateLabel(date:String)=runCatching{LocalDate.parse(date.take(10)).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))}.getOrDefault("Date inconnue")
    fun id(raw:String)=TaskFormat.id(raw)
    fun createBody(connection:WeightConnection,value:Int,date:LocalDate):JSONObject{
        require(valid(value))
        val props=JSONObject().put("Nom",JSONObject().put("title",JSONArray().put(JSONObject().put("text",JSONObject().put("content",TITLE)))))
            .put(NUMBER,JSONObject().put("number",number(value)))
            .put("Date",JSONObject().put("date",JSONObject().put("start",date.toString())))
            .put("Type",JSONObject().put("select",JSONObject().put("name",TYPE)))
        return JSONObject().put("parent",JSONObject().put("type","data_source_id").put("data_source_id",connection.source))
            .put("properties",props).put("template",JSONObject().put("type","template_id").put("template_id",connection.template)
                .put("timezone",ZoneId.systemDefault().id))
    }
    fun queryBody()=JSONObject().put("page_size",1)
        .put("filter",JSONObject().put("and",JSONArray()
            .put(JSONObject().put("property","Nom").put("title",JSONObject().put("equals",TITLE)))
            .put(JSONObject().put("property","Type").put("select",JSONObject().put("equals",TYPE)))
            .put(JSONObject().put("property",NUMBER).put("number",JSONObject().put("is_not_empty",true)))
            .put(JSONObject().put("property","Date").put("date",JSONObject().put("is_not_empty",true)))))
        .put("sorts",JSONArray().put(JSONObject().put("property","Date").put("direction","descending"))
            .put(JSONObject().put("timestamp","created_time").put("direction","descending")))
    fun parsePage(page:JSONObject,source:String,database:String?=null):WeightMeasure?{
        val id=id(page.optString("id"))?:return null
        val parent=page.optJSONObject("parent")?:return null
        val parentSrc=id(parent.optString("data_source_id"))
        if(parentSrc!=source&&!(parentSrc==null&&database!=null&&id(parent.optString("database_id"))==database))return null
        if(page.optBoolean("in_trash")||page.optBoolean("archived"))return null
        val p=page.optJSONObject("properties")?:return null
        val title=p.optJSONObject("Nom")?.optJSONArray("title")?:return null
        if((0 until title.length()).joinToString(""){title.optJSONObject(it)?.optString("plain_text").orEmpty()}!=TITLE)return null
        if(p.optJSONObject("Type")?.optJSONObject("select")?.optString("name")!=TYPE)return null
        val value=fromNumber(p.optJSONObject(NUMBER)?.opt("number"))?:return null
        val date=p.optJSONObject("Date")?.optJSONObject("date")?.optString("start")?.take(10)?:return null
        if(runCatching{LocalDate.parse(date)}.isFailure)return null
        return WeightMeasure(id,value,date)
    }
}
internal object WeightVault{
    private const val ALIAS="coccinelle.notion.weight.v1"
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun file(c:Context)=AtomicFile(java.io.File(c.noBackupFilesDir,"notion-weight.enc"))
    private fun read(c:Context):JSONObject=runCatching {
        val b=file(c).readFully();require(b.size in 29..100_000)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(0,12)))
        JSONObject(String(cipher.doFinal(b.copyOfRange(12,b.size)),Charsets.UTF_8))
    }.getOrElse{JSONObject()}
    private fun write(c:Context,obj:JSONObject){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val bytes=cipher.iv+cipher.doFinal(obj.toString().toByteArray(Charsets.UTF_8))
        val f=file(c);val out=f.startWrite()
        try{out.write(bytes);f.finishWrite(out)}catch(e:Exception){f.failWrite(out);throw e}
    }
    private fun encode(s:WeightSnapshot)=JSONObject().put("latest",s.latest?.json()?:JSONObject.NULL)
        .put("checked",s.checked).put("error",s.error).put("pending",s.pending)
    private fun decode(x:JSONObject?):WeightSnapshot{
        if(x==null)return WeightSnapshot()
        val latest=x.optJSONObject("latest")?.let{m->
            val id=WeightFormat.id(m.optString("id"));val value=m.optInt("tenths",0);val date=m.optString("date")
            if(id!=null&&WeightFormat.valid(value)&&runCatching{LocalDate.parse(date)}.isSuccess)WeightMeasure(id,value,date) else null
        }
        return WeightSnapshot(latest,x.optLong("checked"),x.optString("error"),x.optBoolean("pending"))
    }
    @Synchronized fun connection(c:Context):WeightConnection?{
        val x=read(c).optJSONObject("connection")?:return null
        return WeightConnection(x.getString("token"),x.getString("source"),x.getString("template"),x.getString("revision"))
    }
    @Synchronized fun snapshot(c:Context)=decode(read(c).optJSONObject("snapshot"))
    @Synchronized fun save(c:Context,connection:WeightConnection,s:WeightSnapshot){
        write(c,JSONObject().put("connection",JSONObject().put("token",connection.token).put("source",connection.source)
            .put("template",connection.template).put("revision",connection.revision)).put("snapshot",encode(s)))
    }
    @Synchronized fun refresh(c:Context,revision:String,s:WeightSnapshot){
        val x=read(c);if(x.optJSONObject("connection")?.optString("revision")!=revision)return
        val previous=decode(x.optJSONObject("snapshot"))
        if(previous.pending||previous.checked>s.checked)return
        write(c,x.put("snapshot",encode(s)))
    }
    @Synchronized fun begin(c:Context,revision:String):Boolean{
        val x=read(c);if(x.optJSONObject("connection")?.optString("revision")!=revision)return false
        val old=decode(x.optJSONObject("snapshot"));if(old.pending)return false
        write(c,x.put("snapshot",encode(old.copy(pending=true))))
        return true
    }
    @Synchronized fun finish(c:Context,revision:String,measure:WeightMeasure){
        val x=read(c);if(x.optJSONObject("connection")?.optString("revision")!=revision)return
        write(c,x.put("snapshot",encode(WeightSnapshot(measure,System.currentTimeMillis()))))
    }
    // A definite HTTP rejection permits another explicit attempt. Ambiguous failures remain pending.
    @Synchronized fun reject(c:Context,revision:String){
        val x=read(c);if(x.optJSONObject("connection")?.optString("revision")!=revision)return
        write(c,x.put("snapshot",encode(decode(x.optJSONObject("snapshot")).copy(pending=false))))
    }
    @Synchronized fun clear(c:Context){file(c).delete()}
}
internal class WeightApiError(val code:Int):Exception()
internal class WeightApi(private val connection:WeightConnection){
    private var database:String?=null
    private var version="2026-03-11"
    private var properties:JSONObject?=null
    private fun request(path:String,body:JSONObject?=null,apiVersion:String=version):JSONObject {
        val c=URL("https://api.notion.com/v1/"+path).openConnection() as HttpURLConnection
        try{
            c.instanceFollowRedirects=false;c.connectTimeout=10000;c.readTimeout=15000
            c.setRequestProperty("Authorization","Bearer "+connection.token);c.setRequestProperty("Notion-Version",apiVersion)
            c.setRequestProperty("Accept","application/json")
            if(body!=null){c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json")
                c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}}
            val code=c.responseCode
            if(code !in 200..299)throw WeightApiError(code)
            val bytes=c.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){val n=input.read(buffer);if(n<0)break;if(out.size()+n>1_000_000)throw WeightApiError(0);out.write(buffer,0,n)}
                out.toByteArray()
            }
            return JSONObject(String(bytes,Charsets.UTF_8))
        }finally{c.disconnect()}
    }
    fun validate(){
        if(properties!=null)return
        val path="data_sources/"+connection.source
        val source=try{request(path)}catch(e:WeightApiError){if(e.code!=400)throw e;version="2025-09-03";request(path)}
        if(WeightFormat.id(source.optString("id"))!=connection.source)throw WeightApiError(0)
        val props=source.optJSONObject("properties")?:throw WeightApiError(0)
        val required=mapOf("Nom" to "title","Date" to "date",WeightFormat.NUMBER to "number","Type" to "select")
        if(required.any{(name,type)->props.optJSONObject(name)?.optString("type")!=type})throw WeightApiError(0)
        val options=props.optJSONObject("Type")?.optJSONObject("select")?.optJSONArray("options")?:throw WeightApiError(0)
        if((0 until options.length()).none{options.optJSONObject(it)?.optString("name")==WeightFormat.TYPE})throw WeightApiError(0)
        database=WeightFormat.id(source.optJSONObject("parent")?.optString("database_id").orEmpty())
        properties=props
    }
    fun validateTemplate(){
        validate()
        // The template must be a named page of this source. Require its exact ID, never use a database default.
        val result=try{request("data_sources/"+connection.source+"/templates?name="+URLEncoder.encode(WeightFormat.TITLE,"UTF-8")+"&page_size=100",apiVersion="2026-12-01")}
        catch(e:WeightApiError){
            if(e.code !in setOf(400,404))throw e
            // Some connections support the stable page endpoint but not the newer template list.
            val page=request("pages/"+connection.template)
            val parent=page.optJSONObject("parent")?:throw WeightApiError(0)
            val src=WeightFormat.id(parent.optString("data_source_id"))
            if(src!=connection.source&&!(src==null&&database!=null&&WeightFormat.id(parent.optString("database_id"))==database))throw WeightApiError(0)
            val p=page.optJSONObject("properties")?:throw WeightApiError(0)
            val title=p.optJSONObject("Nom")?.optJSONArray("title")?:throw WeightApiError(0)
            if((0 until title.length()).joinToString(""){title.optJSONObject(it)?.optString("plain_text").orEmpty()}!=WeightFormat.TITLE)throw WeightApiError(0)
            if(p.optJSONObject("Type")?.optJSONObject("select")?.optString("name")!=WeightFormat.TYPE)throw WeightApiError(0)
            return
        }
        val templates=result.optJSONArray("templates")?:throw WeightApiError(0)
        if((0 until templates.length()).none{val t=templates.optJSONObject(it);WeightFormat.id(t?.optString("id").orEmpty())==connection.template&&t?.optString("name")==WeightFormat.TITLE})throw WeightApiError(0)
    }
    fun latest():WeightMeasure?{
        validate()
        val props=properties?:throw WeightApiError(0)
        val query=listOf("Nom","Date",WeightFormat.NUMBER,"Type").map{props.getJSONObject(it).getString("id")}
            .joinToString("&",prefix="?"){"filter_properties="+URLEncoder.encode(it,"UTF-8")}
        val result=request("data_sources/"+connection.source+"/query"+query,WeightFormat.queryBody())
        val rows=result.optJSONArray("results")?:throw WeightApiError(0)
        if(rows.length()==0)return null
        return WeightFormat.parsePage(rows.getJSONObject(0),connection.source,database)?:throw WeightApiError(0)
    }
    fun create(value:Int,date:LocalDate):WeightMeasure{
        val result=request("pages",WeightFormat.createBody(connection,value,date))
        val id=WeightFormat.id(result.optString("id"))?:throw WeightApiError(0)
        val parent=result.optJSONObject("parent")?:throw WeightApiError(0)
        if(WeightFormat.id(parent.optString("data_source_id"))!=connection.source &&
            !(database!=null&&WeightFormat.id(parent.optString("database_id"))==database))throw WeightApiError(0)
        // The page ID confirms creation; Notion completes the template asynchronously.
        return WeightMeasure(id,value,date.toString())
    }
    companion object{
        fun message(e:Throwable)=when((e as? WeightApiError)?.code){
            401->"Jeton Notion invalide ou expiré."
            403,404->"Accès refusé. Autorise Coccinelle sur la base de suivi et son modèle."
            400->"Requête Notion incompatible (HTTP 400). Vérifie les identifiants."
            429->"Notion limite les consultations. Réessaie plus tard."
            0->"La base ou le modèle ne correspond pas au suivi du poids."
            else->"Connexion à Notion impossible."
        }
        fun definiteRejection(e:Throwable)=(e as? WeightApiError)?.code in setOf(400,401,403,404,409,422,429)
    }
}
