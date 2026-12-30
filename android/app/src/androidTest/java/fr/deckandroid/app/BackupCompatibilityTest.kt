package fr.deckandroid.app

import android.graphics.Bitmap
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class BackupCompatibilityTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun legacyJsonAndZipRoundTripPreserveLibraryAndCurrentNotebook() {
        val originalNotes = DeckData.improvementNotes(context)
        val original = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
        val coverBytes = ByteArrayOutputStream().also { stream ->
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.RED)
                compress(Bitmap.CompressFormat.PNG, 100, stream)
                recycle()
            }
        }.toByteArray()
        val cover = Base64.encodeToString(coverBytes, Base64.NO_WRAP)
        val playlist = JSONObject().put("id", "PL-legacy-test").put("name", "Liste JSON").put("videoId", "")
            .put("coverBase64", cover).put("imagePath", "/other/device/cover.jpg")
        val destination = JSONObject().put("id", "legacy-gps").put("name", "Destination JSON")
            .put("address", "Adresse fictive").put("app", "waze").put("coverBase64", cover)
        val unassigned = JSONObject().put("id", "legacy-unused").put("name", "Non affectée").put("address", "Adresse fictive 2")
        val legacy = JSONObject().put("format", "coccinelle-backup").put("version", 1)
            .put("playlists", JSONArray().put(playlist))
            .put("destinations", JSONArray().put(destination).put(unassigned))
            .put("musicSlots", JSONArray().put(JSONObject().put("index", 1).put("playlistId", "PL-legacy-test")))
            .put("navSlots", JSONArray().put(JSONObject().put("index", 1).put("destinationId", "legacy-gps")))
            .put("lastPage", "nav").toString().toByteArray(Charsets.UTF_8)
        try {
            DeckData.savePlaylists(context, listOf(Playlist("PL-legacy-test","Ancien nom", familyOverride = "tracks")))
            DeckData.setTheme(context, "matrix")
            DeckData.saveImprovementNotes(context, "Mon carnet actuel")
            BackupManager.restore(context, ByteArrayInputStream(legacy))
            assertEquals("matrix", DeckData.theme(context))
            assertEquals("Mon carnet actuel", DeckData.improvementNotes(context))
            val restored = DeckData.playlists(context).single()
            assertEquals("Liste JSON", restored.name)
            assertEquals("tracks", restored.familyOverride)
            assertTrue(File(restored.imagePath).isFile)
            assertNotEquals("/other/device/cover.jpg", restored.imagePath)
            assertEquals(2, DeckData.destinations(context).size)
            assertEquals("legacy-gps", DeckData.navSlots(context).first().destinationId)

            val roundTrip = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
            DeckData.saveImprovementNotes(context, "Nouvelle note")
            BackupManager.restore(context, ByteArrayInputStream(roundTrip))
            assertEquals("Liste JSON", DeckData.playlists(context).single().name)
            assertEquals("tracks", DeckData.playlists(context).single().familyOverride)
            assertEquals(2, DeckData.destinations(context).size)
            assertTrue(DeckData.improvementNotes(context).contains("Nouvelle note"))
            assertTrue(DeckData.improvementNotes(context).contains("Mon carnet actuel"))

            // A malformed backup must not replace the valid data.
            val before = DeckData.destinations(context)
            val bad = JSONObject(String(legacy, Charsets.UTF_8)).put("version", 999).toString().toByteArray()
            assertThrows(IllegalArgumentException::class.java) { BackupManager.restore(context, ByteArrayInputStream(bad)) }
            assertEquals(before, DeckData.destinations(context))
        } finally {
            BackupManager.restore(context, ByteArrayInputStream(original))
            DeckData.saveImprovementNotes(context, originalNotes)
        }
    }
}
