package fr.deckandroid.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal interface MusicShareTransport {
    fun get(path: String, params: Map<String, String>): JSONObject
    fun post(path: String, params: Map<String, String>, body: JSONObject): JSONObject
}

/** Requests are confined to the official API. OAuth token is held in memory,
 * sent only in the Authorization header, and never written to logs/storage. */
internal class YouTubeHttpsShareTransport(private val token: String) : MusicShareTransport {
    private val endpoint = "https://youtube.googleapis.com/youtube/v3/"
    private val allowed = setOf("channels", "playlists", "videos", "search", "playlistItems")
    private fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8.name())
    override fun get(path: String, params: Map<String, String>) = request(path, params, null)
    override fun post(path: String, params: Map<String, String>, body: JSONObject) = request(path, params, body)
    private fun responseText(stream: InputStream): String = stream.use { input ->
        val output = ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) { val n = input.read(buffer); if (n < 0) break
            if (output.size() + n > 1_000_000) throw MusicShareFailure("Réponse Google trop volumineuse.")
            output.write(buffer, 0, n)
        }
        output.toString(StandardCharsets.UTF_8.name())
    }
    private fun request(path: String, params: Map<String, String>, body: JSONObject?): JSONObject {
        require(path in allowed && (body == null || path == "playlistItems"))
        val query = params.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
        val connection = (URL(endpoint + path + "?" + query).openConnection() as HttpURLConnection).apply {
            requestMethod = if (body == null) "GET" else "POST"
            connectTimeout = 10000; readTimeout = 12000; instanceFollowRedirects = false; useCaches = false
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json; charset=utf-8") }
        }
        // A POST with an interrupted/ambiguous response must never be retried automatically.
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val reason = runCatching { connection.errorStream?.let(::responseText)?.let(::JSONObject)?.optJSONObject("error")?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason") }.getOrNull()
                if (body != null && (status >= 500 || status in 300..399 || status == 408))
                    throw MusicShareFailure("Ajout non confirmé. Vérifie la playlist avant de partager à nouveau.", status, true)
                val message = when {
                    status == 401 -> "Autorisation Google expirée ou retirée. Reconnecte-toi puis vérifie la playlist."
                    status == 429 || reason in setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded", "userRateLimitExceeded") -> "Quota YouTube atteint : réessaie plus tard. Aucun ajout automatique."
                    status == 403 -> "YouTube refuse cet accès. Vérifie la chaîne, la playlist et l’autorisation."
                    status == 404 -> "Morceau ou playlist inaccessible sur YouTube."
                    else -> "YouTube n’a pas confirmé la demande ($status)."
                }
                throw MusicShareFailure(message, status)
            }
            return try { JSONObject(responseText(connection.inputStream)) } catch (_: Exception) {
                throw if (body == null) MusicShareFailure("Réponse YouTube illisible. Aucun ajout.")
                else MusicShareFailure("Ajout non confirmé. Vérifie la playlist avant de partager à nouveau.", uncertain = true)
            }
        } catch (e: MusicShareFailure) { throw e }
        catch (_: Exception) {
            throw if (body == null) MusicShareFailure("Connexion à YouTube indisponible. Aucun ajout effectué.")
                else MusicShareFailure("Ajout non confirmé. Vérifie la playlist avant de partager à nouveau.", uncertain = true)
        } finally { connection.disconnect() }
    }
}

