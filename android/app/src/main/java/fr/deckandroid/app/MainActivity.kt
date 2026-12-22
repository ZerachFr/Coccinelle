package fr.deckandroid.app

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal fun deckPageIntent(context: Context, mode: String) = Intent(context, MainActivity::class.java).apply {
    action = "fr.deckandroid.app.OPEN_DECK"
    data = Uri.Builder().scheme("coccinelle").authority("deck").appendPath(mode).build()
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}

private fun Intent.requestedDeckPage(): String? = data?.takeIf {
    action == "fr.deckandroid.app.OPEN_DECK" && it.scheme == "coccinelle" && it.authority == "deck"
}?.lastPathSegment?.takeIf { it == "music" || it == "nav" }

class MainActivity : ComponentActivity() {
    private var widgetRequest by mutableStateOf<Pair<String, Long>?>(null)
    private var requestSequence = 0L
    private var resumeSignal by mutableStateOf(0L)
    override fun onResume() { super.onResume(); resumeSignal++ }
    private fun acceptWidgetRequest(intent: Intent) {
        intent.requestedDeckPage()?.let { mode ->
            DeckData.setLastPage(this, mode)
            widgetRequest = mode to ++requestSequence
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptWidgetRequest(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DeckData.seedIfEmpty(this)
        if (savedInstanceState == null) acceptWidgetRequest(intent)
        setContent { DeckApp(widgetRequest, resumeSignal) }
        lifecycleScope.launch {
            runCatching { DeckWidget().updateAll(this@MainActivity); NavDeckWidget().updateAll(this@MainActivity) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DeckApp(widgetRequest: Pair<String, Long>? = null, resumeSignal: Long = 0L) {
    val context = LocalContext.current
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var themeId by remember { mutableStateOf(DeckData.theme(context)) }
    var showThemePicker by remember { mutableStateOf(false) }
    var showNotebook by remember { mutableStateOf(false) }
    var improvementNotes by remember { mutableStateOf(DeckData.improvementNotes(context)) }
    val palette = DeckThemes.get(themeId)
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            runCatching {
                val output = requireNotNull(context.contentResolver.openOutputStream(uri)) { "Impossible de créer le fichier." }
                output.use { BackupManager.export(context, it) }
            }.onSuccess { Toast.makeText(context, "Sauvegarde Coccinelle exportée.", Toast.LENGTH_LONG).show() }
             .onFailure { Toast.makeText(context, "Échec de la sauvegarde : ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreUri = uri
    }
    var playlists by remember { mutableStateOf(DeckData.playlists(context)) }
    var musicSlots by remember { mutableStateOf(DeckData.musicSlots(context)) }
    var destinations by remember { mutableStateOf(DeckData.destinations(context)) }
    var navSlots by remember { mutableStateOf(DeckData.navSlots(context)) }
    var sort by remember { mutableStateOf("recent") }
    var library by remember { mutableStateOf<String?>(null) }
    var editingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var addingPlaylist by remember { mutableStateOf(false) }
    var editingDestination by remember { mutableStateOf<Destination?>(null) }
    var addingDestination by remember { mutableStateOf(false) }
    var assignMusicSlot by remember { mutableStateOf<Int?>(null) }
    var assignNavSlot by remember { mutableStateOf<Int?>(null) }
    var placingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var placingDestination by remember { mutableStateOf<Destination?>(null) }
    var pendingMusicSlot by remember { mutableStateOf<Int?>(null) }
    var pendingNavSlot by remember { mutableStateOf<Int?>(null) }
    val pager = rememberPagerState(initialPage = if (DeckData.lastPage(context) == "nav") 1 else 0) { 2 }
    val scope = rememberCoroutineScope()
    LaunchedEffect(widgetRequest) {
        widgetRequest?.let { (mode, _) ->
            library = null
            assignMusicSlot = null
            assignNavSlot = null
            pager.scrollToPage(if (mode == "nav") 1 else 0)
        }
    }
    val musicBg = Brush.linearGradient(listOf(palette.backgroundTop, palette.musicTile.copy(alpha = .42f), palette.backgroundMiddle, palette.backgroundBottom))
    val navBg = Brush.linearGradient(listOf(palette.backgroundTop, palette.navigationTile.copy(alpha = .42f), palette.backgroundMiddle, palette.backgroundBottom))

    fun reload() {
        playlists = DeckData.playlists(context)
        musicSlots = DeckData.musicSlots(context)
        destinations = DeckData.destinations(context)
        navSlots = DeckData.navSlots(context)
        improvementNotes = DeckData.improvementNotes(context)
        scope.launch {
            runCatching { DeckWidget().updateAll(context); NavDeckWidget().updateAll(context) }
        }
    }
    LaunchedEffect(resumeSignal) { reload() }
    fun openUrl(url: String?) {
        if (url.isNullOrBlank()) {
            Toast.makeText(context, "Renseigne l'adresse ou le lien de cette destination.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(context, "Aucune application ne peut ouvrir ce lien.", Toast.LENGTH_LONG).show() }
    }
    fun playPlaylist(item: Playlist) {
        val now = System.currentTimeMillis()
        val latest = DeckData.playlists(context)
        val fresh = latest.firstOrNull { it.id == item.id } ?: return
        DeckData.savePlaylists(context, latest.map { if (it.id == item.id) it.copy(lastPlayedAt = now, plays = it.plays + 1) else it })
        reload()
        launchAudioShortcut(context, fresh)
    }
    fun savePlaylist(item: Playlist) {
        val latest = DeckData.playlists(context)
        val updated = if (latest.any { it.id == item.id }) latest.map { if (it.id == item.id) item else it } else latest + item
        DeckData.savePlaylists(context, updated)
        pendingMusicSlot?.let { slot ->
            DeckData.saveMusicSlots(context, musicSlots.map { if (it.index == slot) it.copy(playlistId = item.id) else it })
        }
        pendingMusicSlot = null
        addingPlaylist = false
        editingPlaylist = null
        reload()
    }
    fun saveDestination(item: Destination) {
        val updated = if (destinations.any { it.id == item.id }) destinations.map { if (it.id == item.id) item else it } else destinations + item
        DeckData.saveDestinations(context, updated)
        pendingNavSlot?.let { slot ->
            DeckData.saveNavSlots(context, navSlots.map { if (it.index == slot) it.copy(destinationId = item.id) else it })
        }
        pendingNavSlot = null
        addingDestination = false
        editingDestination = null
        reload()
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = palette.accent, onPrimary = palette.backgroundTop,
        secondary = palette.accentSecondary, tertiary = palette.accentTertiary,
        background = palette.backgroundTop, surface = palette.panel,
        surfaceVariant = palette.panelRaised, onSurface = palette.text,
        onSurfaceVariant = palette.muted, outline = palette.border
    )) {
        CompositionLocalProvider(LocalDeckPalette provides palette) {
        Column(Modifier.fillMaxSize().background(palette.backgroundTop).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
                Text("v$version", color = palette.muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                Button(onClick = { showNotebook = true }, modifier = Modifier.testTag("open-improvement-notebook")) {
                    Text("✎ Carnet d’améliorations", fontWeight = FontWeight.SemiBold)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
        if (library == null) {
            Column(Modifier.fillMaxSize().background(if (pager.currentPage == 0) musicBg else navBg).padding(horizontal = 16.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("✦  COCCINELLE", color = palette.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
                        Text(if (pager.currentPage == 0) "Ton espace musique" else "Tes destinations", color = if (pager.currentPage == 0) palette.musicTile else palette.navigationTile, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    }
                    Surface(color = palette.panelRaised, shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, palette.border)) {
                        Text(if (pager.currentPage == 0) "8 DISQUES" else "8 ADRESSES", color = palette.text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Surface(onClick = { showThemePicker = true }, color = palette.panelRaised.copy(alpha = .9f),
                        shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, palette.accent.copy(alpha = .55f))) {
                        Text(palette.name, color = palette.accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { exportBackup.launch("coccinelle-backup.zip") }) { Text("⇧ Sauvegarder") }
                    TextButton(onClick = { importBackup.launch(arrayOf("application/zip", "application/octet-stream", "application/json", "text/json", "text/plain")) }) { Text("⇩ Restaurer") }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().background(palette.panel, RoundedCornerShape(18.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("MUSIQUE", "NAVIGATION").forEachIndexed { index, label ->
                        val selected = pager.currentPage == index
                        Surface(
                            onClick = { scope.launch { pager.animateScrollToPage(index) } },
                            color = if (selected) (if (index == 0) palette.musicTile else palette.navigationTile).copy(alpha = .22f) else Color.Transparent,
                            contentColor = if (selected) (if (index == 0) palette.musicTile else palette.navigationTile) else palette.muted,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalPager(state = pager, modifier = Modifier.weight(1f), pageSpacing = 10.dp) { page ->
                    if (page == 0) {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Mes disques", color = palette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { library = "music" }) { Text("Bibliothèque  ›") }
                            }
                            SlotGrid(
                                modifier = Modifier.weight(1f),
                                titles = (1..8).map { n -> playlists.firstOrNull { it.id == musicSlots.first { s -> s.index == n }.playlistId }?.name ?: "Ajouter une liste" },
                                images = (1..8).map { n -> playlists.firstOrNull { it.id == musicSlots.first { s -> s.index == n }.playlistId }?.imagePath.orEmpty() },
                                accent = palette.musicTile, slotPrefix = "music",
                                onTap = { n ->
                                    val p = playlists.firstOrNull { it.id == musicSlots.first { s -> s.index == n }.playlistId }
                                    if (p == null) assignMusicSlot = n else playPlaylist(p)
                                },
                                onLong = { n -> assignMusicSlot = n }
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Mes destinations", color = palette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { library = "nav" }) { Text("Bibliothèque  ›") }
                            }
                            SlotGrid(
                                modifier = Modifier.weight(1f),
                                titles = (1..8).map { n -> destinations.firstOrNull { it.id == navSlots.first { s -> s.index == n }.destinationId }?.name ?: "Ajouter une destination" },
                                images = (1..8).map { n -> destinations.firstOrNull { it.id == navSlots.first { s -> s.index == n }.destinationId }?.imagePath.orEmpty() },
                                accent = palette.navigationTile, slotPrefix = "nav",
                                onTap = { n ->
                                    val d = destinations.firstOrNull { it.id == navSlots.first { s -> s.index == n }.destinationId }
                                    if (d == null) assignNavSlot = n else openUrl(destinationUrl(d))
                                },
                                // A slot only references the library: edit/remove assignments here,
                                // never open the destructive destination editor from a deck tile.
                                onLong = { n -> assignNavSlot = n }
                            )
                        }
                    }
                }
                LaunchedEffect(pager.currentPage) { DeckData.setLastPage(context, if (pager.currentPage == 0) "music" else "nav") }
            }
        } else if (library == "music") {
            MusicLibraryScreen(
                items = playlists, sort = sort, onSort = { sort = it },
                onBack = { library = null }, onAdd = { addingPlaylist = true },
                onEdit = { editingPlaylist = it },
                onAssign = { p -> placingPlaylist = p },
                onPin = { p -> DeckData.pinMusicWidget(context, p.id); scope.launch { DeckWidget().updateAll(context) }; Toast.makeText(context, "Playlist épinglée dans le widget compact.", Toast.LENGTH_SHORT).show() }
            )
        } else {
            DestinationLibraryScreen(
                items = destinations, onBack = { library = null }, onAdd = { addingDestination = true },
                onEdit = { editingDestination = it }, onAssign = { d -> placingDestination = d },
                onPin = { d -> DeckData.pinNavWidget(context, d.id); scope.launch { NavDeckWidget().updateAll(context) }; Toast.makeText(context, "Destination épinglée dans le widget compact.", Toast.LENGTH_SHORT).show() }
            )
        }
            }
        }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = palette.accent, secondary = palette.accentSecondary, background = palette.backgroundTop, surface = palette.panel, onSurface = palette.text, onSurfaceVariant = palette.muted)) {
    if (showNotebook) {
        ImprovementNotebookDialog(
            text = improvementNotes,
            onChange = { value ->
                improvementNotes = value
                DeckData.saveImprovementNotes(context, value)
            },
            onDismiss = {
                DeckData.saveImprovementNotes(context, improvementNotes)
                showNotebook = false
            }
        )
    }
    if (showThemePicker) {
        AlertDialog(
            onDismissRequest = { showThemePicker = false },
            title = { Text("Choisir une ambiance") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DeckThemes.all.forEach { option ->
                        val selected = option.id == themeId
                        Surface(onClick = {
                            themeId = option.id
                            DeckData.setTheme(context, option.id)
                            scope.launch { runCatching { DeckWidget().updateAll(context); NavDeckWidget().updateAll(context) } }
                            showThemePicker = false
                        }, color = option.panel, shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, if (selected) option.accent else option.border)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(option.name, color = option.accent, fontWeight = FontWeight.ExtraBold)
                                    Text(option.description, color = option.muted, style = MaterialTheme.typography.bodySmall)
                                }
                                if (selected) Text("✓", color = option.accent, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThemePicker = false }) { Text("Fermer") } }
        )
    }
    }

    assignMusicSlot?.takeIf { it > 0 }?.let { slot ->
        AssignmentDialog(
            title = "Charger le disque $slot", emptyLabel = "Disque vide",
            entries = playlists.map { it.id to it.name }, currentId = musicSlots.first { it.index == slot }.playlistId,
            onPick = { id -> DeckData.saveMusicSlots(context, musicSlots.map { if (it.index == slot) it.copy(playlistId = id) else it }); assignMusicSlot = null; reload() },
            onAdd = { pendingMusicSlot = slot; assignMusicSlot = null; addingPlaylist = true },
            onDismiss = { assignMusicSlot = null }
        )
    }
    assignNavSlot?.takeIf { it > 0 }?.let { slot ->
        AssignmentDialog(
            title = "Charger la destination $slot", emptyLabel = "Emplacement vide",
            entries = destinations.map { it.id to it.name }, currentId = navSlots.first { it.index == slot }.destinationId,
            currentDestination = destinations.firstOrNull { it.id == navSlots.first { s -> s.index == slot }.destinationId },
            onChangeNavigationApp = { destination, app ->
                DeckData.saveDestinations(context, destinations.map { if (it.id == destination.id) it.copy(app = app) else it })
                reload()
                assignNavSlot = null
            },
            onPick = { id -> DeckData.saveNavSlots(context, navSlots.map { if (it.index == slot) it.copy(destinationId = id) else it }); assignNavSlot = null; reload() },
            onAdd = { pendingNavSlot = slot; assignNavSlot = null; addingDestination = true },
            onDismiss = { assignNavSlot = null }
        )
    }

    placingPlaylist?.let { item ->
        SlotChoiceDialog("Placer « ${item.name} »", onDismiss = { placingPlaylist = null }, onChoose = { slot ->
            DeckData.saveMusicSlots(context, musicSlots.map { if (it.index == slot) it.copy(playlistId = item.id) else it })
            placingPlaylist = null; reload()
        })
    }
    placingDestination?.let { item ->
        SlotChoiceDialog("Placer « ${item.name} »", onDismiss = { placingDestination = null }, onChoose = { slot ->
            DeckData.saveNavSlots(context, navSlots.map { if (it.index == slot) it.copy(destinationId = item.id) else it })
            placingDestination = null; reload()
        })
    }

    restoreUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text("Restaurer une sauvegarde ?") },
            text = { Text("Les bibliothèques et réglages actuels seront remplacés par ceux de l'archive. Le carnet d’améliorations conserve ses notes et ajoute celles de la sauvegarde si elles diffèrent. Une copie de sécurité est créée avant la restauration.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "Impossible de lire le fichier." }
                        input.use { BackupManager.restore(context, it) }
                    }.onSuccess {
                        restoreUri = null
                        themeId = DeckData.theme(context)
                        reload()
                        Toast.makeText(context, "Sauvegarde restaurée.", Toast.LENGTH_LONG).show()
                    }.onFailure {
                        restoreUri = null
                        Toast.makeText(context, "Échec de la restauration : ${it.message}", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Restaurer") }
            },
            dismissButton = { TextButton(onClick = { restoreUri = null }) { Text("Annuler") } }
        )
    }

    if (addingPlaylist || editingPlaylist != null) {
        MusicEditorDialog(
            initial = editingPlaylist,
            onDismiss = { addingPlaylist = false; editingPlaylist = null; pendingMusicSlot = null },
            onSave = ::savePlaylist,
            onDelete = { item ->
                DeckData.savePlaylists(context, playlists.filterNot { it.id == item.id })
                DeckData.saveMusicSlots(context, musicSlots.map { if (it.playlistId == item.id) it.copy(playlistId = "") else it })
                addingPlaylist = false; editingPlaylist = null; reload()
            }
        )
    }
    if (addingDestination || editingDestination != null) {
        DestinationEditorDialog(
            initial = editingDestination,
            onDismiss = { addingDestination = false; editingDestination = null; pendingNavSlot = null },
            onSave = ::saveDestination,
            onDelete = { item ->
                DeckData.saveDestinations(context, destinations.filterNot { it.id == item.id })
                DeckData.saveNavSlots(context, navSlots.map { if (it.destinationId == item.id) it.copy(destinationId = "") else it })
                addingDestination = false; editingDestination = null; reload()
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SlotGrid(
    modifier: Modifier = Modifier,
    titles: List<String>,
    images: List<String>,
    accent: Color,
    slotPrefix: String,
    onTap: (Int) -> Unit,
    onLong: (Int) -> Unit
) {
    Column(modifier.fillMaxWidth()) {
        repeat(4) { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) { col ->
                    val index = row * 2 + col
                    DeckTile(index + 1, titles[index], images[index], accent, Modifier.weight(1f).testTag("$slotPrefix-slot-${index + 1}"), { onTap(index + 1) }, { onLong(index + 1) })
                }
            }
            if (row < 3) Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeckTile(number: Int, title: String, imagePath: String, accent: Color, modifier: Modifier, onTap: () -> Unit, onLong: () -> Unit) {
    val palette = LocalDeckPalette.current
    val bitmap = remember(imagePath) { if (imagePath.isNotBlank()) runCatching { BitmapFactory.decodeFile(imagePath)?.asImageBitmap() }.getOrNull() else null }
    Box(
        modifier.shadow(14.dp, RoundedCornerShape(22.dp), ambientColor = accent.copy(alpha = .16f), spotColor = accent.copy(alpha = .22f))
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(accent.copy(alpha = .96f), accent.copy(alpha = .55f), palette.panel)))
            .border(1.dp, accent.copy(alpha = .42f), RoundedCornerShape(22.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLong)
    ) {
        if (bitmap != null) Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        // Fine crystal-like sheen: a soft diagonal reflection that leaves the cover readable.
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
            Color.White.copy(alpha = .24f), Color.White.copy(alpha = .08f),
            Color.Transparent, Color.Transparent
        ))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .04f), Color.Black.copy(alpha = .72f)))))
        Text(number.toString().padStart(2, '0'), color = palette.text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.TopStart).padding(10.dp).background(palette.panel.copy(alpha = .82f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp))
        Text(title, color = palette.text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, maxLines = 2, modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 13.dp))
        if (title.startsWith("Ajouter")) Text("+", color = palette.accent.copy(alpha = .95f), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun MusicLibraryScreen(
    items: List<Playlist>, sort: String, onSort: (String) -> Unit,
    onBack: () -> Unit, onAdd: () -> Unit, onEdit: (Playlist) -> Unit, onAssign: (Playlist) -> Unit, onPin: (Playlist) -> Unit
) {
    val palette = LocalDeckPalette.current
    val ordered = when (sort) {
        "plays" -> items.sortedByDescending { it.plays }
        "az" -> items.sortedBy { it.name.lowercase() }
        "added" -> items.sortedByDescending { it.addedAt }
        else -> items.sortedByDescending { it.lastPlayedAt }
    }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.backgroundTop, palette.backgroundBottom))).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Retour") }
            Text("Bibliothèque musicale", color = palette.text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Button(onClick = onAdd) { Text("+ Ajouter") }
        }
        var expanded by remember { mutableStateOf(false) }
        Box {
            TextButton(onClick = { expanded = true }) { Text("Trier : ${mapOf("recent" to "Dernière écoute", "plays" to "Plus écoutées", "az" to "A → Z", "added" to "Ajout récent")[sort]}") }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                listOf("recent" to "Dernière écoute", "plays" to "Plus écoutées", "az" to "A → Z", "added" to "Ajout récent").forEach { (key, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { onSort(key); expanded = false })
                }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ordered, key = { it.id }) { item ->
                LibraryCard(title = item.name, subtitle = if (item.lastPlayedAt == 0L) "Pas encore lancée" else "${item.plays} lancement(s)", imagePath = item.imagePath,
                    onEdit = { onEdit(item) }, onAssign = { onAssign(item) }, onPin = { onPin(item) })
            }
        }
    }
}

@Composable
private fun DestinationLibraryScreen(
    items: List<Destination>, onBack: () -> Unit, onAdd: () -> Unit,
    onEdit: (Destination) -> Unit, onAssign: (Destination) -> Unit, onPin: (Destination) -> Unit
) {
    val palette = LocalDeckPalette.current
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.backgroundTop, palette.backgroundBottom))).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Retour") }
            Text("Bibliothèque GPS", color = palette.text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Button(onClick = onAdd) { Text("+ Ajouter") }
        }
        Text("Les destinations restent ici même quand tu les retires des huit touches.", color = palette.muted, style = MaterialTheme.typography.bodySmall)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
            items(items.sortedBy { it.name.lowercase() }, key = { it.id }) { item ->
                val subtitle = listOf(item.address.takeIf { it.isNotBlank() }, item.abrpLink.takeIf { it.isNotBlank() }?.let { "Lien ABRP enregistré" }).filterNotNull().joinToString(" · ")
                LibraryCard(title = item.name, subtitle = subtitle.ifBlank { item.app.uppercase() }, imagePath = item.imagePath,
                    onEdit = { onEdit(item) }, onAssign = { onAssign(item) }, onPin = { onPin(item) })
            }
        }
    }
}

@Composable
private fun LibraryCard(title: String, subtitle: String, imagePath: String, onEdit: () -> Unit, onAssign: () -> Unit, onPin: () -> Unit) {
    val palette = LocalDeckPalette.current
    val bitmap = remember(imagePath) { if (imagePath.isNotBlank()) runCatching { BitmapFactory.decodeFile(imagePath)?.asImageBitmap() }.getOrNull() else null }
    Card(colors = CardDefaults.cardColors(containerColor = palette.panelRaised), modifier = Modifier.fillMaxWidth().border(1.dp, palette.border.copy(alpha = .75f), RoundedCornerShape(12.dp))) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(62.dp).clip(RoundedCornerShape(12.dp)).background(palette.panel)) {
                if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = palette.text, fontWeight = FontWeight.Bold)
                if (subtitle.isNotBlank()) Text(subtitle, color = palette.muted, maxLines = 2, style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onAssign) { Text("Placer") }
                TextButton(onClick = onPin) { Text("Épingler 1×1") }
                TextButton(onClick = onEdit) { Text("Modifier") }
            }
        }
    }
}

