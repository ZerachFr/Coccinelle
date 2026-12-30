package fr.deckandroid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** clipped by the parent tile and drawn beneath its labels; only standard gradient primitives. */
@Composable
internal fun GlassTileOverlay() {
    val dome = remember { Brush.verticalGradient(0f to Color.White.copy(alpha=.20f), .22f to Color.White.copy(alpha=.04f), .60f to Color.Transparent, 1f to Color.Black.copy(alpha=.14f)) }
    val shine = remember { Brush.linearGradient(0f to Color.White.copy(alpha=.22f), .18f to Color.White.copy(alpha=.12f), .38f to Color.White.copy(alpha=.025f), .52f to Color.Transparent, 1f to Color.Transparent) }
    val scrim = remember { Brush.verticalGradient(0f to Color.Transparent, .47f to Color.Transparent, .80f to Color.Black.copy(alpha=.24f), 1f to Color.Black.copy(alpha=.64f)) }
    val upper = remember { Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha=.68f), Color.White.copy(alpha=.35f), Color.Transparent)) }
    val lower = remember { Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha=.62f), Color.Transparent)) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(dome))
        Box(Modifier.fillMaxSize().background(shine))
        Box(Modifier.fillMaxSize().background(scrim))
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth(.90f).height(2.dp).background(upper))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(.90f).height(2.dp).background(lower))
    }
}
