package fr.deckandroid.app

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.glance.layout.ContentScale

class DeckWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DeckWidget()
}

class NavWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NavDeckWidget()
}

/** Eight album tiles. Assigned tiles open the music link directly, not the Coccinelle launcher. */
class DeckWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val playlists = DeckData.playlists(context).associateBy { it.id }
        val slots = DeckData.musicSlots(context)
        val tiles = slots.map { slot ->
            val playlist = playlists[slot.playlistId]
            val bitmap = playlist?.imagePath?.takeIf { it.isNotBlank() }?.let {
                runCatching { loadWidgetThumbnail(it) }.getOrNull()
            }
            val intent = if (playlist != null) {
                Intent(Intent.ACTION_VIEW, Uri.parse(playlistUrl(playlist))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            Triple(playlist?.name ?: "Ajouter", bitmap, intent)
        }
        provideContent {
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF10172D))).padding(6.dp)) {
                Text("COCCINELLE  ·  MUSIQUE", style = TextStyle(color = ColorProvider(Color(0xFFEAF0FF))))
                Spacer(GlanceModifier.height(4.dp))
                for (row in 0..3) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        for (col in 0..1) {
                            val index = row * 2 + col
                            val (label, bitmap, intent) = tiles[index]
                            Box(
                                GlanceModifier.defaultWeight().fillMaxHeight().padding(3.dp)
                                    .background(ColorProvider(Color(0xFF293F86)))
                                    .clickable(actionStartActivity(intent)),
                                contentAlignment = Alignment.BottomStart
                            ) {
                                if (bitmap != null) Image(
                                    provider = ImageProvider(bitmap),
                                    contentDescription = label,
                                    modifier = GlanceModifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                                Box(GlanceModifier.fillMaxWidth().background(ColorProvider(Color(0xAA080D20))).padding(5.dp)) {
                                    Text(label, maxLines = 2, style = TextStyle(color = ColorProvider(Color.White)))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Eight destination tiles. Assigned tiles launch Maps, Waze or ABRP directly. */
class NavDeckWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val destinations = DeckData.destinations(context).associateBy { it.id }
        val slots = DeckData.navSlots(context)
        val tiles = slots.map { slot ->
            val destination = destinations[slot.destinationId]
            val bitmap = destination?.imagePath?.takeIf { it.isNotBlank() }?.let {
                runCatching { BitmapFactory.decodeFile(it) }.getOrNull()
            }
            val url = destination?.let { destinationUrl(it) }
            val intent = if (!url.isNullOrBlank()) {
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            Triple(destination?.name ?: "Ajouter", bitmap, intent)
        }
        provideContent {
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF1B172B))).padding(6.dp)) {
                Text("COCCINELLE  ·  NAVIGATION", style = TextStyle(color = ColorProvider(Color(0xFFE9DDFF))))
                Spacer(GlanceModifier.height(4.dp))
                for (row in 0..3) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        for (col in 0..1) {
                            val index = row * 2 + col
                            val (label, bitmap, intent) = tiles[index]
                            Box(
                                GlanceModifier.defaultWeight().fillMaxHeight().padding(3.dp)
                                    .background(ColorProvider(Color(0xFF573584)))
                                    .clickable(actionStartActivity(intent)),
                                contentAlignment = Alignment.BottomStart
                            ) {
                                if (bitmap != null) Image(
                                    provider = ImageProvider(bitmap),
                                    contentDescription = label,
                                    modifier = GlanceModifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                                Box(GlanceModifier.fillMaxWidth().background(ColorProvider(Color(0xAA080D20))).padding(5.dp)) {
                                    Text(label, maxLines = 2, style = TextStyle(color = ColorProvider(Color.White)))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun loadWidgetThumbnail(path: String): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 128).coerceAtLeast(1)
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(path, options)
}
