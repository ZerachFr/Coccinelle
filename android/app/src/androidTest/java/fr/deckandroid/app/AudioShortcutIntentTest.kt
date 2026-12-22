package fr.deckandroid.app

import android.app.Instrumentation
import android.content.ComponentName
import android.content.IntentSender
import android.content.Intent
import android.content.IntentFilter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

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
            assertEquals(target?.data, target?.clipData?.getItemAt(0)?.uri)
            assertEquals(target?.data, intent?.clipData?.getItemAt(0)?.uri)
        } finally {
            file.delete()
        }
    }
    @Test fun widgetDispatchesRealLocalFileThroughAppOwnedChooser() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val previous = DeckData.playlists(context)
        val directory = File(context.filesDir, "audio").apply { mkdirs() }
        val file = File.createTempFile("widget-audio-", ".wav", directory)
        // Valid tiny PCM WAV header plus two silence samples.
        val bytes = byteArrayOf(82,73,70,70,40,0,0,0,87,65,86,69,102,109,116,32,16,0,0,0,1,0,1,0,64,31,0,0,-128,62,0,0,2,0,16,0,100,97,116,97,4,0,0,0,0,0,0,0)
        file.writeBytes(bytes)
        val item = Playlist(id = "widget-local-test", name = "Audio test", audioType = "local", localAudioPath = file.absolutePath)
        val monitor = instrumentation.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), null, true)
        try {
            DeckData.savePlaylists(context, previous.filterNot { it.id == item.id } + item)
            val activity = widgetAudioIntent(context, item.id)
            assertEquals(WidgetAudioActivity::class.java.name, activity.component?.className)
            assertNotEquals(activity.data, widgetAudioIntent(context, "different").data)
            val target = audioShortcutIntent(context, item)?.clipData?.getItemAt(0)?.uri
            assertNotNull(target)
            assertArrayEquals(bytes, context.contentResolver.openInputStream(requireNotNull(target))!!.use { it.readBytes() })
            // Launch the same explicit activity and intent that the Glance PendingIntent delivers.
            context.startActivity(activity)
            val deadline = android.os.SystemClock.uptimeMillis() + 8_000
            while (monitor.hits == 0 && android.os.SystemClock.uptimeMillis() < deadline) {
                instrumentation.waitForIdleSync()
                Thread.sleep(100)
            }
            assertTrue("Widget relay must actually dispatch the Android chooser", monitor.hits > 0)
        } finally {
            instrumentation.removeMonitor(monitor)
            DeckData.savePlaylists(context, previous)
            file.delete()
        }
    }
    @Test fun rememberedPlayerSurvivesActualChooserCallbackAndBackupAndMissingPlayerFallsBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val previous = DeckData.playlists(context)
        val originalBackup = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
        val file = File.createTempFile("preferred-player-", ".wav", File(context.filesDir, "audio").apply { mkdirs() })
        file.writeBytes(byteArrayOf(82,73,70,70,40,0,0,0,87,65,86,69,102,109,116,32,16,0,0,0,1,0,1,0,64,31,0,0,-128,62,0,0,2,0,16,0,100,97,116,97,4,0,0,0,0,0,0,0))
        val item = Playlist(id = "preferred-player-test", name = "Audio test", audioType = "local", localAudioPath = file.absolutePath)
        val other = item.copy(id = "other-player-test", name = "Autre fichier")
        val playerPackage = instrumentation.context.packageName
        val selected = ComponentName(playerPackage, TestAudioPlayerActivity::class.java.name)
        fun waitFor(message: String, condition: () -> Boolean) {
            val deadline = android.os.SystemClock.uptimeMillis() + 8_000
            while (!condition() && android.os.SystemClock.uptimeMillis() < deadline) { instrumentation.waitForIdleSync(); Thread.sleep(100) }
            assertTrue(message, condition())
        }
        fun getItem() = DeckData.playlists(context).first { it.id == item.id }
        try {
            DeckData.savePlaylists(context, previous.filterNot { it.id in setOf(item.id, other.id) } + listOf(item, other))
            assertNotNull(preferredLocalAudioIntent(context, item.copy(localPlayerPackage = playerPackage)))
            val chooser = requireNotNull(audioShortcutIntent(context, item))
            @Suppress("DEPRECATION")
            val callback = requireNotNull(
                chooser.getParcelableExtra<IntentSender>(Intent.EXTRA_CHOOSER_RESULT_INTENT_SENDER)
                    ?: chooser.getParcelableExtra<IntentSender>(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER)
            )
            // Invoke the same mutable, explicit, one-shot PendingIntent supplied to the Android chooser.
            callback.sendIntent(context, 0, Intent().putExtra(Intent.EXTRA_CHOSEN_COMPONENT, selected), null, null)
            waitFor("Chooser callback must persist selected package") { getItem().localPlayerPackage == playerPackage }
            assertEquals("", DeckData.playlists(context).first { it.id == other.id }.localPlayerPackage)
            val direct = requireNotNull(audioShortcutIntent(context, getItem()))
            assertEquals(Intent.ACTION_VIEW, direct.action)
            assertEquals(playerPackage, direct.`package`)
            assertEquals(direct.data, direct.clipData?.getItemAt(0)?.uri)
            assertTrue(direct.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

            val directFilter = IntentFilter(Intent.ACTION_VIEW).apply { addDataType("audio/*"); addDataScheme("content") }
            val directMonitor = instrumentation.addMonitor(directFilter, null, true)
            try {
                context.startActivity(widgetAudioIntent(context, item.id))
                waitFor("Widget must dispatch explicit audio VIEW intent") { directMonitor.hits > 0 }
            } finally { instrumentation.removeMonitor(directMonitor) }

            val backup = ByteArrayOutputStream().also { BackupManager.export(context, it) }.toByteArray()
            DeckData.setLocalPlayerPackage(context, item.id, "")
            assertEquals("", getItem().localPlayerPackage)
            BackupManager.restore(context, ByteArrayInputStream(backup))
            assertEquals(playerPackage, getItem().localPlayerPackage)
            assertTrue(File(getItem().localAudioPath).isFile)

            // A missing/uninstalled player is cleared and the actual chooser is launched again.
            DeckData.setLocalPlayerPackage(context, item.id, "fr.example.uninstalled.player")
            val fallback = instrumentation.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), null, true)
            try {
                context.startActivity(widgetAudioIntent(context, item.id))
                waitFor("Missing player must clear preference and open chooser") { fallback.hits > 0 && getItem().localPlayerPackage.isEmpty() }
            } finally { instrumentation.removeMonitor(fallback) }
        } finally {
            BackupManager.restore(context, ByteArrayInputStream(originalBackup))
            file.delete()
        }
    }

    @Test fun pocketCastsResumeIsExplicitAndNeverMediaKeyGlobal() {
        val command = pocketCastsResumeIntent()
        assertEquals("au.com.shiftyjelly.pocketcasts.action.PLAY", command.action)
        assertEquals("au.com.shiftyjelly.pocketcasts", command.`package`)
        assertNotEquals(Intent.ACTION_MEDIA_BUTTON, command.action)
        assertNull(command.data)
    }
}
