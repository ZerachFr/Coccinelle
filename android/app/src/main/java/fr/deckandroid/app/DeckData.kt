package fr.deckandroid.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Playlist(
    val id: String,
    val name: String,
    val videoId: String = "",
    val imagePath: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long = 0,
    val plays: Int = 0,
    val audioType: String = "youtube",
    val localAudioPath: String = "",
    val externalUrl: String = "",
    val localPlayerPackage: String = "",
    val localPlayerComponent: String = "",
    val localAudioPaths: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val familyOverride: String = "" // empty = automatic presentation-only classification
)

data class MusicSlot(val index: Int, val playlistId: String = "")

data class Destination(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val app: String = "maps",
    val address: String = "",
    val abrpLink: String = "",
    val imagePath: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val tags: List<String> = emptyList()
)

data class NavSlot(val index: Int, val destinationId: String = "")

object DeckData {
    private const val PREFS = "deck_local_v2"
    private const val PLAYLISTS = "playlists"
    private const val MUSIC_SLOTS = "music_slots"
    private const val DESTINATIONS = "destination_library"
    private const val NAV_SLOTS = "nav_slots"
    private const val LAST_PAGE = "last_page"
    private const val PINNED_MUSIC = "pinned_music_widget"
    private const val PINNED_NAV = "pinned_nav_widget"
    private const val THEME = "theme_id"
    internal const val IMPROVEMENT_NOTES = "improvement_notes"
    internal const val TAG_CATALOGUE = "tag_catalogue"
    internal const val NAV_TAG_CATALOGUE = "nav_tag_catalogue"

    fun playlists(c: Context): List<Playlist> = readArray(c, PLAYLISTS).mapNotNull { o ->
        runCatching {
            Playlist(
                id = o.getString("id"), name = o.optString("name"), videoId = o.optString("videoId"),
                imagePath = o.optString("imagePath"), addedAt = o.optLong("addedAt"),
                lastPlayedAt = o.optLong("lastPlayedAt"), plays = o.optInt("plays"),
                audioType = o.optString("audioType", "youtube"), localAudioPath = o.optString("localAudioPath"), externalUrl = o.optString("externalUrl"), localPlayerPackage = o.optString("localPlayerPackage"), localPlayerComponent = o.optString("localPlayerComponent"),
                localAudioPaths = o.optJSONArray("localAudioPaths")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty(),
                tags = normalizeTags(o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()),
                familyOverride = familyOverrideKey(o.optString("familyOverride"))
            )
        }.getOrNull()
    }

    fun musicSlots(c: Context): List<MusicSlot> {
        val stored = readArray(c, MUSIC_SLOTS)
        return (1..8).map { n -> MusicSlot(n, stored.firstOrNull { it.optInt("index") == n }?.optString("playlistId", "") ?: "") }
    }

