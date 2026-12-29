package fr.deckandroid.app

import android.media.session.PlaybackState
import org.junit.Assert.*
import org.junit.Test

class MediaWidgetPolicyTest {
    @Test fun onlyThreePlayersAreEligibleAndActiveWins() {
        assertEquals(MediaPlayer.YOUTUBE, MediaPlayer.fromPackage("com.google.android.apps.youtube.music"))
        assertEquals(MediaPlayer.POCKET, MediaPlayer.fromPackage("au.com.shiftyjelly.pocketcasts"))
        assertEquals(MediaPlayer.AUDIBLE, MediaPlayer.fromPackage("com.audible.application"))
        assertNull(MediaPlayer.fromPackage(MEDIA_HOME_PACKAGE))
        assertNull(MediaPlayer.fromPackage(MEDIA_SHAZAM_PACKAGE))
        assertNull(MediaPlayer.fromPackage("com.example.notification"))
        assertNull(MediaPlayer.fromPackage("com.google.android.apps.youtube.music.fake"))
        val candidates = listOf(MediaCandidate(MediaPlayer.POCKET,false),MediaCandidate(MediaPlayer.YOUTUBE,true),MediaCandidate(MediaPlayer.AUDIBLE,true))
        assertEquals(1, chooseMedia(candidates, MediaPlayer.POCKET))
        assertEquals(2, chooseMedia(candidates, MediaPlayer.AUDIBLE))
        assertNull(chooseMedia(emptyList(), MediaPlayer.POCKET))
    }
    @Test fun progressExtrapolatesOnlyWhilePlayingAndClamps() {
        val x = MediaPlayback(PlaybackState.STATE_PLAYING, position=20_000, duration=100_000, updatedAt=1_000, speed=1.5f)
        assertEquals(23_000L,x.positionAt(3_000))
        assertEquals(100_000L,x.positionAt(100_000))
        assertEquals(20_000L,x.copy(state=PlaybackState.STATE_PAUSED).positionAt(3_000))
        assertEquals(-1L,x.copy(position=-1).positionAt(3_000))
        assertEquals("1:01:01",mediaClock(3_661_000))
        assertEquals("–:––",mediaClock(-1))
    }
    @Test fun controlsUseOnlyAdvertisedCapabilitiesAndCorrectSpokenSeek() {
        val flags = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SEEK_TO
        val x=MediaPlayback(PlaybackState.STATE_PLAYING,flags,10_000L,25_000L)
        assertEquals(MediaOperation.PREVIOUS,x.operation(MediaButton.BACK,false))
        assertEquals(MediaOperation.NEXT,x.operation(MediaButton.NEXT,false))
        assertEquals(MediaOperation.PAUSE,x.operation(MediaButton.TOGGLE,false))
        assertEquals(MediaOperation.SEEK_BACK,x.operation(MediaButton.BACK,true))
        assertEquals(MediaOperation.SEEK_FORWARD,x.operation(MediaButton.NEXT,true))
        assertEquals(0L,x.seekTarget(MediaOperation.SEEK_BACK,0L))
        assertEquals(25_000L,x.seekTarget(MediaOperation.SEEK_FORWARD,0L))
        assertEquals(MediaOperation.PLAY,x.copy(state=PlaybackState.STATE_PAUSED).operation(MediaButton.TOGGLE,true))
        assertEquals(MediaOperation.NONE,x.copy(actions=0).operation(MediaButton.NEXT,true))
        assertEquals(MediaOperation.NONE,x.copy(actions=0).operation(MediaButton.TOGGLE,false))
        assertEquals(MediaOperation.TOGGLE,x.copy(actions=PlaybackState.ACTION_PLAY_PAUSE).operation(MediaButton.TOGGLE,false))
        assertEquals(MediaOperation.REWIND,x.copy(actions=PlaybackState.ACTION_REWIND).operation(MediaButton.BACK,true))
        assertEquals(MediaOperation.FAST_FORWARD,x.copy(actions=PlaybackState.ACTION_FAST_FORWARD).operation(MediaButton.NEXT,true))
        assertEquals(MediaOperation.PREVIOUS,x.copy(duration=-1).operation(MediaButton.BACK,true))
        assertEquals(MediaOperation.OPEN,x.operation(MediaButton.TOGGLE,true,false))
        assertEquals(MediaOperation.NONE,x.operation(MediaButton.BACK,true,false))
    }
}
