package fr.deckandroid.app

import java.util.Locale
import java.text.Normalizer

internal fun tagKey(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
internal fun normalizeTags(tags: List<String>): List<String> = tags.map { it.trim().replace(Regex("\\s+"), " ").take(32) }
    .filter(String::isNotBlank).distinctBy(::tagKey).take(16)
internal fun filterPlaylists(items: List<Playlist>, query: String, selected: Set<String>, untagged: Boolean, sort: String): List<Playlist> {
    val terms = tagKey(query).split(Regex("\\s+")).filter(String::isNotBlank)
    val filtered = items.filter { p ->
        val keys = p.tags.map(::tagKey).toSet()
        val haystack = tagKey(p.name + " " + p.tags.joinToString(" "))
        (!untagged || keys.isEmpty()) && keys.containsAll(selected) && terms.all { haystack.contains(it) }
    }
    return when (sort) {
        "plays" -> filtered.sortedByDescending { it.plays }
        "az" -> filtered.sortedBy { tagKey(it.name) }
        "added" -> filtered.sortedByDescending { it.addedAt }
        else -> filtered.sortedByDescending { it.lastPlayedAt }
    }
}
internal fun sourceLabel(type: String) = when(type) {
    "youtube" -> "YouTube Music"; "pocketcasts" -> "Pocket Casts"; "audible" -> "Audible";
    "local" -> "Audio local"; "local_playlist" -> "Playlist locale"; "tunein" -> "TuneIn"; else -> type
}
