package fr.deckandroid.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class TagCatalogueTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun createSelectReuseAndRestoreCatalogue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("deck_local_v2", 0)
        val originalCatalogue = prefs.getString(DeckData.TAG_CATALOGUE, null)
        val originalNavCatalogue = prefs.getString(DeckData.NAV_TAG_CATALOGUE,null)
        val original = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
        try {
            DeckData.savePlaylists(context, emptyList()); DeckData.setLastPage(context,"music")
            assertTrue("Rock" in DeckData.tagCatalogue(context))
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithTag("open-library").performClick()
                compose.onNodeWithText("+ Ajouter").performClick()
                compose.onNodeWithTag("create-tag").performScrollTo().performClick()
                compose.onNodeWithTag("new-tag-name").performTextInput("  Évasion test  ")
                compose.onNodeWithText("Créer", substring = false).performClick()
                compose.waitForIdle()
                assertTrue("Évasion test" in DeckData.tagCatalogue(context))
                compose.onNodeWithText("Annuler", substring = false).performClick()
                compose.onNodeWithText("+ Ajouter").performClick()
                compose.onNodeWithTag("create-tag").performScrollTo().assertIsDisplayed()
                assertEquals("Évasion test", DeckData.createTag(context, "evasion test"))
                compose.onNodeWithText("Annuler", substring = false).performClick()
            }
            DeckData.savePlaylists(context, listOf(Playlist("legacy", "Legacy", tags = (1..18).map { "ancien$it" })))
            assertEquals(18, DeckData.playlists(context).single().tags.size)
            DeckData.savePlaylists(context,emptyList())
            assertTrue("ancien18" in DeckData.tagCatalogue(context))
            assertTrue("Maison" in DeckData.tagCatalogue(context,true))
            assertEquals("Évasion GPS",DeckData.createTag(context,"Évasion GPS",true))
            assertEquals("Évasion GPS",DeckData.createTag(context,"evasion gps",true))
            assertFalse("Évasion GPS" in DeckData.tagCatalogue(context))
            DeckData.saveDestinations(context,listOf(Destination(id="tag-gps",name="GPS",address="Test",tags=listOf("Évasion GPS"))))
            val backup = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
            prefs.edit().remove(DeckData.TAG_CATALOGUE).remove(DeckData.NAV_TAG_CATALOGUE).commit()
            DeckData.saveDestinations(context,emptyList())
            BackupManager.restore(context,ByteArrayInputStream(backup))
            assertTrue("Évasion test" in DeckData.tagCatalogue(context))
            assertTrue("ancien18" in DeckData.tagCatalogue(context))
            assertEquals(listOf("Évasion GPS"), DeckData.destinations(context).single().tags)
            assertTrue("Évasion GPS" in DeckData.tagCatalogue(context,true))
        } finally {
            BackupManager.restore(context,ByteArrayInputStream(original))
            prefs.edit().apply { if (originalCatalogue == null) remove(DeckData.TAG_CATALOGUE) else putString(DeckData.TAG_CATALOGUE, originalCatalogue); if (originalNavCatalogue == null) remove(DeckData.NAV_TAG_CATALOGUE) else putString(DeckData.NAV_TAG_CATALOGUE,originalNavCatalogue) }.commit()
        }
    }
}
