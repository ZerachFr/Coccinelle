package fr.deckandroid.app

import android.net.Uri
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
    private val prefs get() = context.getSharedPreferences("youtube_shuffle_experiment", 0)

    @Test fun directToolbarTogglePersistsAndControlsSharedLaunchRoute() {
        val previous = prefs.all.toMap()
        val oldPage = DeckData.lastPage(context)
        val item = Playlist(id = "PLtest0123456789", name = "Test", videoId = "test-video")
        try {
            YoutubeShuffle.setEnabled(context, false)
            DeckData.setLastPage(context, "music")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithTag("shuffle-experiment").assertIsNotSelected().performClick()
                compose.onNodeWithTag("shuffle-experiment").assertIsSelected()
                assertTrue(YoutubeShuffle.enabled(context))
                val intent = requireNotNull(audioShortcutIntent(context, item))
                assertEquals(YOUTUBE_MUSIC_PACKAGE, intent.`package`)
                assertEquals("1", intent.data?.getQueryParameter("shuffle"))
                assertEquals(item.id, intent.data?.getQueryParameter("list"))
                assertEquals(item.videoId, intent.data?.getQueryParameter("v"))
                assertNull(Uri.parse(playlistUrl(item)).getQueryParameter("shuffle"))
                scenario.recreate()
                compose.onNodeWithTag("shuffle-experiment").assertIsSelected().performClick()
                compose.onNodeWithTag("shuffle-experiment").assertIsNotSelected()
                assertFalse(YoutubeShuffle.enabled(context))
                val off = requireNotNull(audioShortcutIntent(context, item))
                assertNull(off.data?.getQueryParameter("shuffle"))
                assertNull(off.`package`)
                assertEquals(playlistUrl(item), off.dataString)
            }
        } finally {
            restore(previous)
            DeckData.setLastPage(context, oldPage)
        }
    }

    @Test fun legacyModesMigrateWithoutRetainingDiagnostic() {
        val previous = prefs.all.toMap()
        try {
            for ((mode, expected) in listOf("OFF" to false, "LINK" to true, "SESSION" to true, "" to false)) {
                prefs.edit().clear().putString("mode", mode).putString("result", "diagnostic").commit()
                assertEquals(expected, YoutubeShuffle.enabled(context))
                assertEquals(expected, prefs.getBoolean("enabled", !expected))
                assertFalse(prefs.contains("mode"))
                assertFalse(prefs.contains("result"))
            }
            prefs.edit().clear().commit()
            assertFalse(YoutubeShuffle.enabled(context))
        } finally { restore(previous) }
    }

    @Test fun queryRewriteNeverChangesOtherParametersOrSources() {
        val previous = prefs.all.toMap()
        try {
            val url = "https://music.youtube.com/watch?v=abc&list=PLx&shuffle=0&foo=a%2Bb&shuffle=1&foo=other#fragment"
            val on = "https://music.youtube.com/watch?v=abc&list=PLx&foo=a%2Bb&foo=other&shuffle=1#fragment"
            val off = "https://music.youtube.com/watch?v=abc&list=PLx&foo=a%2Bb&foo=other#fragment"
            assertEquals(on, withYoutubePlaylistShuffle(url, true))
            assertEquals(off, withYoutubePlaylistShuffle(url, false))
            assertEquals(on, withYoutubePlaylistShuffle(on, true))
            val nonPlaylist = "https://music.youtube.com/watch?v=abc"
            assertEquals(nonPlaylist, withYoutubePlaylistShuffle(nonPlaylist,true))
            val foreign = "https://music.youtube.com.example.org/watch?list=PLx&shuffle=0"
            assertEquals(foreign, withYoutubePlaylistShuffle(foreign,true))
            val radio = Playlist(id = "test", name = "Radio", audioType = "tunein", externalUrl = "https://tunein.com/radio/Test-s123/")
            YoutubeShuffle.setEnabled(context, false)
            val before = audioShortcutIntent(context, radio)
            YoutubeShuffle.setEnabled(context, true)
            assertEquals(before?.dataString, audioShortcutIntent(context, radio)?.dataString)
            assertEquals(before?.`package`, audioShortcutIntent(context, radio)?.`package`)
        } finally { restore(previous) }
    }

    private fun restore(previous: Map<String, *>) {
        prefs.edit().clear().apply {
            previous.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
        }.commit()
    }
}
