package fr.deckandroid.app

import org.json.JSONArray
import org.json.JSONObject

internal data class YouTubePlaylistInfo(val title: String, val imageUrl: String)

internal object YouTubePlaylistParser {
    // Playlist/album page headers vary between YouTube Music renderers.
    private val pageHeaders = setOf(
        "musicDetailHeaderRenderer",
        "musicResponsiveHeaderRenderer",
        "musicVisualHeaderRenderer",
        "musicImmersiveHeaderRenderer"
    )

    fun parse(page: JSONObject): YouTubePlaylistInfo? {
        val headers = mutableListOf<JSONObject>()
        collectHeaders(page.optJSONObject("header"), headers)
        if (headers.none { title(it).isNotBlank() }) collectHeaders(page.optJSONObject("contents"), headers)
        val header = headers.firstOrNull { title(it).isNotBlank() }
        val metadata = page.optJSONObject("metadata")?.optJSONObject("playlistMetadataRenderer")
        val microformat = page.optJSONObject("microformat")?.optJSONObject("microformatDataRenderer")

        val name = header?.let(::title).orEmpty().ifBlank { metadata?.optString("title").orEmpty().trim() }
            .ifBlank { microformat?.optString("title").orEmpty().trim() }
        val art = header?.let(::thumbnail).orEmpty().ifBlank {
            thumbnail(microformat)
        }
        // Never substitute the name of the first track or its album for the playlist title.
        return if (name.isBlank() && art.isBlank()) null else YouTubePlaylistInfo(name, art)
    }

    private fun collectHeaders(value: Any?, output: MutableList<JSONObject>) {
        when (value) {
            is JSONObject -> {
                // A track row may contain nested browse/menu metadata that is not the page header.
                if (value.has("musicResponsiveListItemRenderer") || value.has("musicTwoRowItemRenderer")) return
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if (key in pageHeaders && child is JSONObject) output.add(child)
                    else collectHeaders(child, output)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) collectHeaders(value.opt(i), output)
        }
    }

    private fun title(header: JSONObject): String {
        val text = header.optJSONObject("title") ?: return ""
        val runs = text.optJSONArray("runs")
        if (runs != null) return (0 until runs.length()).joinToString("") {
            runs.optJSONObject(it)?.optString("text").orEmpty()
        }.trim()
        return text.optString("simpleText").trim()
    }

    private fun thumbnail(header: JSONObject?): String {
        if (header == null) return ""
        val candidates = mutableListOf<Pair<Long, String>>()
        collectThumbnails(header.opt("thumbnail"), candidates)
        collectThumbnails(header.opt("thumbnailRenderer"), candidates)
        return candidates.maxByOrNull { it.first }?.second.orEmpty()
    }

    private fun collectThumbnails(value: Any?, output: MutableList<Pair<Long, String>>) {
        when (value) {
            is JSONObject -> {
                val thumbnails = value.optJSONArray("thumbnails")
                if (thumbnails != null) {
                    for (i in 0 until thumbnails.length()) {
                        val item = thumbnails.optJSONObject(i) ?: continue
                        val url = item.optString("url")
                        if (isTrustedThumbnail(url)) {
                            val width = item.optLong("width").coerceIn(0, 100000)
                            val height = item.optLong("height").coerceIn(0, 100000)
                            output.add(width * height to url)
                        }
                    }
                }
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key != "thumbnails") collectThumbnails(value.opt(key), output)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) collectThumbnails(value.opt(i), output)
        }
    }

    fun isTrustedThumbnail(raw: String): Boolean = runCatching {
        val uri = java.net.URI(raw)
        val host = uri.host.orEmpty().lowercase()
        uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
            listOf("ytimg.com", "ggpht.com", "googleusercontent.com").any { host == it || host.endsWith(".$it") }
    }.getOrDefault(false)
}
