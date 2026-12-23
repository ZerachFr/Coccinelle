package fr.deckandroid.app

import java.net.URI
import java.net.URLDecoder

internal const val YOUTUBE_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"

internal enum class ShuffleExperimentMode(val label: String) {
    OFF("Désactivé"), LINK("Lien shuffle=1"), SESSION("Session Android")
}

internal data class ShuffleMediaIdentity(val mediaId: String, val mediaUri: String?)

internal fun exactPlaylistMatch(identity: ShuffleMediaIdentity?, requestedId: String): Boolean {
    if (identity == null || !requestedId.matches(Regex("[A-Za-z0-9_-]{1,200}"))) return false
    if (identity.mediaId == requestedId) return true
    return listOfNotNull(identity.mediaUri, identity.mediaId).any { value ->
        runCatching {
            val uri = URI(value)
            if (uri.scheme != "https" || uri.host !in setOf("music.youtube.com", "www.youtube.com", "youtube.com")
                || uri.userInfo != null || uri.port !in setOf(-1, 443)) return@runCatching false
            val lists = uri.rawQuery.orEmpty().split("&").mapNotNull { part ->
                val pieces = part.split("=", limit = 2)
                if (pieces.size == 2 && pieces[0] == "list") URLDecoder.decode(pieces[1], "UTF-8") else null
            }
            lists.singleOrNull() == requestedId
        }.getOrDefault(false)
    }
}

/** Never alter an already loaded requested playlist or any unconfirmed media context. */
internal fun mayShuffleNewPlaylist(
    packageName: String, commandAvailable: Boolean, currentReadable: Boolean,
    previousReadable: Boolean, previous: ShuffleMediaIdentity?, current: ShuffleMediaIdentity?,
    requestedId: String, isPlaying: Boolean
): Boolean = packageName == YOUTUBE_MUSIC_PACKAGE && commandAvailable && currentReadable && previousReadable &&
    isPlaying && current != null && current.mediaId.isNotBlank() &&
    (previous == null || (previous.mediaId.isNotBlank() && previous.mediaId != current.mediaId)) &&
    !exactPlaylistMatch(previous, requestedId) && exactPlaylistMatch(current, requestedId)

internal enum class ShuffleProbeDecision { WAIT, SEND, TIMEOUT }
internal fun shuffleProbeDecision(commandAllowed: Boolean, nowMs: Long, deadlineMs: Long): ShuffleProbeDecision =
    if (nowMs >= deadlineMs) ShuffleProbeDecision.TIMEOUT
    else if (commandAllowed) ShuffleProbeDecision.SEND
    else ShuffleProbeDecision.WAIT
