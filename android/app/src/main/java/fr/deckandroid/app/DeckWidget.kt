package fr.deckandroid.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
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
    override val sizeMode = SizeMode.Responsive(setOf(
        DpSize(180.dp, 240.dp),
        DpSize(250.dp, 300.dp),
        DpSize(300.dp, 400.dp)
    ))
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val playlists = DeckData.playlists(context).associateBy { it.id }
        val slots = DeckData.musicSlots(context)
        val tiles = slots.map { slot ->
            val playlist = playlists[slot.playlistId]
            val bitmap = playlist?.imagePath?.takeIf { it.isNotBlank() }?.let(::loadWidgetThumbnail)
            Triple(playlist?.name ?: "Ajouter", bitmap, playlist?.let { playlistUrl(it) })
        }
        provideContent {
            val available = LocalSize.current
            val tileWidth = ((available.width - 20.dp) / 2).coerceAtLeast(72.dp)
            val tileHeight = ((available.height - 48.dp) / 4).coerceAtLeast(44.dp)
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF17191F))).padding(7.dp)) {
                Text("COCCINELLE  /  MUSIQUE", style = TextStyle(color = ColorProvider(Color(0xFFFF9A83))))
                Spacer(GlanceModifier.height(5.dp))
                for (row in 0..3) {
                    Row(GlanceModifier.fillMaxWidth().height(tileHeight)) {
                        for (col in 0..1) {
                            val index = row * 2 + col
                            val (label, bitmap, target) = tiles[index]
                            WidgetTile(
                                modifier = GlanceModifier.width(tileWidth).height(tileHeight).padding(3.dp),
                                label = label,
                                bitmap = bitmap,
                                background = Color(0xFF35404A),
                                action = target?.let { externalAction(it) } ?: actionStartActivity(Intent(context, MainActivity::class.java))
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Eight destination tiles. Tapping a populated tile opens the selected navigation app directly. */
class NavDeckWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(
        DpSize(180.dp, 240.dp),
        DpSize(250.dp, 300.dp),
        DpSize(300.dp, 400.dp)
    ))
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val destinations = DeckData.destinations(context).associateBy { it.id }
        val slots = DeckData.navSlots(context)
        val tiles = slots.map { slot ->
            val destination = destinations[slot.destinationId]
            val bitmap = destination?.imagePath?.takeIf { it.isNotBlank() }?.let(::loadWidgetThumbnail)
            Triple(destination?.name ?: "Ajouter", bitmap, destination?.let { destinationUrl(it) })
        }
        provideContent {
            val available = LocalSize.current
            val tileWidth = ((available.width - 20.dp) / 2).coerceAtLeast(72.dp)
            val tileHeight = ((available.height - 48.dp) / 4).coerceAtLeast(44.dp)
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF17191F))).padding(7.dp)) {
                Text("COCCINELLE  /  NAVIGATION", style = TextStyle(color = ColorProvider(Color(0xFFFF9A83))))
                Spacer(GlanceModifier.height(5.dp))
                for (row in 0..3) {
                    Row(GlanceModifier.fillMaxWidth().height(tileHeight)) {
                        for (col in 0..1) {
                            val index = row * 2 + col
                            val (label, bitmap, target) = tiles[index]
                            WidgetTile(
                                modifier = GlanceModifier.width(tileWidth).height(tileHeight).padding(3.dp),
                                label = label,
                                bitmap = bitmap,
                                background = Color(0xFF51404A),
                                action = target?.let { externalAction(it) } ?: actionStartActivity(Intent(context, MainActivity::class.java))
                            )
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun WidgetTile(modifier: GlanceModifier, label: String, bitmap: Bitmap?, background: Color, action: androidx.glance.action.Action) {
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
        Box(GlanceModifier.fillMaxWidth().background(ColorProvider(Color(0xCC111318))).padding(horizontal = 6.dp, vertical = 5.dp)) {
            Text(label, maxLines = 2, style = TextStyle(color = ColorProvider(Color.White)))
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
