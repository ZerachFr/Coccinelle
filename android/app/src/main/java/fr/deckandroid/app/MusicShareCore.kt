package fr.deckandroid.app

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

internal const val MUSIC_YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube"
internal val musicVideoId = Regex("[A-Za-z0-9_-]{11}")
internal val writablePlaylistId = Regex("PL[A-Za-z0-9_-]{10,126}")

internal sealed interface SharedSong {
    data class Exact(val videoId: String) : SharedSong
    data class Search(val title: String, val artist: String) : SharedSong
    data class Unsupported(val message: String) : SharedSong
}

/** No shared URL is opened, no audio/attachment is read, and only title/artist
 * or a validated video ID can subsequently leave the phone for Google's API. */
internal object SharedSongParser {
    private val urlPattern = Regex("https://[^\\s<>\"'«»]+", RegexOption.IGNORE_CASE)
    private val shazamHosts = setOf("shazam.com", "www.shazam.com", "shz.am")
    private val youtubeHosts = setOf("music.youtube.com", "www.youtube.com", "youtube.com", "youtu.be")
    private fun uri(raw: String): URI? = runCatching { URI(raw.trim().trimEnd('.', ',', ';', ')', ']', '!', '»')) }
        .getOrNull()?.takeIf { it.scheme.equals("https", true) && it.host != null && it.userInfo == null && (it.port == -1 || it.port == 443) }
    private fun oneParam(u: URI, key: String): String? = runCatching {
        u.rawQuery.orEmpty().split('&').mapNotNull { item ->
            val p = item.split('=', limit = 2)
            if (p.size == 2 && URLDecoder.decode(p[0], StandardCharsets.UTF_8.name()) == key)
                URLDecoder.decode(p[1], StandardCharsets.UTF_8.name()) else null
        }.singleOrNull()
    }.getOrNull()

    fun exactVideo(raw: String): String? {
        val u = uri(raw) ?: return null
        val host = u.host.lowercase()
        if (host !in youtubeHosts) return null
        val id = when {
            host == "youtu.be" && u.path.orEmpty().matches(Regex("/[A-Za-z0-9_-]{11}")) -> u.path.substring(1)
            host != "youtu.be" && u.path == "/watch" -> oneParam(u, "v")
            else -> null
        }
        return id?.takeIf(musicVideoId::matches)
    }

    /** Ordinary, user-created playlists only; no albums, mixes, Liked Songs or history. */
    fun playlistId(raw: String): String? {
        val text = raw.trim()
        if (writablePlaylistId.matches(text)) return text
        val u = uri(text) ?: return null
        if (u.host.lowercase() !in setOf("music.youtube.com", "www.youtube.com", "youtube.com") || u.path != "/playlist") return null
        return oneParam(u, "list")?.takeIf(writablePlaylistId::matches)
    }

    private fun cleanHint(value: String, max: Int): String = value.trim().trim('"', '\'', '«', '»', '“', '”', '.', '!', ' ')
        .replace(Regex("[\\p{Cntrl}]+"), " ").replace(Regex("\\s+"), " ").take(max).trim()
    private fun shazamPair(value: String): Pair<String, String>? {
        val patterns = listOf(
            Regex("(?i)^(?:j['’]ai (?:découvert|trouvé|identifié|shazamé))\\s+(.+?)\\s+(?:par|de)\\s+(.+?)\\s+(?:grâce à|avec)\\s+Shazam[.! ]*$"),
            Regex("(?i)^I (?:just )?(?:discovered|found|identified|Shazamed)\\s+(.+?)\\s+by\\s+(.+?)\\s+(?:with|using)\\s+Shazam[.! ]*$"),
            Regex("(?i)^(.+?)\\s+by\\s+(.+?)\\s+(?:with|on)\\s+Shazam[.! ]*$")
        )
        val match = patterns.firstNotNullOfOrNull { it.matchEntire(value.trim()) } ?: return null
        val title = cleanHint(match.groupValues[1], 160)
        val artist = cleanHint(match.groupValues[2], 120)
        return (title to artist).takeIf { title.isNotBlank() && artist.isNotBlank() }
    }

    fun parse(text: String?, subject: String?): SharedSong {
        if ((text?.length ?: 0) > 4096 || (subject?.length ?: 0) > 1024)
            return SharedSong.Unsupported("Partage trop long : partage un seul morceau.")
        val raw = listOfNotNull(text, subject).joinToString("\n")
        val rawUrls = urlPattern.findAll(raw).map { it.value }.toList().distinct()
        val ids = rawUrls.mapNotNull(::exactVideo).distinct()
        val youtubeUrls = rawUrls.filter { uri(it)?.host?.lowercase() in youtubeHosts }
        if (ids.size > 1 || youtubeUrls.any { exactVideo(it) == null })
            return SharedSong.Unsupported("Plusieurs morceaux ou une playlist ont été partagés : choisis un morceau unique.")
        if (ids.size == 1) return SharedSong.Exact(ids.single())
        val shazam = rawUrls.mapNotNull(::uri).filter { it.host.lowercase() in shazamHosts }
        val shazamIds = shazam.map { it.host.lowercase() + it.path.orEmpty() }.distinct()
        if (shazamIds.size > 1) return SharedSong.Unsupported("Plusieurs liens Shazam : partage un seul morceau.")
        if (shazam.isEmpty() && !raw.contains("Shazam", ignoreCase = true))
            return SharedSong.Unsupported("Partage un morceau depuis YouTube Music ou Shazam (texte/lien, pas un fichier audio).")
        val content = urlPattern.replace(text.orEmpty(), " ").replace(Regex("\\s+"), " ").trim()
        val pair = shazamPair(content) ?: shazamPair(subject.orEmpty())
        if (pair != null) return SharedSong.Search(pair.first, pair.second)
        // A link slug is only a hint, not a title/artist identity. Never access Shazam.
        val slug = shazam.singleOrNull()?.path?.split('/')?.lastOrNull()
            ?.takeIf { it.any(Char::isLetter) && it.length <= 160 && it !in setOf("track", "song") }
            ?.replace('-', ' ')?.replace('_', ' ').orEmpty()
        val hint = cleanHint(subject.orEmpty(), 160).takeUnless { it.equals("Shazam", true) || it.contains("https://") }.orEmpty()
        return SharedSong.Search(hint.ifBlank { cleanHint(slug, 160) }, "")
    }
}

