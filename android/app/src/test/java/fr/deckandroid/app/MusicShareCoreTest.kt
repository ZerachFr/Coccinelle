package fr.deckandroid.app

import org.junit.Assert.*
import org.junit.Test

internal const val TEST_PLAYLIST = "PLabcdefghijklmnop"
internal const val TEST_VIDEO = "abcdefghijk"
internal const val OTHER_VIDEO = "123456789ab"
internal class FakeMusicStore : MusicShareDestinationStore {
    var id: String? = TEST_PLAYLIST
    override fun read() = id
    override fun write(id: String) { this.id = id }
    override fun clear() { id = null }
}
internal class FakeMusicApi : MusicShareApi {
    var target = OwnedMusicPlaylist(TEST_PLAYLIST, "Découvertes", "UCfake", "Chaîne test", "private")
    var owned = true
    val first = MusicVideo(TEST_VIDEO, "Morceau A", "Artiste A", "PT3M")
    val second = MusicVideo(OTHER_VIDEO, "Morceau B", "Artiste B", "PT4M")
    val contents = mutableSetOf<String>()
    var insertCount = 0
    var failWrite = false
    override fun ownedPlaylist(id: String) = target.takeIf { owned && it.id == id }
    override fun video(id: String) = listOf(first, second).singleOrNull { it.id == id }
    override fun search(title: String, artist: String) = listOf(first, second)
    override fun contains(playlistId: String, videoId: String) = videoId in contents
    override fun insert(playlistId: String, videoId: String) {
        insertCount++
        if (failWrite) throw MusicShareFailure("Ajout non confirmé.", uncertain = true)
        contents.add(videoId)
    }
}
class MusicShareCoreTest {
    @Test fun exactLinkAndInvalidInputs() {
        assertEquals(SharedSong.Exact(TEST_VIDEO), SharedSongParser.parse("https://music.youtube.com/watch?v=$TEST_VIDEO&si=shared", null))
        assertEquals(SharedSong.Exact(TEST_VIDEO), SharedSongParser.parse("https://youtu.be/$TEST_VIDEO", null))
        assertTrue(SharedSongParser.parse("https://music.youtube.com.evil.example/watch?v=$TEST_VIDEO", null) is SharedSong.Unsupported)
        assertTrue(SharedSongParser.parse("https://music.youtube.com/watch?v=$TEST_VIDEO&v=$OTHER_VIDEO", null) is SharedSong.Unsupported)
        assertTrue(SharedSongParser.parse("https://youtu.be/$TEST_VIDEO https://youtu.be/$OTHER_VIDEO", null) is SharedSong.Unsupported)
        assertTrue(SharedSongParser.parse("https://music.youtube.com/playlist?list=$TEST_PLAYLIST", null) is SharedSong.Unsupported)
        assertNull(SharedSongParser.playlistId("https://music.youtube.com/playlist?list=LM"))
        assertEquals(TEST_PLAYLIST, SharedSongParser.playlistId("https://music.youtube.com/playlist?list=$TEST_PLAYLIST"))
    }
    @Test fun shazamHintsAreNotIdentity() {
        assertEquals(SharedSong.Search("Titre", "Artiste"), SharedSongParser.parse("J’ai découvert Titre par Artiste grâce à Shazam. https://www.shazam.com/track/1/titre", null))
        assertEquals(SharedSong.Search("Title", "Artist"), SharedSongParser.parse("I discovered Title by Artist with Shazam. https://www.shazam.com/track/1/title", null))
        assertEquals(SharedSong.Search("titre inconnu", ""), SharedSongParser.parse("https://www.shazam.com/track/1/titre-inconnu", null))
    }
    @Test fun explicitChoiceAndDedup() {
        val api = FakeMusicApi(); val store = FakeMusicStore(); val c = MusicShareController(store, api)
        val searched = c.prepareSearch("Morceau", "")
        assertThrows(MusicShareFailure::class.java) { c.add(searched, null, true) }
        assertThrows(MusicShareFailure::class.java) { c.add(searched, TEST_VIDEO, false) }
        assertEquals(0, api.insertCount)
        assertEquals(MusicAddResult.ADDED, c.add(searched, OTHER_VIDEO, true))
        assertEquals(MusicAddResult.ALREADY_PRESENT, c.add(c.prepareExact(OTHER_VIDEO), OTHER_VIDEO, true))
        assertEquals(1, api.insertCount)
    }
    @Test fun destinationAndOwnerRechecked() {
        val api = FakeMusicApi(); val store = FakeMusicStore(); val c = MusicShareController(store, api)
        val target = c.checkDestination(TEST_PLAYLIST)
        assertThrows(MusicShareFailure::class.java) { c.saveDestination(target, false) }
        c.clearDestination(); c.saveDestination(target, true); assertEquals(TEST_PLAYLIST, store.read())
        val prepared = c.prepareExact(TEST_VIDEO)
        store.id = "PLanotherdestination"
        assertThrows(MusicShareFailure::class.java) { c.add(prepared, TEST_VIDEO, true) }
        store.id = TEST_PLAYLIST; api.owned = false
        assertThrows(MusicShareFailure::class.java) { c.add(prepared, TEST_VIDEO, true) }
        assertEquals(0, api.insertCount)
    }
    @Test fun changedMetadataAndUncertainWrite() {
        val api = FakeMusicApi(); val c = MusicShareController(FakeMusicStore(), api)
        val prepared = c.prepareExact(TEST_VIDEO)
        api.target = api.target.copy(privacy = "public")
        assertThrows(MusicShareFailure::class.java) { c.add(prepared, TEST_VIDEO, true) }
        assertEquals(0, api.insertCount)
        api.failWrite = true
        assertTrue(assertThrows(MusicShareFailure::class.java) { c.add(c.prepareExact(TEST_VIDEO), TEST_VIDEO, true) }.uncertain)
        assertEquals(1, api.insertCount)
    }
}
