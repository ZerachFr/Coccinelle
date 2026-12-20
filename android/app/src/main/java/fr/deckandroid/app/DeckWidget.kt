package fr.deckandroid.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.layout.padding
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.glance.layout.ContentScale
import java.io.File

class DeckWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DeckWidget()
}

class NavWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NavDeckWidget()
}

/** Eight album tiles. Tapping a populated tile starts YouTube Music via an Android activity PendingIntent. */
class DeckWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val playlists = DeckData.playlists(context).associateBy { it.id }
        val slots = DeckData.musicSlots(context)
        val tiles = slots.map { slot ->
            val playlist = playlists[slot.playlistId]
            val bitmap = playlist?.imagePath?.takeIf { it.isNotBlank() }?.let(::loadWidgetThumbnail)
            Triple(playlist?.name ?: "Ajouter", bitmap, playlist?.let { playlistUrl(it) })
        }
        val pinned = playlists[DeckData.pinnedMusicWidget(context)]
            ?: slots.firstNotNullOfOrNull { playlists[it.playlistId] }
        val compactTile = pinned?.let { Triple(it.name, it.imagePath.takeIf { path -> path.isNotBlank() }?.let(::loadWidgetThumbnail), playlistUrl(it)) }
            ?: Triple("Choisir une playlist", null, null)
        provideContent {
            AdaptiveWidgetGrid(
                title = "COCCINELLE / MUSIQUE",
                tiles = tiles,
                compactTile = compactTile,
                background = Color(0xFF35404A),
                context = context
            )
        }
    }
}

