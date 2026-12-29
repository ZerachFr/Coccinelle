package fr.deckandroid.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
private fun PlaylistBrowser(items: List<Playlist>, sort: String, onSort: (String) -> Unit, modifier: Modifier = Modifier, navigation: Boolean = false, showSourceFilter: Boolean = true, showFamilies: Boolean = false, row: @Composable (Playlist) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var untagged by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceExpanded by rememberSaveable { mutableStateOf(false) }
    var family by rememberSaveable { mutableStateOf("") }
    val tags = remember(items) { items.flatMap { it.tags }.distinctBy(::tagKey).sortedBy(::tagKey) }
    val filtered = remember(items, query, selected, untagged, sort, source, family, showFamilies) {
        val scope = items.filter { (source == null || it.audioType == source) && (!showFamilies || family.isBlank() || playlistFamily(it).key == family) }
        filterPlaylists(scope, query, selected, untagged, sort)
    }
    val groups = remember(filtered, family, showFamilies) { if (showFamilies) playlistFamilyGroups(filtered, family) else emptyList() }
    val sources = items.map { it.audioType }.distinct().sortedBy(::sourceLabel)
    val labels = if (navigation) mapOf("az" to "A → Z", "za" to "Z → A", "added" to "Ajout récent") else mapOf("recent" to "Dernière écoute", "plays" to "Plus écoutées", "az" to "A → Z", "za" to "Z → A", "added" to "Ajout récent")
    var sorting by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth().testTag(if (navigation) "destination-search" else "playlist-search"), singleLine = true, placeholder = { Text(if (navigation) "Rechercher nom, adresse ou tag" else "Rechercher titre ou tag") }, trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("×") } })
        if (showFamilies) FamilyCloud(family) { family = it }
        CompactTagCloud(tags, selected, navigation, onToggle = { tag -> val key = tagKey(tag); untagged = false; selected = if (key in selected) selected - key else selected + key }, leading = {
            CompactChip("Tous", selected.isEmpty() && !untagged && source == null, onClick = { selected = emptySet(); untagged = false; source = null })
            CompactChip("Sans tag", untagged, onClick = { untagged = !untagged; selected = emptySet() })
        })
        if (showSourceFilter && sources.isNotEmpty()) {
            CompactChip(if (source == null) "${if (navigation) "Filtrer par GPS" else "Sources"} ${if (sourceExpanded) "▴" else "▾"}" else "${sourceLabel(source!!)} ${if (sourceExpanded) "▴" else "▾"}", source != null, tag = "source-filter-toggle", onClick = { sourceExpanded = !sourceExpanded })
            if (sourceExpanded) SourceCloud(sources, source) { source = it; sourceExpanded = false }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${filtered.size} / ${items.size}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            if (selected.isNotEmpty() || untagged || source != null || query.isNotBlank() || family.isNotBlank()) TextButton(onClick = { selected = emptySet(); untagged = false; source = null; family = ""; query = "" }) { Text("Effacer", maxLines = 1) }
            Box { TextButton(onClick = { sorting = true }) { Text(labels[sort] ?: labels.values.first(), maxLines = 1) }; DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) { labels.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { onSort(key); sorting = false }) } } }
        }
        if (filtered.isEmpty()) Text("Aucun résultat", modifier = Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showFamilies) groups.forEach { (kind, members) ->
                item(key = "family-header-${kind.key}") {
                    Text(kind.label, modifier = Modifier.padding(vertical = 3.dp).testTag("family-heading-${kind.key}"),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                items(members, key = { "family-item-${it.id}" }) { row(it) }
            } else items(filtered, key = { it.id }) { row(it) }
        }
    }
}

