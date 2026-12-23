package fr.deckandroid.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Clipped by the tile's parent. Cached, non-interactive optical layers, drawn below the labels. */
internal fun Modifier.glassTileOverlay() = drawWithCache {
    val w = size.width; val h = size.height
    val rim = 1.6.dp.toPx()
    val bend = Path().apply {
        moveTo(0f,0f); lineTo(w,0f); lineTo(w,h*.19f)
        cubicTo(w*.68f,h*.14f,w*.34f,h*.42f,0f,h*.49f); close()
    }
    val curvedLight = Brush.verticalGradient(0f to Color.White.copy(alpha=.30f), .45f to Color.White.copy(alpha=.12f), 1f to Color.White.copy(alpha=.025f), endY=h*.50f)
    val dome = Brush.verticalGradient(0f to Color.White.copy(alpha=.14f), .23f to Color.Transparent, .63f to Color.Transparent, 1f to Color.Black.copy(alpha=.16f))
    val textScrim = Brush.verticalGradient(0f to Color.Transparent, .47f to Color.Transparent, .80f to Color.Black.copy(alpha=.24f), 1f to Color.Black.copy(alpha=.64f))
    val edge = Brush.verticalGradient(0f to Color.White.copy(alpha=.57f), .16f to Color.White.copy(alpha=.24f), .55f to Color.White.copy(alpha=.08f), 1f to Color.Black.copy(alpha=.54f))
    onDrawBehind {
        drawRect(dome); drawPath(bend, curvedLight); drawRect(textScrim)
        if (w > rim && h > rim) drawRoundRect(edge, topLeft=Offset(rim/2,rim/2), size=Size(w-rim,h-rim), cornerRadius=CornerRadius(15.dp.toPx()-rim/2), style=Stroke(rim))
    }
}
