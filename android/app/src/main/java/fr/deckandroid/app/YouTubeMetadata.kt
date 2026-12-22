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
    suspend fun fetch(context: Context, listId: String, needImage: Boolean = true): Pair<String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            require(listId.matches(Regex("[A-Za-z0-9_-]{10,128}"))) { "Identifiant de playlist invalide" }
            val playlist = requestBrowse("VL$listId") ?: return@runCatching null
            var info = YouTubePlaylistParser.parse(playlist)

            // Album playlists can expose a canonical album browse ID in a track menu.
            // Use this only for album playlists, never to rename an ordinary playlist.
            if (listId.startsWith("OLAK5uy") && (info?.title.isNullOrBlank() || (needImage && info?.imageUrl.isNullOrBlank()))) {
                val track = findObject(playlist) { it.has("musicResponsiveListItemRenderer") }?.optJSONObject("musicResponsiveListItemRenderer")
                val albumId = findAlbumBrowseId(track)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) }
                val album = runCatching { albumId?.let { requestBrowse(it) }?.let(YouTubePlaylistParser::parse) }.getOrNull()
                if (album != null) info = YouTubePlaylistInfo(
                    info?.title.orEmpty().ifBlank { album.title },
                    info?.imageUrl.orEmpty().ifBlank { album.imageUrl }
                )
            }
            val resolved = info ?: return@runCatching null
            resolved.title to if (needImage) download(context, resolved.imageUrl) else ""
        }.getOrNull()
    }

    private fun requestBrowse(browseId: String): JSONObject? {
        val connection = (URL("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            val payload = JSONObject()
                .put("context", JSONObject().put("client", JSONObject()
                    .put("clientName", "WEB_REMIX").put("clientVersion", "1.20251201.01.00")))
                .put("browseId", browseId)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.use { JSONObject(readBounded(it, 5 * 1024 * 1024).toString(Charsets.UTF_8)) }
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

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val data = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(data.size() + count <= limit) { "Réponse trop volumineuse" }
            data.write(buffer, 0, count)
        }
        return data.toByteArray()
    }

    private fun download(context: Context, imageUrl: String): String {
        if (!YouTubePlaylistParser.isTrustedThumbnail(imageUrl)) return ""
        return runCatching {
            val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = false
            }
            val bytes = try {
                require(connection.responseCode in 200..299)
                connection.inputStream.use { readBounded(it, 8 * 1024 * 1024) }
            } finally { connection.disconnect() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@runCatching ""
            val side = minOf(bitmap.width, bitmap.height)
            val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
            val dir = File(context.filesDir, "covers").apply { mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.jpg")
            FileOutputStream(file).use { check(scaled.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
            if (scaled !== square) scaled.recycle()
            if (square !== bitmap) square.recycle()
            bitmap.recycle()
            file.absolutePath
        }.getOrDefault("")
    }
}
