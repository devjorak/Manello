package com.manello.piano.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.manello.core.Hand

/** One colour per hand, used for falling notes, keys, gloves and the score alike. */
object Palette {
    val Stage = Color(0xFF12141A)
    /** Behind everything, and what pictures fade into. */
    val Night = Color(0xFF0C0D13)
    val Gold = Color(0xFFE9C27C)
    val Panel = Color(0xFF1C1F28)
    val Raised = Color(0xFF282C38)
    val Line = Color(0xFF353A48)
    val Ivory = Color(0xFFF5F0E6)
    val Muted = Color(0xFFA7ABB9)
    val Right = Color(0xFF52D6AA)
    val Left = Color(0xFFF4B44E)
    val Trouble = Color(0xFFFF5A6A)
    val Paper = Color(0xFFFAF6EC)
    val Ink = Color(0xFF1B1D24)

    fun of(hand: Hand?) = when (hand) {
        Hand.RIGHT -> Right
        Hand.LEFT -> Left
        null -> Trouble
    }
}

@Composable
fun ManelloTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Gold,
            onPrimary = Palette.Ink,
            secondary = Palette.Right,
            onSecondary = Palette.Ink,
            background = Palette.Night,
            onBackground = Palette.Ivory,
            surface = Palette.Stage,
            onSurface = Palette.Ivory,
            surfaceVariant = Palette.Raised,
            onSurfaceVariant = Palette.Muted,
            surfaceContainerLow = Palette.Panel,
            surfaceContainer = Palette.Panel,
            surfaceContainerHigh = Palette.Panel,
            secondaryContainer = Palette.Raised,
            onSecondaryContainer = Palette.Ivory,
            outline = Palette.Line,
            outlineVariant = Palette.Line,
            error = Palette.Trouble,
        ),
        typography = base.copy(
            displayMedium = TextStyle(fontFamily = FontFamily.Serif, fontSize = 50.sp, lineHeight = 54.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.02).em),
            headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif),
            titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold),
            titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        ),
        content = content,
    )
}
