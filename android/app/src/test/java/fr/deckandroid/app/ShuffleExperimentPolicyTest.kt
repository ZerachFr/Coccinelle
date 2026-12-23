package fr.deckandroid.app

import org.junit.Assert.*
import org.junit.Test

class ShuffleExperimentPolicyTest {
    private val id = "PLtest0123456789"
    private val old = ShuffleMediaIdentity("other-video", "https://music.youtube.com/watch?list=PLold123")
    private val requested = ShuffleMediaIdentity("new-video", "https://music.youtube.com/watch?v=abc&list=$id")
    @Test fun exactPlaylistIdentityOnly() {
        assertTrue(exactPlaylistMatch(requested,id))
        assertTrue(exactPlaylistMatch(ShuffleMediaIdentity(id,null), id))
        assertFalse(exactPlaylistMatch(ShuffleMediaIdentity("new-video","https://music.youtube.com.example.org/watch?list=$id"),id))
        assertFalse(exactPlaylistMatch(ShuffleMediaIdentity("new-video","https://music.youtube.com/watch?list=${id}suffix"),id))
        assertFalse(exactPlaylistMatch(ShuffleMediaIdentity("new-video","https://music.youtube.com/watch?list=$id&list=PLother"),id))
        assertFalse(exactPlaylistMatch(ShuffleMediaIdentity("new-video","https://evil@music.youtube.com/watch?list=$id"),id))
    }

    @Test fun deadlineIsHardEvenWhenContextBecomesValidLate() {
        assertEquals(ShuffleProbeDecision.WAIT, shuffleProbeDecision(false, 10, 100))
        assertEquals(ShuffleProbeDecision.SEND, shuffleProbeDecision(true, 99, 100))
        assertEquals(ShuffleProbeDecision.TIMEOUT, shuffleProbeDecision(true, 100, 100))
        assertEquals(ShuffleProbeDecision.TIMEOUT, shuffleProbeDecision(false, 101, 100))
    }

    @Test fun onlyConfirmedNewPlaybackWithAvailableCommandIsEligible() {
        fun can(packageName: String = YOUTUBE_MUSIC_PACKAGE, supported: Boolean = true, readable: Boolean = true, beforeReadable: Boolean = true, before: ShuffleMediaIdentity? = old,
                after: ShuffleMediaIdentity? = requested, playing: Boolean = true) =
            mayShuffleNewPlaylist(packageName,supported,readable,beforeReadable,before,after,id,playing)
        assertTrue(can())
        assertTrue(can(before = null))
        assertFalse(can(packageName = "com.spotify.music"))
        assertFalse(can(supported = false))
        assertFalse(can(readable = false))
        assertFalse(can(beforeReadable = false))
        assertFalse(can(after = old))
        assertFalse(can(after = null))
        assertFalse(can(after = ShuffleMediaIdentity("new-video", null)))
        assertFalse(can(before = requested))
        assertFalse(can(before = old.copy(mediaId = requested.mediaId)))
        assertFalse(can(before = old.copy(mediaId = "")))
        assertFalse(can(before = requested.copy(mediaId = "old-video")))
        assertFalse(can(playing = false))
    }
}
