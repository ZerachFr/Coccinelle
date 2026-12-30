package fr.deckandroid.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

internal data class LegacyBackup(val settings: JSONObject, val covers: Map<String, ByteArray>)

/** Adapter for the JSON v1 backup exported by the formerly signed main branch. */
internal object LegacyBackupParser {
    private const val MAX_COVER_BYTES = 15 * 1024 * 1024

    fun parse(json: String): LegacyBackup {
        val root = JSONObject(json.trim().removePrefix("\uFEFF"))
        require(root.optString("format") == "coccinelle-backup") { "Ce fichier n'est pas une sauvegarde Coccinelle." }
        require(root.optInt("version", -1) == 1) { "Version de sauvegarde JSON non prise en charge." }

        val covers = linkedMapOf<String, ByteArray>()
        fun cover(item: JSONObject, token: String): String {
            val encoded = item.optString("coverBase64").filterNot { it.isWhitespace() }
            if (encoded.isBlank()) return ""
            require(encoded.length <= ((MAX_COVER_BYTES + 2) / 3) * 4) { "Une pochette est trop volumineuse." }
            val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrElse {
                throw IllegalArgumentException("Une pochette Base64 est invalide.", it)
            }
            require(bytes.isNotEmpty() && bytes.size <= MAX_COVER_BYTES) { "Une pochette est invalide ou trop volumineuse." }
            covers[token] = bytes
            // The token is remapped after validation; never read the old device's imagePath.
            return token
        }
        fun requiredText(item: JSONObject, key: String): String {
            val value = item.opt(key)
            require(value is String && value.isNotBlank()) { "Une fiche de la sauvegarde est invalide ($key)." }
            return value
        }

        val playlists = JSONArray()
        val playlistIds = linkedSetOf<String>()
        val sourcePlaylists = root.getJSONArray("playlists")
        for (i in 0 until sourcePlaylists.length()) {
            val p = sourcePlaylists.getJSONObject(i)
            val id = requiredText(p, "id")
            require(playlistIds.add(id)) { "La sauvegarde contient des playlists en double." }
            playlists.put(JSONObject()
                .put("id", id).put("name", requiredText(p, "name")).put("videoId", p.optString("videoId"))
                .put("imagePath", cover(p, "legacy-music-$i"))
                .put("addedAt", p.optLong("addedAt")).put("lastPlayedAt", p.optLong("lastPlayedAt")).put("plays", p.optInt("plays"))
                .put("audioType", "youtube").put("localAudioPath", "").put("externalUrl", "").put("localPlayerPackage", "").put("localPlayerComponent", "").put("localAudioPaths", JSONArray())
                .apply { if (p.has("familyOverride")) put("familyOverride", familyOverrideKey(p.optString("familyOverride"))) })
        }

        val destinations = JSONArray()
        val destinationIds = linkedSetOf<String>()
        val sourceDestinations = root.getJSONArray("destinations")
        for (i in 0 until sourceDestinations.length()) {
            val d = sourceDestinations.getJSONObject(i)
            val id = requiredText(d, "id")
            require(destinationIds.add(id)) { "La sauvegarde contient des destinations en double." }
            val app = d.optString("app", "maps").takeIf { it in setOf("maps", "waze", "abrp") } ?: "maps"
            destinations.put(JSONObject()
                .put("id", id).put("name", requiredText(d, "name")).put("app", app)
                .put("address", d.optString("address")).put("abrpLink", d.optString("abrpLink"))
                .put("imagePath", cover(d, "legacy-navigation-$i")).put("addedAt", d.optLong("addedAt")))
        }

        fun slots(source: JSONArray, key: String, allowedIds: Set<String>): JSONArray {
            val byIndex = linkedMapOf<Int, String>()
            for (i in 0 until source.length()) {
                val slot = source.getJSONObject(i)
                val index = slot.getInt("index")
                require(index in 1..8 && !byIndex.containsKey(index)) { "La sauvegarde contient un emplacement invalide ou en double." }
                byIndex[index] = slot.optString(key).takeIf { it in allowedIds }.orEmpty()
            }
            // An orphaned shortcut is shown empty; keep every valid library entry.
            return JSONArray().apply {
                for (index in 1..8) put(JSONObject().put("index", index).put(key, byIndex[index].orEmpty()))
            }
        }

        val settings = JSONObject()
            .put("playlists", playlists.toString())
            .put("destination_library", destinations.toString())
            .put("music_slots", slots(root.getJSONArray("musicSlots"), "playlistId", playlistIds).toString())
            .put("nav_slots", slots(root.getJSONArray("navSlots"), "destinationId", destinationIds).toString())
            .put("last_page", root.optString("lastPage").takeIf { it == "music" || it == "nav" } ?: "music")
            .put("pinned_music_widget", root.optString("pinnedMusicWidget").takeIf { it in playlistIds }.orEmpty())
            .put("pinned_nav_widget", root.optString("pinnedNavWidget").takeIf { it in destinationIds }.orEmpty())
        return LegacyBackup(settings, covers)
    }
}
