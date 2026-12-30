package fr.deckandroid.app

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** A presentation-only family; the audio source, genre tags, IDs and slots remain independent. */
internal enum class PlaylistFamily(val key: String, val label: String) {
    LIFE("life", "Chapitres de vie"),
    PLAYLISTS("playlists", "Playlists"),
    ALBUMS("albums", "Albums"),
    TRACKS("tracks", "Titres & singles"),
    RADIO("radio", "Radio & podcasts"),
    BOOKS("books", "Livres audio")
}
internal fun familyOverrideKey(value: String): String = PlaylistFamily.entries.firstOrNull { it.key == value }?.key.orEmpty()
private data class LifePeriod(val year: Int, val kind: Char, val period: Int)
private val lifePrefix = Regex("^(?:((?:19|20)\\d{2})|(\\d{2}))\\s*([sSqQ])\\s*([0-4])(?=$|[\\s:._–—-])")
private fun lifePeriod(name: String): LifePeriod? {
    val match = lifePrefix.find(name.trim()) ?: return null
    val year = match.groupValues[1].toIntOrNull() ?: (2000 + match.groupValues[2].toInt())
    val kind = match.groupValues[3].uppercase().single()
    val period = match.groupValues[4].toInt()
    if (kind == 'S' && period !in 0..2 || kind == 'Q' && period !in 1..4) return null
    return LifePeriod(year, kind, period)
}
private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
private fun hasDirectVideoLink(raw: String): Boolean = runCatching {
    val u = URI(raw)
    if (!u.scheme.equals("https", true) || u.userInfo != null || u.port !in setOf(-1,443)) return@runCatching false
    val host = u.host.orEmpty().lowercase()
    if (host !in setOf("music.youtube.com","youtube.com","www.youtube.com","m.youtube.com","youtu.be")) return@runCatching false
    val params = u.rawQuery.orEmpty().split('&').mapNotNull { item ->
        val pair = item.split('=', limit = 2)
        if (pair.size == 2) URLDecoder.decode(pair[0], StandardCharsets.UTF_8.name()) to URLDecoder.decode(pair[1], StandardCharsets.UTF_8.name()) else null
    }
    if (params.any { it.first == "list" }) return@runCatching false
    if (host == "youtu.be") return@runCatching u.path.orEmpty().removePrefix("/").matches(videoIdPattern)
    u.path == "/watch" && params.filter { it.first == "v" }.singleOrNull()?.second?.matches(videoIdPattern) == true
}.getOrDefault(false)

internal fun playlistFamily(item: Playlist): PlaylistFamily {
    PlaylistFamily.entries.firstOrNull { it.key == item.familyOverride }?.let { return it }
    return when (item.audioType) {
        "audible" -> PlaylistFamily.BOOKS
        "pocketcasts", "tunein" -> PlaylistFamily.RADIO
        "local" -> PlaylistFamily.TRACKS
        "local_playlist" -> if (lifePeriod(item.name) != null) PlaylistFamily.LIFE else PlaylistFamily.PLAYLISTS
        "youtube" -> when {
            lifePeriod(item.name) != null -> PlaylistFamily.LIFE
            // A videoId on a playlist is merely its start track, never proof of a single.
            hasDirectVideoLink(item.externalUrl) -> PlaylistFamily.TRACKS
            item.id.matches(Regex("OLAK5uy[A-Za-z0-9_-]{10,120}")) -> {
                // Album/release links can also represent singles. Only trust an explicit single label;
                // release contents otherwise remain correctable by the user.
                if (item.name.trim().matches(Regex("(?i).+(?:\\s[-–—]\\s*single|\\s*\\(single\\))$"))) PlaylistFamily.TRACKS else PlaylistFamily.ALBUMS
            }
            else -> PlaylistFamily.PLAYLISTS
        }
        else -> PlaylistFamily.PLAYLISTS
    }
}

/** Input already has the user's chosen sort. Only recognized life-chapter periods are
 * chronological. Unknown or mixed S/Q labels use that input order within a year. */
internal fun orderLifeChapters(items: List<Playlist>): List<Playlist> {
    val dated = items.mapNotNull { item -> lifePeriod(item.name)?.let { period -> item to period } }
    val undated = items.filter { lifePeriod(it.name) == null }
    return dated.groupBy { it.second.year }.toSortedMap(compareByDescending<Int> { it }).values.flatMap { year ->
        if (year.map { it.second.kind }.distinct().size == 1 && year.none { it.second.period == 0 }) {
            year.sortedByDescending { it.second.period }.map { it.first }
        } else year.map { it.first }
    } + undated
}
internal fun playlistFamilyGroups(items: List<Playlist>, only: String = ""): List<Pair<PlaylistFamily,List<Playlist>>> =
    PlaylistFamily.entries.filter { only.isBlank() || it.key == only }.mapNotNull { family ->
        val members = items.filter { playlistFamily(it) == family }
        if (members.isEmpty()) null else family to (if (family == PlaylistFamily.LIFE) orderLifeChapters(members) else members)
    }
