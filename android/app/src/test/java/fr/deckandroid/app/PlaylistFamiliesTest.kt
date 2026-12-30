package fr.deckandroid.app

import org.junit.Assert.*
import org.junit.Test

class PlaylistFamiliesTest {
    private fun p(name: String, id: String = name, source: String = "youtube", video: String = "", url: String = "", override: String = "") =
        Playlist(id, name, videoId = video, audioType = source, externalUrl = url, familyOverride = override)
    @Test fun conservativeClassification() {
        assertEquals(PlaylistFamily.LIFE, playlistFamily(p("27S1 Nouveau")))
        assertEquals(PlaylistFamily.LIFE, playlistFamily(p("13S0 Ancien")))
        assertEquals(PlaylistFamily.LIFE, playlistFamily(p("15Q3 Été")))
        assertEquals(PlaylistFamily.LIFE, playlistFamily(p("2014Q4 - Hiver")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("26S4 Inconnu")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("Année 27S1 chanson")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("27S1xyz")))
        assertEquals(PlaylistFamily.RADIO, playlistFamily(p("Radio", source="tunein")))
        assertEquals(PlaylistFamily.RADIO, playlistFamily(p("27S1 Podcast", source="pocketcasts")))
        assertEquals(PlaylistFamily.BOOKS, playlistFamily(p("Livre", source="audible")))
        assertEquals(PlaylistFamily.TRACKS, playlistFamily(p("Titre", source="local")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("Collection locale",source="local_playlist")))
        assertEquals(PlaylistFamily.ALBUMS, playlistFamily(p("Album", id="OLAK5uyabcdefghijklmnop")))
        assertEquals(PlaylistFamily.TRACKS, playlistFamily(p("Une chanson (Single)", id="OLAK5uyabcdefghijklmnop")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("Mélange", id="PLabcdefghijk",video="abcdefghijk")))
        assertEquals(PlaylistFamily.TRACKS, playlistFamily(p("Morceau",url="https://music.youtube.com/watch?v=abcdefghijk")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("Mélange",url="https://music.youtube.com/watch?v=abcdefghijk&list=PLabcdefghijk")))
        assertEquals(PlaylistFamily.PLAYLISTS, playlistFamily(p("Faux",url="https://music.youtube.com.evil.example/watch?v=abcdefghijk")))
    }
    @Test fun manualChoiceAndResetKeepItemAndTags() {
        val original = p("Mix").copy(tags=listOf("Route"),plays=5,videoId="abcdefghijk")
        val edited = original.copy(familyOverride="albums")
        assertEquals(PlaylistFamily.ALBUMS,playlistFamily(edited))
        assertEquals(original,edited.copy(familyOverride=""))
        assertEquals(PlaylistFamily.PLAYLISTS,playlistFamily(edited.copy(familyOverride="")))
        assertEquals("",familyOverrideKey("untrusted"))
        assertEquals(PlaylistFamily.PLAYLISTS,playlistFamily(edited.copy(familyOverride="untrusted")))
    }
    @Test fun groupingChronologyAndStableFallback() {
        val records = listOf(p("15Q2 B"),p("27S1 Z"),p("15Q4 D"),p("15Q3 C"),p("26S1 Y"),p("26S2 X"),p("10S0 A"),
            p("Inconnu",override="life"),p("Mélange 2"),p("Mélange 1"),p("Radio",source="tunein"))
        val groups = playlistFamilyGroups(records)
        assertEquals(listOf(PlaylistFamily.LIFE,PlaylistFamily.PLAYLISTS,PlaylistFamily.RADIO),groups.map { it.first })
        assertEquals(listOf("27S1 Z","26S2 X","26S1 Y","15Q4 D","15Q3 C","15Q2 B","10S0 A","Inconnu"),groups[0].second.map { it.name })
        assertEquals(listOf("Mélange 2","Mélange 1"),groups[1].second.map { it.name })
        assertEquals(records.map { it.id }.toSet(),groups.flatMap{it.second}.map{it.id}.toSet())
        assertEquals(listOf("15S2 A","15Q1 B","15S1 C"),orderLifeChapters(listOf(p("15S2 A"),p("15Q1 B"),p("15S1 C"))).map{it.name})
        assertEquals(listOf("15S0 A","15S2 B"),orderLifeChapters(listOf(p("15S0 A"),p("15S2 B"))).map{it.name})
        assertEquals(listOf("Mélange 2","Mélange 1"),playlistFamilyGroups(records,"playlists").single().second.map{it.name})
    }
}
