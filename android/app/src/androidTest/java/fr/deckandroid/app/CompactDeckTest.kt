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
class CompactDeckTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun eightTilesUseScreenAndControlsRemainAccessible() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
        fun checkGrid(mode: String) {
            val root = compose.onNodeWithTag("compact-deck-root").getUnclippedBoundsInRoot()
            val grid = compose.onNodeWithTag("deck-grid-$mode").getUnclippedBoundsInRoot()
            assertTrue("Grid should consume at least 80% of usable screen", (grid.bottom-grid.top).value > (root.bottom-root.top).value * .80f)
            (1..8).forEach { index ->
                val tile = compose.onNodeWithTag("$mode-slot-$index").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("Touch area must be at least 48 dp", (tile.bottom-tile.top).value >= 48f && (tile.right-tile.left).value >= 48f)
            }
        }
        try {
            val names = listOf("Route Rock", "Électro", "B.O.", "Jazz", "Calme", "Pocket Casts", "Radio", "Local")
            val items = names.mapIndexed { i,name -> Playlist("compact-$i",name) }
            DeckData.savePlaylists(context,items); DeckData.saveMusicSlots(context,(1..8).map { MusicSlot(it,items[it-1].id) })
            val places = (1..8).map { Destination(id="compact-nav-$it",name="Destination $it",address="Adresse test $it") }
            DeckData.saveDestinations(context,places); DeckData.saveNavSlots(context,(1..8).map { NavSlot(it,places[it-1].id) })
            DeckData.setLastPage(context,"music")
            ActivityScenario.launch(MainActivity::class.java).use {
                checkGrid("music")
                compose.onNodeWithTag("mode-navigation").performClick(); compose.waitForIdle()
                checkGrid("nav")
                compose.onNodeWithTag("open-settings").performClick()
                compose.onNodeWithText("Sauvegarder").assertIsDisplayed()
                compose.onNodeWithText("Restaurer").assertIsDisplayed()
                compose.onNodeWithText("Carnet d’améliorations").performClick()
                compose.onNodeWithTag("improvement-notebook-text").assertIsDisplayed()
            }
        } finally { BackupManager.restore(context, ByteArrayInputStream(original)) }
    }
}
