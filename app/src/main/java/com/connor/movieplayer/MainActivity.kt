package com.connor.movieplayer

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.core.content.ContextCompat
import androidx.media3.common.VideoSize
import com.connor.movieplayer.player.PipDismissal
import com.connor.movieplayer.player.Preamp
import com.connor.movieplayer.ui.GesturesScreen
import com.connor.movieplayer.ui.DownloadsScreen
import com.connor.movieplayer.ui.HomeScreen
import com.connor.movieplayer.ui.SearchScreen
import com.connor.movieplayer.ui.PlayerScreen
import com.connor.movieplayer.ui.Screen
import com.connor.movieplayer.ui.SettingsScreen
import com.connor.movieplayer.ui.FolderPickerScreen
import com.connor.movieplayer.ui.treeIdOf
import androidx.compose.ui.platform.LocalContext
import com.connor.movieplayer.ui.theme.DarkMovieTheme
import com.connor.movieplayer.ui.theme.MovieTheme

// True while the player activity's window is the system picture-in-picture
// window. Observed by PlayerScreen so it can strip every on-screen control
// down to the bare video while floating.
val InPip = mutableStateOf(false)

// Aspect-ratio bounds Android accepts for a PiP window.
private val PipMinAspect = Rational(1000, 2390)
private val PipMaxAspect = Rational(2390, 1000)

/** PiP aspect ratio for a video, or null when the size is unknown. */
fun pipAspectRatio(size: VideoSize): Rational? {
    if (size.width <= 0 || size.height <= 0) return null
    val rotated = size.unappliedRotationDegrees == 90 ||
        size.unappliedRotationDegrees == 270
    val r = if (rotated) Rational(size.height, size.width)
    else Rational(size.width, size.height)
    return r.coerceIn(PipMinAspect, PipMaxAspect)
}

class MainActivity : ComponentActivity() {

