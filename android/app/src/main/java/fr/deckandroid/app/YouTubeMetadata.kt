package fr.deckandroid.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

object YouTubeMetadata {
    suspend fun fetch(context: Context, listId: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = (URL("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 9000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val payload = JSONObject()
                .put("context", JSONObject().put("client", JSONObject()
                    .put("clientName", "WEB_REMIX").put("clientVersion", "1.20251201.01.00")))
                .put("browseId", "VL$listId")
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()
            val track = findTrack(JSONObject(body)) ?: return@runCatching null
            val runs = track.optJSONArray("flexColumns")?.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs")
            val parts = (0 until (runs?.length() ?: 0)).mapNotNull { runs?.optJSONObject(it)?.optString("text") }
            val album = parts.firstOrNull { it.contains("•") }?.substringAfter("•")?.trim()
                ?.takeIf { it.isNotBlank() } ?: parts.getOrNull(2)?.takeIf { it.isNotBlank() }
            val thumbs = track.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val imageUrl = thumbs?.optJSONObject((thumbs.length() - 1).coerceAtLeast(0))?.optString("url").orEmpty()
            if (album.isNullOrBlank()) null else album to download(context, imageUrl)
        }.getOrNull()
    }

    private fun findTrack(value: Any?): JSONObject? {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if (key == "musicResponsiveListItemRenderer" && child is JSONObject) return child
                    findTrack(child)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until value.length()) findTrack(value.opt(i))?.let { return it }
        }
        return null
    }

    private fun download(context: Context, imageUrl: String): String {
        if (imageUrl.isBlank()) return ""
        return runCatching {
            val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
            }
            val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it) } ?: return@runCatching ""
            connection.disconnect()
            val side = minOf(bitmap.width, bitmap.height)
            val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
            val dir = File(context.filesDir, "covers").apply { mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.jpg")
            FileOutputStream(file).use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (scaled !== square) scaled.recycle()
            if (square !== bitmap) square.recycle()
            bitmap.recycle()
            file.absolutePath
        }.getOrDefault("")
    }
}
