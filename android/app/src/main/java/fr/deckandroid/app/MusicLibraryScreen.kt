package fr.deckandroid.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
private fun PlaylistBrowser(items: List<Playlist>, sort: String, onSort: (String) -> Unit, modifier: Modifier = Modifier, row: @Composable (Playlist) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var untagged by rememberSaveable { mutableStateOf(false) }
    val tags = remember(items) { items.flatMap { it.tags }.distinctBy(::tagKey).sortedBy(::tagKey) }
    val filtered = remember(items, query, selected, untagged, sort) { filterPlaylists(items, query, selected, untagged, sort) }
    val labels = mapOf("recent" to "Dernière écoute", "plays" to "Plus écoutées", "az" to "A → Z", "added" to "Ajout récent")
    var sorting by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth().testTag("playlist-search"), singleLine = true, placeholder = { Text("Rechercher titre ou tag") }, trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("×") } })
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            item { FilterChip(selected = selected.isEmpty() && !untagged, onClick = { selected = emptySet(); untagged = false }, label = { Text("Tous") }) }
            item { FilterChip(selected = untagged, onClick = { untagged = !untagged; selected = emptySet() }, label = { Text("Sans tag") }) }
            items(tags, key = ::tagKey) { tag -> val key = tagKey(tag); FilterChip(selected = key in selected, onClick = { untagged = false; selected = if (key in selected) selected - key else selected + key }, label = { Text(tag) }) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${filtered.size} / ${items.size}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            if (selected.isNotEmpty() || untagged) TextButton(onClick = { selected = emptySet(); untagged = false; query = "" }) { Text("Effacer", maxLines = 1) }
            Box { TextButton(onClick = { sorting = true }) { Text(labels[sort] ?: labels.getValue("recent"), maxLines = 1) }; DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) { labels.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { onSort(key); sorting = false }) } } }
        }
        if (filtered.isEmpty()) Text("Aucun résultat", modifier = Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(filtered, key = { it.id }) { row(it) } }
    }
}

@Composable
private fun PlaylistRow(item: Playlist, selected: Boolean = false, onPick: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val palette = LocalDeckPalette.current
    val bitmap = remember(item.imagePath) { runCatching { BitmapFactory.Options().apply { inSampleSize = 4 }.let { BitmapFactory.decodeFile(item.imagePath, it)?.asImageBitmap() } }.getOrNull() }
    Surface(color = if (selected) palette.musicTile else palette.panelRaised, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().then(if (onPick != null) Modifier.clickable(onClick = onPick) else Modifier).testTag("playlist-row-${item.id}")) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(palette.musicTile), contentAlignment = Alignment.Center) { if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Text("♫", color = palette.text) }
            Column(Modifier.weight(1f)) {
                Text(item.name, color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text(sourceLabel(item.audioType), color = palette.accent, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.tags.isNotEmpty()) Text(item.tags.joinToString(" · "), color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
            if (selected) Text("✓", color = palette.accent, fontWeight = FontWeight.Bold)
            actions()
        }
    }
}

@Composable
internal fun MusicLibraryScreen(items: List<Playlist>, sort: String, onSort: (String) -> Unit, onBack: () -> Unit, onAdd: () -> Unit, onEdit: (Playlist) -> Unit, onAssign: (Playlist) -> Unit, onPin: (Playlist) -> Unit) {
    val palette = LocalDeckPalette.current
    Column(Modifier.fillMaxSize().background(palette.backgroundTop).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("‹ Retour", maxLines = 1) }
            Text("Bibliothèque musicale", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Button(onClick = onAdd, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.widthIn(min = 88.dp)) { Text("+ Ajouter", maxLines = 1, softWrap = false) }
        }
        PlaylistBrowser(items, sort, onSort, Modifier.weight(1f)) { item ->
            PlaylistRow(item) {
                var menu by remember { mutableStateOf(false) }
                TextButton(onClick = { onAssign(item) }, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("Placer", maxLines = 1) }
                Box { IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "Actions pour ${item.name}" }) { Text("⋮") }; DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) { DropdownMenuItem(text = { Text("Modifier") }, onClick = { menu = false; onEdit(item) }); DropdownMenuItem(text = { Text("Épingler widget 1×1") }, onClick = { menu = false; onPin(item) }) } }
            }
        }
    }
}

