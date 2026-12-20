package com.connor.movieplayer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.connor.movieplayer.App

/**
 * App theme. The browser (and everything reached from it) follows the
 * user's theme setting: System (the default) tracks the device theme,
 * Light and Dark pin the scheme regardless of it. The video player is
 * the one exception. It wraps itself in [DarkMovieTheme] and stays dark
 * in every mode.
 */
@Composable
fun MovieTheme(content: @Composable () -> Unit) {
    val mode = App.get().settings.themeModeState.value
    MovieTheme(darkTheme = mode.isDark(isSystemInDarkTheme()), content = content)
}

/** Forces the dark scheme regardless of the system theme. Player only. */
@Composable
fun DarkMovieTheme(content: @Composable () -> Unit) {
    MovieTheme(darkTheme = true, content = content)
}

@Composable
private fun MovieTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val accent = App.get().settings.accentState.value
    MaterialTheme(
        colorScheme = accentScheme(accent, darkTheme),
        content = content
    )
}

/** Builds a Material3 color scheme driven by a single [accent] color. */
internal fun accentScheme(accent: Color, darkTheme: Boolean): ColorScheme =
    if (darkTheme) darkAccentScheme(accent) else lightAccentScheme(accent)

private fun darkAccentScheme(accent: Color): ColorScheme = darkColorScheme(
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

private fun lightAccentScheme(accent: Color): ColorScheme {
    // The accent palette is pastel, chosen against a dark background.
    // Used raw as primary on a light background it washes out, so the
    // light scheme darkens it for primary roles and lightens it for
    // containers. Surface, background and their on-colors come from the
    // lightColorScheme defaults.
    val primary = lerp(accent, Color.Black, 0.42f)
    return lightColorScheme(
        primary = primary,
        onPrimary = contentOn(primary),
        primaryContainer = lerp(accent, Color.White, 0.45f),
        onPrimaryContainer = lerp(accent, Color.Black, 0.55f),
        secondary = primary,
        onSecondary = contentOn(primary),
        secondaryContainer = lerp(accent, Color.White, 0.45f),
        onSecondaryContainer = lerp(accent, Color.Black, 0.55f),
        tertiary = primary,
        onTertiary = contentOn(primary),
        tertiaryContainer = lerp(accent, Color.White, 0.45f),
        onTertiaryContainer = lerp(accent, Color.Black, 0.55f),
    )
}

/** Black or white, whichever contrasts better with [color]. */
internal fun contentOn(color: Color): Color =
    if (0.299f * color.red + 0.587f * color.green + 0.114f * color.blue > 0.5f) {
        Color.Black
    } else {
        Color.White
    }

/** The star accent: the filled row star and the menu's star item are this
 *  orange, distinct from the app's accent primary — the estate-wide starred
 *  treatment (podcasts app starred episodes, approved mockups 2026-12-09). */
private val StarOrangeLight = Color(0xFFEF6C00)  // material orange 800, light mode
private val StarOrangeDark = Color(0xFFFFB74D)   // material orange 300, dark mode

@Composable
fun starOrange(): Color {
    // Keyed off the scheme actually in effect, so it follows the theme
    // setting (and the player's forced dark) without reading settings.
    val bg = MaterialTheme.colorScheme.background
    val dark = 0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue < 0.5f
    return if (dark) StarOrangeDark else StarOrangeLight
}