/** Eight destination tiles. Tapping a populated tile opens the selected navigation app directly. */
class NavDeckWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val destinations = DeckData.destinations(context).associateBy { it.id }
        val slots = DeckData.navSlots(context)
        val tiles = slots.map { slot ->
            val destination = destinations[slot.destinationId]
            val bitmap = destination?.imagePath?.takeIf { it.isNotBlank() }?.let(::loadWidgetThumbnail)
            Triple(destination?.name ?: "Ajouter", bitmap, destination?.let { destinationUrl(it) })
        }
        val pinned = destinations[DeckData.pinnedNavWidget(context)]
            ?: slots.firstNotNullOfOrNull { destinations[it.destinationId] }
        val compactTile = pinned?.let { Triple(it.name, it.imagePath.takeIf { path -> path.isNotBlank() }?.let(::loadWidgetThumbnail), destinationUrl(it)) }
            ?: Triple("Choisir une destination", null, null)
        provideContent {
            AdaptiveWidgetGrid(
                title = "COCCINELLE / NAVIGATION",
                tiles = tiles,
                compactTile = compactTile,
                background = Color(0xFF51404A),
                context = context
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun AdaptiveWidgetGrid(
    title: String,
    tiles: List<Triple<String, Bitmap?, String?>>,
    compactTile: Triple<String, Bitmap?, String?>,
    background: Color,
    context: Context
) {
    val available = LocalSize.current
    val compact = available.width < 120.dp || available.height < 120.dp

    if (compact) {
        val (label, bitmap, target) = compactTile
        WidgetTile(
            modifier = GlanceModifier.fillMaxSize(),
            label = label,
            compact = true,
            bitmap = bitmap,
            background = background,
            action = target?.let { externalAction(it) }
                ?: actionStartActivity(Intent(context, MainActivity::class.java))
        )
    } else {
        val showTitle = available.height >= 170.dp
        val titleHeight = if (showTitle) 24.dp else 0.dp
        // LocalSize is the Glance content size, but some launchers add their own
        // host insets around RemoteViews. Keep a conservative horizontal safety area.
        val outerPadding = 6.dp
        val hostHorizontalInset = 24.dp
        val gap = 6.dp
        val usableWidth = (
            available.width - outerPadding * 2 - hostHorizontalInset * 2
        ).coerceAtLeast(1.dp)
        val usableHeight = (
            available.height - titleHeight - outerPadding * 2
        ).coerceAtLeast(1.dp)

        // Pick the grid shape that gives all eight slots the largest possible square size.
        // This naturally prefers 2x4 on portrait widgets, 4x2 on landscape widgets,
        // and 3x3 when the widget is close to square.
        val candidates = listOf(2 to 4, 3 to 3, 4 to 2)
        val layout = candidates.maxByOrNull { (columns, rows) ->
            minOf(
                (usableWidth - gap * (columns - 1)) / columns,
                (usableHeight - gap * (rows - 1)) / rows
            )
        } ?: (2 to 4)
        val columns = layout.first
        val rowCount = layout.second
        val tileSize = minOf(
            (usableWidth - gap * (columns - 1)) / columns,
            (usableHeight - gap * (rowCount - 1)) / rowCount
        ).coerceAtLeast(1.dp)
        val gridWidth = tileSize * columns + gap * (columns - 1)
        val gridHeight = tileSize * rowCount + gap * (rowCount - 1)
        val gridTiles = tiles.take(8)

        Column(
            GlanceModifier.fillMaxSize()
                .background(ColorProvider(Color(0xFF17191F)))
                .padding(outerPadding)
        ) {
            if (showTitle) {
                Text(
                    title,
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFFF9A83)),
                        fontSize = 12.sp
                    )
                )
            }
            Box(
                GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    GlanceModifier.width(gridWidth).height(gridHeight)
                ) {
                    repeat(rowCount) { rowIndex ->
                        if (rowIndex > 0) Spacer(GlanceModifier.height(gap))
                        Row(GlanceModifier.width(gridWidth).height(tileSize)) {
                            repeat(columns) { columnIndex ->
                                if (columnIndex > 0) Spacer(GlanceModifier.width(gap))
                                val tileIndex = rowIndex * columns + columnIndex
                                val tile = gridTiles.getOrNull(tileIndex)
                                if (tile != null) {
                                    val (label, bitmap, target) = tile
                                    WidgetTile(
                                        modifier = GlanceModifier.width(tileSize).height(tileSize),
                                        label = label,
                                        compact = false,
                                        bitmap = bitmap,
                                        background = background,
                                        action = target?.let { externalAction(it) }
                                            ?: actionStartActivity(Intent(context, MainActivity::class.java))
                                    )
                                } else {
                                    Spacer(GlanceModifier.width(tileSize).height(tileSize))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun WidgetTile(modifier: GlanceModifier, label: String, compact: Boolean, bitmap: Bitmap?, background: Color, action: androidx.glance.action.Action) {
    Box(
        modifier
            .background(ColorProvider(background))
            .clickable(action),
        contentAlignment = Alignment.BottomStart
    ) {
        if (bitmap != null) {
            Image(
                provider = ImageProvider(bitmap),
                contentDescription = label,
                modifier = GlanceModifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(GlanceModifier.fillMaxSize().background(ColorProvider(background)), contentAlignment = Alignment.Center) {
                Text("✦", style = TextStyle(color = ColorProvider(Color(0xFFFFC5B5))))
            }
        }
        Box(GlanceModifier.fillMaxWidth().background(ColorProvider(Color(0xCC111318))).padding(horizontal = if (compact) 2.dp else 6.dp, vertical = if (compact) 1.dp else 5.dp)) {
            Text(label, maxLines = if (compact) 1 else 2, style = TextStyle(color = ColorProvider(Color.White), fontSize = if (compact) 10.sp else 14.sp))
        }
    }
}

private fun externalAction(raw: String): androidx.glance.action.Action {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return actionStartActivity(intent)
}

/** Read small square thumbnails to keep the RemoteViews payload safely below Android's bitmap limit. */
private fun loadWidgetThumbnail(path: String): Bitmap? = runCatching {
    val file = File(path)
    if (!file.isFile || !file.canRead()) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 112).coerceAtLeast(1)
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    BitmapFactory.decodeFile(file.absolutePath, options)
}.getOrNull()
