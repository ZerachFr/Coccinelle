package fr.deckandroid.app

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicShareIntentUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val id = "PLabcdefghijklmnop"
    private val videoId = "abcdefghijk"
    @Test fun shareIntentConfirmsAndDeduplicates() {
        val store = object : MusicShareDestinationStore {
            override fun read() = id
            override fun write(id: String) = Unit
            override fun clear() = Unit
        }
        val target = OwnedMusicPlaylist(id,"Playlist privée test","UCtest","Chaîne test","private")
        val item = MusicVideo(videoId,"Morceau test","Artiste test","PT3M")
        val other = MusicVideo("123456789ab","Autre morceau","Autre artiste","PT2M")
        val api = object : MusicShareApi {
            @Volatile var inserted = 0
            override fun ownedPlaylist(id: String) = target.takeIf { it.id == id }
            override fun video(id: String) = listOf(item,other).singleOrNull { it.id == id }
            override fun search(title: String, artist: String) = listOf(item,other)
            override fun contains(playlistId: String, videoId: String) = inserted > 0
            override fun insert(playlistId: String, videoId: String) { inserted++ }
        }
        MusicShareTestHooks.api = api; MusicShareTestHooks.store = store
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun intent(text:String) = Intent(Intent.ACTION_SEND).setClass(context, ShareMusicActivity::class.java).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text)
        fun waitFor(label:String) = compose.waitUntil(10000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        try {
            ActivityScenario.launch<ShareMusicActivity>(intent("https://music.youtube.com/watch?v=$videoId")).use {
                waitFor("Ajouter à la playlist"); assertEquals(0,api.inserted)
                compose.onNodeWithText("Ajouter à la playlist").performScrollTo().performClick()
                waitFor("Morceau ajouté à la playlist."); assertEquals(1,api.inserted)
            }
            ActivityScenario.launch<ShareMusicActivity>(intent("https://music.youtube.com/watch?v=$videoId")).use {
                waitFor("Ajouter à la playlist")
                compose.onNodeWithText("Ajouter à la playlist").performScrollTo().performClick()
                waitFor("Morceau déjà présent. Aucun doublon ajouté."); assertEquals(1,api.inserted)
            }
            ActivityScenario.launch<ShareMusicActivity>(intent("J’ai découvert Titre par Artiste grâce à Shazam. https://www.shazam.com/track/1/titre")).use {
                compose.onNodeWithText("Chercher sur YouTube").performScrollTo().performClick()
                waitFor("Ajouter à la playlist"); assertEquals(1,api.inserted)
                compose.onNodeWithText("Ajouter à la playlist").assertIsNotEnabled()
                // No result selection or write happens on a Shazam share.
                compose.onNodeWithText("Fermer sans ajouter").performScrollTo().performClick()
                assertEquals(1,api.inserted)
            }
        } finally { MusicShareTestHooks.api = null; MusicShareTestHooks.store = null }
    }
}
