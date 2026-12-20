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
        val palette = DeckThemes.get(DeckData.theme(context))
        val playlists = DeckData.playlists(context).associateBy { it.id }
        val slots = DeckData.musicSlots(context)
        val tiles = slots.map { slot ->
            val playlist = playlists[slot.playlistId]
            val bitmap = playlist?.imagePath?.takeIf { it.isNotBlank() }?.let(::loadWidgetThumbnail)
            Triple(playlist?.name ?: "Ajouter", bitmap, playlist?.takeIf { it.audioType == "youtube" }?.let { playlistUrl(it) })
        }
        val pinned = playlists[DeckData.pinnedMusicWidget(context)]
            ?: slots.firstNotNullOfOrNull { playlists[it.playlistId] }
        val compactTile = pinned?.let { Triple(it.name, it.imagePath.takeIf { path -> path.isNotBlank() }?.let(::loadWidgetThumbnail), it.takeIf { it.audioType == "youtube" }?.let { playlistUrl(it) }) }
            ?: Triple("Choisir une playlist", null, null)
        provideContent {
            AdaptiveWidgetGrid(
                title = "COCCINELLE / MUSIQUE",
                tiles = tiles,
                compactTile = compactTile,
                background = palette.musicTile,
                pageBackground = palette.backgroundTop,
                accent = palette.accent,
                context = context
            )
        }
    }
}

/** Eight destination tiles. Tapping a populated tile opens the selected navigation app directly. */
class NavDeckWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val palette = DeckThemes.get(DeckData.theme(context))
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
                background = palette.navigationTile,
                pageBackground = palette.backgroundTop,
                accent = palette.accentSecondary,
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
    pageBackground: Color,
    accent: Color,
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
        // Do not calculate tile dimensions from LocalSize: with SizeMode.Exact
        // some launchers select a RemoteViews variant whose estimated size does
        // not match the widget's visible bounds. Weighted rows/cells let the
        // host distribute the actual available space.
        val showTitle = available.height >= 170.dp
        val titleHeight = if (showTitle) 24.dp else 0.dp
        val contentHeight = (available.height - titleHeight).coerceAtLeast(1.dp)

        // A tall widget is the 2 x 4 portrait layout; a wide, short widget is
        // 4 x 2 landscape. Avoid a near-square aspect-ratio test: Honor's
        // estimated Exact size can be almost square even in a portrait frame.
        val (columns, rowCount) = when {
            contentHeight >= 300.dp -> 2 to 4
            available.width >= 300.dp -> 4 to 2
            else -> 2 to 4
        }
        val visibleTiles = tiles.take(columns * rowCount)
        val rows = visibleTiles.chunked(columns)

        Column(
            GlanceModifier.fillMaxSize()
                .background(ColorProvider(pageBackground))
                .padding(6.dp)
        ) {
            if (showTitle) {
                Text(
                    title,
                    style = TextStyle(
                        color = ColorProvider(accent),
                        fontSize = 12.sp
                    )
                )
                Spacer(GlanceModifier.height(4.dp))
            }
            rows.forEach { rowTiles ->
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    rowTiles.forEach { (label, bitmap, target) ->
                        WidgetTile(
                            modifier = GlanceModifier.defaultWeight()
                                .fillMaxHeight()
                                .padding(3.dp),
                            label = label,
                            compact = false,
                            bitmap = bitmap,
                            background = background,
                            action = target?.let { externalAction(it) }
                                ?: actionStartActivity(Intent(context, MainActivity::class.java))
                        )
                    }
                    repeat(columns - rowTiles.size) {
                        Spacer(GlanceModifier.defaultWeight().fillMaxHeight())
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
                Text("✦", style = TextStyle(color = ColorProvider(background.copy(alpha = .92f))))
            }
        }
        Box(GlanceModifier.fillMaxWidth().background(ColorProvider(Color(0xCC111318))).padding(horizontal = if (compact) 2.dp else 3.dp, vertical = if (compact) 1.dp else 3.dp)) {
            Text(label, maxLines = if (compact) 1 else 2, style = TextStyle(color = ColorProvider(Color.White), fontSize = if (compact) 10.sp else 11.sp, textAlign = androidx.glance.text.TextAlign.Center))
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
