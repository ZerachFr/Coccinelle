package fr.deckandroid.app

import java.util.Locale
import java.text.Normalizer

internal fun tagKey(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
internal fun normalizeTags(tags: List<String>): List<String> = tags.map { it.trim().replace(Regex("\\s+"), " ") }
    .filter(String::isNotBlank).distinctBy(::tagKey)
internal fun filterPlaylists(items: List<Playlist>, query: String, selected: Set<String>, untagged: Boolean, sort: String): List<Playlist> {
    val terms = tagKey(query).split(Regex("\\s+")).filter(String::isNotBlank)
    val filtered = items.filter { p ->
        val keys = p.tags.map(::tagKey).toSet()
        val haystack = tagKey(p.name + " " + p.tags.joinToString(" ") + if (p.audioType.startsWith("gps:")) " " + p.externalUrl else "")
        (!untagged || keys.isEmpty()) && keys.containsAll(selected) && terms.all { haystack.contains(it) }
    }
    return when (sort) {
        "plays" -> filtered.sortedByDescending { it.plays }
        "az" -> filtered.sortedBy { tagKey(it.name) }
        "za" -> filtered.sortedByDescending { tagKey(it.name) }
        "added" -> filtered.sortedByDescending { it.addedAt }
        else -> filtered.sortedByDescending { it.lastPlayedAt }
    }
}
internal fun sourceLabel(type: String) = when(type) {
    "gps:maps" -> "Google Maps"; "gps:waze" -> "Waze"; "gps:abrp" -> "ABRP"; "youtube" -> "YouTube Music"; "pocketcasts" -> "Pocket Casts"; "audible" -> "Audible";
    "local" -> "Audio local"; "local_playlist" -> "Playlist locale"; "tunein" -> "TuneIn"; else -> type
}

internal const val MAX_TAGS_PER_PLAYLIST = 6
internal const val MAX_TAG_CATALOGUE = 32
internal const val MAX_NEW_TAG_LENGTH = 32
internal val suggestedTags = listOf("Rock", "Metal", "Pop", "Électro", "B.O.", "Calme", "Route", "Jazz")
internal fun mergeTags(vararg lists: List<String>): List<String> = normalizeTags(lists.flatMap { it })
internal fun parseTagCatalogue(raw: String): List<String> = runCatching { org.json.JSONArray(raw).let { a -> (0 until a.length()).map { a.optString(it) } } }.getOrDefault(emptyList())

internal val suggestedDestinationTags = listOf("Maison", "Travail", "Famille", "Amis", "Loisirs", "Courses", "Vacances", "Santé")
internal fun Destination.asBrowserItem() = Playlist(id=id, name=name, imagePath=imagePath, addedAt=addedAt, audioType="gps:$app", externalUrl=address, tags=tags)

internal val knownGenreKeys = setOf("rock", "metal", "pop", "electro", "jazz", "classique", "blues", "rap", "hip-hop", "hip hop", "reggae", "soul", "funk", "country", "folk", "techno", "house", "punk", "disco", "r&b", "b.o.")
internal fun isKnownGenre(value: String): Boolean = tagKey(value) in knownGenreKeys