@Composable
private fun PlaylistRow(item: Playlist, selected: Boolean = false, onPick: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val palette = LocalDeckPalette.current
    val nav = item.audioType.startsWith("gps:")
    val tile = if (nav) palette.navigationTile else palette.musicTile
    val bitmap = remember(item.imagePath) { runCatching { BitmapFactory.Options().apply { inSampleSize = 4 }.let { BitmapFactory.decodeFile(item.imagePath, it)?.asImageBitmap() } }.getOrNull() }
    Surface(color = if (selected) tile else palette.panelRaised, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().then(if (onPick != null) Modifier.clickable(onClick = onPick) else Modifier).testTag(if (nav) "destination-row-${item.id}" else "playlist-row-${item.id}")) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(tile), contentAlignment = Alignment.Center) { if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Text(if (nav) "📍" else "♫", color = palette.text) }
            Column(Modifier.weight(1f)) {
                Text(item.name, color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text(sourceLabel(item.audioType), color = palette.accent, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (nav && item.externalUrl.isNotBlank()) Text(item.externalUrl, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                if (item.tags.isNotEmpty()) Text(item.tags.joinToString(" · "), color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
            if (selected) Text("✓", color = palette.accent, fontWeight = FontWeight.Bold)
            actions()
        }
    }
}

@Composable
internal fun MusicLibraryScreen(items: List<Playlist>, sort: String, onSort: (String) -> Unit, onBack: () -> Unit, onAdd: () -> Unit, onEdit: (Playlist) -> Unit, onAssign: (Playlist) -> Unit, onPin: (Playlist) -> Unit, navigation: Boolean = false, onFamilyChange: ((Playlist, String) -> Unit)? = null) {
    val palette = LocalDeckPalette.current
    var familyEditor by remember { mutableStateOf<Playlist?>(null) }
    Column(Modifier.fillMaxSize().background(palette.backgroundTop).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("‹ Retour", maxLines = 1) }
            Text(if (navigation) "Bibliothèque GPS" else "Bibliothèque musicale", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Button(onClick = onAdd, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.widthIn(min = 88.dp)) { Text("+ Ajouter", maxLines = 1, softWrap = false) }
        }
        PlaylistBrowser(items, sort, onSort, Modifier.weight(1f), navigation, showFamilies = !navigation) { item ->
            PlaylistRow(item) {
                var menu by remember { mutableStateOf(false) }
                TextButton(onClick = { onAssign(item) }, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("Placer", maxLines = 1) }
                Box { IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "Actions pour ${item.name}" }) { Text("⋮") }; DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) { DropdownMenuItem(text = { Text("Modifier") }, onClick = { menu = false; onEdit(item) }); if (!navigation && onFamilyChange != null) DropdownMenuItem(text = { Text("Changer de famille") }, modifier = Modifier.testTag("change-family-${item.id}"), onClick = { menu = false; familyEditor = item }); DropdownMenuItem(text = { Text("Épingler widget 1×1") }, onClick = { menu = false; onPin(item) }) } }
            }
        }
    }
    familyEditor?.let { item ->
        AlertDialog(onDismissRequest = { familyEditor = null },
            title = { Text("Famille du raccourci") },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                    Text("Classement actuel : ${playlistFamily(item).label}", style = MaterialTheme.typography.bodySmall)
                    val choices = listOf("" to "Automatique") + PlaylistFamily.entries.map { it.key to it.label }
                    choices.forEach { (key, label) ->
                        Row(Modifier.fillMaxWidth().testTag("family-set-${key.ifBlank { "auto" }}")
                            .clickable(role = Role.RadioButton, onClick = { onFamilyChange?.invoke(item, key); familyEditor = null }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = item.familyOverride == key, onClick = null, modifier = Modifier.padding(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { familyEditor = null }) { Text("Fermer") } })
    }
}

@Composable
internal fun PlaylistAssignmentDialog(palette: DeckPalette, title: String, items: List<Playlist>, currentId: String, onPick: (String) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit, navigation: Boolean = false, currentDestination: Destination? = null, onChangeNavigationApp: ((Destination, String) -> Unit)? = null) {
    var sort by rememberSaveable { mutableStateOf(if (navigation) "az" else "recent") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = palette.accent, onPrimary = palette.backgroundTop, surface = palette.panel, onSurface = palette.text, surfaceVariant = palette.panelRaised, onSurfaceVariant = palette.muted, background = palette.backgroundTop, outline = palette.border)) {
            CompositionLocalProvider(LocalDeckPalette provides palette) {
                Surface(shape = RoundedCornerShape(20.dp), color = palette.panel, modifier = Modifier.fillMaxWidth(.94f).fillMaxHeight(.85f)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1); TextButton(onClick = onDismiss) { Text("Fermer") } }
                        if (currentDestination != null && onChangeNavigationApp != null) {
                            Text("Guidage : ${currentDestination.name}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Appli utilisée partout pour cette destination", style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("maps" to "Maps", "waze" to "Waze", "abrp" to "ABRP").forEach { (key,label) ->
                                    val enabled = destinationUrl(currentDestination.copy(app = key)) != null
                                    FilterChip(selected = currentDestination.app == key, enabled = enabled, onClick = { onChangeNavigationApp(currentDestination,key) }, label = { Text(label, maxLines = 1) }, modifier = Modifier.weight(1f).testTag("nav-app-$key"))
                                }
                            }
                            if (destinationUrl(currentDestination.copy(app="abrp")) == null) Text("ABRP indisponible sans lien de trajet.", style = MaterialTheme.typography.labelSmall)
                        }
                        PlaylistBrowser(items, sort, { sort = it }, Modifier.weight(1f), navigation, showSourceFilter = !navigation) { p -> PlaylistRow(p, selected = p.id == currentId, onPick = { onPick(p.id) }) }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { TextButton(onClick = { onPick("") }) { Text(if (navigation) "Emplacement vide" else "Disque vide") }; Button(onClick = onAdd) { Text("+ Créer") } }
                    }
                }
            }
        }
    }
}