    fun destinations(c: Context): List<Destination> = readArray(c, DESTINATIONS).mapNotNull { o ->
        runCatching {
            Destination(
                id = o.getString("id"), name = o.optString("name"), app = o.optString("app", "maps"),
                address = o.optString("address"), abrpLink = o.optString("abrpLink"),
                imagePath = o.optString("imagePath"), addedAt = o.optLong("addedAt"),
                tags = normalizeTags(o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
            )
        }.getOrNull()
    }

    fun navSlots(c: Context): List<NavSlot> {
        val stored = readArray(c, NAV_SLOTS)
        return (1..8).map { n -> NavSlot(n, stored.firstOrNull { it.optInt("index") == n }?.optString("destinationId", "") ?: "") }
    }

    fun tagCatalogue(c: Context, navigation: Boolean = false): List<String> = mergeTags(
        parseTagCatalogue(c.getSharedPreferences(PREFS, 0).getString(if (navigation) NAV_TAG_CATALOGUE else TAG_CATALOGUE, "[]") ?: "[]"),
        if (navigation) destinations(c).flatMap { it.tags } else playlists(c).flatMap { it.tags },
        if (navigation) suggestedDestinationTags else suggestedTags
    )

    /** A confirmed creation survives even when no playlist uses that tag. */
    fun createTag(c: Context, value: String, navigation: Boolean = false): String? {
        val clean = normalizeTags(listOf(value)).firstOrNull() ?: return null
        val catalogue = tagCatalogue(c, navigation)
        catalogue.firstOrNull { tagKey(it) == tagKey(clean) }?.let { return it }
        if (clean.length > MAX_NEW_TAG_LENGTH || catalogue.size >= MAX_TAG_CATALOGUE) return null
        c.getSharedPreferences(PREFS, 0).edit().putString(if (navigation) NAV_TAG_CATALOGUE else TAG_CATALOGUE, JSONArray(catalogue + clean).toString()).apply()
        return clean
    }

    fun savePlaylists(c: Context, items: List<Playlist>) {
        val catalogue = mergeTags(tagCatalogue(c), items.flatMap { it.tags })
        c.getSharedPreferences(PREFS, 0).edit().putString(TAG_CATALOGUE, JSONArray(catalogue).toString()).apply()
        writeArray(c, PLAYLISTS, JSONArray().apply {
        items.forEach { p -> put(JSONObject().put("id", p.id).put("name", p.name).put("videoId", p.videoId).put("imagePath", p.imagePath).put("addedAt", p.addedAt).put("lastPlayedAt", p.lastPlayedAt).put("plays", p.plays).put("audioType", p.audioType).put("localAudioPath", p.localAudioPath).put("externalUrl", p.externalUrl).put("localPlayerPackage", p.localPlayerPackage).put("localPlayerComponent", p.localPlayerComponent).put("localAudioPaths", JSONArray(p.localAudioPaths)).put("tags", JSONArray(normalizeTags(p.tags))).put("familyOverride", familyOverrideKey(p.familyOverride))) }
        })
    }

    fun setLocalPlayerPackage(c: Context, id: String, packageName: String, component: String = "") {
        val current = playlists(c)
        savePlaylists(c, current.map { if (it.id == id && it.audioType in setOf("local", "local_playlist")) it.copy(localPlayerPackage = packageName, localPlayerComponent = component) else it })
    }

    fun saveMusicSlots(c: Context, items: List<MusicSlot>) = writeArray(c, MUSIC_SLOTS, JSONArray().apply {
        items.forEach { put(JSONObject().put("index", it.index).put("playlistId", it.playlistId)) }
    })

    fun saveDestinations(c: Context, items: List<Destination>) {
        c.getSharedPreferences(PREFS, 0).edit().putString(NAV_TAG_CATALOGUE, JSONArray(mergeTags(tagCatalogue(c, true), items.flatMap { it.tags })).toString()).apply()
        writeArray(c, DESTINATIONS, JSONArray().apply {
        items.forEach { d -> put(JSONObject().put("id", d.id).put("name", d.name).put("app", d.app).put("address", d.address).put("abrpLink", d.abrpLink).put("imagePath", d.imagePath).put("addedAt", d.addedAt).put("tags", JSONArray(normalizeTags(d.tags)))) }
        })
    }

    fun saveNavSlots(c: Context, items: List<NavSlot>) = writeArray(c, NAV_SLOTS, JSONArray().apply {
        items.forEach { put(JSONObject().put("index", it.index).put("destinationId", it.destinationId)) }
    })

    fun pinnedMusicWidget(c: Context): String = c.getSharedPreferences(PREFS, 0).getString(PINNED_MUSIC, "") ?: ""
    fun pinMusicWidget(c: Context, id: String) { c.getSharedPreferences(PREFS, 0).edit().putString(PINNED_MUSIC, id).apply() }
    fun pinnedNavWidget(c: Context): String = c.getSharedPreferences(PREFS, 0).getString(PINNED_NAV, "") ?: ""
    fun pinNavWidget(c: Context, id: String) { c.getSharedPreferences(PREFS, 0).edit().putString(PINNED_NAV, id).apply() }

    fun lastPage(c: Context): String = c.getSharedPreferences(PREFS, 0).getString(LAST_PAGE, "music") ?: "music"
    fun setLastPage(c: Context, page: String) { c.getSharedPreferences(PREFS, 0).edit().putString(LAST_PAGE, page).apply() }

    fun theme(c: Context): String = c.getSharedPreferences(PREFS, 0).getString(THEME, "neon_drive") ?: "neon_drive"
    fun setTheme(c: Context, theme: String) { c.getSharedPreferences(PREFS, 0).edit().putString(THEME, theme).apply() }

    fun improvementNotes(c: Context): String = c.getSharedPreferences(PREFS, 0).getString(IMPROVEMENT_NOTES, "") ?: ""

    fun saveImprovementNotes(c: Context, notes: String) {
        c.getSharedPreferences(PREFS, 0).edit().putString(IMPROVEMENT_NOTES, notes).apply()
    }

    private fun readArray(c: Context, key: String): List<JSONObject> = runCatching {
        val raw = c.getSharedPreferences(PREFS, 0).getString(key, "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).map { array.getJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun writeArray(c: Context, key: String, array: JSONArray) {
        c.getSharedPreferences(PREFS, 0).edit().putString(key, array.toString()).apply()
    }

    /** Starts with an empty private library. No personal playlist IDs or addresses are embedded in the public source. */
    fun seedIfEmpty(c: Context) {
        // Intentionally empty: the user creates/imports their own content on the device.
    }
}

fun playlistUrl(item: Playlist): String = buildString {
    append("https://music.youtube.com/watch?")
    if (item.videoId.isNotBlank()) append("v=${Uri.encode(item.videoId)}&")
    append("list=${Uri.encode(item.id)}")
}

fun destinationUrl(d: Destination): String? = when (d.app) {
    "abrp" -> d.abrpLink.takeIf { raw ->
        runCatching {
            Uri.parse(raw).let { uri ->
                uri.scheme == "https" && (uri.host == "abetterrouteplanner.com" || uri.host?.endsWith(".abetterrouteplanner.com") == true)
            }
        }.getOrDefault(false)
    }
    "waze" -> d.address.takeIf { it.isNotBlank() }?.let { "https://waze.com/ul?q=${Uri.encode(it)}&navigate=yes" }
    else -> d.address.takeIf { it.isNotBlank() }?.let { "https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(it)}&travelmode=driving&dir_action=navigate" }
}
