package fr.deckandroid.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AudioShortcutIntentTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val playerComponent get() = ComponentName(instrumentation.context.packageName, TestAudioPlayerActivity::class.java.name)

    @Test fun youtubeAudibleAndTuneInLinksUseCorrectTargets() {
        val youtube = audioShortcutIntent(context, Playlist(id = "PLtest0123456789", name = "Test"))
        assertEquals(Intent.ACTION_VIEW, youtube?.action)
        assertEquals("music.youtube.com", youtube?.data?.host)
        assertEquals("PLtest0123456789", youtube?.data?.getQueryParameter("list"))
        val audibleUrl = "https://www.audible.fr/pd/livre-test"
        val audible = audioShortcutIntent(context, Playlist(id = "a", name = "Livre", audioType = "audible", externalUrl = audibleUrl))
        assertEquals(Intent.ACTION_VIEW, audible?.action)
        assertEquals(audibleUrl, audible?.dataString)
        assertNull(audioShortcutIntent(context, Playlist(id = "a", name = "Livre", audioType = "audible", externalUrl = "https://audible.fr.example.org/book")))
        val station = "https://tunein.com/radio/Switch-Hits-s323596/"
        val radio = audioShortcutIntent(context, Playlist(id = "radio", name = "Radio", audioType = "tunein", externalUrl = station))
        assertEquals(Intent.ACTION_VIEW, radio?.action)
        assertEquals(station, radio?.dataString)
        assertTrue(radio?.`package` == null || radio.`package` in listOf("tunein.player", "radiotime.player"))
        assertNull(tuneInStationUrl("https://tunein.com.example.org/radio/test-s1"))
        assertNull(tuneInStationUrl("https://tunein.com@evil.example/radio/test-s1"))
        assertEquals("https://tun.in/test", tuneInStationUrl("http://tun.in/test"))
    }

    private fun track(size: Int) = File.createTempFile("test-audio-", ".wav", File(context.filesDir, "audio").apply { mkdirs() }).apply { writeBytes(ByteArray(size) { it.toByte() }) }
    private fun item(id: String, file: File) = Playlist(id = id, name = "Fichier", audioType = "local", localAudioPath = file.absolutePath)
    private fun selected(item: Playlist) = item.copy(localPlayerPackage = playerComponent.packageName, localPlayerComponent = playerComponent.flattenToString())

    @Test fun localAudioRequiresAnExplicitCompatibleReader() {
        val file = track(48)
        try {
            val item = item("test", file)
            val available = externalAudioPlayers(context, item)
            assertTrue("Test fixture must be discoverable as a real Android audio handler", available.any { it.component == playerComponent })
            // No chooser or automatic app selection: configure before departure.
            assertNull(audioShortcutIntent(context, item))
            val target = requireNotNull(audioShortcutIntent(context, selected(item)))
            assertEquals(Intent.ACTION_VIEW, target.action)
            assertEquals(playerComponent, target.component)
            assertEquals(playerComponent.packageName, target.`package`)
            assertEquals(context.packageName + ".fileprovider", target.data?.authority)
            assertEquals(target.data, target.clipData?.getItemAt(0)?.uri)
            assertTrue(target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        } finally { file.delete() }
    }

    private fun assertExternalReadFromWidget(item: Playlist, expected: IntArray) {
        val latch = CountDownLatch(1)
        var result: Intent? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { result = intent; latch.countDown() }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("fr.deckandroid.app.TEST_AUDIO_READ_RESULT"), ContextCompat.RECEIVER_EXPORTED)
        val chooser = instrumentation.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), null, true)
        try {
            val widget = widgetAudioIntent(context, item.id)
            assertEquals(WidgetAudioActivity::class.java.name, widget.component?.className)
            context.startActivity(widget)
            assertTrue("External package should actually receive and read the selected URI(s)", latch.await(12, TimeUnit.SECONDS))
            assertNull(result?.getStringExtra("error"))
            assertArrayEquals(expected, result?.getIntArrayExtra("sizes"))
            assertEquals(0, chooser.hits)
        } finally { instrumentation.removeMonitor(chooser); context.unregisterReceiver(receiver) }
    }

    @Test fun widgetLaunchesExternalReaderDirectlyAndGrantsActualFile() {
        val previous = DeckData.playlists(context)
        val file = track(96)
        try {
            val item = selected(item("remote-widget-test", file))
            DeckData.savePlaylists(context, previous + item)
            assertEquals(playerComponent.flattenToString(), DeckData.playlists(context).first { it.id == item.id }.localPlayerComponent)
            assertExternalReadFromWidget(item, intArrayOf(96))
            DeckData.setLocalPlayerPackage(context, item.id, "fr.example.uninstalled.player", "fr.example.uninstalled.player/.Reader")
            val missing = DeckData.playlists(context).first { it.id == item.id }
            assertNull(audioShortcutIntent(context, missing))
            assertNull(audioShortcutIntent(context, missing.copy(localPlayerPackage = "", localPlayerComponent = "")))
        } finally { DeckData.savePlaylists(context, previous); file.delete() }
    }

    @Test fun localPlaylistPreservesOrderAndReaderAcrossZipAndGrantsAllTracks() {
        val original = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
        val a = track(53); val b = track(79)
        val item = selected(Playlist(id = "remote-m3u-test", name = "Liste test", audioType = "local_playlist", localAudioPaths = listOf(b.absolutePath, a.absolutePath)))
        try {
            DeckData.savePlaylists(context, DeckData.playlists(context) + item)
            assertTrue(externalAudioPlayers(context, item).any { it.component == playerComponent })
            val intent = requireNotNull(audioShortcutIntent(context, item))
            assertEquals(3, intent.clipData?.itemCount)
            assertEquals(playerComponent, intent.component)
            assertExternalReadFromWidget(item, intArrayOf(79, 53))
            val backup = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
            DeckData.setLocalPlayerPackage(context, item.id, "")
            BackupManager.restore(context, ByteArrayInputStream(backup))
            val restored = DeckData.playlists(context).first { it.id == item.id }
            assertEquals(playerComponent.flattenToString(), restored.localPlayerComponent)
            assertEquals(listOf(79L, 53L), restored.localAudioPaths.map { File(it).length() })
            assertNotEquals(item.localAudioPaths, restored.localAudioPaths)
            assertExternalReadFromWidget(restored, intArrayOf(79, 53))
        } finally { BackupManager.restore(context, ByteArrayInputStream(original)); a.delete(); b.delete() }
    }

    @Test fun pocketCastsResumeIsExplicitAndNeverMediaKeyGlobal() {
        val command = pocketCastsResumeIntent()
        assertEquals("au.com.shiftyjelly.pocketcasts.action.PLAY", command.action)
        assertEquals("au.com.shiftyjelly.pocketcasts", command.`package`)
        assertNotEquals(Intent.ACTION_MEDIA_BUTTON, command.action)
    }
}
