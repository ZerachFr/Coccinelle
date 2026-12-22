package fr.deckandroid.app

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

data class DeckPalette(
    val id: String,
    val name: String,
    val description: String,
    val backgroundTop: Color,
    val backgroundMiddle: Color,
    val backgroundBottom: Color,
    val panel: Color,
    val panelRaised: Color,
    val accent: Color,
    val accentSecondary: Color,
    val accentTertiary: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val musicTile: Color,
    val navigationTile: Color
)

object DeckThemes {
    val all = listOf(
        DeckPalette(
            id = "neon_drive",
            name = "NEON DRIVE",
            description = "Bleu électrique, violet et anthracite",
            backgroundTop = Color(0xFF080F1D),
            backgroundMiddle = Color(0xFF142342),
            backgroundBottom = Color(0xFF080F1D),
            panel = Color(0xFF111C2C),
            panelRaised = Color(0xFF1A2940),
            accent = Color(0xFF39B9FF),
            accentSecondary = Color(0xFF9D7BFF),
            accentTertiary = Color(0xFF4DEBDA),
            text = Color(0xFFEAF4FF),
            muted = Color(0xFF9EB2CA),
            border = Color(0xFF354B6B),
            musicTile = Color(0xFF174B78),
            navigationTile = Color(0xFF493078)
        ),
        DeckPalette(
            id = "night_city",
            name = "NIGHT CITY",
            description = "Magenta, cyan et noir profond",
            backgroundTop = Color(0xFF100714),
            backgroundMiddle = Color(0xFF24102B),
            backgroundBottom = Color(0xFF090D19),
            panel = Color(0xFF1A1021),
            panelRaised = Color(0xFF2A1733),
            accent = Color(0xFFFF4FCB),
            accentSecondary = Color(0xFF35DDF5),
            accentTertiary = Color(0xFFFF8BDA),
            text = Color(0xFFFFF0FC),
            muted = Color(0xFFC5A8C7),
            border = Color(0xFF59335E),
            musicTile = Color(0xFF71305F),
            navigationTile = Color(0xFF18566A)
        ),
        DeckPalette(
            id = "matrix",
            name = "MATRIX",
            description = "Vert laser, noir profond et acier bleuté",
            backgroundTop = Color(0xFF020704),
            backgroundMiddle = Color(0xFF071B10),
            backgroundBottom = Color(0xFF020504),
            panel = Color(0xFF09130D),
            panelRaised = Color(0xFF14251A),
            accent = Color(0xFF39FF14),
            accentSecondary = Color(0xFFB6FF00),
            accentTertiary = Color(0xFF00D68F),
            text = Color(0xFFF0FFF1),
            muted = Color(0xFF9BBBA2),
            border = Color(0xFF397A45),
            musicTile = Color(0xFF12652C),
            navigationTile = Color(0xFF244D40)
        )
    )

    fun get(id: String): DeckPalette = all.firstOrNull { it.id == id } ?: all.first()
}

val LocalDeckPalette = staticCompositionLocalOf { DeckThemes.all.first() }
