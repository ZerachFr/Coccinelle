package fr.deckandroid.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LegacyBackupParserTest {
    private fun backup(): JSONObject = JSONObject("""{
        "format":"coccinelle-backup","version":1,"exportedAt":123,
        "playlists":[{"id":"PL-example","name":"Ma liste","videoId":"video123456","addedAt":123,"lastPlayedAt":456,"plays":4,"imagePath":"/private/old.jpg","coverBase64":"AQID"}],
        "destinations":[{"id":"addr1","name":"Première","app":"waze","address":"Adresse de test","abrpLink":"","coverBase64":""},{"id":"addr2","name":"Deuxième","app":"maps","address":"Autre test","coverBase64":""}],
        "musicSlots":[{"index":1,"playlistId":"PL-example"}],
        "navSlots":[{"index":1,"destinationId":"addr1"},{"index":2,"destinationId":"absente"}],
        "lastPage":"nav","pinnedMusicWidget":"PL-example","pinnedNavWidget":"addr2"
    }""")

    @Test fun convertsAllLibraryEntriesAndKeepsAssignmentsIndependent() {
        val result = LegacyBackupParser.parse(backup().toString())
        val playlists = JSONArray(result.settings.getString("playlists"))
        val destinations = JSONArray(result.settings.getString("destination_library"))
        val nav = JSONArray(result.settings.getString("nav_slots"))
        assertEquals(1, playlists.length())
        assertEquals("youtube", playlists.getJSONObject(0).getString("audioType"))
        assertEquals("", playlists.getJSONObject(0).getString("localPlayerPackage"))
        assertEquals("", playlists.getJSONObject(0).getString("localPlayerComponent"))
        assertEquals(0, playlists.getJSONObject(0).getJSONArray("localAudioPaths").length())
        assertEquals(4, playlists.getJSONObject(0).getInt("plays"))
        assertEquals("legacy-music-0", playlists.getJSONObject(0).getString("imagePath"))
        assertArrayEquals(byteArrayOf(1, 2, 3), result.covers.getValue("legacy-music-0"))
        assertFalse(result.settings.toString().contains("/private/old.jpg"))
        assertEquals(2, destinations.length())
        assertEquals("addr1", nav.getJSONObject(0).getString("destinationId"))
        assertEquals("", nav.getJSONObject(1).getString("destinationId"))
        assertEquals(8, nav.length())
        assertEquals("addr2", result.settings.getString("pinned_nav_widget"))
        assertFalse(result.settings.has("theme_id"))
        assertFalse(result.settings.has("improvement_notes"))
    }

    @Test fun rejectsDuplicateLibrariesAndSlotsBeforeRestore() {
        val duplicate = backup()
        duplicate.getJSONArray("destinations").put(duplicate.getJSONArray("destinations").getJSONObject(0))
        assertThrows(IllegalArgumentException::class.java) { LegacyBackupParser.parse(duplicate.toString()) }
        val slots = backup()
        slots.getJSONArray("navSlots").put(JSONObject().put("index", 1).put("destinationId", "addr2"))
        assertThrows(IllegalArgumentException::class.java) { LegacyBackupParser.parse(slots.toString()) }
    }

    @Test fun rejectsWrongVersionAndInvalidCover() {
        assertThrows(IllegalArgumentException::class.java) { LegacyBackupParser.parse(backup().put("version", 99).toString()) }
        val corrupt = backup()
        corrupt.getJSONArray("playlists").getJSONObject(0).put("coverBase64", "%%%")
        assertThrows(IllegalArgumentException::class.java) { LegacyBackupParser.parse(corrupt.toString()) }
    }
}
