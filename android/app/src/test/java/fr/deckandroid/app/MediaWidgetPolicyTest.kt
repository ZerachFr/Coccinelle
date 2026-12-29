package fr.deckandroid.app

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class MediaWidgetPolicyTest {
    @Test fun onlyFiveShortcutPackagesAreAccepted() {
        assertTrue(isMediaShortcut(MediaPlayer.YOUTUBE.packageName))
        assertTrue(isMediaShortcut(MediaPlayer.POCKET.packageName))
        assertTrue(isMediaShortcut(MediaPlayer.AUDIBLE.packageName))
        assertTrue(isMediaShortcut(MEDIA_HOME_PACKAGE))
        assertTrue(isMediaShortcut(MEDIA_SHAZAM_PACKAGE))
        assertFalse(isMediaShortcut("com.example.unlisted"))
        assertFalse(isMediaShortcut(null))
    }
    @Test fun onlyThreePublicMediaButtonsAreMapped() {
        assertEquals(KeyEvent.KEYCODE_MEDIA_PREVIOUS, mediaKeyCode("back"))
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, mediaKeyCode("toggle"))
        assertEquals(KeyEvent.KEYCODE_MEDIA_NEXT, mediaKeyCode("next"))
        assertNull(mediaKeyCode("open"))
        assertNull(mediaKeyCode("seek"))
        assertNull(mediaKeyCode("app"))
    }
}