@Composable
private fun AssignmentDialog(
    title: String, emptyLabel: String, entries: List<Pair<String, String>>, currentId: String,
    onPick: (String) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit,
    currentDestination: Destination? = null, onChangeNavigationApp: ((Destination, String) -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (currentDestination != null && onChangeNavigationApp != null) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            Text("Application de guidage", fontWeight = FontWeight.Bold)
                            Text("Ce choix s’applique à cette destination dans tous ses emplacements.", style = MaterialTheme.typography.bodySmall)
                            listOf("maps" to "Google Maps", "waze" to "Waze", "abrp" to "ABRP").forEach { (key, label) ->
                                val enabled = destinationUrl(currentDestination.copy(app = key)) != null
                                TextButton(onClick = { onChangeNavigationApp(currentDestination, key) }, enabled = enabled, modifier = Modifier.testTag("nav-app-$key")) {
                                    Text((if (currentDestination.app == key) "✓  " else "") + label + if (!enabled) " (lien ou adresse manquant)" else "")
                                }
                            }
                            HorizontalDivider()
                            Text("Changer l’emplacement", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                item { TextButton(onClick = { onPick("") }) { Text(emptyLabel) } }
                items(entries) { entry ->
                    TextButton(onClick = { onPick(entry.first) }, modifier = Modifier.fillMaxWidth()) {
                        Text((if (entry.first == currentId) "✓  " else "     ") + entry.second, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onAdd) { Text("+ Créer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } }
    )
}


private fun parseYouTubeShortcut(raw: String): Pair<String, String>? = runCatching {
    val value = raw.trim()
    val uri = Uri.parse(if (value.startsWith("http://", true) || value.startsWith("https://", true)) value else "https://$value")
    val host = uri.host.orEmpty().lowercase()
    val scheme = uri.scheme.orEmpty().lowercase()
    if (scheme !in setOf("http", "https") || !uri.userInfo.isNullOrBlank() ||
        uri.port !in setOf(-1, if (scheme == "https") 443 else 80) ||
        host !in setOf("music.youtube.com", "www.youtube.com", "youtube.com", "m.youtube.com", "youtu.be")) return@runCatching null
    val list = uri.getQueryParameter("list").orEmpty()
    if (!list.matches(Regex("[A-Za-z0-9_-]{10,128}"))) return@runCatching null
    val video = (uri.getQueryParameter("v") ?: if (host == "youtu.be") uri.lastPathSegment else null).orEmpty()
        .takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }.orEmpty()
    list to video
}.getOrNull()

@Composable
private fun MusicEditorDialog(initial: Playlist?, onDismiss: () -> Unit, onSave: (Playlist) -> Unit, onDelete: (Playlist) -> Unit) {
    val context = LocalContext.current
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var audioType by remember(initial?.id) { mutableStateOf(initial?.audioType ?: "youtube") }
    var url by remember(initial?.id) { mutableStateOf(initial?.takeIf { it.audioType == "youtube" }?.let { playlistUrl(it) }.orEmpty()) }
    var imagePath by remember(initial?.id) { mutableStateOf(initial?.imagePath.orEmpty()) }
    var localAudioPath by remember(initial?.id) { mutableStateOf(initial?.localAudioPath.orEmpty()) }
    var playerPackage by remember(initial?.id) { mutableStateOf(initial?.localPlayerPackage.orEmpty()) }
    var playerComponent by remember(initial?.id) { mutableStateOf(initial?.localPlayerComponent.orEmpty()) }
    var localAudioPaths by remember(initial?.id) { mutableStateOf(initial?.localAudioPaths.orEmpty()) }
    val draftId = remember(initial?.id) { initial?.id ?: UUID.randomUUID().toString() }
    var playerOptions by remember { mutableStateOf<List<ExternalPlayer>?>(null) }
    var externalUrl by remember(initial?.id) { mutableStateOf(initial?.externalUrl.orEmpty()) }
    var error by remember { mutableStateOf("") }
    var resolving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { imagePath = saveCoverImage(context, uri) }.onFailure { error = "Impossible de lire cette image." }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            resolving = true
            runCatching { withContext(Dispatchers.IO) { saveAudioFile(context, uri) } }.onSuccess {
                localAudioPath = it; audioType = "local"; error = ""; playerPackage = ""; playerComponent = ""
            }.onFailure { error = "Impossible d'importer ce fichier audio." }
            resolving = false
        }
    }
    val playlistPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            if (localAudioPaths.size + uris.size > MAX_LOCAL_PLAYLIST_TRACKS) {
                error = "Une playlist peut contenir jusqu’à $MAX_LOCAL_PLAYLIST_TRACKS pistes."; return@launch
            }
            resolving = true
            runCatching { withContext(Dispatchers.IO) {
                val added = mutableListOf<String>()
                try { uris.forEach { added.add(saveAudioFile(context, it)) }; added.toList() }
                catch (e: Exception) { added.forEach { File(it).delete() }; throw e }
            } }.onSuccess {
                localAudioPaths = localAudioPaths + it; error = ""; playerPackage = ""; playerComponent = ""
            }.onFailure { error = "Impossible d’importer les fichiers audio. Les anciennes pistes restent intactes." }
            resolving = false
        }
    }
    fun choosePlayer() {
        val draft = Playlist(id = draftId, name = name, audioType = audioType, localAudioPath = localAudioPath, localAudioPaths = localAudioPaths)
        playerOptions = externalAudioPlayers(context, draft)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Ajouter un raccourci audio" else "Modifier le raccourci audio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom du raccourci") }, singleLine = true)
                Text("TYPE DE CONTENU", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                listOf("youtube" to "YouTube Music", "pocketcasts" to "Pocket Casts", "audible" to "Audible", "local" to "Fichier audio local", "local_playlist" to "Playlist locale", "tunein" to "Radio TuneIn").forEach { (key, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = audioType == key, enabled = !resolving, onClick = {
                            if (key != audioType) { playerPackage = ""; playerComponent = ""; if (key == "local_playlist" && localAudioPaths.isEmpty() && localAudioPath.isNotBlank()) localAudioPaths = listOf(localAudioPath) }
                            audioType = key; error = ""
                        })
                        Text(label, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 4.dp))
                    }
                }
                when (audioType) {
                    "youtube" -> {
                        OutlinedTextField(url, { url = it }, label = { Text("Lien YouTube Music") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true, enabled = !resolving)
                        TextButton(enabled = !resolving && url.isNotBlank() && (name.isBlank() || imagePath.isBlank()), onClick = {
                            val parsed = parseYouTubeShortcut(url)
                            if (parsed == null) {
                                error = "Vérifie le lien YouTube Music (playlist ou album)."
                            } else scope.launch {
                                resolving = true
                                error = ""
                                val meta = YouTubeMetadata.fetch(context, parsed.first, needImage = imagePath.isBlank())
                                if (name.isBlank()) name = meta?.first.orEmpty()
                                if (imagePath.isBlank()) imagePath = meta?.second.orEmpty()
                                resolving = false
                                if (name.isBlank() || imagePath.isBlank()) error = "Certaines métadonnées n’ont pas pu être récupérées. Tu peux les compléter manuellement."
                            }
                        }) { Text("Compléter titre et pochette") }
                        Text("Les playlists publiques ou non répertoriées accessibles sans connexion peuvent être complétées automatiquement. Un titre ou une pochette déjà choisi reste intact.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "pocketcasts" -> Text("Ouvre Pocket Casts et lui demande de reprendre sa file en cours. Si Android ou Pocket Casts empêche la reprise, l’application reste ouverte pour la lancer manuellement.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    "audible" -> {
                        Text("Sans lien, Coccinelle ouvrira Audible pour retrouver la lecture en cours. Tu peux aussi coller le lien Audible d'un livre pour ouvrir sa fiche directement.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(externalUrl, { externalUrl = it }, label = { Text("Lien du livre Audible (facultatif)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true)
                    }
                    "local" -> {
                        TextButton(enabled = !resolving, onClick = { audioPicker.launch(arrayOf("audio/*")) }) { Text(if (localAudioPath.isBlank()) "Choisir un fichier audio" else "Remplacer le fichier audio") }
                        Text(localAudioDisplayName(localAudioPath).ifBlank { "Aucun fichier sélectionné" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        Text("Le fichier est copié dans Coccinelle et inclus dans les sauvegardes ZIP.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "local_playlist" -> {
                        TextButton(enabled = !resolving, onClick = { playlistPicker.launch(arrayOf("audio/*")) }, modifier = Modifier.testTag("add-local-tracks")) { Text("+ Ajouter des fichiers audio") }
                        Text("${localAudioPaths.size} piste(s) — lecture dans l’ordre ci-dessous.", fontWeight = FontWeight.SemiBold)
                        localAudioPaths.forEachIndexed { index, path ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${index + 1}. ${localAudioDisplayName(path)}", modifier = Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall)
                                TextButton(enabled = index > 0 && !resolving, onClick = { localAudioPaths = localAudioPaths.toMutableList().apply { add(index - 1, removeAt(index)) } }) { Text("↑") }
                                TextButton(enabled = index < localAudioPaths.lastIndex && !resolving, onClick = { localAudioPaths = localAudioPaths.toMutableList().apply { add(index + 1, removeAt(index)) } }) { Text("↓") }
                                TextButton(enabled = !resolving, onClick = { localAudioPaths = localAudioPaths.filterIndexed { i, _ -> i != index } }) { Text("×") }
                            }
                        }
                        Text("Coccinelle transmet une liste M3U au lecteur choisi. Celui-ci doit accepter les playlists M3U et les fichiers partagés par Android ; teste-le à l’arrêt avant de partir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "tunein" -> {
                        OutlinedTextField(externalUrl, { externalUrl = it }, label = { Text("Lien de la station TuneIn") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                        Text("Depuis TuneIn, utilise Partager sur une station puis colle le lien. Coccinelle ouvrira la station dans TuneIn si compatible, sinon dans le navigateur ; la lecture automatique dépend de TuneIn.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (audioType in setOf("local", "local_playlist")) {
                    Text(if (playerPackage.isBlank()) "Lecteur non choisi" else "Lecteur choisi : ${localPlayerLabel(context, playerPackage)}", fontWeight = FontWeight.SemiBold)
                    TextButton(enabled = !resolving && (if (audioType == "local") localAudioPath.isNotBlank() else localAudioPaths.isNotEmpty()), onClick = ::choosePlayer, modifier = Modifier.testTag("choose-local-player")) { Text(if (playerPackage.isBlank()) "Choisir le lecteur" else "Changer le lecteur") }
                    if (playerPackage.isNotBlank()) TextButton(onClick = { playerPackage = ""; playerComponent = "" }, modifier = Modifier.testTag("reset-local-player")) { Text("Oublier le lecteur") }
                    Text("Le widget ouvrira directement le lecteur sélectionné. Choisis-le avant de prendre la route.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { imagePicker.launch("image/*") }) { Text(if (imagePath.isBlank()) "Choisir une pochette" else "Changer la pochette") }
                    if (imagePath.isNotBlank()) Text("Image enregistrée", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { Button(enabled = !resolving, onClick = {
            if (audioType == "youtube") {
                val parsed = parseYouTubeShortcut(url)
                if (parsed == null) {
                    error = "Vérifie le lien YouTube Music (playlist ou album)."
                } else scope.launch {
                    val (listId, videoId) = parsed
                    resolving = true
                    val meta = if (imagePath.isBlank() || name.isBlank()) YouTubeMetadata.fetch(context, listId, needImage = imagePath.isBlank()) else null
                    if (name.isBlank()) name = meta?.first.orEmpty()
                    if (imagePath.isBlank()) imagePath = meta?.second.orEmpty()
                    val finalName = name.trim()
                    resolving = false
                    if (finalName.isBlank()) {
                        error = "Le titre n'a pas pu être récupéré automatiquement. Saisis un nom pour ce raccourci."
                    } else onSave(Playlist(id = listId, name = finalName, videoId = videoId, imagePath = imagePath,
                        addedAt = initial?.addedAt ?: System.currentTimeMillis(), lastPlayedAt = initial?.lastPlayedAt ?: 0,
                        plays = initial?.plays ?: 0, audioType = "youtube"))
                }
            } else if (name.isBlank()) {
                error = "Donne un nom à ce raccourci."
            } else if (audioType == "local" && localAudioPath.isBlank()) {
                error = "Choisis un fichier audio."
            } else if (audioType == "local_playlist" && localAudioPaths.isEmpty()) {
                error = "Ajoute au moins un fichier audio à la playlist."
            } else if (audioType == "tunein" && tuneInStationUrl(externalUrl) == null) {
                error = "Colle un lien de station TuneIn (tunein.com/radio/… ou tun.in/…)."
            } else if (audioType == "audible" && externalUrl.isNotBlank() && !isAudibleUrl(externalUrl)) {
                error = "Colle un lien provenant d'Audible (audible.fr, audible.com, etc.)."
            } else {
                onSave(Playlist(id = draftId, name = name.trim(),
                    imagePath = imagePath, addedAt = initial?.addedAt ?: System.currentTimeMillis(),
                    lastPlayedAt = initial?.lastPlayedAt ?: 0, plays = initial?.plays ?: 0,
                    audioType = audioType, localAudioPath = if (audioType == "local") localAudioPath else "",
                    externalUrl = if (audioType in setOf("audible", "tunein")) externalUrl.trim() else "",
                    localPlayerPackage = if (audioType in setOf("local", "local_playlist")) playerPackage else "",
                    localPlayerComponent = if (audioType in setOf("local", "local_playlist")) playerComponent else "",
                    localAudioPaths = if (audioType == "local_playlist") localAudioPaths else emptyList()))
            }
        }) { Text(if (resolving) "Recherche…" else "Enregistrer") } },
        dismissButton = {
            Row {
                if (initial != null) TextButton(onClick = { onDelete(initial) }) { Text("Supprimer") }
                TextButton(onClick = onDismiss) { Text("Annuler") }
            }
        }
    )
    playerOptions?.let { options ->
        AlertDialog(onDismissRequest = { playerOptions = null }, title = { Text("Choisir le lecteur externe") }, text = {
            if (options.isEmpty()) Text("Aucun lecteur compatible n’a été trouvé pour ce format. Installe ou configure un lecteur qui le prend en charge.")
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(options) { option ->
                    TextButton(onClick = {
                        playerPackage = option.component.packageName; playerComponent = option.component.flattenToString(); playerOptions = null
                    }, modifier = Modifier.fillMaxWidth().testTag("player-option-${option.component.packageName}")) { Text(option.label + if (playerComponent == option.component.flattenToString()) " ✓" else "") }
                }
            }
        }, confirmButton = { TextButton(onClick = { playerOptions = null }) { Text("Fermer") } })
    }
}

private fun saveAudioFile(context: Context, uri: Uri): String {
    val directory = File(context.filesDir, "audio").apply { mkdirs() }
    val displayName = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull().orEmpty().ifBlank { "audio-" + UUID.randomUUID() }
    val suffix = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(context.contentResolver.getType(uri).orEmpty()).orEmpty()
    val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(100).let {
        if (!it.contains('.') && suffix.isNotBlank()) "$it.$suffix" else it
    }
    val target = File(directory, UUID.randomUUID().toString() + "-" + safeName)
    try {
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Fichier illisible" }
            target.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        require(target.length() > 0) { "Fichier vide" }
        return target.absolutePath
    } catch (error: Exception) { target.delete(); throw error }
}

@Composable
private fun ImprovementNotebookDialog(text: String, onChange: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val consolidated = "Coccinelle — idées d’amélioration\n\n$text"
    val canSendText = consolidated.length <= 100_000
    val exportText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            runCatching {
                val output = requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Fichier inaccessible." }
                output.use { it.write(consolidated.toByteArray(Charsets.UTF_8)) }
            }.onSuccess { Toast.makeText(context, "Carnet exporté. Les notes sont conservées.", Toast.LENGTH_SHORT).show() }
             .onFailure { Toast.makeText(context, "Impossible d’exporter le carnet.", Toast.LENGTH_LONG).show() }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Carnet d’améliorations") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text("Note tes idées au fil de l’utilisation. Elles restent sur cet appareil, sont sauvegardées automatiquement et ne sont envoyées que si tu choisis de les partager.")
                OutlinedTextField(
                    value = text,
                    onValueChange = onChange,
                    label = { Text("Mes notes") },
                    placeholder = { Text("Une idée, un détail à améliorer, un bug…") },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth().testTag("improvement-notebook-text")
                )
                Text("Le partage, la copie et l’export ne vident jamais le carnet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!canSendText) Text("Carnet volumineux : utilise l’export texte pour le transmettre en entier.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = text.isNotBlank() && canSendText, onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Idées Coccinelle", consolidated))
                        Toast.makeText(context, "Carnet copié.", Toast.LENGTH_SHORT).show()
                    }) { Text("Copier") }
                    TextButton(enabled = text.isNotBlank() && canSendText, onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Idées Coccinelle")
                                putExtra(Intent.EXTRA_TEXT, consolidated)
                            }
                            context.startActivity(Intent.createChooser(intent, "Partager le carnet"))
                        }.onFailure { Toast.makeText(context, "Aucune application de partage disponible.", Toast.LENGTH_LONG).show() }
                    }) { Text("Partager") }
                    TextButton(enabled = text.isNotBlank(), onClick = { exportText.launch("coccinelle-idees.txt") }) { Text("Exporter") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } }
    )
}

@Composable
private fun DestinationEditorDialog(initial: Destination?, onDismiss: () -> Unit, onSave: (Destination) -> Unit, onDelete: (Destination) -> Unit) {
    val context = LocalContext.current
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var app by remember(initial?.id) { mutableStateOf(initial?.app ?: "maps") }
    var address by remember(initial?.id) { mutableStateOf(initial?.address.orEmpty()) }
    var abrpLink by remember(initial?.id) { mutableStateOf(initial?.abrpLink.orEmpty()) }
    var imagePath by remember(initial?.id) { mutableStateOf(initial?.imagePath.orEmpty()) }
    var error by remember { mutableStateOf("") }
    var confirmDelete by remember(initial?.id) { mutableStateOf(false) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { imagePath = saveCoverImage(context, uri) }.onFailure { error = "Impossible de lire cette image." }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Nouvelle destination" else "Modifier la destination") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true)
                Text("APPLICATION DE GUIDAGE", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                listOf("maps" to "Google Maps", "waze" to "Waze", "abrp" to "ABRP").forEach { (key, label) ->
                    val selected = app == key
                    Surface(onClick = { app = key }, shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .72f) else MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected, onClick = { app = key })
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(label, fontWeight = FontWeight.SemiBold)
                                Text(when (key) { "maps" -> "Itinéraire avec Google Maps"; "waze" -> "Navigation avec Waze"; else -> "Planification du trajet ABRP" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (app == "abrp") {
                    OutlinedTextField(abrpLink, { abrpLink = it }, label = { Text("Lien de trajet ABRP") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(address, { address = it }, label = { Text("Adresse (facultative, conservée)") }, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(address, { address = it }, label = { Text("Adresse ou coordonnées") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(abrpLink, { abrpLink = it }, label = { Text("Lien ABRP (facultatif, conservé)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                }
                Text("Changer d'application ne supprime ni l'adresse ni le lien ABRP.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { imagePicker.launch("image/*") }) { Text(if (imagePath.isBlank()) "Choisir une image" else "Changer l'image") }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = {
            if (name.isBlank()) error = "Donne un nom à cette destination."
            else if (address.isBlank() && abrpLink.isBlank()) error = "Ajoute au moins une adresse ou un lien ABRP."
            else onSave((initial ?: Destination()).copy(name = name.trim(), app = app, address = address.trim(), abrpLink = abrpLink.trim(), imagePath = imagePath))
        }) { Text("Enregistrer") } },
        dismissButton = {
            Row {
                if (initial != null) TextButton(onClick = { confirmDelete = true }) { Text("Supprimer de la bibliothèque") }
                TextButton(onClick = onDismiss) { Text("Annuler") }
            }
        }
    )
    if (confirmDelete && initial != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Supprimer cette adresse ?") },
            text = { Text("Cette adresse sera supprimée de la bibliothèque et retirée de toutes les touches qui l’utilisent. Pour libérer seulement une touche, fais un appui long dessus puis choisis « Emplacement vide ».") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(initial) }) { Text("Supprimer définitivement") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuler") } }
        )
    }
}

@Composable
private fun SlotChoiceDialog(title: String, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                (1..8).chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { number ->
                            OutlinedButton(onClick = { onChoose(number) }, modifier = Modifier.weight(1f)) { Text("Touche $number") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}

private fun saveCoverImage(context: Context, uri: Uri): String {
    val source = context.contentResolver.openInputStream(uri).use { input ->
        requireNotNull(input) { "No image stream" }
        BitmapFactory.decodeStream(input)
    } ?: error("Invalid image")
    val side = minOf(source.width, source.height)
    val x = (source.width - side) / 2
    val y = (source.height - side) / 2
    val square = Bitmap.createBitmap(source, x, y, side, side)
    val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
    val directory = File(context.filesDir, "covers").apply { mkdirs() }
    val file = File(directory, "${UUID.randomUUID()}.jpg")
    FileOutputStream(file).use { output -> scaled.compress(Bitmap.CompressFormat.JPEG, 88, output) }
    if (square !== source) square.recycle()
    if (scaled !== square) scaled.recycle()
    source.recycle()
    return file.absolutePath
}

