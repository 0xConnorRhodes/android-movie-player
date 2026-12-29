package com.connor.movieplayer.data

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import com.connor.movieplayer.BrightnessHold
import com.connor.movieplayer.GestureDefaults
import com.connor.movieplayer.downloads.CatalogConfig
import com.connor.movieplayer.PlayerAction
import com.connor.movieplayer.PlayerGesture
import com.connor.movieplayer.PlayerConfig
import com.connor.movieplayer.player.Preamp
import com.connor.movieplayer.player.SkipSilenceTuning
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SettingsStore(
    context: Context,
    private val cipher: SecretCipher = KeystoreCipher(),
) {
    /** Fired after any connection setting changes, import or manual.
     *  Consumers reconfigure from current values; stale errors clear. */
    var onConnectionChanged: (() -> Unit)? = null

    private val prefs = context.applicationContext
        .getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    val accentState = mutableStateOf(loadAccent())

    // --- Theme ---

    /** System (default), Light, or Dark. Live state: the theme reads it
     *  on every recomposition, so changing it applies at once. */
    val themeModeState = mutableStateOf(
        ThemeMode.fromStored(prefs.getString(KEY_THEME_MODE, null))
    )
    val themeMode: ThemeMode get() = themeModeState.value

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME_MODE, mode.name) }
        themeModeState.value = mode
    }

    // --- Preamp (apps/android/learnings/preamp-db-standard.md) ---

    val defaultGainDbState = mutableStateOf(prefs.getFloat(KEY_DEFAULT_GAIN, 0f))

    /** Coerced on read: stored values from the retired ±25 dB slider or
     *  the retired +15 dB-boost ceiling can sit above the +5 ceiling. */
    val defaultGainDb: Float
        get() = defaultGainDbState.value.coerceIn(Preamp.MIN_DB, Preamp.MAX_DB)

    fun setDefaultGainDb(gain: Float) {
        val clamped = gain.coerceIn(Preamp.MIN_DB, Preamp.MAX_DB)
        prefs.edit { putFloat(KEY_DEFAULT_GAIN, clamped) }
        defaultGainDbState.value = clamped
    }

    // --- Skip silence ---

    /** Skip silence during playback (ExoPlayer skipSilenceEnabled), same
     *  setting as the podcasts app, default included. A StateFlow, not a
     *  Compose state like the settings above: PlaybackService collects it
     *  to apply changes to the live player, which a snapshot state cannot
     *  feed. */
    private val _skipSilence = MutableStateFlow(prefs.getBoolean(KEY_SKIP_SILENCE, true))
    val skipSilence: StateFlow<Boolean> = _skipSilence

    fun setSkipSilence(skip: Boolean) {
        _skipSilence.value = skip
        prefs.edit { putBoolean(KEY_SKIP_SILENCE, skip) }
    }

    // Tuning for the skip above (see player/SkipSilenceTuning.kt for
    // the mapping onto SilenceSkippingAudioProcessor). StateFlows like
    // skipSilence so PlaybackService applies changes live. Defaults are
    // the Balanced preset.
    private val _skipSilenceTuning = MutableStateFlow(
        SkipSilenceTuning(
            keptSeconds = prefs.getFloat(
                KEY_SKIP_SILENCE_KEPT,
                SkipSilenceTuning.DEFAULT.keptSeconds,
            ),
            shortestSeconds = prefs.getFloat(
                KEY_SKIP_SILENCE_SHORTEST,
                SkipSilenceTuning.DEFAULT.shortestSeconds,
            ),
        ).coerced()
    )
    val skipSilenceTuning: StateFlow<SkipSilenceTuning> =
        _skipSilenceTuning

    fun setSkipSilenceTuning(tuning: SkipSilenceTuning) {
        val t = tuning.coerced()
        _skipSilenceTuning.value = t
        prefs.edit {
            putFloat(KEY_SKIP_SILENCE_KEPT, t.keptSeconds)
            putFloat(KEY_SKIP_SILENCE_SHORTEST, t.shortestSeconds)
        }
    }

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
        mutableStateOf(prefs.getString(KEY_API_BASE, null) ?: "")

    // Once-only sync setup: the user enters the server URL (apiBase
    // above), username, and password once; they persist across updates.
    // The password is stored Keystore-encrypted, never in plain text.
    val syncUsernameState =
        mutableStateOf(prefs.getString(KEY_SYNC_USER, null) ?: "")
    val syncPasswordState = mutableStateOf(loadSyncPassword())

    val syncEnabled: Boolean get() = syncEnabledState.value
    val deviceName: String get() = deviceNameState.value
    val apiBase: String get() = apiBaseState.value
    val syncUsername: String get() = syncUsernameState.value
    val syncPassword: String get() = syncPasswordState.value

    /** The full sync configuration, or null until the once-only setup
     *  has been completed (URL, username, and password all present).
     *  PlaybackApi no-ops while this is null. */
    fun syncCredentials(): SyncCredentials? {
        val user = syncUsername.trim()
        val pass = syncPassword
        if (apiBase.isBlank() || user.isEmpty() || pass.isEmpty()) return null
        return SyncCredentials(user, pass)
    }

    private fun loadSyncPassword(): String {
        val stored = prefs.getString(KEY_SYNC_PASSWORD_ENC, null) ?: return ""
        return runCatching { cipher.decrypt(stored) }.getOrDefault("")
    }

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
        onConnectionChanged?.invoke()
    }

    fun setSyncUsername(user: String) {
        prefs.edit { putString(KEY_SYNC_USER, user) }
        syncUsernameState.value = user
        onConnectionChanged?.invoke()
    }

    fun setSyncPassword(password: String) {
        if (password.isEmpty()) {
            prefs.edit { remove(KEY_SYNC_PASSWORD_ENC) }
        } else {
            prefs.edit { putString(KEY_SYNC_PASSWORD_ENC, cipher.encrypt(password)) }
        }
        syncPasswordState.value = password
        onConnectionChanged?.invoke()
    }

    // --- Ask agent (snowflake: message your agent from the player) ---

    // Once-only setup, same shape as the sync section: endpoint URL
    // typed in plain, token stored Keystore-encrypted. Both empty =
    // the composer's Send explains what is missing (nothing is baked
    // into the app).
    val agentUrlState = mutableStateOf(prefs.getString(KEY_AGENT_URL, null) ?: "")
    val agentTokenState = mutableStateOf(loadAgentToken())

    val agentUrl: String get() = agentUrlState.value
    val agentToken: String get() = agentTokenState.value

    private fun loadAgentToken(): String {
        val stored = prefs.getString(KEY_AGENT_TOKEN_ENC, null) ?: return ""
        return runCatching { cipher.decrypt(stored) }.getOrDefault("")
    }

    fun setAgentUrl(url: String) {
        prefs.edit { putString(KEY_AGENT_URL, url.trim()) }
        agentUrlState.value = url.trim()
        onConnectionChanged?.invoke()
    }

    fun setAgentToken(token: String) {
        if (token.isEmpty()) {
            prefs.edit { remove(KEY_AGENT_TOKEN_ENC) }
        } else {
            prefs.edit { putString(KEY_AGENT_TOKEN_ENC, cipher.encrypt(token)) }
        }
        agentTokenState.value = token
        onConnectionChanged?.invoke()
    }

    // --- Downloads (server catalog) ---

    // The library is always the full server catalog merged with the
    // files on this device; remote videos download to the same
    // relative path under the chosen folder. The catalog server URL
    // is the only download-specific setting. Auth reuses the sync
    // username and password above (the server validates them against
    // its sync store). Nothing is baked in.
    val catalogUrlState =
        mutableStateOf(prefs.getString(KEY_CATALOG_URL, null) ?: "")

    val catalogUrl: String get() = catalogUrlState.value

    /** The catalog configuration, or null until the URL and the
     *  sync credentials are set. */
    fun catalogConfig(): CatalogConfig? {
        val url = catalogUrl.trim().trimEnd('/')
        if (url.isEmpty() || syncUsername.isBlank() || syncPassword.isEmpty()) {
            return null
        }
        return CatalogConfig(url, syncUsername.trim(), syncPassword)
    }

    fun setCatalogUrl(url: String) {
        prefs.edit { putString(KEY_CATALOG_URL, url.trim()) }
        catalogUrlState.value = url.trim()
        onConnectionChanged?.invoke()
    }

    init {
        // Drop the old per-device mode switch: downloads-only is the
        // only mode now, so the stored value has no reader and a stale
        // "off" must never resurrect the old behavior in a future
        // version. Removing a key from an absent file is a no-op.
        prefs.edit { remove("show_undownloaded") }
    }


    // Downloads wait for Wi-Fi (an unmetered network) unless the user
    // allows other networks here or overrides one download.
    val wifiOnlyDownloadsState =
        mutableStateOf(prefs.getBoolean(KEY_WIFI_ONLY_DOWNLOADS, true))
    val wifiOnlyDownloads: Boolean get() = wifiOnlyDownloadsState.value

    fun setWifiOnlyDownloads(on: Boolean) {
        prefs.edit { putBoolean(KEY_WIFI_ONLY_DOWNLOADS, on) }
        wifiOnlyDownloadsState.value = on
    }

    // New downloads land on the removable SD card (the app's own
    // folder on the card, no storage permission needed) instead of
    // the library root. Default off: downloads have always gone to
    // internal storage. Files already downloaded stay where they
    // are; turning this off affects only new downloads.
    val sdCardDownloadsState =
        mutableStateOf(prefs.getBoolean(KEY_SD_CARD_DOWNLOADS, false))
    val sdCardDownloads: Boolean get() = sdCardDownloadsState.value

    fun setSdCardDownloads(on: Boolean) {
        prefs.edit { putBoolean(KEY_SD_CARD_DOWNLOADS, on) }
        sdCardDownloadsState.value = on
    }

    // --- Diagnostics logging (local-only telemetry) ---

    /** Gates everything the telemetry/logging code writes to disk
     *  (events file and crash file). Default OFF: while off, that code
     *  writes nothing at all. The files never leave the device. */
    val loggingEnabledState = mutableStateOf(prefs.getBoolean(KEY_LOGGING_ENABLED, false))
    val loggingEnabled: Boolean get() = loggingEnabledState.value

    fun setLoggingEnabled(on: Boolean) {
        prefs.edit { putBoolean(KEY_LOGGING_ENABLED, on) }
        loggingEnabledState.value = on
    }

    // --- Clips ---

    /**
     * SAF tree where clip exports land. Null = a "Clips" subfolder created
     * next to the video being clipped.
     */
    val clipsTreeState = mutableStateOf(prefs.getString(KEY_CLIPS_TREE, null))

    val clipsTreeUri: String? get() = clipsTreeState.value

    fun setClipsTree(uri: Uri?) {
        if (uri == null) {
            prefs.edit { remove(KEY_CLIPS_TREE) }
        } else {
            persistUriWriteGrant(appContext, uri)
            prefs.edit { putString(KEY_CLIPS_TREE, uri.toString()) }
        }
        clipsTreeState.value = uri?.toString()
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

    // --- Brightness hold duration ---

    /**
     * How long a tap-and-hold must rest before the brightness slider
     * arms, in milliseconds: one shared value for the two-finger
     * tap-and-hold and the single-finger tap then tap-and-hold again
     * (see BrightnessHold for the range and the history). Live state
     * like the gesture map: the player reads it for every gesture,
     * so a change in Settings applies to the next gesture with no
     * restart, and it persists across restarts in prefs.
     */
    val brightnessHoldMsState = mutableStateOf(
        BrightnessHold.coerced(
            prefs.getLong(KEY_BRIGHTNESS_HOLD_MS, BrightnessHold.DEFAULT_MS)
        )
    )
    val brightnessHoldMs: Long get() = brightnessHoldMsState.value

    fun setBrightnessHoldMs(ms: Long) {
        val clamped = BrightnessHold.coerced(ms)
        prefs.edit { putLong(KEY_BRIGHTNESS_HOLD_MS, clamped) }
        brightnessHoldMsState.value = clamped
    }

    // --- Remembered brightness ---

    /**
     * The last brightness the user set inside the app, in
     * PlayerConfig.BrightnessMinValue (-1)..1 (negatives are the dim
     * overlay range), or null when the user has not set one yet.
     * Persisted across sessions. Under automatic (adaptive) brightness
     * the stored system SCREEN_BRIGHTNESS int is only the last manual
     * level, not the level in effect, and no API exposes the effective
     * level — so the player seeds its brightness capture from this
     * remembered value instead. Manual brightness mode keeps the stored
     * system int, which there is the real level.
     */
    val rememberedBrightnessState = mutableStateOf<Float?>(
        prefs.getFloat(KEY_REMEMBERED_BRIGHTNESS, Float.NaN)
            .takeUnless { it.isNaN() }
    )
    val rememberedBrightness: Float? get() = rememberedBrightnessState.value

    fun setRememberedBrightness(v: Float) {
        val clamped = v.coerceIn(PlayerConfig.BrightnessMinValue, 1f)
        prefs.edit { putFloat(KEY_REMEMBERED_BRIGHTNESS, clamped) }
        rememberedBrightnessState.value = clamped
    }

    private fun loadGestureMap(): Map<PlayerGesture, PlayerAction> =
        PlayerGesture.entries.associateWith { g ->
            prefs.getString("gesture_${g.name}", null)
                ?.let { raw -> PlayerAction.entries.firstOrNull { it.name == raw } }
                ?: GestureDefaults.MAP.getValue(g)
        }

    companion object {
        private const val KEY_ACCENT = "accent"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DEFAULT_GAIN = "defaultGainDb"
        private const val KEY_SYNC_ENABLED = "sync_enabled"
        private const val KEY_DEVICE = "device_name"
        private const val KEY_API_BASE = "api_base"
        private const val KEY_SYNC_USER = "sync_user"
        private const val KEY_SYNC_PASSWORD_ENC = "sync_password_enc"
        // Stored key names predate the generic agent naming; renaming
        // the values would orphan the configured endpoint and token
        // on upgrade, so the values stay as they are.
        private const val KEY_AGENT_URL = "winter_url"
        private const val KEY_AGENT_TOKEN_ENC = "winter_token_enc"
        private const val KEY_CATALOG_URL = "catalog_url"
        private const val KEY_WIFI_ONLY_DOWNLOADS = "wifi_only_downloads"
        private const val KEY_SD_CARD_DOWNLOADS = "sd_card_downloads"
        private const val KEY_CLIPS_TREE = "clips_tree"
        private const val KEY_LOGGING_ENABLED = "logging_enabled"
        private const val KEY_SKIP_SILENCE = "skipSilence"
        private const val KEY_BRIGHTNESS_HOLD_MS = "brightness_hold_ms"
        private const val KEY_REMEMBERED_BRIGHTNESS = "remembered_brightness"
        private const val KEY_SKIP_SILENCE_KEPT = "skipSilenceKeptSeconds"
        private const val KEY_SKIP_SILENCE_SHORTEST = "skipSilenceShortestSeconds"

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
