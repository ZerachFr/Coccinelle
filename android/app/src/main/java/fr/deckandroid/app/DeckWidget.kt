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
    val compact = available.width < 180.dp || available.height < 150.dp
    if (compact) {
        val (label, bitmap, target) = compactTile
        WidgetTile(
            modifier = GlanceModifier.fillMaxSize(),
            label = if (label.length > 7) label.take(7) + "…" else label,
            compact = true,
            bitmap = bitmap,
            background = background,
            action = target?.let { externalAction(it) }
                ?: actionStartActivity(Intent(context, MainActivity::class.java))
        )
    } else {
        val horizontalPadding = 7.dp
        val columns = if (available.width < 170.dp) 1 else 2
        val showTitle = available.height >= 170.dp
        val headerHeight = if (showTitle) 27.dp else 0.dp
        val usableHeight = (available.height - headerHeight - 19.dp).coerceAtLeast(48.dp)
        val rowsThatFit = (usableHeight / 52.dp).toInt().coerceAtLeast(1)
        val visibleCount = (rowsThatFit * columns).coerceAtMost(tiles.size)
        val visibleTiles = tiles.take(visibleCount)
        val rows = (visibleTiles.size + columns - 1) / columns
        val rowHeight = usableHeight / rows.coerceAtLeast(1)
        val tileHeight = (rowHeight - 6.dp).coerceAtLeast(24.dp)
        val innerWidth = available.width - horizontalPadding * 2
        val tileWidth = ((innerWidth / columns) - 6.dp).coerceAtLeast(24.dp)

        Column(
            GlanceModifier.fillMaxSize()
                .background(ColorProvider(Color(0xFF17191F)))
                .padding(horizontal = horizontalPadding, vertical = 7.dp)
        ) {
            if (showTitle) {
                Text(title, style = TextStyle(color = ColorProvider(Color(0xFFFF9A83))))
                Spacer(GlanceModifier.height(5.dp))
            }
            for (row in 0 until rows) {
                Row(GlanceModifier.fillMaxWidth().height(rowHeight)) {
                    for (col in 0 until columns) {
                        val index = row * columns + col
                        if (index < visibleTiles.size) {
                            val (label, bitmap, target) = visibleTiles[index]
                            WidgetTile(
                                modifier = GlanceModifier.width(tileWidth).height(tileHeight).padding(3.dp),
                                label = label,
                                compact = false,
                                bitmap = bitmap,
                                background = background,
                                action = target?.let { externalAction(it) }
                                    ?: actionStartActivity(Intent(context, MainActivity::class.java))
                            )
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