internal data class OwnedMusicPlaylist(val id: String, val title: String, val channelId: String, val channelTitle: String, val privacy: String)
internal data class MusicVideo(val id: String, val title: String, val channelTitle: String, val duration: String = "")
internal data class PreparedMusicShare(val destination: OwnedMusicPlaylist, val candidates: List<MusicVideo>)
internal enum class MusicAddResult { ADDED, ALREADY_PRESENT }
internal class MusicShareFailure(val userMessage: String, val httpStatus: Int? = null, val uncertain: Boolean = false) : Exception(userMessage)

internal interface MusicShareDestinationStore {
    fun read(): String?
    fun write(id: String)
    fun clear()
}
internal interface MusicShareApi {
    fun ownedPlaylist(id: String): OwnedMusicPlaylist?
    fun video(id: String): MusicVideo?
    fun search(title: String, artist: String): List<MusicVideo>
    fun contains(playlistId: String, videoId: String): Boolean
    fun insert(playlistId: String, videoId: String)
}

/** Only an explicitly confirmed candidate and the unchanged local destination
 * may reach insert(). A process-wide lock serializes check + insert on this
 * phone. The remote service is not transactional across other devices. */
internal class MusicShareController(private val store: MusicShareDestinationStore, private val api: MusicShareApi) {
    companion object {
        private val insertLock = Any()
        fun clearOnly(store: MusicShareDestinationStore) = synchronized(insertLock) { store.clear() }
    }
    fun checkDestination(raw: String): OwnedMusicPlaylist {
        val id = SharedSongParser.playlistId(raw) ?: throw MusicShareFailure("Lien de playlist personnelle YouTube Music non reconnu.")
        return api.ownedPlaylist(id)?.takeIf { it.id == id } ?: throw MusicShareFailure("Cette playlist n’appartient pas à la chaîne YouTube autorisée ou n’est pas accessible.")
    }
    fun saveDestination(checked: OwnedMusicPlaylist, confirmed: Boolean) {
        if (!confirmed) throw MusicShareFailure("Choix de la playlist non confirmé.")
        synchronized(insertLock) {
            val current = checkDestination(checked.id)
            if (current != checked) throw MusicShareFailure("La playlist a changé : vérifie-la à nouveau.")
            store.write(checked.id)
        }
    }
    fun clearDestination() { synchronized(insertLock) { store.clear() } }
    private fun destination(): OwnedMusicPlaylist = store.read()?.let(::checkDestination)
        ?: throw MusicShareFailure("Choisis d’abord ta playlist de réception.")
    fun prepareExact(id: String): PreparedMusicShare {
        if (!musicVideoId.matches(id)) throw MusicShareFailure("Identifiant du morceau invalide.")
        val target = destination()
        val track = api.video(id)?.takeIf { it.id == id } ?: throw MusicShareFailure("Morceau inaccessible sur YouTube.")
        return PreparedMusicShare(target, listOf(track))
    }
    fun prepareSearch(title: String, artist: String): PreparedMusicShare {
        val t = title.trim(); val a = artist.trim()
        if (t.isBlank() || t.length > 160 || a.length > 120 || listOf(t, a).any { it.contains("://") || it.any(Char::isISOControl) })
            throw MusicShareFailure("Vérifie le titre et l’artiste avant la recherche.")
        val target = destination()
        val tracks = api.search(t, a).filter { musicVideoId.matches(it.id) }.distinctBy { it.id }.take(12)
        return PreparedMusicShare(target, tracks)
    }
    fun add(prepared: PreparedMusicShare, choiceId: String?, confirmed: Boolean): MusicAddResult = synchronized(insertLock) {
        if (!confirmed) throw MusicShareFailure("Aucun ajout sans confirmation.")
        val chosen = prepared.candidates.singleOrNull { it.id == choiceId }
            ?: throw MusicShareFailure("Choisis explicitement le morceau correspondant.")
        if (!musicVideoId.matches(chosen.id) || store.read() != prepared.destination.id)
            throw MusicShareFailure("La playlist de réception a changé : vérifie le choix.")
        if (destination() != prepared.destination || api.video(chosen.id) != chosen)
            throw MusicShareFailure("Le titre ou la destination a changé : vérifie de nouveau avant insertion.")
        if (api.contains(prepared.destination.id, chosen.id)) return@synchronized MusicAddResult.ALREADY_PRESENT
        api.insert(prepared.destination.id, chosen.id)
        MusicAddResult.ADDED
    }
}
