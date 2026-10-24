package com.connor.movieplayer.data

import android.content.Context
import android.os.Build
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import com.connor.movieplayer.GestureDefaults
import com.connor.movieplayer.PlayerAction
import com.connor.movieplayer.PlayerGesture
import com.connor.movieplayer.net.PlaybackApi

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

    // --- Cross-device playback sync ---

    val syncEnabledState = mutableStateOf(prefs.getBoolean(KEY_SYNC_ENABLED, true))
    val deviceNameState =
        mutableStateOf(prefs.getString(KEY_DEVICE, null) ?: defaultDeviceName())
    val apiBaseState =
        mutableStateOf(prefs.getString(KEY_API_BASE, null) ?: PlaybackApi.DEFAULT_BASE)

    val syncEnabled: Boolean get() = syncEnabledState.value
    val deviceName: String get() = deviceNameState.value
    val apiBase: String get() = apiBaseState.value

    fun setSyncEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SYNC_ENABLED, enabled) }
        syncEnabledState.value = enabled
    }

    fun setDeviceName(name: String) {
        prefs.edit { putString(KEY_DEVICE, name) }
        deviceNameState.value = name
    }

    fun setApiBase(base: String) {
        prefs.edit { putString(KEY_API_BASE, base) }
        apiBaseState.value = base
    }

    // --- Player volume ---

    /** Player volume multiplier (0..1), persisted so the level survives
     *  app restarts. PlayerScreen applies it to the controller whenever
     *  the controller (re)connects or the value changes. */
    val volumeState = mutableFloatStateOf(prefs.getFloat(KEY_VOLUME, 1f))

    fun setVolume(v: Float) {
        prefs.edit { putFloat(KEY_VOLUME, v) }
        volumeState.value = v
    }

    // --- Player gesture bindings ---

    /**
     * Current gesture → action map, live: the player reads this on every
     * gesture, so remapping in Settings applies without a restart.
     */
    val gestureMapState = mutableStateOf(loadGestureMap())

    /** Bind [gesture] to [action] ([PlayerAction.NONE] unbinds it). */
    fun setGestureAction(gesture: PlayerGesture, action: PlayerAction) {
        val next = gestureMapState.value.toMutableMap().apply { put(gesture, action) }
        prefs.edit {
            next.forEach { (g, a) -> putString("gesture_${g.name}", a.name) }
        }
        gestureMapState.value = next
    }

    fun resetGestures() {
        prefs.edit {
            GestureDefaults.MAP.forEach { (g, a) -> putString("gesture_${g.name}", a.name) }
        }
        gestureMapState.value = GestureDefaults.MAP
    }

    private fun loadGestureMap(): Map<PlayerGesture, PlayerAction> =
        PlayerGesture.entries.associateWith { g ->
            prefs.getString("gesture_${g.name}", null)
                ?.let { raw -> PlayerAction.entries.firstOrNull { it.name == raw } }
                ?: GestureDefaults.MAP.getValue(g)
        }

    companion object {
        private const val KEY_ACCENT = "accent"
        private const val KEY_SYNC_ENABLED = "sync_enabled"
        private const val KEY_DEVICE = "device_name"
        private const val KEY_API_BASE = "api_base"
        private const val KEY_VOLUME = "player_volume"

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

        fun defaultDeviceName(): String = Build.MODEL ?: "android-device"
    }
}