@Composable
internal fun PlaylistAssignmentDialog(palette: DeckPalette, title: String, items: List<Playlist>, currentId: String, onPick: (String) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit) {
    var sort by rememberSaveable { mutableStateOf("recent") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = palette.accent, onPrimary = palette.backgroundTop, surface = palette.panel, onSurface = palette.text, surfaceVariant = palette.panelRaised, onSurfaceVariant = palette.muted, background = palette.backgroundTop, outline = palette.border)) {
            CompositionLocalProvider(LocalDeckPalette provides palette) {
                Surface(shape = RoundedCornerShape(20.dp), color = palette.panel, modifier = Modifier.fillMaxWidth(.94f).fillMaxHeight(.85f)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1); TextButton(onClick = onDismiss) { Text("Fermer") } }
                        PlaylistBrowser(items, sort, { sort = it }, Modifier.weight(1f)) { p -> PlaylistRow(p, selected = p.id == currentId, onPick = { onPick(p.id) }) }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { TextButton(onClick = { onPick("") }) { Text("Disque vide") }; Button(onClick = onAdd) { Text("+ Créer") } }
                    }
                }
            }
        }
    }
}


@Composable
internal fun PlaylistTagEditor(selected: List<String>, onChange: (List<String>) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var catalogue by remember { mutableStateOf(DeckData.tagCatalogue(context)) }
    var creating by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val keys = selected.map(::tagKey).toSet()
    Text("Tags · ${selected.size}/$MAX_TAGS_PER_PLAYLIST", fontWeight = FontWeight.SemiBold)
    if (selected.isNotEmpty()) Text(selected.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
    if (selected.size > MAX_TAGS_PER_PLAYLIST) Text("Les anciens tags sont conservés. Retire-en avant d’en ajouter.", style = MaterialTheme.typography.bodySmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().testTag("playlist-tags")) {
        items(mergeTags(selected, catalogue), key = ::tagKey) { tag ->
            val key = tagKey(tag)
            FilterChip(selected = key in keys, enabled = key in keys || selected.size < MAX_TAGS_PER_PLAYLIST,
                onClick = { onChange(if (key in keys) selected.filterNot { tagKey(it) == key } else selected + tag) },
                label = { Text(tag, maxLines = 1) }, modifier = Modifier.testTag("choose-tag-$key"))
        }
    }
    TextButton(onClick = { draft = ""; error = ""; creating = true }, modifier = Modifier.testTag("create-tag")) { Text("+ Nouveau tag") }
    if (catalogue.size >= MAX_TAG_CATALOGUE) Text("Catalogue complet : ${catalogue.size} tags. Les anciens tags restent disponibles.", style = MaterialTheme.typography.bodySmall)
    if (creating) AlertDialog(onDismissRequest = { creating = false }, title = { Text("Nouveau tag") }, text = {
        Column {
            OutlinedTextField(draft, { draft = it.take(100); error = "" }, singleLine = true, label = { Text("Nom du tag") }, modifier = Modifier.testTag("new-tag-name"))
            Text("Réutilisable sur toutes les playlists · 32 caractères maximum", style = MaterialTheme.typography.bodySmall)
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(onClick = {
        val clean = normalizeTags(listOf(draft)).firstOrNull()
        if (clean == null) error = "Saisis un nom."
        else if (clean.length > MAX_NEW_TAG_LENGTH) error = "32 caractères maximum."
        else {
            val tag = DeckData.createTag(context, clean)
            if (tag == null) error = "Catalogue complet. Choisis un tag existant."
            else {
                catalogue = DeckData.tagCatalogue(context)
                if (selected.size < MAX_TAGS_PER_PLAYLIST && tagKey(tag) !in keys) onChange(selected + tag)
                creating = false
            }
        }
    }) { Text("Créer") } }, dismissButton = { TextButton(onClick = { creating = false }) { Text("Annuler") } })
}
