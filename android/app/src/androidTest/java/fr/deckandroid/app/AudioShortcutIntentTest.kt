package fr.deckandroid.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AudioShortcutIntentTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun youtubeAndAudibleLinksUseTheCorrectTargets() {
        val youtube = audioShortcutIntent(context, Playlist(id = "PLtest0123456789", name = "Test"))
        assertEquals(Intent.ACTION_VIEW, youtube?.action)
        assertEquals("music.youtube.com", youtube?.data?.host)
        assertEquals("PLtest0123456789", youtube?.data?.getQueryParameter("list"))
        val audibleUrl = "https://www.audible.fr/pd/livre-test"
        val audible = audioShortcutIntent(context, Playlist(id = "a", name = "Livre", audioType = "audible", externalUrl = audibleUrl))
        assertEquals(Intent.ACTION_VIEW, audible?.action)
        assertEquals(audibleUrl, audible?.dataString)
        assertNull(audioShortcutIntent(context, Playlist(id = "a", name = "Livre", audioType = "audible", externalUrl = "https://audible.fr.example.org/book")))
    }

    @Test fun localAudioUsesFileProviderAndAChooser() {
        val directory = File(context.filesDir, "audio").apply { mkdirs() }
        val file = File.createTempFile("test-shortcut-", ".mp3", directory)
        try {
            val intent = audioShortcutIntent(context, Playlist(id = "local", name = "Fichier", audioType = "local", localAudioPath = file.absolutePath))
            assertEquals(Intent.ACTION_CHOOSER, intent?.action)
            @Suppress("DEPRECATION")
            val target = intent?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            assertEquals(Intent.ACTION_VIEW, target?.action)
            assertEquals("content", target?.data?.scheme)
            assertEquals(context.packageName + ".fileprovider", target?.data?.authority)
            assertTrue(target != null && (target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        } finally {
            file.delete()
        }
    }
}
