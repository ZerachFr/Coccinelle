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
internal data class NotionTask(val id:String,val title:String,val status:String,val date:String,val emoji:String="",val iconImage:String="",val iconUrl:String=""){
    val url get() = "https://www.notion.so/"+id.replace("-","")
    fun json()=JSONObject().put("id",id).put("title",title).put("status",status).put("date",date).put("emoji",emoji).put("iconImage",iconImage)
}
internal data class TaskSnapshot(val rows:List<NotionTask> = emptyList(),val count:Int=0,val checked:Long=0,val error:String="",val limited:Boolean=false,val direct:Boolean=false)
internal object TaskFormat {
    fun cleanPaste(raw:String):String=raw.filterNot{it.isWhitespace()||Character.getType(it)==Character.FORMAT.toInt()}
        .trim('”','“','"','\'','‘','’','`')
    fun id(raw:String):String? {
        val s=cleanPaste(raw).removePrefix("collection://").removePrefix("view://")
        val candidate=if(s.startsWith("https://")) {
            val u=Uri.parse(s)
            if(u.host !in setOf("www.notion.so","notion.so","app.notion.com"))return null
            u.getQueryParameter("v")?:return null
        }else s
        val compact=candidate.replace(Regex("[-‐‑‒–—−]"),"").lowercase()
        if(!compact.matches(Regex("[0-9a-f]{32}")))return null
        return compact.substring(0,8)+"-"+compact.substring(8,12)+"-"+compact.substring(12,16)+"-"+compact.substring(16,20)+"-"+compact.substring(20)
    }
    fun task(page:JSONObject,source:String,database:String?=null,fromSourceQuery:Boolean=false):NotionTask?{
        val pageId=id(page.optString("id"))?:return null
        val parent=page.optJSONObject("parent")?:return null
        val parentSource=id(parent.optString("data_source_id"))
        val parentDb=id(parent.optString("database_id"))
        if(parentSource!=source && !(parentSource==null && fromSourceQuery && database!=null && parentDb==database))return null
        if(page.optBoolean("archived")||page.optBoolean("is_archived")||page.optBoolean("in_trash"))return null
        val properties=page.optJSONObject("properties")?:return null
        val names=properties.keys()
        var title="";var titlePresent=false
        while(names.hasNext()){
            val item=properties.optJSONObject(names.next())?:continue
            if(item.optString("type")=="title"){
                titlePresent=true
                val parts=item.optJSONArray("title")?:JSONArray()
                title=(0 until parts.length()).joinToString(""){parts.optJSONObject(it)?.optString("plain_text").orEmpty()}
                break
            }
        }
        if(!titlePresent)return null
        val status=properties.optJSONObject("Status")?.optJSONObject("status")?.optString("name").orEmpty()
        val date=properties.optJSONObject("Echéance")?.optJSONObject("date")?.optString("start").orEmpty().ifEmpty {
            properties.optJSONObject("Date")?.optJSONObject("date")?.optString("start").orEmpty()
        }
        return NotionTask(pageId,title.ifBlank{"Sans titre"}.take(250),status.take(80),date.take(10),TaskIcons.emoji(page.optJSONObject("icon")),iconUrl=TaskIcons.url(page.optJSONObject("icon")))
    }
}
internal object TaskInput{
    // Never echo a credential in an error or log. A blank token may reuse an existing encrypted token.
    data class Validation(val connection:TaskConnection?=null,val field:String="",val message:String="")
    fun validate(token:String,source:String,view:String,useView:Boolean,existingToken:String=""):Validation{
        val secret=TaskFormat.cleanPaste(token).ifEmpty{existingToken}
        if(secret.isBlank())return Validation(field="token",message="Jeton manquant. Colle le jeton interne Notion.")
        if(secret.length !in 10..512)return Validation(field="token",message="Jeton incomplet ou trop long. Recopie le jeton depuis Notion.")
        if(secret.any{it.code !in 33..126})return Validation(field="token",message="Le jeton contient un caractère non valide. Recopie-le depuis Notion.")
        val src=TaskFormat.id(source)?:return Validation(field="source",message="Source invalide : identifiant de 32 caractères hexadécimaux, avec ou sans tirets.")
        val v=if(useView) TaskFormat.id(view)?:return Validation(field="view",message="Vue invalide : renseigne son identifiant ou désactive le mode Vue.") else ""
        return Validation(TaskConnection(secret,v,src))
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
            TaskFormat.id(t.optString("id"))?.let{id->NotionTask(id,t.optString("title"),t.optString("status"),t.optString("date"),t.optString("emoji"),t.optString("iconImage"))}
        }}
        return TaskSnapshot(rows,x.optInt("count"),x.optLong("checked"),x.optString("error"),x.optBoolean("limited"),x.optBoolean("direct"))
    }
    @Synchronized fun save(c:Context,connection:TaskConnection,snapshot:TaskSnapshot){
        write(c,JSONObject().put("connection",JSONObject().put("token",connection.token).put("view",connection.view)
            .put("source",connection.source).put("revision",connection.revision)).put("snapshot",encode(snapshot)))
    }
    private fun encode(s:TaskSnapshot)=JSONObject().put("rows",JSONArray().apply{s.rows.forEach{put(it.json())}})
        .put("count",s.count).put("checked",s.checked).put("error",s.error).put("limited",s.limited).put("direct",s.direct)
    @Synchronized fun update(c:Context,revision:String,s:TaskSnapshot){
        val x=read(c)
        if(x.optJSONObject("connection")?.optString("revision")!=revision)return
        write(c,x.put("snapshot",encode(s)))
    }
    @Synchronized fun clear(c:Context){file(c).delete()}
}

