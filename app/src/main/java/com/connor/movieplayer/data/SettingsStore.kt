package com.connor.movieplayer.data

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("settings", Context.MODE_PRIVATE)

    val accentState = mutableStateOf(loadAccent())

    fun setAccent(color: Color) {
        prefs.edit { putInt(KEY_ACCENT, color.toArgb()) }
        accentState.value = color
    }

    private fun loadAccent(): Color =
        Color(prefs.getInt(KEY_ACCENT, DefaultAccent.toArgb()))

    companion object {
        private const val KEY_ACCENT = "accent"
        val DefaultAccent: Color = Color(0xFFD0BCFF)
        val AccentPalette: List<Color> = listOf(
            Color(0xFFD0BCFF), // purple
            Color(0xFF82B1FF), // blue
            Color(0xFF80CBC4), // teal
            Color(0xFFB9F6CA), // green
            Color(0xFFFFCC80), // orange
            Color(0xFFFF8A80), // red
            Color(0xFFF48FB1), // pink
            Color(0xFFFFF59D)  // yellow
        )
    }
}
