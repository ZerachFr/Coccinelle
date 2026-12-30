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

    @Test fun reverseAlphabeticalSortKeepsTheSameMatchingPlaylists() {
        val first = Playlist("first", "10S0 Aix", tags = listOf("Souvenirs"), addedAt = 30, lastPlayedAt = 10, plays = 2)
        val last = Playlist("last", "26S2 Japon", tags = listOf("Souvenirs"), addedAt = 10, lastPlayedAt = 30, plays = 8)
        val accented = Playlist("accented", "Énergie", tags = listOf("Souvenirs"), addedAt = 20, lastPlayedAt = 20, plays = 5)
        val excluded = Playlist("excluded", "ZZZ", tags = listOf("Rock"))
        val items = listOf(accented, first, excluded, last)
        val selected = setOf("souvenirs")
        assertEquals(listOf(first, last, accented), filterPlaylists(items, "", selected, false, "az"))
        assertEquals(listOf(accented, last, first), filterPlaylists(items, "", selected, false, "za"))
        assertEquals(listOf(first, accented, last), filterPlaylists(items, "", selected, false, "added"))
        assertEquals(listOf(last, accented, first), filterPlaylists(items, "", selected, false, "recent"))
        assertEquals(listOf(last, accented, first), filterPlaylists(items, "", selected, false, "plays"))
        assertEquals(listOf(accented), filterPlaylists(items, "energie", selected, false, "za"))
        assertEquals(listOf(accented, first, excluded, last), items)
    }
}
