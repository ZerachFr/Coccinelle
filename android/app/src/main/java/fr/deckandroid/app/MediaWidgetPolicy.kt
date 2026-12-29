package fr.deckandroid.app

import android.media.session.PlaybackState

/** Only these packages may supply metadata or receive transport commands. */
internal enum class MediaPlayer(val packageName: String, val label: String, val spoken: Boolean) {
    YOUTUBE("com.google.android.apps.youtube.music", "YouTube Music", false),
    POCKET("au.com.shiftyjelly.pocketcasts", "Pocket Casts", true),
    AUDIBLE("com.audible.application", "Audible", true);

    companion object {
        fun fromPackage(name: String?): MediaPlayer? = entries.firstOrNull { it.packageName == name }
    }
}

internal const val MEDIA_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
internal const val MEDIA_SHAZAM_PACKAGE = "com.shazam.android"

internal enum class MediaButton { BACK, TOGGLE, NEXT }
internal enum class MediaOperation { PREVIOUS, NEXT, PLAY, PAUSE, TOGGLE, SEEK_BACK, SEEK_FORWARD, REWIND, FAST_FORWARD, OPEN, NONE }

internal data class MediaPlayback(
    val state: Int = PlaybackState.STATE_NONE,
    val actions: Long = 0L,
    val position: Long = PlaybackState.PLAYBACK_POSITION_UNKNOWN,
    val duration: Long = -1L,
    val updatedAt: Long = 0L,
    val speed: Float = 0f
) {
    val running: Boolean get() = state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING)

    fun supports(action: Long) = (actions and action) != 0L

    fun positionAt(now: Long): Long {
        if (position < 0) return -1
        val delta = if (state == PlaybackState.STATE_PLAYING && updatedAt > 0 && speed.isFinite() && now >= updatedAt)
            (now - updatedAt).toDouble() * speed else 0.0
        val p = (position.toDouble() + delta).coerceIn(0.0, if (duration > 0) duration.toDouble() else Long.MAX_VALUE.toDouble())
        return p.toLong()
    }

    fun seekTarget(operation: MediaOperation, now: Long): Long? {
        val p = positionAt(now)
        if (p < 0 || duration <= 0) return null
        return when (operation) {
            MediaOperation.SEEK_BACK -> (p - 15_000L).coerceAtLeast(0L)
            MediaOperation.SEEK_FORWARD -> (p.toDouble() + 30_000).coerceAtMost(duration.toDouble()).toLong()
            else -> null
        }
    }

    fun operation(button: MediaButton, spoken: Boolean, hasSession: Boolean = true): MediaOperation {
        if (!hasSession) return if (button == MediaButton.TOGGLE) MediaOperation.OPEN else MediaOperation.NONE
        return when (button) {
            MediaButton.TOGGLE -> when {
                running && supports(PlaybackState.ACTION_PAUSE) -> MediaOperation.PAUSE
                !running && supports(PlaybackState.ACTION_PLAY) -> MediaOperation.PLAY
                supports(PlaybackState.ACTION_PLAY_PAUSE) -> MediaOperation.TOGGLE
                else -> MediaOperation.NONE
            }
            MediaButton.BACK -> when {
                spoken && supports(PlaybackState.ACTION_SEEK_TO) && position >= 0 && duration > 0 -> MediaOperation.SEEK_BACK
                spoken && supports(PlaybackState.ACTION_REWIND) -> MediaOperation.REWIND
                supports(PlaybackState.ACTION_SKIP_TO_PREVIOUS) -> MediaOperation.PREVIOUS
                else -> MediaOperation.NONE
            }
            MediaButton.NEXT -> when {
                spoken && supports(PlaybackState.ACTION_SEEK_TO) && position >= 0 && duration > 0 -> MediaOperation.SEEK_FORWARD
                spoken && supports(PlaybackState.ACTION_FAST_FORWARD) -> MediaOperation.FAST_FORWARD
                supports(PlaybackState.ACTION_SKIP_TO_NEXT) -> MediaOperation.NEXT
                else -> MediaOperation.NONE
            }
        }
    }
}

internal data class MediaCandidate(val player: MediaPlayer, val running: Boolean, val usable: Boolean = true)

/** Android supplies active sessions in priority order. Prefer actually running media over paused media. */
internal fun chooseMedia(candidates: List<MediaCandidate>, preferred: MediaPlayer?): Int? {
    val usable = candidates.indices.filter { candidates[it].usable }
    val running = usable.filter { candidates[it].running }
    val pool = running.ifEmpty { usable }
    return pool.firstOrNull { candidates[it].player == preferred } ?: pool.firstOrNull()
}

internal fun mediaClock(milliseconds: Long): String {
    if (milliseconds < 0) return "–:––"
    val seconds = milliseconds / 1000
    val hours = seconds / 3600
    val minutes = (seconds / 60) % 60
    val remainder = seconds % 60
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:${remainder.toString().padStart(2, '0')}"
    else "$minutes:${remainder.toString().padStart(2, '0')}"
}
