package fr.deckandroid.app

import android.view.KeyEvent

/** Selectable widget shortcuts; Google Home is a manager, not a player. */
internal enum class MediaShortcut(val packageName: String, val label: String) {
    YOUTUBE("com.google.android.apps.youtube.music", "YouTube Music"),
    POCKET("au.com.shiftyjelly.pocketcasts", "Pocket Casts"),
    AUDIBLE("com.audible.application", "Audible"),
    HOME("com.google.android.apps.chromecast.app", "Google Home");

    companion object {
        fun fromPackage(name: String?): MediaShortcut? = entries.firstOrNull { it.packageName == name }
    }
}

internal const val MEDIA_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
internal const val MEDIA_SHAZAM_PACKAGE = "com.shazam.android"

internal fun isMediaShortcut(pack: String?) =
    MediaShortcut.fromPackage(pack) != null || pack == MEDIA_SHAZAM_PACKAGE

/** Global media buttons route to the current media-key consumer chosen by Android.
 * No session discovery, metadata, or knowledge of the receiving app. */
internal fun mediaKeyCode(action: String): Int? = when (action) {
    "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
    "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
    "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
    else -> null
}
