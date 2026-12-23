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
class PlaylistLibraryTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun searchTagsAndAssignmentPreserveLibraryAndBackup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
        val a = Playlist("test-a", "Route Rock", tags=listOf("Route", "Rock"))
        val b = Playlist("test-b", "Jazz du soir", audioType="pocketcasts", tags=listOf("Jazz"))
        try {
            DeckData.savePlaylists(context, listOf(a,b)); DeckData.setLastPage(context,"music")
            DeckData.saveMusicSlots(context,(1..8).map { MusicSlot(it) })
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithTag("open-library").performClick()
                compose.onNodeWithTag("source-filter-toggle").performClick()
                compose.onNodeWithTag("source-filter-pocketcasts").performClick()
                compose.onNodeWithTag("playlist-row-test-b").assertIsDisplayed()
                compose.onNodeWithTag("playlist-row-test-a").assertDoesNotExist()
                compose.onNodeWithText("Effacer").performClick()
                compose.onNodeWithTag("playlist-search").performTextInput("route")
                compose.onNodeWithTag("playlist-row-test-a").assertIsDisplayed()
                compose.onNodeWithTag("playlist-row-test-b").assertDoesNotExist()
                compose.onNodeWithText("‹ Retour").performClick()
                compose.onNodeWithTag("music-slot-1").performClick()
                compose.onNodeWithTag("playlist-search").performTextInput("jazz")
                compose.onNodeWithTag("playlist-row-test-b").performClick()
                compose.waitForIdle()
                assertEquals("test-b", DeckData.musicSlots(context).first().playlistId)
                assertEquals(listOf("Route","Rock"),DeckData.playlists(context).first().tags)
            }
            val backup = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
            DeckData.savePlaylists(context,emptyList()); BackupManager.restore(context,ByteArrayInputStream(backup))
            assertEquals(listOf("Route","Rock"),DeckData.playlists(context).first().tags)
        } finally { BackupManager.restore(context,ByteArrayInputStream(original)) }
    }

    @Test fun alphabeticalSortingWorksInLibraryAndDiskChooser() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
        val older = Playlist("sort-old", "10S0 Aix", tags = listOf("Souvenirs"))
        val newer = Playlist("sort-new", "26S2 Japon", tags = listOf("Souvenirs"))
        fun assertBefore(first: String, second: String) {
            val a = compose.onNodeWithTag("playlist-row-$first").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val b = compose.onNodeWithTag("playlist-row-$second").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$first doit apparaître avant $second", a.top < b.top)
        }
        fun selectSort(previous: String, next: String) {
            compose.onNodeWithText(previous).performClick()
            compose.onNodeWithText(next).performClick()
            compose.waitForIdle()
        }
        try {
            DeckData.savePlaylists(context, listOf(older, newer))
            DeckData.saveMusicSlots(context, (1..8).map { MusicSlot(it) })
            DeckData.setLastPage(context, "music")
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithTag("open-library").performClick()
                selectSort("Dernière écoute", "A → Z")
                assertBefore("sort-old", "sort-new")
                selectSort("A → Z", "Z → A")
                assertBefore("sort-new", "sort-old")
                compose.onNodeWithTag("playlist-search").performTextInput("Japon")
                compose.onNodeWithTag("playlist-row-sort-new").assertIsDisplayed()
                compose.onNodeWithTag("playlist-row-sort-old").assertDoesNotExist()
                compose.onNodeWithText("‹ Retour").performClick()
                compose.onNodeWithTag("music-slot-1").performClick()
                selectSort("Dernière écoute", "Z → A")
                assertBefore("sort-new", "sort-old")
                selectSort("Z → A", "A → Z")
                assertBefore("sort-old", "sort-new")
                compose.onNodeWithTag("playlist-row-sort-new").performClick()
                compose.waitForIdle()
                assertEquals("sort-new", DeckData.musicSlots(context).first().playlistId)
                assertEquals(listOf("sort-old", "sort-new"), DeckData.playlists(context).map { it.id })
                assertEquals(listOf("Souvenirs"), DeckData.playlists(context).first().tags)
            }
        } finally { BackupManager.restore(context, ByteArrayInputStream(original)) }
    }
}
