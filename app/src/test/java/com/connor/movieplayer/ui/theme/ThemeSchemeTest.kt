package com.connor.movieplayer.ui.theme

import androidx.compose.ui.graphics.Color
import com.connor.movieplayer.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ThemeSchemeTest {

    private fun luminance(c: Color): Double {
        fun lin(v: Float): Double =
            if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun lightScheme_hasLightSurfacesAndDarkText() {
        val scheme = accentScheme(SettingsStore.DefaultAccent, darkTheme = false)
        assertTrue(luminance(scheme.background) > 0.8)
        assertTrue(luminance(scheme.surface) > 0.8)
        assertTrue(luminance(scheme.surfaceVariant) > 0.5)
        assertTrue(contrast(scheme.onSurface, scheme.surface) >= 7.0)
        assertTrue(contrast(scheme.onBackground, scheme.background) >= 7.0)
        assertTrue(contrast(scheme.onSurfaceVariant, scheme.surfaceVariant) >= 4.5)
    }

    @Test
    fun lightScheme_primaryIsDarkenedAccentWithLegibleOnPrimary() {
        val accent = SettingsStore.DefaultAccent
        val scheme = accentScheme(accent, darkTheme = false)
        assertTrue(luminance(scheme.primary) < luminance(accent))
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5)
        assertTrue(contrast(scheme.primary, scheme.surface) >= 3.0)
    }

    @Test
    fun darkScheme_isUnchangedDarkSchemeWithRawAccent() {
        val accent = SettingsStore.DefaultAccent
        val scheme = accentScheme(accent, darkTheme = true)
        assertEquals(accent, scheme.primary)
        assertTrue(luminance(scheme.background) < 0.05)
        assertTrue(luminance(scheme.surface) < 0.05)
        assertTrue(contrast(scheme.onSurface, scheme.surface) >= 7.0)
    }
}