    private val requestNotification =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // YouTube-style: leaving the app mid-playback pops the video out.
        // On S+ this is handled by setAutoEnterEnabled (params kept fresh by
        // PlayerScreen); the explicit enter here covers API 26-30, and only
        // while actually playing.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            App.get().player.controller.value?.isPlaying == true
        ) {
            maybeEnterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        InPip.value = isInPictureInPictureMode
        runCatching {
            App.get().telemetry.event("pip", mapOf("inPip" to isInPictureInPictureMode))
        }
    }

    override fun onStop() {
        super.onStop()
        // onStop while still flagged as PiP means the PiP window was
        // dismissed (the X), not expanded — an expanded activity restarts
        // and resumes without stopping. Connor wants a dismissal to keep
        // the audio playing (2026-12-03), so it hands off to background
        // playback in PlaybackService instead of stopping. Locking the
        // phone / screen-off while floating in PiP ALSO lands here — the
        // activity is stopped while still flagged as PiP, and the PiP
        // window returns after unlock — and playback already continues
        // there untouched, so the handoff (with its position push) is
        // only for a dismissal on a lit screen. PipDismissal decides.
        val action = PipDismissal.actionForActivityStop(
            inPictureInPicture = isInPictureInPictureMode,
            screenInteractive =
                getSystemService(PowerManager::class.java).isInteractive,
        )
        if (action == PipDismissal.Action.CONTINUE_IN_BACKGROUND) {
            App.get().player.continueInBackground()
            runCatching {
                App.get().telemetry.event("pip_dismiss", mapOf("background" to true))
            }
        }
    }

    /**
     * Enters system picture-in-picture now, if the device supports it and a
     * video is loaded. Called by the player's PiP toolbar button and by
     * [onUserLeaveHint] (pre-S auto-enter).
     */
    fun maybeEnterPip() {
        // Every refusal is telemetered: a silent return here reads to
        // the user as a dead PiP button, and the reason is otherwise
        // invisible (v125 toolbar report, 2026-11-29).
        if (InPip.value) {
            App.get().telemetry.event("pip_refused", mapOf("reason" to "already_in_pip"))
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            App.get().telemetry.event("pip_refused", mapOf("reason" to "no_pip_api"))
            return
        }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            App.get().telemetry.event("pip_refused", mapOf("reason" to "no_feature"))
            return
        }
        val c = App.get().player.controller.value ?: run {
            App.get().telemetry.event("pip_refused", mapOf("reason" to "no_controller"))
            return
        }
        if (c.currentMediaItem == null) {
            App.get().telemetry.event("pip_refused", mapOf("reason" to "no_item"))
            return
        }
        val params = PictureInPictureParams.Builder().apply {
            pipAspectRatio(c.videoSize)?.let { setAspectRatio(it) }
        }.build()
        val entered = enterPictureInPictureMode(params)
        App.get().telemetry.event("pip_enter", mapOf("entered" to entered.toString()))
    }

    /**
     * Keeps S+ auto-enter (swipe-up-to-home / home button) in sync with
     * playback: popping out happens only while actually playing.
     */
    fun updatePipParams(videoSize: VideoSize, autoEnter: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val params = PictureInPictureParams.Builder().apply {
            pipAspectRatio(videoSize)?.let { setAspectRatio(it) }
            setAutoEnterEnabled(autoEnter)
        }.build()
        setPictureInPictureParams(params)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The browser follows the theme setting and the player stays
        // dark, so bar icon color follows the effective backdrop, not a
        // pin: dark icons over the light browser, white icons over the
        // dark browser and over the player. AppRoot re-applies this when
        // the screen, the system theme, or the theme setting changes.
        // The initial style here matches the theme setting, which is
        // what the browser shows first. (Icon color is independent of
        // layout; see
        // apps/android/learnings/status-bar-icon-contrast-edge-to-edge.md.)
        val systemDark = resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        applyBarStyle(App.get().settings.themeMode.isDark(systemDark))
        ensureNotificationPermission()
        captureImportIntent(intent)
        // E2E lever: force the preamp's fallback effect path on any API
        // (the only way to measure it where DP always constructs —
        // mirrors audio_preamp's force_le). Normal launches never set it.
        Preamp.forceFallbackEffect =
            intent?.getBooleanExtra("force_fallback_effect", false) ?: false
        setContent {
            MovieTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot()
                }
            }
        }
    }

    /** A settings bundle opened from the synced settings folder (a
     *  VIEW intent for a JSON file): park it for the settings screen,
     *  which pushes itself forward and offers one approval tap. */
    private fun captureImportIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { App.get().pendingImportUri.value = it }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureImportIntent(intent)
        Preamp.forceFallbackEffect =
            intent.getBooleanExtra("force_fallback_effect", false)
    }

    /**
     * Posts the system bar icon color for a [dark] backdrop: white icons
     * when true, dark icons when false.
     */
    fun applyBarStyle(dark: Boolean) {
        if (dark) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(
                    Color.TRANSPARENT, Color.TRANSPARENT
                ),
                navigationBarStyle = SystemBarStyle.light(
                    Color.TRANSPARENT, Color.TRANSPARENT
                ),
            )
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) requestNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun AppRoot() {
    // Home owns the Recents ↔ Folders pager; Player / Settings push on top.
    val backStack = remember { mutableStateListOf<Screen>(Screen.Home) }
    val current = backStack.last()
    // Keeps Home's saveable state (selected tab, open folder path) alive
    // while Player/Settings unmounts it, so back returns exactly where the
    // user was instead of resetting to the Recents tab.
    val stateHolder = rememberSaveableStateHolder()

    // A bundle opened from outside pushes Settings to the top so the
    // import section is front and center with its approval tap.
    val pendingImportUri = App.get().pendingImportUri.value
    LaunchedEffect(pendingImportUri) {
        if (pendingImportUri != null && backStack.lastOrNull() != Screen.Settings) {
            backStack.add(Screen.Settings)
        }
    }

    // Bar icons track the effective backdrop: the player is dark even
    // in light mode, everything else follows the theme setting.
    val systemDark = isSystemInDarkTheme()
    val themeMode = App.get().settings.themeModeState.value
    val activity = LocalContext.current as? MainActivity
    LaunchedEffect(current, systemDark, themeMode) {
        activity?.applyBarStyle(
            current is Screen.Player || themeMode.isDark(systemDark)
        )
    }

    BackHandler(enabled = backStack.size > 1) { backStack.removeAt(backStack.lastIndex) }

    when (val screen = current) {
        is Screen.Home -> stateHolder.SaveableStateProvider("home") {
            HomeScreen(
                onPlay = { uri, title ->
                    App.get().player.play(uri, title)
                    backStack.add(Screen.Player(uri, title))
                },
                onShowPlayer = {
                    currentItem()?.let { (uri, title) -> backStack.add(Screen.Player(uri, title)) }
                },
                onOpenSettings = { backStack.add(Screen.Settings) },
                onOpenDownloads = { backStack.add(Screen.Downloads) },
                onOpenSearch = { backStack.add(Screen.Search) },
                onOpenFolderPicker = { backStack.add(Screen.PickFolder) },
            )
        }

        is Screen.Player -> DarkMovieTheme {
            PlayerScreen(
                title = screen.title,
                onBack = { backStack.removeAt(backStack.lastIndex) }
            )
        }

        is Screen.Settings -> SettingsScreen(
            onBack = { backStack.removeAt(backStack.lastIndex) },
            onOpenGestures = { backStack.add(Screen.Gestures) },
            pendingImportUri = pendingImportUri,
            onPendingImportConsumed = { App.get().pendingImportUri.value = null },
        )

        is Screen.Gestures -> GesturesScreen(
            onBack = { backStack.removeAt(backStack.lastIndex) }
        )

        is Screen.PickFolder -> FolderPickerScreen(
            onBack = { backStack.removeAt(backStack.lastIndex) },
            onPick = { uriStr ->
                val uri = android.net.Uri.parse(uriStr)
                App.get().library.add(uri)
                App.get().telemetry.event(
                    "folder_grant",
                    mapOf(
                        "uri" to uriStr,
                        "treeId" to treeIdOf(uriStr),
                    ),
                )
                backStack.removeAt(backStack.lastIndex)
            },
        )

        is Screen.Downloads -> DownloadsScreen(
            onBack = { backStack.removeAt(backStack.lastIndex) }
        )

        is Screen.Search -> SearchScreen(
            onBack = { backStack.removeAt(backStack.lastIndex) },
            onPlay = { uri, title ->
                App.get().player.play(uri, title)
                backStack.add(Screen.Player(uri, title))
            },
        )
    }
}

private fun currentItem(): Pair<String, String>? {
    val item = App.get().player.controller.value?.currentMediaItem ?: return null
    val uri = item.mediaId
    if (uri.isEmpty()) return null
    val title = item.mediaMetadata.title?.toString() ?: "Unknown"
    return uri to title
}