@Composable
internal fun PlaylistTagEditor(selected: List<String>, onChange: (List<String>) -> Unit, navigation: Boolean = false) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var catalogue by remember { mutableStateOf(DeckData.tagCatalogue(context, navigation)) }
    var creating by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val keys = selected.map(::tagKey).toSet()
    Text("Tags · ${selected.size}/$MAX_TAGS_PER_PLAYLIST", fontWeight = FontWeight.SemiBold)
    if (selected.isNotEmpty()) Text(selected.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
    if (selected.size > MAX_TAGS_PER_PLAYLIST) Text("Les anciens tags sont conservés. Retire-en avant d’en ajouter.", style = MaterialTheme.typography.bodySmall)
    Box(Modifier.fillMaxWidth().testTag("playlist-tags")) {
        CompactTagCloud(mergeTags(selected, catalogue), keys, navigation, enabled = { tag -> tagKey(tag) in keys || selected.size < MAX_TAGS_PER_PLAYLIST }, onToggle = { tag ->
            val key = tagKey(tag); onChange(if (key in keys) selected.filterNot { tagKey(it) == key } else selected + tag)
        })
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
            val tag = DeckData.createTag(context, clean, navigation)
            if (tag == null) error = "Catalogue complet. Choisis un tag existant."
            else {
                catalogue = DeckData.tagCatalogue(context, navigation)
                if (selected.size < MAX_TAGS_PER_PLAYLIST && tagKey(tag) !in keys) onChange(selected + tag)
                creating = false
            }
        }
    }) { Text("Créer") } }, dismissButton = { TextButton(onClick = { creating = false }) { Text("Annuler") } })
}


/** A compact visible capsule with a generous surrounding touch area; no horizontal scrolling. */
@Composable
private fun CompactChip(label: String, active: Boolean, enabled: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    val palette = LocalDeckPalette.current
    Box(Modifier.widthIn(min = 48.dp, max = 118.dp).heightIn(min = 44.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
        .semantics { selected = active }.clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(50), color = if (active) palette.accent.copy(alpha = .22f) else palette.panelRaised,
            border = androidx.compose.foundation.BorderStroke(1.dp, if (active) palette.accent else palette.border)) {
            Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (enabled) palette.text else palette.muted,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactTagCloud(tags: List<String>, selected: Set<String>, navigation: Boolean, enabled: (String) -> Boolean = { true }, onToggle: (String) -> Unit, leading: @Composable () -> Unit = {}) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val sorted = tags.sortedWith(compareBy<String>({ if (tagKey(it) in selected) 0 else 1 }, { if (!navigation && isKnownGenre(it)) 0 else 1 }, { tagKey(it) }))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val limit = if (maxWidth < 350.dp) 6 else if (maxWidth < 500.dp) 8 else 12
        val shown = if (expanded) sorted else sorted.take(limit)
        Column {
            FlowRow(modifier = if (expanded) Modifier.heightIn(max = 144.dp).verticalScroll(rememberScrollState()) else Modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                leading()
                if (!navigation && shown.any(::isKnownGenre)) {
                    Text("Genres", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 14.dp))
                    shown.filter(::isKnownGenre).forEach { tag -> CompactChip(tag, tagKey(tag) in selected, enabled(tag), "choose-tag-${tagKey(tag)}") { onToggle(tag) } }
                }
                val personal = shown.filter { navigation || !isKnownGenre(it) }
                if (personal.isNotEmpty() && !navigation) Text("Personnels", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 14.dp))
                personal.forEach { tag -> CompactChip(tag, tagKey(tag) in selected, enabled(tag), "choose-tag-${tagKey(tag)}") { onToggle(tag) } }
                if (!expanded && sorted.size > limit) CompactChip("+${sorted.size-limit}", false, onClick = { expanded = true })
            }
            if (expanded) CompactChip("Réduire", true, onClick = { expanded = false })
        }
    }
}

/** Family choices are a separate filter, not new genre tags. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FamilyCloud(selected: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        CompactChip("Tous types", selected.isBlank(), tag = "family-filter-all", onClick = { onPick("") })
        PlaylistFamily.entries.forEach { family ->
            CompactChip(family.label, selected == family.key, tag = "family-filter-${family.key}", onClick = { onPick(family.key) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceCloud(sources: List<String>, selected: String?, onPick: (String?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        CompactChip("Toutes", selected == null, onClick = { onPick(null) })
        sources.forEach { type -> CompactChip(sourceLabel(type), selected == type, tag = "source-filter-$type", onClick = { onPick(type) }) }
    }
}
