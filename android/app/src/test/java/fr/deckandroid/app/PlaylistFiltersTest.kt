package fr.deckandroid.app

import org.junit.Assert.*
import org.junit.Test

class PlaylistFiltersTest {
    @Test fun normalizationSearchAndMultiTagFilter() {
        assertEquals(listOf("Énergie", "Rock live"), normalizeTags(listOf(" Énergie ", "energie", "Rock   live", "")))
        val a = Playlist("a", "Road trip", tags = listOf("Énergie", "Rock"), plays = 2)
        val b = Playlist("b", "Jazz", tags = listOf("Énergie"), plays = 5)
        val c = Playlist("c", "Quiet", plays = 1)
        val items = listOf(a,b,c)
        assertEquals(listOf(a), filterPlaylists(items, "road energie", setOf("rock"), false, "recent"))
        assertEquals(listOf(b,a), filterPlaylists(items, "", setOf("energie"), false, "plays"))
        assertEquals(listOf(c), filterPlaylists(items, "", emptySet(), true, "az"))
        assertEquals(listOf(b,c,a), filterPlaylists(items, "", emptySet(), false, "az"))
        assertTrue(isKnownGenre("Électro"))
        assertFalse(isKnownGenre("Route"))
        assertFalse(isKnownGenre("Rock calme"))
        assertEquals(30, normalizeTags((1..30).map { "tag$it" }).size)
    }
}
