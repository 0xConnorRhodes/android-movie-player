package com.connor.movieplayer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.connor.movieplayer.App

@Composable
fun MovieTheme(content: @Composable () -> Unit) {
    val accent = App.get().settings.accentState.value
    MaterialTheme(
        colorScheme = accentScheme(accent),
        content = content
    )
}

/** Builds a dark Material3 color scheme driven by a single [accent] color. */
private fun accentScheme(accent: Color): ColorScheme = darkColorScheme(
    primary = accent,
    onPrimary = contentOn(accent),
    primaryContainer = lerp(accent, Color.Black, 0.45f),
    onPrimaryContainer = lerp(accent, Color.White, 0.85f),
    secondary = accent,
    onSecondary = contentOn(accent),
    secondaryContainer = lerp(accent, Color.Black, 0.45f),
    onSecondaryContainer = lerp(accent, Color.White, 0.85f),
    tertiary = accent,
    onTertiary = contentOn(accent),
    tertiaryContainer = lerp(accent, Color.Black, 0.45f),
    onTertiaryContainer = lerp(accent, Color.White, 0.85f),
)

/** Black or white, whichever contrasts better with [color]. */
internal fun contentOn(color: Color): Color =
    if (0.299f * color.red + 0.587f * color.green + 0.114f * color.blue > 0.5f) {
        Color.Black
    } else {
        Color.White
    }
