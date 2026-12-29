package fr.deckandroid.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** Last verified edition only; intentionally outside both Android backup and Coccinelle exports. */
internal object ReveilStore {
    private fun file(context:Context)=AtomicFile(File(context.noBackupFilesDir,"reveil-public-headlines-v1.json"))

    @Synchronized fun read(context:Context):ReveilStored = runCatching {
        val input=file(context)
        val bytes=input.openRead().use {
            if(it.available()>64_000) return ReveilStored()
            it.readBytes()
        }
        if(bytes.size>64_000) return ReveilStored()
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
                ReveilHeadline(title,url)
            }
            ReveilEdition(date,page,rows)
        }
        ReveilStored(edition,obj.optLong("attempt"),obj.optString("daily").ifBlank { null },
            obj.optLong("blockedUntil"),runCatching { ReveilStatus.valueOf(obj.optString("status")) }.getOrDefault(ReveilStatus.EMPTY))
    }.getOrDefault(ReveilStored())

    @Synchronized private fun write(context:Context,state:ReveilStored):Boolean {
        val obj=JSONObject().put("attempt",state.lastAttempt).put("daily",state.lastDaily ?: "")
            .put("blockedUntil",state.blockedUntil).put("status",state.status.name)
        state.edition?.let { edition ->
            val rows=JSONArray()
            edition.headlines.forEach { rows.put(JSONObject().put("title",it.title).put("url",it.url)) }
            obj.put("edition",JSONObject().put("date",edition.date.toString()).put("page",edition.pageUrl).put("headlines",rows))
        }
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
        write(context,ReveilSchedulePolicy.apply(state,outcome))
    }
    @Synchronized fun clear(context:Context) { file(context).delete() }
}