internal class TaskApiException(val code:Int,val stage:String="Connexion",val category:String=""):Exception()
internal object TaskRules {
    private fun property(name:String,type:String,key:String,value:String)=JSONObject().put("property",name).put(type,JSONObject().put(key,value))
    private fun group(type:String,parts:List<JSONObject>)=JSONObject().put(type,JSONArray().apply{parts.forEach{put(it)}})
    private fun date(key:String,value:java.time.LocalDate)=property("Date","date",key,value.toString())
    // The source's active status groups are read from its current schema.
    fun filters(today:java.time.LocalDate,active:List<String>):List<JSONObject>{
        require(active.isNotEmpty())
        val status=group("or",active.map{property("Status","status","equals",it)})
        val branches=mutableListOf(listOf(date("on_or_before",today)),listOf(property("À faire dans...","select","equals","ASAP")))
        for((name,days) in listOf("Dans la semaine" to 7L,"Dans le mois" to 30L,"Dans le trimestre" to 90L,"Dans l'année" to 365L)){
            branches.add(listOf(property("À faire dans...","select","equals",name),date("on_or_after",today),date("on_or_before",today.plusDays(days))))
        }
        // "Dans la journée" is covered by Date <= today, including overdue tasks.
        return branches.map { group("and",listOf(status)+it) }
    }
    fun sorts()=JSONArray().put(JSONObject().put("property","Importance").put("direction","ascending"))
        .put(JSONObject().put("property","Date").put("direction","descending"))
    data class Candidate(val task:NotionTask,val priority:Int,val start:String)
    fun candidate(page:JSONObject,task:NotionTask,priorities:List<String>):Candidate{
        val p=page.optJSONObject("properties")?:JSONObject()
        val importance=p.optJSONObject("Importance")?.optJSONObject("select")?.optString("name").orEmpty()
        val order=priorities.indexOf(importance).let{if(it<0)Int.MAX_VALUE else it}
        val start=p.optJSONObject("Date")?.optJSONObject("date")?.optString("start").orEmpty()
        return Candidate(task,order,start)
    }
    fun ordered(rows:Collection<Candidate>)=rows.sortedWith(compareBy<Candidate>{it.priority}.thenByDescending{it.start}.thenBy{it.task.id}).map{it.task}
}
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
        fun message(e:Throwable):String{
            val err=e as? TaskApiException?:return "Actualisation impossible. Vérifie la connexion."
            val detail=if(err.code>0) " ("+err.stage+" · HTTP "+err.code+(if(err.category.isNotEmpty())" · "+err.category else "")+")" else " ("+err.stage+")"
            return (when(err.code){
                401->"Jeton Notion invalide ou expiré."
                403,404->"Accès refusé : vérifie la connexion à la base et à la vue."
                429->"Notion limite les consultations. Réessaie plus tard."
                400->"Requête Notion incompatible."
                0->"Réponse Notion incompatible avec la configuration."
                else->"Actualisation impossible."
            })+detail
        }
    }
    private var sourceVersion="2026-03-11"
    private var schema:JSONObject?=null
    private var database:String?=null
    private fun call(path:String,stage:String,body:JSONObject?=null,version:String=sourceVersion):JSONObject{
        pace()
        val c=URL("https://api.notion.com/v1/"+path).openConnection() as HttpURLConnection
        try{
            c.instanceFollowRedirects=false;c.connectTimeout=10000;c.readTimeout=15000
            c.setRequestProperty("Authorization","Bearer "+connection.token)
            c.setRequestProperty("Notion-Version",version)
            c.setRequestProperty("Accept","application/json")
            if(body!=null){
                c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json")
                c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
            }
            val code=c.responseCode
            if(code==429)pause(c.getHeaderField("Retry-After")?.toLongOrNull()?:60)
            if(code !in 200..299){
                val category=runCatching {
                    val raw=c.errorStream?.use{input->val b=ByteArray(8192);val n=input.read(b);if(n>0)b.copyOf(n) else ByteArray(0)}?:ByteArray(0)
                    JSONObject(String(raw,Charsets.UTF_8)).optString("code")
                }.getOrDefault("").takeIf{it.matches(Regex("[a-z_]{1,60}"))}.orEmpty()
                throw TaskApiException(code,stage,category)
            }
            val bytes=c.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=2_000_000);out.write(buffer,0,n)}
                out.toByteArray()
            }
            return JSONObject(String(bytes,Charsets.UTF_8))
        }finally{c.disconnect()}
    }
    fun validateSource(){
        if(schema!=null)return
        val path="data_sources/"+connection.source
        val source=try{call(path,"Source de données")}catch(e:TaskApiException){
            if(e.code!=400)throw e
            sourceVersion="2025-09-03"
            call(path,"Source de données (API stable)")
        }
        val props=source.optJSONObject("properties")?:throw TaskApiException(0,"Schéma de la source")
        if(props.optJSONObject("Nom")?.optString("type")!="title")throw TaskApiException(0,"Colonne Nom")
        if(TaskFormat.id(source.optString("id"))!=connection.source)throw TaskApiException(0,"Identifiant de source")
        schema=props
        database=TaskFormat.id(source.optJSONObject("parent")?.optString("database_id").orEmpty())
    }
    private fun props(vararg names:String):String{
        val properties=schema?:throw TaskApiException(0,"Schéma manquant")
        return names.mapNotNull{properties.optJSONObject(it)?.optString("id")?.takeIf{v->v.isNotBlank()}}
            .joinToString("&",prefix="?"){ "filter_properties="+java.net.URLEncoder.encode(it,"UTF-8") }.takeUnless{it=="?"}.orEmpty()
    }
    private fun rows(result:JSONObject,stage:String):JSONArray=result.optJSONArray("results")?:throw TaskApiException(0,stage)
    fun today(stop:()->Boolean={false}):TaskSnapshot{
        validateSource()
        if(stop())throw InterruptedException()
        if(connection.view.isBlank())return directToday(stop)
        val result=call("views/"+connection.view+"/queries","Requête de la vue",JSONObject().put("page_size",100),"2026-12-01")
        val entries=rows(result,"Résultats de la vue")
        val tasks=mutableListOf<NotionTask>()
        for(i in 0 until entries.length()){
            if(stop())throw InterruptedException()
            val entry=entries.getJSONObject(i)
            val id=TaskFormat.id(entry.optString("id"))?:throw TaskApiException(0,"Référence de tâche")
            val page=call("pages/"+id+props("Nom","Status","Date","Echéance"),"Lecture d’une tâche",version="2026-12-01")
            val task=TaskFormat.task(page,connection.source)?:throw TaskApiException(0,"Appartenance à la source ou propriétés de tâche")
            tasks.add(task)
        }
        val count=result.optInt("total_count",tasks.size)
        return TaskSnapshot(TaskIcons.enrich(tasks,stop),count,System.currentTimeMillis(),limited=result.optBoolean("has_more")||result.optJSONObject("request_status")?.optString("type")=="incomplete")
    }
    private fun activeStatuses():List<String>{
        val propsSchema=schema?:throw TaskApiException(0,"Schéma manquant")
        val status=propsSchema.optJSONObject("Status")?.optJSONObject("status")?:throw TaskApiException(0,"Colonne Status")
        val options=status.optJSONArray("options")?:throw TaskApiException(0,"Options de statut")
        val groups=status.optJSONArray("groups")?:throw TaskApiException(0,"Groupes de statut")
        val accepted=mutableSetOf<String>()
        for(i in 0 until groups.length()){
            val g=groups.getJSONObject(i)
            if(g.optString("name").lowercase() !in setOf("to-do","to do","in progress","à faire","en cours"))continue
            val ids=g.optJSONArray("option_ids")?:continue
            for(j in 0 until ids.length())accepted.add(ids.getString(j))
        }
        val active=(0 until options.length()).map{options.getJSONObject(it)}.filter{it.optString("id") in accepted}.map{it.getString("name")}
        if(active.isEmpty())throw TaskApiException(0,"Groupes de statut actifs")
        return active
    }
    private fun directToday(stop:()->Boolean):TaskSnapshot{
        val active=activeStatuses()
        val propsSchema=schema?:throw TaskApiException(0,"Schéma manquant")
        val importance=propsSchema.optJSONObject("Importance")?.optJSONObject("select")?.optJSONArray("options")?:throw TaskApiException(0,"Colonne Importance")
        val priorities=(0 until importance.length()).map{importance.getJSONObject(it).getString("name")}
        val path="data_sources/"+connection.source+"/query"+props("Nom","Status","Date","Echéance","Importance")
        val tasks=linkedMapOf<String,TaskRules.Candidate>();var limited=false
        val today=java.time.LocalDate.now(java.time.ZoneId.systemDefault())
        for(filter in TaskRules.filters(today,active)){
            if(stop())throw InterruptedException()
            val body=JSONObject().put("page_size",100).put("filter",filter).put("sorts",TaskRules.sorts())
            val result=call(path,"Règles ToDo directes",body)
            if(result.optBoolean("has_more")||result.optJSONObject("request_status")?.optString("type")=="incomplete")limited=true
            val entries=rows(result,"Résultats des règles")
            for(i in 0 until entries.length()){
                val page=entries.getJSONObject(i)
                val task=TaskFormat.task(page,connection.source,database,true)?:throw TaskApiException(0,"Appartenance à la source")
                tasks[task.id]=TaskRules.candidate(page,task,priorities)
            }
        }
        val ordered=TaskRules.ordered(tasks.values)
        return TaskSnapshot(TaskIcons.enrich(ordered.take(100),stop),ordered.size,System.currentTimeMillis(),limited=limited||ordered.size>100,direct=true)
    }
    fun active(cursor:String?=null):Pair<List<NotionTask>,String?>{
        validateSource()
        val filter=JSONObject().put("or",JSONArray().apply{activeStatuses().forEach{status->
            put(JSONObject().put("property","Status").put("status",JSONObject().put("equals",status)))
        }})
        val body=JSONObject().put("page_size",50).put("filter",filter).put("sorts",TaskRules.sorts())
        if(cursor!=null)body.put("start_cursor",cursor)
        val result=call("data_sources/"+connection.source+"/query"+props("Nom","Status","Date","Echéance"),"Liste des tâches en cours",body)
        val entries=rows(result,"Résultats des tâches en cours")
        val tasks=(0 until entries.length()).mapNotNull{TaskFormat.task(entries.getJSONObject(it),connection.source,database,true)}
        val next=if(result.optBoolean("has_more"))TaskFormat.id(result.optString("next_cursor")) else null
        return TaskIcons.enrich(tasks) to next
    }
    data class WriteOutcome(val task:NotionTask,val existed:Boolean)
    // Build the default-template request without duplicating any of the template content or defaults.
    internal fun createBody(title:String,date:String?):JSONObject{
        require(title.isNotBlank()&&title.length<=250)
        if(date!=null)java.time.LocalDate.parse(date)
        val properties=JSONObject().put("Nom",JSONObject().put("title",JSONArray().put(JSONObject()
            .put("text",JSONObject().put("content",title)))))
        if(date!=null)properties.put("Date",JSONObject().put("date",JSONObject().put("start",date)))
        return JSONObject().put("parent",JSONObject().put("type","data_source_id").put("data_source_id",connection.source))
            .put("properties",properties)
            .put("template",JSONObject().put("type","default").put("timezone",java.time.ZoneId.systemDefault().id))
    }
    fun createTask(title:String,date:String?):WriteOutcome{
        validateSource()
        val clean=title.trim()
        val body=createBody(clean,date)
        // Recheck exact titles immediately before the single write. Never retry a write automatically.
        val exact=JSONObject().put("page_size",5).put("filter",JSONObject().put("property","Nom")
            .put("title",JSONObject().put("equals",clean)))
        val result=call("data_sources/"+connection.source+"/query"+props("Nom","Status","Date","Echéance"),"Vérification du doublon",exact)
        val matches=rows(result,"Résultats doublon")
        if(matches.length()>0){
            val existing=TaskFormat.task(matches.getJSONObject(0),connection.source,database,true)?:throw TaskApiException(0,"Vérification du doublon")
            return WriteOutcome(existing,true)
        }
        val created=call("pages","Création avec modèle par défaut",body)
        val pageId=TaskFormat.id(created.optString("id"))?:throw TaskApiException(0,"Création non confirmée")
        return WriteOutcome(NotionTask(pageId,clean,"",date.orEmpty(),TaskIcons.emoji(created.optJSONObject("icon"))),false)
    }
    fun search(query:String,cursor:String?=null):Pair<List<NotionTask>,String?>{
        validateSource()
        val body=JSONObject().put("page_size",50).put("filter",JSONObject().put("property","Nom").put("title",JSONObject().put("contains",query)))
        if(cursor!=null)body.put("start_cursor",cursor)
        val result=call("data_sources/"+connection.source+"/query"+props("Nom","Status","Date","Echéance"),"Recherche dans la base",body)
        val entries=rows(result,"Résultats de recherche")
        val tasks=(0 until entries.length()).mapNotNull{TaskFormat.task(entries.getJSONObject(it),connection.source,database,true)}
        val next=if(result.optBoolean("has_more"))TaskFormat.id(result.optString("next_cursor")) else null
        return TaskIcons.enrich(tasks) to next
    }
}
