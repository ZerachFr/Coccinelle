package fr.deckandroid.app

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShuffleExperimentTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun toolbarActivatesAndDisablesExperimentWithoutChangingPlaylist() {
        val oldMode = ShuffleSettings.mode(context)
        val oldPage = DeckData.lastPage(context)
        val oldResult = ShuffleSettings.result(context)
        val item = Playlist(id = "PLtest0123456789", name = "Test", videoId = "test-video")
        try {
            ShuffleSettings.setMode(context, ShuffleExperimentMode.OFF)
            DeckData.setLastPage(context, "music")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithTag("shuffle-experiment").assertIsNotSelected().performClick()
                compose.onNodeWithTag("shuffle-mode-link").assertIsDisplayed().performClick()
                compose.onNodeWithTag("shuffle-experiment").assertIsSelected()
                assertEquals(ShuffleExperimentMode.LINK, ShuffleSettings.mode(context))
                val experimental = Uri.parse(youtubeShuffleUrl(item, ShuffleSettings.mode(context)))
                assertEquals("1", experimental.getQueryParameter("shuffle"))
                assertEquals(item.id, experimental.getQueryParameter("list"))
                assertEquals(item.videoId, experimental.getQueryParameter("v"))
                assertNull(Uri.parse(playlistUrl(item)).getQueryParameter("shuffle"))
                scenario.recreate()
                compose.onNodeWithTag("shuffle-experiment").assertIsSelected().performClick()
                compose.onNodeWithTag("shuffle-experiment").assertIsNotSelected()
                assertEquals(ShuffleExperimentMode.OFF, ShuffleSettings.mode(context))
                compose.onNodeWithTag("shuffle-experiment").performClick()
                compose.onNodeWithTag("shuffle-mode-session").performClick()
                assertEquals(ShuffleExperimentMode.SESSION, ShuffleSettings.mode(context))
                assertEquals(playlistUrl(item), youtubeShuffleUrl(item, ShuffleExperimentMode.SESSION))
            }
        } finally {
            ShuffleSettings.setMode(context, oldMode)
            ShuffleSettings.result(context, oldResult)
            DeckData.setLastPage(context, oldPage)
        }
    }

    @Test fun disabledOrOtherSourceNeverRunsExperiment() {
        val oldMode = ShuffleSettings.mode(context)
        val oldResult = ShuffleSettings.result(context)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            instrumentation.runOnMainSync {
                ShuffleSettings.setMode(context, ShuffleExperimentMode.OFF)
                assertFalse(YoutubeShuffleExperiment.launchIfEnabled(context,Playlist("test", "Test")) { fail("unexpected fallback") })
                ShuffleSettings.setMode(context, ShuffleExperimentMode.SESSION)
                assertFalse(YoutubeShuffleExperiment.launchIfEnabled(context,Playlist("test", "Radio",audioType="tunein")) { fail("unexpected fallback") })
                assertFalse(YoutubeShuffleExperiment.launchIfEnabled(context, Playlist("test", "Test"), allowSessionProbe = false) { fail("widget must open immediately") })
                // Some Google emulator images resolve YouTube Music. Inspect the target without launching it.
                youtubeMusicTarget(context, Playlist("test", "Test"), ShuffleExperimentMode.LINK)?.let { target ->
                    assertEquals(YOUTUBE_MUSIC_PACKAGE, target.`package`)
                    assertEquals("1", target.data?.getQueryParameter("shuffle"))
                }
                // Inject an unavailable resolver; the fallback must be deterministic on every device.
                for (mode in listOf(ShuffleExperimentMode.SESSION, ShuffleExperimentMode.LINK)) {
                    ShuffleSettings.setMode(context, mode)
                    var launched = false
                    assertTrue(YoutubeShuffleExperiment.launchIfEnabled(context, Playlist("test", "Test"), resolveTarget = { _,_,_ -> null }) { launched = true })
                    assertTrue(launched)
                    assertTrue(ShuffleSettings.result(context).contains("indisponible"))
                }
            }
        } finally {
            instrumentation.runOnMainSync { ShuffleSettings.setMode(context, oldMode); ShuffleSettings.result(context, oldResult) }
        }
    }
}
