package fr.deckandroid.app

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Portable, self-contained backup. Cover images are embedded as Base64 so the
 * file can be moved to another device without depending on private file paths.
 */
object DeckBackup {
    private const val FORMAT = "coccinelle-backup"
    private const val VERSION = 1

    fun create(context: Context): String {
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("playlists", JSONArray().apply {
                DeckData.playlists(context).forEach { p ->
                    put(JSONObject()
                        .put("id", p.id).put("name", p.name).put("videoId", p.videoId)
                        .put("imagePath", p.imagePath).put("coverBase64", encodeCover(p.imagePath))
                        .put("addedAt", p.addedAt).put("lastPlayedAt", p.lastPlayedAt).put("plays", p.plays)
                        .put("familyOverride", familyOverrideKey(p.familyOverride)))
                }
            })
            .put("destinations", JSONArray().apply {
                DeckData.destinations(context).forEach { d ->
                    put(JSONObject()
                        .put("id", d.id).put("name", d.name).put("app", d.app)
                        .put("address", d.address).put("abrpLink", d.abrpLink)
                        .put("imagePath", d.imagePath).put("coverBase64", encodeCover(d.imagePath))
                        .put("addedAt", d.addedAt))
                }
            })
            .put("musicSlots", JSONArray().apply {
                DeckData.musicSlots(context).forEach { put(JSONObject().put("index", it.index).put("playlistId", it.playlistId)) }
            })
            .put("navSlots", JSONArray().apply {
                DeckData.navSlots(context).forEach { put(JSONObject().put("index", it.index).put("destinationId", it.destinationId)) }
            })
            .put("lastPage", DeckData.lastPage(context))
            .put("pinnedMusicWidget", DeckData.pinnedMusicWidget(context))
            .put("pinnedNavWidget", DeckData.pinnedNavWidget(context))
        return root.toString(2)
    }

    /** Validates and parses the whole document before replacing any library data. */
    fun restore(context: Context, json: String) {
        val root = JSONObject(json)
        require(root.optString("format") == FORMAT) { "Ce fichier n'est pas une sauvegarde Coccinelle." }
        require(root.optInt("version", -1) == VERSION) { "Version de sauvegarde non prise en charge." }

        val playlistArray = root.getJSONArray("playlists")
        val destinationArray = root.getJSONArray("destinations")
        val musicArray = root.getJSONArray("musicSlots")
        val navArray = root.getJSONArray("navSlots")

        val coverDir = File(context.filesDir, "covers").apply { mkdirs() }
        fun restoredCover(item: JSONObject): String {
            val encoded = item.optString("coverBase64")
            if (encoded.isBlank()) return ""
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            require(bytes.isNotEmpty() && bytes.size <= 15 * 1024 * 1024) { "Une pochette est invalide ou trop volumineuse." }
            val file = File(coverDir, "backup-${UUID.randomUUID()}.jpg")
            file.writeBytes(bytes)
            return file.absolutePath
        }

        val existingFamilies = DeckData.playlists(context).associate { it.id to it.familyOverride }
        val playlists = (0 until playlistArray.length()).map { i ->
            val o = playlistArray.getJSONObject(i)
            Playlist(
                id = o.getString("id"), name = o.getString("name"), videoId = o.optString("videoId"),
                imagePath = restoredCover(o), addedAt = o.optLong("addedAt"),
                lastPlayedAt = o.optLong("lastPlayedAt"), plays = o.optInt("plays"),
                familyOverride = familyOverrideKey(if (o.has("familyOverride")) o.optString("familyOverride") else existingFamilies[o.getString("id")].orEmpty())
            )
        }
        val destinations = (0 until destinationArray.length()).map { i ->
            val o = destinationArray.getJSONObject(i)
            Destination(
                id = o.getString("id"), name = o.getString("name"), app = o.optString("app", "maps"),
                address = o.optString("address"), abrpLink = o.optString("abrpLink"),
                imagePath = restoredCover(o), addedAt = o.optLong("addedAt")
            )
        }
        val musicSlots = (0 until musicArray.length()).map { i ->
            val o = musicArray.getJSONObject(i)
            MusicSlot(o.getInt("index"), o.optString("playlistId"))
        }
        val navSlots = (0 until navArray.length()).map { i ->
            val o = navArray.getJSONObject(i)
            NavSlot(o.getInt("index"), o.optString("destinationId"))
        }
        require(playlists.map { it.id }.distinct().size == playlists.size) { "La sauvegarde contient des playlists en double." }
        require(destinations.map { it.id }.distinct().size == destinations.size) { "La sauvegarde contient des destinations en double." }

        DeckData.savePlaylists(context, playlists)
        DeckData.saveDestinations(context, destinations)
        DeckData.saveMusicSlots(context, (1..8).map { n -> musicSlots.firstOrNull { it.index == n } ?: MusicSlot(n) })
        DeckData.saveNavSlots(context, (1..8).map { n -> navSlots.firstOrNull { it.index == n } ?: NavSlot(n) })
        DeckData.setLastPage(context, root.optString("lastPage", "music"))
        DeckData.pinMusicWidget(context, root.optString("pinnedMusicWidget"))
        DeckData.pinNavWidget(context, root.optString("pinnedNavWidget"))
    }

    private fun encodeCover(path: String): String {
        if (path.isBlank()) return ""
        val file = File(path)
        if (!file.isFile || file.length() > 15L * 1024 * 1024) return ""
        return runCatching { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }.getOrDefault("")
    }
}