internal class OfficialYouTubeShareApi(private val http: MusicShareTransport) : MusicShareApi {
    private fun items(json: JSONObject): List<JSONObject> {
        val a = json.optJSONArray("items") ?: throw MusicShareFailure("Réponse YouTube incomplète ; opération interrompue.")
        return (0 until a.length()).map { a.optJSONObject(it) ?: throw MusicShareFailure("Réponse YouTube incohérente.") }
    }
    override fun ownedPlaylist(id: String): OwnedMusicPlaylist? {
        require(writablePlaylistId.matches(id))
        // A public playlist can be readable even on the wrong account. Verify ownership.
        val channels = items(http.get("channels", mapOf("part" to "id,snippet", "mine" to "true", "maxResults" to "50", "fields" to "items(id,snippet(title))")))
        val list = items(http.get("playlists", mapOf("part" to "id,snippet,status", "id" to id, "fields" to "items(id,snippet(title,channelId,channelTitle),status(privacyStatus))")))
        val p = list.singleOrNull { it.optString("id") == id } ?: return null
        val snippet = p.optJSONObject("snippet") ?: return null
        val ownerId = snippet.optString("channelId"); val channel = channels.singleOrNull { ownerId.isNotBlank() && it.optString("id") == ownerId } ?: return null
        val channelTitle = channel.optJSONObject("snippet")?.optString("title").orEmpty().trim()
        val title = snippet.optString("title").trim(); val privacy = p.optJSONObject("status")?.optString("privacyStatus").orEmpty()
        if (title.isBlank() || channelTitle.isBlank() || privacy !in setOf("private", "public", "unlisted")) return null
        return OwnedMusicPlaylist(id, title, ownerId, channelTitle, privacy)
    }
    private fun videoRows(ids: List<String>): List<MusicVideo> {
        if (ids.isEmpty()) return emptyList()
        require(ids.size <= 12 && ids.all(musicVideoId::matches))
        return items(http.get("videos", mapOf("part" to "id,snippet,status,contentDetails", "id" to ids.joinToString(","),
            "fields" to "items(id,snippet(title,channelTitle),contentDetails(duration),status(uploadStatus,privacyStatus))"))).mapNotNull { v ->
            val id = v.optString("id"); val s = v.optJSONObject("snippet") ?: return@mapNotNull null
            val status = v.optJSONObject("status") ?: return@mapNotNull null
            val title = s.optString("title").trim(); val channel = s.optString("channelTitle").trim()
            if (id !in ids || title.isBlank() || channel.isBlank() || status.optString("uploadStatus") != "processed" || status.optString("privacyStatus") !in setOf("public", "unlisted")) return@mapNotNull null
            MusicVideo(id, title, channel, v.optJSONObject("contentDetails")?.optString("duration").orEmpty())
        }
    }
    override fun video(id: String): MusicVideo? = videoRows(listOf(id)).singleOrNull { it.id == id }
    override fun search(title: String, artist: String): List<MusicVideo> {
        val query = listOf(title, artist).filter(String::isNotBlank).joinToString(" ")
        val ids = items(http.get("search", mapOf("part" to "snippet", "q" to query, "type" to "video", "videoCategoryId" to "10", "maxResults" to "10", "fields" to "items(id(videoId))")))
            .mapNotNull { it.optJSONObject("id")?.optString("videoId")?.takeIf(musicVideoId::matches) }.distinct().take(10)
        val verified = videoRows(ids).associateBy { it.id }
        return ids.mapNotNull(verified::get)
    }
    override fun contains(playlistId: String, videoId: String): Boolean {
        require(writablePlaylistId.matches(playlistId) && musicVideoId.matches(videoId))
        val seen = mutableSetOf<String>(); var page: String? = null
        repeat(20) {
            val p = mutableMapOf("part" to "contentDetails", "playlistId" to playlistId, "videoId" to videoId, "maxResults" to "50", "fields" to "items(contentDetails(videoId)),nextPageToken")
            page?.let { p["pageToken"] = it }
            val json = http.get("playlistItems", p)
            val results = items(json)
            if (results.any { it.optJSONObject("contentDetails")?.optString("videoId") != videoId })
                throw MusicShareFailure("Contrôle anti-doublon incomplet. Aucun ajout.")
            if (results.isNotEmpty()) return true
            page = json.optString("nextPageToken").takeIf(String::isNotBlank)
            if (page == null) return false
            if (!seen.add(page!!)) throw MusicShareFailure("Contrôle anti-doublon incomplet. Aucun ajout.")
        }
        throw MusicShareFailure("Contrôle anti-doublon incomplet. Aucun ajout.")
    }
    override fun insert(playlistId: String, videoId: String) {
        require(writablePlaylistId.matches(playlistId) && musicVideoId.matches(videoId))
        val body = JSONObject().put("snippet", JSONObject().put("playlistId", playlistId)
            .put("resourceId", JSONObject().put("kind", "youtube#video").put("videoId", videoId)))
        val receipt = http.post("playlistItems", mapOf("part" to "snippet", "fields" to "id,snippet(playlistId,resourceId(kind,videoId))"), body)
        val snippet = receipt.optJSONObject("snippet"); val res = snippet?.optJSONObject("resourceId")
        if (receipt.optString("id").isBlank() || snippet?.optString("playlistId") != playlistId || res?.optString("kind") != "youtube#video" || res?.optString("videoId") != videoId)
            throw MusicShareFailure("Ajout non confirmé. Vérifie la playlist avant de partager à nouveau.", uncertain = true)
    }
}
