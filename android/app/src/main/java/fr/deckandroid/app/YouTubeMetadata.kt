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
            val playlist = requestBrowse("VL$listId") ?: return@runCatching null
            val firstTrack = findObject(playlist) { it.has("musicResponsiveListItemRenderer") }
                ?.optJSONObject("musicResponsiveListItemRenderer") ?: return@runCatching null

            // YouTube Music exposes the album as a separate browse endpoint in the first track's menu.
            val albumId = findAlbumBrowseId(firstTrack)
            val albumPage = albumId?.let { requestBrowse(it) }
            val header = albumPage?.let { findObject(it) { obj -> obj.has("musicDetailHeaderRenderer") } }
                ?.optJSONObject("musicDetailHeaderRenderer")

            val albumTitle = header?.optJSONObject("title")?.optJSONArray("runs")
                ?.optJSONObject(0)?.optString("text").orEmpty()
            val albumImage = largestThumbnail(header?.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))

            val trackTitle = firstTrack.optJSONArray("flexColumns")?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
            val trackImage = largestThumbnail(firstTrack.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))

            val chosenTitle = albumTitle.ifBlank { trackTitle }
            val chosenImage = (if (albumImage.isNotBlank()) albumImage else trackImage)
            if (chosenTitle.isBlank()) null else chosenTitle to download(context, chosenImage)
        }.getOrNull()
    }

    private fun requestBrowse(browseId: String): JSONObject? {
        val connection = (URL("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            val payload = JSONObject()
                .put("context", JSONObject().put("client", JSONObject()
                    .put("clientName", "WEB_REMIX").put("clientVersion", "1.20251201.01.00")))
                .put("browseId", browseId)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    private fun findAlbumBrowseId(value: Any?): String? {
        when (value) {
            is JSONObject -> {
                if (value.has("musicNavigationButtonRenderer")) {
                    val renderer = value.optJSONObject("musicNavigationButtonRenderer")
                    val label = renderer?.optJSONObject("buttonText")?.optJSONArray("runs")
                        ?.optJSONObject(0)?.optString("text").orEmpty()
                    val id = renderer?.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint")?.optString("browseId")
                    if (label.contains("album", ignoreCase = true) && !id.isNullOrBlank()) return id
                }
                if (value.has("menuNavigationItemRenderer")) {
                    val renderer = value.optJSONObject("menuNavigationItemRenderer")
                    val label = renderer?.optJSONObject("text")?.optJSONArray("runs")
                        ?.optJSONObject(0)?.optString("text").orEmpty()
                    val id = renderer?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")
                    if (label.contains("album", ignoreCase = true) && !id.isNullOrBlank()) return id
                }
                val keys = value.keys()
                while (keys.hasNext()) findAlbumBrowseId(value.opt(keys.next()))?.let { return it }
            }
            is JSONArray -> for (i in 0 until value.length()) findAlbumBrowseId(value.opt(i))?.let { return it }
        }
        return null
    }

    private fun findObject(value: Any?, predicate: (JSONObject) -> Boolean): JSONObject? {
        when (value) {
            is JSONObject -> {
                if (predicate(value)) return value
                val keys = value.keys()
                while (keys.hasNext()) findObject(value.opt(keys.next()), predicate)?.let { return it }
            }
            is JSONArray -> for (i in 0 until value.length()) findObject(value.opt(i), predicate)?.let { return it }
        }
        return null
    }

    private fun largestThumbnail(items: JSONArray?): String {
        if (items == null || items.length() == 0) return ""
        return items.optJSONObject(items.length() - 1)?.optString("url").orEmpty()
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
