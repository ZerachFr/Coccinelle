package fr.deckandroid.app

import android.view.KeyEvent

/** Only these installed applications receive explicit launcher shortcuts. */
internal enum class MediaPlayer(val packageName: String, val label: String) {
    YOUTUBE("com.google.android.apps.youtube.music", "YouTube Music"),
    POCKET("au.com.shiftyjelly.pocketcasts", "Pocket Casts"),
    AUDIBLE("com.audible.application", "Audible");

    companion object {
        fun fromPackage(name: String?): MediaPlayer? = entries.firstOrNull { it.packageName == name }
    }
}

internal const val MEDIA_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
internal const val MEDIA_SHAZAM_PACKAGE = "com.shazam.android"

internal fun isMediaShortcut(pack: String?) =
    MediaPlayer.fromPackage(pack) != null || pack in setOf(MEDIA_HOME_PACKAGE, MEDIA_SHAZAM_PACKAGE)

/** Global media buttons route to the current media-key consumer chosen by Android.
 * No session discovery, metadata, or knowledge of the receiving app. */
internal fun mediaKeyCode(action: String): Int? = when (action) {
    "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
    "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
    "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
    else -> null
}
