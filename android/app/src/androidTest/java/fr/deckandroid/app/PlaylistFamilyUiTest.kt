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
class PlaylistFamilyUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun libraryGroupingFilterAndManualReassignmentPreserveSlotsAndBackup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
        val old = Playlist("life-old","15Q3 Été",tags=listOf("Souvenirs"))
        val recent = Playlist("life-new","27S1 Hiver")
        val mix = Playlist("family-mix","Mix test",tags=listOf("Rock"),videoId="abcdefghijk",plays=2)
        val radio = Playlist("family-radio","Radio test",audioType="tunein")
        try {
            DeckData.savePlaylists(context, listOf(old,recent,mix,radio))
            DeckData.saveMusicSlots(context,(1..8).map { MusicSlot(it,if(it==1)mix.id else "") })
            DeckData.setLastPage(context,"music")
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithTag("open-library").performClick()
                compose.onNodeWithTag("family-filter-life").performClick()
                compose.onNodeWithTag("family-heading-life").assertIsDisplayed()
                val a=compose.onNodeWithTag("playlist-row-life-new").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val b=compose.onNodeWithTag("playlist-row-life-old").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(a.top<b.top)
                compose.onNodeWithTag("playlist-row-family-mix").assertDoesNotExist()
                compose.onNodeWithTag("family-filter-playlists").performClick()
                compose.onNodeWithTag("playlist-row-family-mix").assertIsDisplayed()
                compose.onNodeWithContentDescription("Actions pour Mix test").performClick()
                compose.onNodeWithTag("change-family-family-mix").performClick()
                compose.onNodeWithTag("family-set-albums").performScrollTo().performClick()
                compose.waitForIdle()
                compose.onNodeWithTag("playlist-row-family-mix").assertDoesNotExist()
                compose.onNodeWithTag("family-filter-albums").performClick()
                compose.onNodeWithTag("family-heading-albums").assertIsDisplayed()
                compose.onNodeWithTag("playlist-row-family-mix").assertIsDisplayed()
                assertEquals(mix.copy(familyOverride="albums"),DeckData.playlists(context).first{it.id==mix.id})
                assertEquals(mix.id,DeckData.musicSlots(context).first().playlistId)
            }
            val exported=ByteArrayOutputStream().also { BackupManager.export(context,it) }.toByteArray()
            DeckData.savePlaylists(context, emptyList())
            BackupManager.restore(context,ByteArrayInputStream(exported))
            assertEquals(mix.copy(familyOverride="albums"),DeckData.playlists(context).first{it.id==mix.id})
            assertEquals(mix.id,DeckData.musicSlots(context).first().playlistId)
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithTag("open-library").performClick()
                compose.onNodeWithTag("family-filter-albums").performClick()
                compose.onNodeWithContentDescription("Actions pour Mix test").performClick()
                compose.onNodeWithTag("change-family-family-mix").performClick()
                compose.onNodeWithTag("family-set-auto").performScrollTo().performClick()
                compose.onNodeWithTag("family-filter-playlists").performClick()
                compose.onNodeWithTag("playlist-row-family-mix").assertIsDisplayed()
                assertEquals(mix, DeckData.playlists(context).first{it.id==mix.id})
                assertEquals(listOf(old.id,recent.id,mix.id,radio.id),DeckData.playlists(context).map{it.id})
            }
        } finally { BackupManager.restore(context,ByteArrayInputStream(original)) }
    }
}
