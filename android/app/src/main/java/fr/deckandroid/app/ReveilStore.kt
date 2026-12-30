package fr.deckandroid.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** Last verified edition only; intentionally outside both Android backup and Coccinelle exports. */
internal object ReveilStore {
    private fun file(context:Context)=AtomicFile(File(context.noBackupFilesDir,"reveil-public-headlines-v1.json"))
    private fun thumbs(context:Context)=File(context.noBackupFilesDir,"reveil-small-previews-v1")
    private fun previewKey(headline:ReveilHeadline,date:LocalDate):String {
        val image=headline.imageUrl.orEmpty()
        return java.security.MessageDigest.getInstance("SHA-256").digest((headline.key(date)+image).toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
    private fun photoFile(context:Context,headline:ReveilHeadline,date:LocalDate)=File(thumbs(context),previewKey(headline,date)+".jpg")

    @Synchronized fun read(context:Context):ReveilStored = runCatching {
        val input=file(context)
        val bytes=input.openRead().use {
            if(it.available()>96_000) return ReveilStored()
            it.readBytes()
        }
        if(bytes.size>96_000) return ReveilStored()
        val obj=JSONObject(bytes.toString(Charsets.UTF_8))
        val data=obj.optJSONObject("edition")
        val edition=data?.let {
            val date=LocalDate.parse(it.getString("date"))
            val page=ReveilLinks.edition(it.getString("page")) ?: return ReveilStored()
            val arr=it.getJSONArray("headlines")
            if(arr.length() !in 3..REVEIL_MAX_ITEMS) return ReveilStored()
            val rows=(0 until arr.length()).map { n ->
                val row=arr.getJSONObject(n)
                val title=row.getString("title").takeIf { s -> s.length in 12..350 } ?: return ReveilStored()
                val url=ReveilLinks.safeOpen(row.getString("url")) ?: return ReveilStored()
                val image=ReveilLinks.image(row.optString("image"))
                ReveilHeadline(title,url,image)
            }
            ReveilEdition(date,page,rows)
        }
        val allowed=edition?.headlines?.map { it.key(edition.date) }?.toSet().orEmpty()
        val array=obj.optJSONArray("consulted") ?: JSONArray()
        val consulted=(0 until minOf(array.length(),REVEIL_MAX_ITEMS)).mapNotNull { array.optString(it).takeIf { k -> k in allowed } }.toSet()
        ReveilStored(edition,obj.optLong("attempt"),obj.optString("daily").ifBlank { null },
            obj.optLong("blockedUntil"),runCatching { ReveilStatus.valueOf(obj.optString("status")) }.getOrDefault(ReveilStatus.EMPTY),consulted)
    }.getOrDefault(ReveilStored())

    @Synchronized internal fun write(context:Context,state:ReveilStored):Boolean {
        val obj=JSONObject().put("attempt",state.lastAttempt).put("daily",state.lastDaily ?: "")
            .put("blockedUntil",state.blockedUntil).put("status",state.status.name)
        state.edition?.let { edition ->
            val rows=JSONArray()
            edition.headlines.forEach { rows.put(JSONObject().put("title",it.title).put("url",it.url).put("image",it.imageUrl ?: "")) }
            obj.put("edition",JSONObject().put("date",edition.date.toString()).put("page",edition.pageUrl).put("headlines",rows))
        }
        obj.put("consulted",JSONArray(state.consulted.toList()))
        val af=file(context)
        val stream=runCatching { af.startWrite() }.getOrNull() ?: return false
        return try {
            stream.write(obj.toString().toByteArray(Charsets.UTF_8))
            af.finishWrite(stream)
            true
        } catch (_:Exception) {
            af.failWrite(stream)
            false
        }
    }

    @Synchronized fun claim(context:Context,now:Instant,manual:Boolean):ReveilStored? {
        val state=ReveilSchedulePolicy.claim(read(context),now,manual) ?: return null
        return state.takeIf { write(context,it) }
    }

    @Synchronized fun complete(context:Context,attempt:Long,outcome:ReveilOutcome) {
        val state=read(context)
        if(state.lastAttempt!=attempt || state.status!=ReveilStatus.CHECKING || !ReveilWidget.hasWidgets(context)) return
        val next=ReveilSchedulePolicy.apply(state,outcome)
        if(write(context,next)) {
            val allowed=next.edition?.let { edition ->
                edition.headlines.filter { it.imageUrl!=null }.map { photoFile(context,it,edition.date).name }.toSet()
            }.orEmpty()
            thumbs(context).listFiles()?.filter { it.name !in allowed }?.forEach { it.delete() }
        }
    }

    /** Mark only a row of the current edition. This records a tap, not actual reading. */
    @Synchronized fun consult(context:Context,key:String):Boolean {
        val state=read(context)
        val edition=state.edition ?: return false
        if(edition.headlines.none { it.key(edition.date)==key }) return false
        if(key in state.consulted) return true
        return write(context,state.copy(consulted=state.consulted+key))
    }

    @Synchronized fun thumbnail(context:Context,row:ReveilHeadline,date:LocalDate):Bitmap? {
        if(row.imageUrl==null) return null
        val f=photoFile(context,row,date)
        if(!f.isFile || f.length() !in 1..64_000) return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    /** Save only a compressed, already bounded miniature for a still-current title/image. */
    @Synchronized fun saveThumbnail(context:Context,attempt:Long,row:ReveilHeadline,date:LocalDate,bytes:ByteArray):Boolean {
        if(bytes.size !in 1..64_000 || row.imageUrl==null) return false
        val state=read(context)
        val edition=state.edition ?: return false
        if(!ReveilWidget.hasWidgets(context) || state.lastAttempt!=attempt || edition.date!=date ||
            edition.headlines.none { it.key(date)==row.key(date) && it.imageUrl==row.imageUrl }) return false
        val folder=thumbs(context)
        if(!folder.isDirectory && !folder.mkdirs()) return false
        val af=AtomicFile(photoFile(context,row,date))
        val stream=runCatching { af.startWrite() }.getOrNull() ?: return false
        return try { stream.write(bytes);af.finishWrite(stream);true } catch(_:Exception){ af.failWrite(stream);false }
    }

    @Synchronized fun deferMedia(context:Context,attempt:Long,until:Long) {
        val state=read(context)
        if(state.lastAttempt==attempt && ReveilWidget.hasWidgets(context)) write(context,state.copy(blockedUntil=maxOf(state.blockedUntil,until)))
    }
    @Synchronized fun clear(context:Context) { file(context).delete();thumbs(context).deleteRecursively() }
}
