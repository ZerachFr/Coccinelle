package fr.deckandroid.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.cornerRadius
import androidx.glance.layout.*
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

class DeckWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DeckWidget()
}

class NavWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NavDeckWidget()
}

class DeckWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        DeckData.seedIfEmpty(context)
        val playlists = DeckData.playlists(context).associateBy { it.id }
        val slots = DeckData.musicSlots(context)
        provideContent {
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF10172D))).padding(7.dp)) {
                Text("COCCINELLE  ·  MUSIQUE", style = TextStyle(color = ColorProvider(Color(0xFFEAF0FF))))
                Spacer(GlanceModifier.height(5.dp))
                for (row in 0..3) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight(), horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
                        for (col in 0..1) {
                            val slot = slots[row * 2 + col]
                            val playlist = playlists[slot.playlistId]
                            val label = playlist?.name ?: "Disque ${slot.index}  +"
                            val intent = if (playlist != null) Intent(Intent.ACTION_VIEW, Uri.parse(playlistUrl(playlist))) else Intent(context, MainActivity::class.java)
                            Box(
                                GlanceModifier.defaultWeight().fillMaxHeight().padding(3.dp)
                                    .background(ColorProvider(Color(0xFF293F86))).cornerRadius(12.dp)
                                    .clickable(actionStartActivity(intent)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${slot.index}  $label", style = TextStyle(color = ColorProvider(Color.White)))
                            }
                        }
                    }
                }
            }
        }
    }
}

class NavDeckWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        DeckData.seedIfEmpty(context)
        val destinations = DeckData.destinations(context).associateBy { it.id }
        val slots = DeckData.navSlots(context)
        provideContent {
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF241044))).padding(7.dp)) {
                Text("COCCINELLE  ·  NAVIGATION", style = TextStyle(color = ColorProvider(Color(0xFFE9DDFF))))
                Spacer(GlanceModifier.height(5.dp))
                for (row in 0..3) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight(), horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
                        for (col in 0..1) {
                            val slot = slots[row * 2 + col]
                            val destination = destinations[slot.destinationId]
                            val label = destination?.name ?: "Destination ${slot.index}  +"
                            val url = destination?.let { destinationUrl(it) }
                            val intent = if (!url.isNullOrBlank()) Intent(Intent.ACTION_VIEW, Uri.parse(url)) else Intent(context, MainActivity::class.java)
                            Box(
                                GlanceModifier.defaultWeight().fillMaxHeight().padding(3.dp)
                                    .background(ColorProvider(Color(0xFF573584))).cornerRadius(12.dp)
                                    .clickable(actionStartActivity(intent)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${slot.index}  $label", style = TextStyle(color = ColorProvider(Color.White)))
                            }
                        }
                    }
                }
            }
        }
    }
}
