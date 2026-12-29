package com.connor.movieplayer.ui

import android.app.Activity
import android.Manifest
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.widget.Toast
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.OverScroller
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.HearingDisabled
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.connor.movieplayer.App
import com.connor.movieplayer.BuildConfig
import com.connor.movieplayer.player.Preamp
import com.connor.movieplayer.GestureDefaults
import com.connor.movieplayer.GestureLiveModes
import com.connor.movieplayer.BrightnessCapture
import com.connor.movieplayer.BrightnessHold
import com.connor.movieplayer.HoldArmPolicy
import com.connor.movieplayer.HoldGlowPolicy
import com.connor.movieplayer.InPip
import com.connor.movieplayer.MainActivity
import com.connor.movieplayer.PlayerAction
import com.connor.movieplayer.PlayerConfig
import com.connor.movieplayer.PlayerGesture
import com.connor.movieplayer.SwipeLiveMode
import com.connor.movieplayer.TwoFingerBrightness
import com.connor.movieplayer.ZoomPan
import com.connor.movieplayer.R
import com.connor.movieplayer.data.MediaSupport
import com.connor.movieplayer.data.captureAgentFrame
import com.connor.movieplayer.player.seekInCurrentItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayerScreen(
    title: String,
    onBack: () -> Unit
) {
    val connection = App.get().player
    val controller by connection.controller.collectAsState()
    val c = controller
    val uri = c?.currentMediaItem?.mediaId
    // Live title from the current item, not the navigation argument:
    // an autoplay advance changes the item under this same screen.
    val displayTitle = c?.currentMediaItem?.mediaMetadata?.title
        ?.toString()?.takeIf { it.isNotBlank() } ?: title

    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    // Display aspect of the current item read from the container
    // metadata. The player view sets its frame aspect only from the
    // decoder's video-size report; on slow decoders that report can
    // lag seconds behind the first frame, and a video opened paused
    // may never trigger it, so the picture fills the screen,
    // stretched, until the report lands. The metadata is available
    // as soon as the item is known.
    var metadataAspect by remember { mutableStateOf(0f) }
    var ended by remember { mutableStateOf(false) }
    // True while the activity is floating in system picture-in-picture —
    // the OSD, HUD pills, and gestures all stand down so the window is
    // nothing but video (the system owns taps: expand / menu / dismiss).
    val inPip by InPip
    var speed by remember { mutableStateOf(c?.playbackParameters?.speed ?: 1.0f) }
    // The exact speed last written to the player from the OSD slider, and
    // when — the slider drag fires onValueChange per frame, and every
    // playbackParameters write pops the audio (same mechanism as the
    // swipe; see PlayerConfig.SpeedApplyMinIntervalMs). The pill tracks
    // every frame regardless; the audio follows at the interval, and the
    // final value flushes in onValueChangeFinished.
    var sliderAppliedSpeed by remember {
        mutableFloatStateOf(c?.playbackParameters?.speed ?: 1.0f)
    }
    var sliderApplyAt by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var speedExpanded by remember { mutableStateOf(false) }
    var brightnessExpanded by remember { mutableStateOf(false) }
    var gainExpanded by remember { mutableStateOf(false) }
    // Per-file preamp (override or app default), applied via Preamp.
    var gainValue by remember(uri) {
        mutableStateOf(
            uri?.let { App.get().positions.getGain(it) }
                ?: App.get().settings.defaultGainDb
        )
    }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    // Live seek-slide readout: target time, and how far this slide has
    // moved, shown only while the finger is down.
    var scrubOverlay by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var scrubDeltaMs by remember { mutableLongStateOf(0L) }
    // True while the user is actively dragging the speed/brightness slider (or
    // any other control that should pause the auto-hide timer). The seek bar
    // has its own `dragging` flag for the same purpose.
    var interacting by remember { mutableStateOf(false) }
    // Bumped on every interaction with the on-screen controls so the auto-hide
    // timer restarts — each tap on a control refreshes the 3s countdown.
    var controlsActivity by remember { mutableIntStateOf(0) }

    // Skip silence (ExoPlayer skipSilenceEnabled via PlaybackService),
    // persisted in SettingsStore like the podcasts app's setting.
    val skipSilence by App.get().settings.skipSilence.collectAsState()
    var showSkipTuning by remember { mutableStateOf(false) }
    // Autoplay next in folder: session state on PlayerConnection
    // (off on cold start, not persisted).
    val autoplayNext by connection.autoplayNext.collectAsState()

    var showHistory by remember { mutableStateOf(false) }
    var historyList by remember { mutableStateOf<List<Long>>(emptyList()) }

    // Filmstrip trim editor (clip making). While open, all video gestures
    // stand down and the OSD chrome is hidden — the overlay owns the screen.
    var showTrim by remember { mutableStateOf(false) }
    BackHandler(enabled = showTrim) { showTrim = false }

    // Ask agent (snowflake): the captured frame + context of one
    // composer session. wasPlaying resumes on dismiss: the tap pauses
    // playback to freeze the frame the message is about, and a
    // cancel/send should put the video back the way it was.
    var agentFrame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var agentPath by remember { mutableStateOf("") }
    var agentTitle by remember { mutableStateOf("") }
    var agentPositionMs by remember { mutableLongStateOf(0L) }
    var agentWasPlaying by remember { mutableStateOf(false) }
    var showAgent by remember { mutableStateOf(false) }
    var agentCapturing by remember { mutableStateOf(false) }
    // Raw error shown in the composer when it opens as the fallback
    // (a denied RECORD_AUDIO grant, a recorder that failed to start).
    var agentInitialError by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = showAgent) { showAgent = false }

    var locked by remember { mutableStateOf(false) }
    val holdProgress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // Pinch-to-zoom / two-finger pan state. Applied to the PlayerView via
    // scaleX/scaleY/translation so the TextureView-surfaced video actually
    // scales (a SurfaceView would ignore these transforms).
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    // Zoom-in target for the toggle-zoom action (long press by default).
    // Updated whenever a pinch ends above 1x; session-only (resets to
    // DefaultZoomTarget on process death).
    var savedZoom by remember { mutableFloatStateOf(PlayerConfig.DefaultZoomTarget) }
    // Zoom lock (the toolbar frame-and-lock button): while on, the zoom
    // scale and pan offset are frozen exactly as they were when the
    // button was pressed. Pinch, pan, and the tap-and-hold zoom toggle
    // all leave the transform unchanged; the swipe gestures for volume,
    // speed, and brightness keep working. Session-only: it starts off
    // when a video opens (see the uri effect below).
    var zoomLocked by remember { mutableStateOf(false) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    // Bounds of the on-screen-display overlays, captured at layout time, so
    // taps that land on the frosted-glass chrome don't dismiss the controls —
    // only taps on the video itself dismiss them. Held in a plain object (not
    // snapshot state) so the long-running pointerInput coroutine always sees
    // the latest rect — including the extra height when the speed/brightness
    // sliders expand. Snapshot state inside pointerInput can stay stale.
    val osdHits = remember { OsdHitRects() }

    val context = LocalContext.current
    // Voice-first Ask agent (snowflake): tap records, long-press opens
    // the text composer directly. The send lambda reads the endpoint
    // and token at call time, so the voice sheet and the composer
    // always post to the same configured place. The confirmation timer
    // is overridden per test via a global setting (debug builds only).
    val askConfirmMs =
        if (com.connor.movieplayer.BuildConfig.DEBUG) {
            Settings.Global.getLong(
                context.contentResolver,
                "movieplayer_debug_confirm_ms",
                AGENT_CONFIRM_MS,
            )
        } else {
            AGENT_CONFIRM_MS
        }
    val ask = remember {
        AskAgentController(
            scope,
            recorderFactory = { AgentVoiceRecorder(context) },
            send = com.connor.movieplayer.data.trackedAgentSend("voice") { payload ->
                com.connor.movieplayer.data.sendToAgent(
                    App.get().settings.agentUrl,
                    App.get().settings.agentToken,
                    payload,
                )
            },
            confirmMs = askConfirmMs,
        )
    }
    fun openAskComposer(captured: AgentCapture, initialError: String?) {
        agentFrame = captured.frame
        agentPath = captured.videoPath
        agentTitle = captured.videoTitle
        agentPositionMs = captured.positionMs
        agentWasPlaying = captured.wasPlaying
        agentInitialError = initialError
        showAgent = true
    }
    fun startAskRecording(captured: AgentCapture): Boolean {
        val ok = ask.start(captured)
        if (ok) {
            // The frame decode runs while the recording runs: the
            // recording sheet opens immediately, the thumbnail lands
            // when OPTION_CLOSEST finishes.
            scope.launch {
                val frameFile = captureAgentFrame(context, captured.videoPath, captured.positionMs)
                if (frameFile != null) {
                    val bmp = android.graphics.BitmapFactory.decodeFile(frameFile.absolutePath)
                    ask.attachFrame(bmp, frameFile)
                }
            }
        }
        return ok
    }
    // RECORD_AUDIO gate for the voice-first tap: request on the tap,
    // start recording on grant; a denial falls back to the text
    // composer with the raw permission error shown.
    val askPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val captured = ask.pendingCapture
        ask.pendingCapture = null
        if (captured == null) return@rememberLauncherForActivityResult
        if (granted) {
            startAskRecording(captured)
        } else {
            openAskComposer(
                captured,
                "android.permission.RECORD_AUDIO: permission denied",
            )
        }
    }
    androidx.compose.runtime.SideEffect {
        ask.onDone = { wasPlaying -> if (wasPlaying) c?.play() }
        ask.onComposer = { captured, err -> openAskComposer(captured, err) }
    }
    // PiP button only where the system actually supports it (virtually all
    // phones / tablets; excluded on some TVs and emulators).
    val pipSupported = remember {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    val configuration = LocalConfiguration.current
    val landscape =
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val portrait =
        configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    // One shared OSD bottom bar (transport + chrome side by side) on wide
    // screens — fold inner displays and large tablets. Two stacked rows on
    // phone-width screens (a single line overlapped there) and on 600dp-
    // class tablets, where the single line cannot hold the whole chrome
    // next to the fixed transport without a scroller hiding its tail (see
    // PlayerConfig.OsdSingleRowMinSmallestWidthDp).
    val osdSingleRow =
        configuration.smallestScreenWidthDp >=
            PlayerConfig.OsdSingleRowMinSmallestWidthDp

    // Fold-aware full screen (folding tablets). The automatic rule exits
    // full screen ONLY for the folded cover display held in portrait —
    // there the status + navigation bars are the one-swipe path home — and
    // keeps it for folded landscape and every unfolded orientation. The
    // folded cover looks like an ordinary phone by width (~443dp smallest
    // width vs ~852dp unfolded, the same breakpoint the OSD wide-layout
    // check uses), so the rule is gated on the device actually having a
    // folding feature; without the gate a plain phone in portrait would
    // lose immersive video too. Compose recomputes this live on every
    // fold / rotate configuration change (the manifest handles
    // orientation|screenSize|smallestScreenSize|density in place, no
    // activity recreation), so the bars follow the posture while the video
    // keeps playing. Chosen over a Jetpack WindowManager FoldingFeature
    // lookup because a folded cover window carries no FoldingFeature in
    // its layout info — "folded" would still need a width/feature guess —
    // and this width signal is already the codebase's established fold
    // detector (OsdSingleRowMinSmallestWidthDp, SpeedSwipeWide-
    // MinSmallestWidthDp).
    val hasFoldingFeature = remember {
        val pm = context.packageManager
        pm.hasSystemFeature("android.hardware.sensor.hinge") ||
            pm.hasSystemFeature("android.hardware.foldable") ||
            pm.hasSystemFeature("android.hardware.sensor.hinge_angle")
    }
    // Sticky manual override: once the user toggles OUT of full screen with
    // the toolbar button, the automatic rule stands down — the bars stay up
    // through every fold and rotation — until the same button toggles back
    // in, or the player closes (which resets it in the effect below).
    // Toggling back IN hands control to the automatic rule, which
    // immediately re-exits full screen if the phone is folded + portrait at
    // that moment (intended).
    var manualFullScreenOut by remember { mutableStateOf(false) }
    val autoFullScreen = !(hasFoldingFeature &&
        configuration.smallestScreenWidthDp <
            PlayerConfig.FoldedCoverMaxSmallestWidthDp &&
        portrait)
    val fullScreen = !manualFullScreenOut && autoFullScreen
    // Native over-scroll driver for inertial panning (same physics Android
    // uses for lists / scroll views), ticked per display frame from a coroutine.
    val flingScroller = remember { OverScroller(context) }
    var flingJob by remember { mutableStateOf<Job?>(null) }
    val telemetry = remember { App.get().telemetry }
    val window = remember { (context as? Activity)?.window }
    val view = LocalView.current
    // Per-activity brightness value, PlayerConfig.BrightnessMinValue (-1)..1.
    // 0..1 is the window screenBrightness override; 0 = the screen's minimum
    // backlight (the override floor — lower than the old 0.01 slider floor,
    // which sat ABOVE the hardware minimum and made a drag-down RAISE the
    // screen on devices auto-brightness had already dimmed further). Values
    // below 0 keep the override pinned at that floor and drive the dim
    // overlay below — the Screen Filter method of going darker than the
    // system allows. Restored on exit so the rest of the app keeps the
    // system setting. BRIGHTNESS_OVERRIDE_NONE (-1) means "follow system";
    // in that case the slider seeds by brightness mode — the stored
    // system int in manual mode, the app's remembered value under
    // adaptive — never coerced up: a system level under the old floor
    // must stay under it.
    // Raw system screen brightness (0..255), read fresh on every
    // call, or null when the read fails. Only meaningful in manual
    // brightness mode, where it is the level in effect.
    fun readSystemBrightnessRaw(): Int? = runCatching {
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS,
        )
    }.getOrNull()

    // True when the system brightness mode is automatic (adaptive).
    // Read fresh on every call; a failed read counts as manual so the
    // capture keeps the v190 behavior on devices that hide the mode.
    fun readBrightnessAutomatic(): Boolean = runCatching {
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
        )
    }.getOrDefault(Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) ==
        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    var brightness by remember {
        mutableFloatStateOf(
            BrightnessCapture.startValue(
                appSetValue = window?.attributes?.screenBrightness
                    ?.takeIf { it in 0f..1f },
                rememberedBrightness = App.get().settings.rememberedBrightness,
                storedBrightness = readSystemBrightnessRaw(),
                automaticMode = readBrightnessAutomatic(),
                fallback = 0.5f,
            )
        )
    }
    // True once the user has set a custom brightness this player session.
    // The window override below only ever applies a modified value, so an
    // untouched player always follows the system brightness.
    var brightnessModified by remember { mutableStateOf(false) }

    // Apply the override to the window only while the player is the visible
    // foreground UI. Negative values (overlay territory) write the floor: the
    // framework clamps the override at the hardware minimum, and the dim
    // overlay below composites the rest. Entering PiP or being hidden to the
    // background (e.g. audio-only playback after swiping home) clears it so
    // the system brightness slider owns the screen; returning to the
    // foreground re-applies the modified value.
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember {
        mutableStateOf(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(brightness, brightnessModified, inPip, foreground) {
        val w = window ?: return@LaunchedEffect
        val lp = w.attributes
        lp.screenBrightness =
            if (brightnessModified && foreground && !inPip) brightness.coerceAtLeast(0f)
            else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        w.attributes = lp
    }

    // Full-screen while in the player, driven by the fold-aware rule above
    // plus the sticky manual override: the rule alone wants the status and
    // navigation bars hidden nearly everywhere, manual-out pins them shown
    // regardless of fold state or orientation, and exiting the player
    // always restores them so the library/browser file manager keeps its
    // normal system bars — and forgets the sticky override. Re-applies on
    // every rule/override change (fold, rotate, toolbar toggle) without
    // touching playback; the bars still reappear transiently on a swipe
    // while full screen (systemBarsBehavior). Also restore the pre-player
    // screen-brightness override on exit.
    //
    // The decision goes through [systemBars] and is re-applied on every
    // foreground regain (ON_RESUME, window focus gain): some devices
    // (Alldocube tablet, 2026-12) re-show the bars behind the app on a
    // task-switch return, and a change-only apply left them stuck visible
    // until the toolbar toggle was used twice. The manual-out override is
    // part of the decision, so a regain never fights the user's explicit
    // non-fullscreen choice.
    val systemBars = remember(window) {
        SystemBars(
            hide = {
                window?.let { WindowCompat.getInsetsController(it, it.decorView) }
                    ?.hide(SystemBars.BARS)
            },
            show = {
                window?.let { WindowCompat.getInsetsController(it, it.decorView) }
                    ?.show(SystemBars.BARS)
            },
        )
    }
    DisposableEffect(window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = SystemBars.SWIPE_BEHAVIOR
        val originalBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val focusListener =
            android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) systemBars.apply()
            }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) systemBars.apply()
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            manualFullScreenOut = false
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.let { w ->
                val lp = w.attributes
                lp.screenBrightness = originalBrightness
                w.attributes = lp
            }
        }
    }
    LaunchedEffect(fullScreen, inPip) {
        systemBars.decide(hidden = fullScreen && !inPip)
    }

    // Follow the device sensor for rotation in all four orientations, but
    // only when the system auto-rotate toggle is on; when it's off, fall
    // back to the system default (UNSPECIFIED) so the user rotation lock
    // keeps the player in its current orientation AND the system's manual
    // rotate suggestion (the corner icon) still appears after rotating the
    // device. LOCKED would also hold the orientation but is a fixed
    // orientation request, which makes the system suppress the suggestion —
    // apps without one get the icon, so use UNSPECIFIED to match. Re-check
    // live so flipping the toggle while playing takes effect immediately.
    DisposableEffect(context) {
        val activity = context as? Activity
        val original = activity?.requestedOrientation

        fun applyRotationSetting() {
            activity ?: return
            val autoRotate = Settings.System.getInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                0,
            ) == 1
            activity.requestedOrientation = if (autoRotate) {
                ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }

        applyRotationSetting()
        // FULL_SENSOR has no sensor input while the display is off, so the
        // system falls back to portrait on screen off and the player must
        // rotate back on wake. Lock the orientation in effect when the
        // player pauses (screen off, PiP, background) and restore sensor
        // rotation on resume, so screen off and on changes nothing.
        val pauseObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> activity?.let { a ->
                    @Suppress("DEPRECATION")
                    val rotation = a.windowManager.defaultDisplay.rotation
                    a.requestedOrientation = orientationForRotation(rotation)
                }
                Lifecycle.Event.ON_RESUME -> {
                    // Keep the lock briefly so wake shows the locked
                    // orientation, then hand back to the sensor.
                    Handler(Looper.getMainLooper()).postDelayed(
                        { applyRotationSetting() }, 1500,
                    )
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(pauseObserver)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = applyRotationSetting()
        }
        context.contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
            false,
            observer,
        )
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(pauseObserver)
            context.contentResolver.unregisterContentObserver(observer)
            activity?.requestedOrientation = original
                ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Keep the screen awake while a video file is open in the player, even
    // when paused — the system screen-off timeout is disabled for the whole
    // player session and restored on exit.
    DisposableEffect(view) {
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(uri, view) {
        view.keepScreenOn = uri != null
    }

    LaunchedEffect(c) {
        speed = c?.playbackParameters?.speed ?: 1.0f
        while (true) {
            val p = c
            if (p != null && !dragging) {
                position = p.currentPosition.coerceAtLeast(0L)
                duration = if (p.duration > 0) p.duration else 0L
                isPlaying = p.isPlaying
                videoSize = p.videoSize
                ended = p.playbackState == Player.STATE_ENDED
                // Displayed speed follows the player's actual speed, so
                // the pill can never show a speed the player is not
                // using (it used to keep the previous item's value
                // while the new item played at 1x). Skipped while the
                // user is dragging a slider or swiping, when the state
                // is the gesture's target ahead of the throttled writes.
                if (!interacting) speed = p.playbackParameters.speed
            }
            delay(300)
        }
    }

    // Keep S+ auto-enter PiP in sync with playback state / video aspect.
    // While playing, swiping up to home (or pressing home) pops the video
    // out; while paused it doesn't — same as YouTube.
    LaunchedEffect(isPlaying, videoSize, inPip) {
        (context as? MainActivity)?.updatePipParams(videoSize, autoEnter = isPlaying && !inPip)
    }

    // Returning from picture-in-picture: show the controls so the player
    // greets the user with its full UI instead of a bare video.
    LaunchedEffect(inPip) {
        if (!inPip) controlsVisible = true
    }

    // When the video ends while floating in PiP, leave PiP (the window
    // would otherwise sit on a frozen last frame) — other media apps close
    // their PiP window on end too.
    LaunchedEffect(ended, inPip) {
        if (ended && inPip) (context as? Activity)?.moveTaskToBack(false)
    }

    LaunchedEffect(controlsVisible, isPlaying, dragging, interacting, locked, controlsActivity) {
        if (controlsVisible && isPlaying && !dragging && !interacting) {
            delay(PlayerConfig.ControlsAutoHideMs)
            controlsVisible = false
        }
    }

    // Reset zoom/pan whenever the media item changes so a stale zoom from a
    // previous video doesn't carry over.
    LaunchedEffect(uri) {
        zoom = 1f
        panX = 0f
        panY = 0f
        zoomLocked = false
    }

    LaunchedEffect(zoom, panX, panY, playerView) {
        val v = playerView ?: return@LaunchedEffect
        v.scaleX = zoom
        v.scaleY = zoom
        v.translationX = panX
        v.translationY = panY
    }

    // Read the current item's display aspect from its container
    // metadata (decoder-independent) whenever the item changes.
    LaunchedEffect(uri) {
        metadataAspect = 0f
        val u = uri?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        metadataAspect = withContext(Dispatchers.IO) {
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, Uri.parse(u))
                    val w = r.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                    )?.toFloatOrNull() ?: 0f
                    val h = r.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                    )?.toFloatOrNull() ?: 0f
                    val rot = r.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                    )?.toIntOrNull() ?: 0
                    if (w > 0f && h > 0f) {
                        if (rot % 180 == 0) w / h else h / w
                    } else {
                        0f
                    }
                } finally {
                    r.release()
                }
            }.getOrDefault(0f)
        }
    }

    // Pin the content frame's aspect to the best known display
    // aspect: the decoder's report when it is valid, the container
    // metadata until then (and whenever the report drops back to
    // unknown). Keyed on videoSize as well so a decoder report that
    // resets the frame to no-aspect gets re-pinned from the same
    // values.
    val reportedAspect =
        if (videoSize.width > 0 && videoSize.height > 0) {
            videoSize.width * videoSize.pixelWidthHeightRatio /
                videoSize.height
        } else {
            0f
        }
    val frameAspect = if (reportedAspect > 0f) reportedAspect
        else metadataAspect
    LaunchedEffect(frameAspect, playerView, videoSize) {
        val v = playerView ?: return@LaunchedEffect
        if (frameAspect > 0f) {
            v.findViewById<AspectRatioFrameLayout>(
                androidx.media3.ui.R.id.exo_content_frame
            )?.setAspectRatio(frameAspect)
        }
    }

    // --- Configurable gesture bindings ---
    // Transient brightness indicator for gesture-driven changes: bumps of
    // [brightnessHudSeq] show a center-screen level pill for ~2s (the OSD
    // slider row only exists while the controls are visible, which they
    // usually aren't when gesturing on the video).
    var brightnessHud by remember { mutableStateOf(false) }
    var brightnessHudSeq by remember { mutableIntStateOf(0) }
    // True while a live two-finger brightness swipe is in flight — keeps the
    // pill on screen for the whole gesture (brightnessHudSeq only lingers it
    // ~2s after a discrete step).
    var swipingBrightness by remember { mutableStateOf(false) }
    // Two-finger hold-to-arm feedback: while two RESTING fingers charge the
    // swipe mode, a soft glow fills at each fingertip
    // ([twoFingerHoldProgress] 0..1 over the brightness hold duration); when the hold
    // completes the rings flash ([armedFlashSeq] bumps a ~400ms fade) to
    // confirm the gesture locked — from there vertical dragging adjusts
    // brightness and pinch interpretation is suspended.
    var holdGlowOn by remember { mutableStateOf(false) }
    var twoFingerHoldProgress by remember { mutableFloatStateOf(0f) }
    var holdGlowA by remember { mutableStateOf(Offset.Zero) }
    var holdGlowB by remember { mutableStateOf(Offset.Zero) }
    // False while the glow/flash belongs to the TWO-finger hold (rings at
    // both fingertips); true for the one-finger double-tap-hold arming
    // (a single ring at holdGlowA). Set at each glow start, read by both
    // the fill and the lock-in flash below.
    var holdGlowSingle by remember { mutableStateOf(false) }
    var armedFlashSeq by remember { mutableIntStateOf(0) }
    var armedFlashAlpha by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(armedFlashSeq) {
        if (armedFlashSeq == 0) return@LaunchedEffect
        // Wall-clock fade, never a frame tween: on API 24 stacks the
        // frame clock can hand a tween its whole duration in one tick,
        // so the ring flash vanished in a single frame.
        val startMs = SystemClock.uptimeMillis()
        while (true) {
            val elapsed = SystemClock.uptimeMillis() - startMs
            armedFlashAlpha = (1f - elapsed / 400f).coerceIn(0f, 1f)
            if (elapsed >= 400L) break
            delay(16L)
        }
    }
    LaunchedEffect(brightnessHudSeq) {
        if (brightnessHudSeq == 0) return@LaunchedEffect
        brightnessHud = true
        delay(2000)
        brightnessHud = false
    }

    // Same pattern for tap-swipe volume: bumps of [volumeHudSeq] show a
    // right-edge level slider for ~2s; [swipingVolume] holds it up for the
    // whole live gesture.
    var volumeHud by remember { mutableStateOf(false) }
    var volumeHudSeq by remember { mutableIntStateOf(0) }
    var swipingVolume by remember { mutableStateOf(false) }
    // Which edge the slider hugs: the OPPOSITE side of the screen from the
    // finger that summoned it (swipe on the right -> slider on the left),
    // so the hand never covers its own feedback.
    var volumeHudLeft by remember { mutableStateOf(false) }
    LaunchedEffect(volumeHudSeq) {
        if (volumeHudSeq == 0) return@LaunchedEffect
        volumeHud = true
        delay(2000)
        volumeHud = false
    }

    // Same pattern for tap-swipe speed: bumps of [speedHudSeq] show a
    // speed pill for ~2s; [swipingSpeed] holds it up for the whole live
    // gesture. The pill hugs the LEFT or RIGHT edge — whichever the
    // swiping finger moves AWAY from (a right-swipe pins it left) — so
    // the finger never covers its own feedback and the pill never
    // overlaps the top/bottom OSD chrome the way a center placement
    // would when the controls are open.
    var speedHud by remember { mutableStateOf(false) }
    var speedHudSeq by remember { mutableIntStateOf(0) }
    var swipingSpeed by remember { mutableStateOf(false) }
    var speedHudLeft by remember { mutableStateOf(false) }
    LaunchedEffect(speedHudSeq) {
        if (speedHudSeq == 0) return@LaunchedEffect
        speedHud = true
        delay(2000)
        speedHud = false
    }

    // The gesture drives the SYSTEM media stream (STREAM_MUSIC — what the
    // hardware volume keys change), not a per-player multiplier: one shared
    // level across the OS. The slider reads the stream back after every
    // change, so it shows exactly what the system holds (clamped to the
    // device's integer steps), even if something else moved the volume.
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    fun streamVolumeFraction(): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val v = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return if (max <= 0) 0f else v.toFloat() / max
    }
    var volumePct by remember {
        mutableIntStateOf((streamVolumeFraction() * 100).toInt())
    }
    fun applyStreamVolume(fraction: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (fraction * max).roundToInt().coerceIn(0, max)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
        volumePct = (streamVolumeFraction() * 100).toInt()
    }
    fun nudgeStreamVolume(direction: Int) {
        runCatching {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, direction, 0
            )
        }
        volumePct = (streamVolumeFraction() * 100).toInt()
    }

    // The map is snapshot state (Settings remaps recompose readers), mirrored
    // into a plain holder the long-running pointerInput coroutine reads —
    // same always-fresh pattern as [OsdHitRects].
    val appSettings = App.get().settings
    val gestureMap by appSettings.gestureMapState
    val brightnessHoldMs by appSettings.brightnessHoldMsState
    val gestures = remember { GestureDispatch() }
    LaunchedEffect(gestureMap) { gestures.map = gestureMap }
    // Plain fields, refreshed every composition. The pointerInput coroutine
    // must not read these snapshots directly — they go stale for the life of
    // the coroutine (same trap as [OsdHitRects]).
    gestures.controlsVisible = controlsVisible
    gestures.zoomLocked = zoomLocked
    gestures.brightnessHoldMs = brightnessHoldMs
    gestures.positionMs = position
    gestures.durationMs = duration
    gestures.densityDpi = context.resources.displayMetrics.densityDpi

    val doubleTapSlopPx = with(LocalDensity.current) {
        PlayerConfig.DoubleTapSlopDp.dp.toPx()
    }
    // Fold-aware speed-swipe sweep (see PlayerConfig.SpeedSwipeWide-
    // MinSmallestWidthDp): wide/unfolded screens sweep the speed range in
    // half a window width, phone-width screens in the full width. Read
    // outside the gesture coroutine and keyed into it — the coroutine
    // restarts when the fold state changes, so a stale fraction can never
    // outlive a fold/unfold.
    val wideScreen =
        LocalConfiguration.current.smallestScreenWidthDp >=
            PlayerConfig.SpeedSwipeWideMinSmallestWidthDp
    val tapSwipeSlopPx = with(LocalDensity.current) {
        PlayerConfig.TapSwipeSlopDp.dp.toPx()
    }
    val twoFingerSwipeSlopPx = with(LocalDensity.current) {
        PlayerConfig.TwoFingerSwipeSlopDp.dp.toPx()
    }
    val twoFingerPinchSlopPx = with(LocalDensity.current) {
        PlayerConfig.TwoFingerPinchSlopDp.dp.toPx()
    }

    // Only records the value — the LaunchedEffect above owns the window
    // (applying or clearing the override as foreground/PiP state changes).
    // Also remembers the level (persisted): under adaptive brightness it
    // is what the next session's capture seeds from, there being no
    // readable effective level.
    fun applyBrightness(v: Float) {
        brightness = v
        brightnessModified = true
        App.get().settings.setRememberedBrightness(v)
    }

    // Captures the effective current brightness for an arming
    // brightness gesture and makes it the slider's current value.
    // When the app has set a brightness this session, that value is
    // the effective one. Otherwise the route is the system brightness
    // mode: in manual mode the stored int (the real level there) is
    // read fresh now; in automatic (adaptive) mode the stored int is
    // only the last manual level, so the capture starts from the last
    // brightness the user set inside the app instead. The capture
    // writes no brightness: brightnessModified is left exactly as it
    // was, so the window effect above keeps following the system until
    // a real swipe after arming calls applyBrightness.
    fun captureBrightnessStart(): Float {
        val start = BrightnessCapture.startValue(
            appSetValue = if (brightnessModified) brightness else null,
            rememberedBrightness = App.get().settings.rememberedBrightness,
            storedBrightness = readSystemBrightnessRaw(),
            automaticMode = readBrightnessAutomatic(),
            fallback = brightness,
        )
        brightness = start
        return start
    }

    // Toggle zoom: out to 1x, or in to the saved pinch target centered on
    // the triggering tap/hold position.
    fun toggleZoomAt(pos: Offset, w: Float, h: Float, center: Offset) {
        // The lock gate lives in ZoomPan: while the zoom lock is on the
        // transform comes back unchanged, so a tap-and-hold resting on
        // the screen for a better grip cannot toggle the zoom.
        val t = ZoomPan.toggleZoom(
            ZoomPan.Transform(zoom, panX, panY),
            pos.x, pos.y, center.x, center.y, w, h,
            savedZoom, locked = gestures.zoomLocked,
        )
        zoom = t.zoom
        panX = t.panX
        panY = t.panY
    }

    // Runs whichever player function [action] names. The position matters
    // only for zoom centering.
    fun performGestureAction(
        action: PlayerAction,
        pos: Offset,
        w: Float,
        h: Float,
        center: Offset,
    ) {
        when (action) {
            PlayerAction.NONE -> {}
            PlayerAction.TOGGLE_CONTROLS -> {
                controlsVisible = !controlsVisible
                // The gesture coroutine reads the holder, not the snapshot —
                // a write from in here would otherwise stay invisible to the
                // rest of this (and the next) gesture.
                gestures.controlsVisible = controlsVisible
            }
            PlayerAction.TOGGLE_ZOOM -> toggleZoomAt(pos, w, h, center)
            PlayerAction.TOGGLE_PLAY_PAUSE -> c?.togglePlayPause()
            PlayerAction.SEEK_BACK -> c?.seekBack()
            PlayerAction.SEEK_FORWARD -> c?.seekForward()
            PlayerAction.BRIGHTNESS_UP -> {
                // Step from the mode-aware captured level, not from
                // the slider's open seed: without the capture the
                // first press under adaptive brightness would jump
                // the slider's stale value plus a step.
                applyBrightness(
                    (captureBrightnessStart() + PlayerConfig.BrightnessGestureStep)
                        .coerceAtMost(1f)
                )
                brightnessHudSeq++
            }
            PlayerAction.BRIGHTNESS_DOWN -> {
                applyBrightness(
                    (captureBrightnessStart() - PlayerConfig.BrightnessGestureStep)
                        .coerceAtLeast(PlayerConfig.BrightnessMinValue)
                )
                brightnessHudSeq++
            }
            PlayerAction.SPEED_UP -> {
                speed = (speed + PlayerConfig.SpeedGestureStep)
                    .coerceAtMost(PlayerConfig.MaxPlaybackSpeed)
                c?.playbackParameters = PlaybackParameters(speed)
                speedHudLeft = true   // rightward action -> pill on the left
                speedHudSeq++
            }
            PlayerAction.SPEED_DOWN -> {
                speed = (speed - PlayerConfig.SpeedGestureStep)
                    .coerceAtLeast(PlayerConfig.MinPlaybackSpeed)
                c?.playbackParameters = PlaybackParameters(speed)
                speedHudLeft = false  // leftward action -> pill on the right
                speedHudSeq++
            }
            PlayerAction.VOLUME_UP -> {
                nudgeStreamVolume(AudioManager.ADJUST_RAISE)
                volumeHudLeft = pos.x >= w / 2f
                volumeHudSeq++
            }
            PlayerAction.VOLUME_DOWN -> {
                nudgeStreamVolume(AudioManager.ADJUST_LOWER)
                volumeHudLeft = pos.x >= w / 2f
                volumeHudSeq++
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(locked, c, inPip, showTrim, wideScreen) {
                if (locked || inPip || showTrim) return@pointerInput
                awaitEachGesture {
                    val first = awaitFirstDown()
                    // A new touch interrupts any in-flight inertial pan.
                    flingJob?.cancel()
                    flingJob = null

                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    // Horizontal distance that sweeps the whole speed range
                    // (half the width on wide/unfolded screens).
                    val speedSweepPx =
                        w * (if (wideScreen) {
                            PlayerConfig.SpeedSwipeWideSweepFraction
                        } else {
                            1f
                        })
                    val center = Offset(w / 2f, h / 2f)
                    // Reserve the top and bottom edges as no-pan dead zones so
                    // a system swipe (notifications from the top, nav bar from
                    // the bottom) doesn't also drag the zoomed video.
                    val dead = PlayerConfig.PanDeadZoneFraction
                    val deadZone =
                        first.position.y <= h * dead ||
                            first.position.y >= h * (1f - dead)
                    var maxPointers = 1
                    // Every pointer currently down, across ALL input devices.
                    // A MotionEvent only lists the pointers of the device that
                    // produced it, so counting event.changes misses two-finger
                    // gestures when the touchscreen is split across devices
                    // (e.g. the emulator's one-finger-per-device virtio
                    // inputs). Keyed by PointerId (unique per device), value
                    // is the pointer's latest position.
                    val downIds = LinkedHashMap<PointerId, Offset>()
                    var significantMove = false
                    var singleFingerPanned = false
                    var longPressFired = false
                    var prevCount = 1
                    var prevDist = 0f
                    var prevFocal = first.position
                    var singlePrev = first.position
                    // Two-finger slop is measured from where the second finger
                    // landed, not per-frame. Per-frame deltas on a 120Hz
                    // display are often only a few pixels — well under
                    // touchSlop — so a real pan would otherwise look like a
                    // two-finger tap and toggle play/pause on lift.
                    var twoFingerOriginFocal = Offset.Zero
                    var twoFingerOriginDist = 0f
                    // Per-finger origins, captured with the focal/dist pair
                    // above — the live classifier compares how similarly the
                    // two fingers have moved (parallel swipe) vs. how
                    // differently (pinch).
                    var twoFingerOriginA = Offset.Zero
                    var twoFingerOriginB = Offset.Zero
                    // Live two-finger gesture mode. Committed mid-gesture as
                    // soon as the motion is unambiguous (see the classifier
                    // below); UNDECIDED two-finger motion applies no transform.
                    var twoFingerMode = TwoFingerMode.UNDECIDED
                    // No travel threshold after the hold arms: the hold
                    // itself separates a tap from this gesture, so the
                    // first movement of either finger adjusts brightness
                    // from the arm position. A lift with no movement fires
                    // nothing: the hold armed, so this was a hold, not a tap.
                    // Hold-to-arm watch for the two-finger swipe: fills the
                    // fingertip glow over the brightness hold duration, then locks the
                    // gesture into SWIPE. Cancelled by any motion past slop
                    // (the swipe must be HELD into), by pinch commitment,
                    // and at gesture end.
                    var twoFingerHoldJob: Job? = null
                    // Hold-to-arm watch for the tap plus held second
                    // press brightness gesture: created only when this
                    // down follows one completed tap. Fills the
                    // fingertip glow over the brightness hold duration, then arms. Any motion past touch
                    // slop, a second finger, or an early lift cancels it —
                    // the tap-swipe / pan behavior takes over exactly as
                    // before the arming existed.
                    var dtapHoldJob: Job? = null
                    // Set when the arming hold completes. From here the
                    // gesture owns the screen: vertical travel tracks
                    // brightness (continuous mapping) and nothing else
                    // applies — no tap-swipe, no pan, no scrub, no zoom.
                    var dtapHoldArmed = false
                    var dtapHoldStartBrightness = 0f
                    var dtapHoldStartVolume = 0f
                    var dtapHoldStartY = 0f
                    // Set once the armed drag passes the swipe slop from the
                    // arm anchor; before it the gesture applies nothing (a
                    // resting double-tap-hold never leaks a level change),
                    // mirroring the two-finger swipe commit gate.
                    var dtapHoldCommitted = false
                    // Brightness-swipe anchors, captured when the swipe
                    // commits (mid-gesture), so re-anchoring the origin on a
                    // pointer re-land can't eat the accumulated swipe.
                    var swipeStartBrightness = 0f
                    var swipeStartFocalY = 0f
                    // End-of-two-finger-phase snapshot, for classifying a
                    // vertical two-finger swipe on lift.
                    var twoFingerLastFocal = Offset.Zero
                    // Tap-swipe state: armed at the top of the gesture when a
                    // recent single tap precedes this down, committed to
                    // volume/speed tracking once travel is dominantly vertical
                    // (volume) or horizontal (speed) past slop (see the
                    // single-finger branch).
                    var tapSwipeActive = false
                    // Controls-visible horizontal scrub. [scrubbing] is the
                    // in-flight latch; [didScrub] stays set after commit so
                    // lift can tell a scrub from a pan. [panAxisLocked] is the
                    // vertical sibling: once the slide is vertical, it pans
                    // (when zoomed) and never switches into a scrub.
                    var scrubbing = false
                    var didScrub = false
                    var panAxisLocked = false
                    var twoFingerSeen = false
                    var scrubAnchorMs = 0L
                    var scrubAnchorX = 0f
                    var lastScrubTarget = -1L
                    var lastScrubAt = 0L
                    // Which axis the swipe committed on. Vertical = volume,
                    // horizontal = speed; picked once at commit and never
                    // switched mid-gesture.
                    var tapSwipeHorizontal = false
                    var volumeSwipeStart = 0f
                    var volumeSwipeStartY = 0f
                    // Speed-swipe anchors, same shape as the volume ones:
                    // speed at commit, and the x it started from, so the
                    // full screen width maps onto the whole speed range.
                    var speedSwipeStart = 1f
                    var speedSwipeStartX = 0f
                    // The exact speed last written to the player, when it
                    // was written, and how many writes this gesture made
                    // (telemetry). Init from the controller so a new gesture
                    // never re-applies the speed playback is already running
                    // — each playbackParameters write reconfigures the audio
                    // pipeline, and a redundant one is pure crackle risk.
                    var lastAppliedSpeed =
                        c?.playbackParameters?.speed
                            ?: PlayerConfig.MinPlaybackSpeed
                    var lastSpeedApplyAt = 0L
                    var speedApplies = 0
                    val velocity = VelocityTracker()

                    val trace = GestureTrace().apply {
                        startT = SystemClock.uptimeMillis()
                        startZoom = zoom
                        startPanX = panX
                        startPanY = panY
                    }
                    velocity.addPosition(SystemClock.uptimeMillis(), first.position)

                    val doubleTapTimeoutMs = viewConfiguration.doubleTapTimeoutMillis

                    // Second tap of a double tap? If a single-tap action is
                    // still pending (within the double-tap window and slop of
                    // the last tap), cancel it — this gesture resolves as the
                    // double's second tap if it stays a tap, or as nothing if
                    // it drags, holds, or grows a third finger.
                    val chainWindow = gestures.lastTapUpAt != 0L &&
                        SystemClock.uptimeMillis() - gestures.lastTapUpAt <=
                            doubleTapTimeoutMs &&
                        (first.position - gestures.lastTapPos).getDistance() <=
                            doubleTapSlopPx
                    // Completed taps in this chain before this press: 0
                    // for a fresh press (a plain press and hold, which
                    // never arms brightness), 1 for the press after one
                    // tap (the held second press, which arms it).
                    val priorTaps = if (chainWindow) gestures.consecutiveTaps else 0
                    val downForDoubleTap = priorTaps >= 1
                    if (priorTaps > 0) {
                        gestures.pendingTap?.cancel()
                        gestures.pendingTap = null
                    }

                    // A vertical swipe that follows a recent single tap is
                    // the swipe half of a tap-swipe (volume by default). Same
                    // window/slop shape as the double-tap check above, but
                    // with its own slightly longer window — the single-tap
                    // action may already have fired by the time the swipe
                    // starts, which is fine.
                    val tapSwipeArmed = gestures.lastTapUpAt != 0L &&
                        SystemClock.uptimeMillis() - gestures.lastTapUpAt <=
                            PlayerConfig.TapSwipeWindowMs &&
                        (first.position - gestures.lastTapPos).getDistance() <=
                            doubleTapSlopPx

                    // Captured at down so a controls auto-hide or a position
                    // tick mid-slide can't reclassify the gesture. A preceding
                    // tap keeps the tap-swipe (speed/volume) path — seeking
                    // here would steal it during the slop gap, before the
                    // tap-swipe's own slop commits.
                    val seekDurationMs = gestures.durationMs
                    val seekMode = gestures.controlsVisible &&
                        seekDurationMs > 0L &&
                        !osdHits.contains(first.position) &&
                        !tapSwipeArmed

                    // Tap-and-hold fires the long-press action (toggle zoom by
                    // default). The hold is VISIBLE: a fingertip glow fills over
                    // the whole delay and a ring flash confirms the fire, so a
                    // deliberate hold never feels like an instant misfire.
                    // Cancelled if the finger moves past slop or a second finger
                    // joins (the glow dies with the job). A press that could
                    // still be the second half of a double tap or a tap-swipe
                    // never arms it at all: a lazy second press used to fire
                    // TOGGLE_ZOOM mid-gesture and dump a zoomed video back to 1x
                    // under the double-tap / volume attempt.
                    // Tap-and-hold fires the long-press action (toggle zoom by
                    // default). The hold is VISIBLE: a fingertip glow fills over
                    // the whole delay and a ring flash confirms the fire, so a
                    // deliberate hold never feels like an instant misfire.
                    // Cancelled if the finger moves past slop or a second finger
                    // joins (the glow dies with the job). A press that could
                    // still be the second half of a double tap or a tap-swipe
                    // never arms it at all: a lazy second press used to fire
                    // TOGGLE_ZOOM mid-gesture and dump a zoomed video back to 1x
                    // under the double-tap / volume attempt.
                    //
                    // The gate is WALL-CLOCK (awaitHoldMs), never the glow
                    // tween: the tween is the visual fill only. Gating on the
                    // animation lets a frame-clock leap finish a 400ms tween
                    // one tick into a tap, and every tap then fires the
                    // long-press zoom (v172 regression on the API 24 MediaPad).
                    val downAtMs = trace.startT
                    val longPressJob: Job? =
                        if (HoldArmPolicy.longPressSuppressed(priorTaps) || tapSwipeArmed) null
                        else scope.launch {
                            // A hold that lands on the OSD chrome does nothing —
                            // don't even glow, only holds on the video act.
                            if (gestures.controlsVisible && osdHits.contains(first.position)) {
                                return@launch
                            }
                            // Visual only: a fresh single-finger press
                            // shows no glow (HoldGlowPolicy). The glow
                            // plays only on the held second press of a
                            // tap chain and on the two-finger hold. The
                            // wall-clock gate below still runs and still
                            // fires its action at the threshold.
                            if (HoldGlowPolicy.plays(priorTaps, 1)) {
                                holdGlowSingle = true
                                holdGlowA = singlePrev
                                holdGlowB = singlePrev
                                twoFingerHoldProgress = 0f
                                holdGlowOn = true
                                launch { driveHoldGlow(downAtMs, PlayerConfig.ControlsLongPressMs) { twoFingerHoldProgress = it } }
                            }
                            awaitHoldMs(downAtMs, PlayerConfig.ControlsLongPressMs)
                            if (BuildConfig.DEBUG) {
                                Log.w(
                                    "GestureHold",
                                    "gate open wallMs=" +
                                        (SystemClock.uptimeMillis() - downAtMs) +
                                        " sigMove=$significantMove ptrs=$maxPointers",
                                )
                            }
                            // A lift before now cancelled this job at gesture-end
                            // cleanup, so reaching this line means the finger is
                            // still resting.
                            if (!significantMove && maxPointers < 2) {
                                // Re-check chrome: the controls may have auto-hidden
                                // or appeared while the glow ran.
                                if (gestures.controlsVisible && osdHits.contains(first.position)) {
                                    holdGlowOn = false
                                    twoFingerHoldProgress = 0f
                                    return@launch
                                }
                                longPressFired = true
                                holdGlowOn = false
                                twoFingerHoldProgress = 0f
                                if (HoldGlowPolicy.plays(priorTaps, 1)) {
                                    armedFlashSeq++
                                }
                                if (BuildConfig.DEBUG) {
                                    Log.w(
                                        "GestureHold",
                                        "longPress fired wallMs=" +
                                            (SystemClock.uptimeMillis() - downAtMs),
                                    )
                                }
                                val action = gestures.map[PlayerGesture.LONG_PRESS]
                                    ?: PlayerAction.NONE
                                trace.type = "longPress"
                                trace.note("action=$action")
                                trace.endT = SystemClock.uptimeMillis()
                                trace.endZoom = zoom
                                trace.endPanX = panX
                                trace.endPanY = panY
                                telemetry.event("gesture", trace.toPayload())
                                performGestureAction(action, first.position, w, h, center)
                            } else {
                                holdGlowOn = false
                                twoFingerHoldProgress = 0f
                            }
                        }

                    // Live (continuous) tracking modes, resolved from the
                    // gesture map once per gesture. A pair of swipe directions
                    // still bound to matching up/down steps tracks that level
                    // continuously; any other mapping keeps the discrete
                    // fire-on-lift dispatch through the gesture map.
                    val swipeContinuous = GestureLiveModes.twoFingerSwipe(gestures.map)
                    val tapSwipeContinuous = GestureLiveModes.tapSwipe(gestures.map)
                    val tapSwipeSpeedContinuous =
                        GestureLiveModes.tapSwipeSpeed(gestures.map)
                    // The double-tap-hold drag tracks brightness or volume
                    // live depending on its bound pair (defaults bind volume).
                    val dtapHoldContinuous = GestureLiveModes.doubleTapHold(gestures.map)

                    // Second-press touches (tap, then this press held):
                    // watch for the arming hold (hold, then drag = brightness).
                    // The long-press slot is already refused for these
                    // touches, so the still hold is the free discriminator
                    // between this gesture and a slow double tap: if the
                    // finger stays within touch slop for the whole hold, the
                    // glow completes, the armed ring flash locks in, and the
                    // gesture owns the screen; otherwise today's behavior
                    // runs untouched.
                    dtapHoldJob =
                        if (!HoldArmPolicy.singleFingerArms(priorTaps)) null
                        else scope.launch {
                            // singlePrev is the live finger position (seeded
                            // at down, updated per move) — downIds is NOT
                            // usable here: awaitFirstDown consumed the DOWN
                            // event, so the map stays empty until the first
                            // MOVE reaches the loop (a still hold has none).
                            holdGlowSingle = true
                            holdGlowA = singlePrev
                            holdGlowB = singlePrev
                            twoFingerHoldProgress = 0f
                            holdGlowOn = true
                            val armStartMs = SystemClock.uptimeMillis()
                            launch { driveHoldGlow(armStartMs, BrightnessHold.singleFingerArmMs(gestures.brightnessHoldMs)) { twoFingerHoldProgress = it } }
                            awaitHoldMs(armStartMs, BrightnessHold.singleFingerArmMs(gestures.brightnessHoldMs))
                            // Same still-hold check shape as the long-press
                            // job. A lift before now cancelled this job at
                            // gesture-end cleanup, so reaching this line
                            // means the finger is still resting.
                            if (!significantMove && maxPointers < 2) {
                                // Hold completed: arm. Anchor brightness and
                                // the vertical origin where the finger now
                                // rests — a full screen height of travel
                                // sweeps the whole range (below the screen
                                // minimum that's the dim overlay), same as
                                // the two-finger swipe.
                                dtapHoldArmed = true
                                holdGlowA = singlePrev
                                holdGlowB = singlePrev
                                holdGlowOn = false
                                twoFingerHoldProgress = 0f
                                armedFlashSeq++
                                // Anchors move to commit time (real travel
                                // past the slop); until then nothing applies.
                                dtapHoldStartBrightness = captureBrightnessStart()
                                dtapHoldStartVolume = streamVolumeFraction()
                                dtapHoldStartY = singlePrev.y
                                dtapHoldCommitted = false
                                when (dtapHoldContinuous) {
                                    SwipeLiveMode.BRIGHTNESS -> {
                                        swipingBrightness = true
                                        interacting = true
                                    }
                                    SwipeLiveMode.VOLUME -> {
                                        volumeHudLeft = singlePrev.x >= w / 2f
                                        swipingVolume = true
                                        interacting = true
                                    }
                                    SwipeLiveMode.NONE -> {}
                                }
                            } else {
                                holdGlowOn = false
                                twoFingerHoldProgress = 0f
                            }
                        }

                    // Kill the double-tap-hold arming watch and its glow —
                    // called wherever the touch commits to any other path
                    // (motion past slop, tap-swipe commit, a second finger,
                    // gesture end) so the arming never lingers over a
                    // fallback gesture. Does not clear [dtapHoldArmed]: an
                    // ARMED gesture is resolved by the lift chain, not
                    // cancelled.
                    fun cancelDtapHold() {
                        dtapHoldJob?.cancel()
                        dtapHoldJob = null
                        holdGlowOn = false
                        twoFingerHoldProgress = 0f
                    }

                    // Kill the long-press arming watch and its glow — same
                    // shape as cancelDtapHold: cancelling the job alone would
                    // leave the fingertip glow frozen mid-fill on screen.
                    // Safe while another glow owns the state (two-finger or
                    // double-tap-hold): resetting progress only re-zeroes
                    // what that path manages itself.
                    fun cancelLongPressArm() {
                        longPressJob?.cancel()
                        holdGlowOn = false
                        twoFingerHoldProgress = 0f
                    }

                    // Single-finger pan step. [dx]/[dy] are added to the
                    // current pan; pass the total travel on the frame an
                    // axis first locks (nothing has been applied yet) and
                    // the per-frame delta after that.
                    fun panStep(dx: Float, dy: Float) {
                        if (deadZone) return
                        // The gates live in ZoomPan: the zoom lock
                        // freezes the offset, and a tap-swipe is an
                        // adjustment gesture, never a pan — a gesture
                        // that follows a tap (armed at its down, or
                        // already committed as a tap-swipe) must not
                        // move the picture, zoomed or not. Only a plain
                        // drag, with no tap before it, pans.
                        val t = ZoomPan.pan(
                            ZoomPan.Transform(zoom, panX, panY),
                            dx, dy, w, h,
                            locked = gestures.zoomLocked,
                            tapSwipe = tapSwipeArmed || tapSwipeActive,
                        )
                        if (t.zoom <= 1f) return
                        if (gestures.zoomLocked || tapSwipeArmed || tapSwipeActive) return
                        singleFingerPanned = true
                        panX = t.panX
                        panY = t.panY
                    }

                    fun commitScrub() {
                        if (!scrubbing) return
                        scrubbing = false
                        didScrub = true
                        scrubOverlay = false
                        val target = scrubTargetMs.coerceIn(0L, seekDurationMs)
                        c?.seekInCurrentItem(target)
                        position = target
                        connection.seekedTo(target)
                        dragging = false
                        trace.note("scrub=$target")
                    }

                    // A second finger means this is a brightness/pinch gesture.
                    // Put the playhead back where the slide started.
                    fun cancelScrub() {
                        if (!scrubbing) return
                        scrubbing = false
                        didScrub = false
                        scrubOverlay = false
                        dragging = false
                        val restore = scrubAnchorMs.coerceIn(0L, seekDurationMs)
                        c?.seekInCurrentItem(restore)
                        position = restore
                        trace.note("scrubCancelled")
                    }

                    fun trackScrub(atX: Float) {
                        val target = controlsSeekTargetMs(
                            scrubAnchorMs,
                            atX - scrubAnchorX,
                            gestures.densityDpi,
                            seekDurationMs,
                        )
                        val delta = target - scrubAnchorMs
                        scrubTargetMs = target
                        scrubDeltaMs = delta
                        scrubOverlay = true
                        dragValue = target.toFloat() / seekDurationMs
                        dragging = true
                        val t = SystemClock.uptimeMillis()
                        if (target != lastScrubTarget &&
                            (lastScrubTarget < 0L ||
                                t - lastScrubAt >= PlayerConfig.ControlsSeekMinIntervalMs ||
                                abs(target - lastScrubTarget) >=
                                    PlayerConfig.ControlsSeekMinDeltaMs)
                        ) {
                            lastScrubTarget = target
                            lastScrubAt = t
                            c?.seekInCurrentItem(target)
                        }
                    }

                    try {
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { ch ->
                            if (ch.pressed) downIds[ch.id] = ch.position
                            else downIds.remove(ch.id)
                        }
                        val active = event.changes.filter { it.pressed }
                        val count = downIds.size
                        maxPointers = maxOf(maxPointers, count)
                        val now = SystemClock.uptimeMillis()
                        val transitioned = count != prevCount

                        if (twoFingerTakeover(count, transitioned)) {
                            // Only on the transition into two fingers:
                            // cancelLongPressArm/cancelDtapHold also clear
                            // the shared glow state, so running them on
                            // every two-finger MOVE event (the tablet
                            // streams them while fingers rest) killed the
                            // two-finger hold glow the frame after it
                            // started and zeroed its progress.
                            cancelLongPressArm()
                            // A second finger voids the one-finger arming —
                            // the two-finger classifier (with its own
                            // hold-to-arm swipe) takes over below.
                            cancelDtapHold()
                            dtapHoldArmed = false
                            holdGlowSingle = false
                            // A second finger joining aborts any in-flight
                            // tap-swipe volume/speed tracking (the two-finger
                            // classifier takes over below). A scrub commits
                            // where the finger is — the seek already moved
                            // the picture — and the rest of the gesture is
                            // pinch/pan.
                            if (tapSwipeActive) {
                                // The swipe ends because a second finger
                                // joins (pinch / brightness takeover): land
                                // any speed write the min-interval deferred
                                // so the player ends at the pill's value.
                                if (tapSwipeHorizontal && tapSwipeSpeedContinuous &&
                                    lastAppliedSpeed != speed
                                ) {
                                    c?.playbackParameters = PlaybackParameters(speed)
                                    lastAppliedSpeed = speed
                                    speedApplies++
                                }
                                tapSwipeActive = false
                                swipingVolume = false
                                swipingSpeed = false
                                interacting = false
                            }
                            // Brightness (and pinch) own the gesture. A slide
                            // that already started on the first finger is
                            // undone, and the remaining finger must not seek.
                            twoFingerSeen = true
                            if (scrubbing) cancelScrub()
                        }

                        if (count >= 2) {
                            // Two-finger transform. The swipe is HELD into,
                            // never moved into: two resting fingers arm
                            // swipe mode after the brightness hold duration (a glow fills
                            // at each fingertip over the hold, then locks),
                            // and from then on vertical focal motion drives
                            // brightness continuously while pinch
                            // interpretation is suspended — finger spread
                            // can't zoom, at 1x or zoomed in. Motion before
                            // the hold completes classifies as:
                            //   PINCH — span change beyond slop (a real
                            //     pinch, at any zoom), or non-holding
                            //     two-finger motion while zoomed (focal
                            //     motion pans a zoomed video).
                            // While UNDECIDED no transform applies, so an
                            // aborted gesture can't leave a stray zoom.
                            val a = downIds.values.elementAt(0)
                            val b = downIds.values.elementAt(1)
                            val dist = (a - b).getDistance()
                            val focal = (a + b) / 2f
                            if (transitioned) {
                                twoFingerOriginFocal = focal
                                twoFingerOriginDist = dist
                                twoFingerOriginA = a
                                twoFingerOriginB = b
                                // Fresh two-finger phase: start (or restart)
                                // the hold-to-arm watch, gated on WALL time
                                // from the transition (same reasoning as the
                                // long-press gate: a frame-clock tween is a
                                // visual here, never the threshold).
                                val holdStartMs = SystemClock.uptimeMillis()
                                twoFingerHoldJob?.cancel()
                                twoFingerHoldJob = scope.launch {
                                    twoFingerHoldProgress = 0f
                                    holdGlowSingle = false
                                    holdGlowOn = true
                                    launch { driveHoldGlow(holdStartMs, BrightnessHold.twoFingerArmMs(gestures.brightnessHoldMs)) { twoFingerHoldProgress = it } }
                                    awaitHoldMs(holdStartMs, BrightnessHold.twoFingerArmMs(gestures.brightnessHoldMs))
                                    if (twoFingerMode == TwoFingerMode.UNDECIDED &&
                                        !significantMove && downIds.size >= 2
                                    ) {
                                        // Hold completed: lock into swipe
                                        // mode. Anchor the level and the
                                        // focal position where the fingers
                                        // rest at arm time, so the first
                                        // movement after arming applies.
                                        twoFingerMode = TwoFingerMode.SWIPE
                                        swipeStartBrightness = captureBrightnessStart()
                                        swipeStartFocalY = twoFingerLastFocal.y
                                        holdGlowOn = false
                                        armedFlashSeq++
                                        cancelLongPressArm()
                                        // Show the level pill the moment the
                                        // hold arms, and keep it up while the
                                        // fingers stay down, so the current
                                        // percentage is the scale the drag
                                        // adjusts from. The single-finger
                                        // hold arm does exactly this; without
                                        // it the pill waited for the drag
                                        // commit far into the swipe.
                                        if (swipeContinuous == SwipeLiveMode.BRIGHTNESS) {
                                            swipingBrightness = true
                                            interacting = true
                                        }
                                    }
                                }
                            }
                            if (twoFingerMode == TwoFingerMode.UNDECIDED) {
                                holdGlowA = a
                                holdGlowB = b
                                val focalDx = focal.x - twoFingerOriginFocal.x
                                val focalDy = focal.y - twoFingerOriginFocal.y
                                val focalTravel = hypot(focalDx, focalDy)
                                // How differently the two fingers moved:
                                // ~0 for a parallel swipe, large for a pinch.
                                val fingerDiff =
                                    ((a - twoFingerOriginA) -
                                        (b - twoFingerOriginB)).getDistance()
                                val spanDelta = abs(dist - twoFingerOriginDist)
                                trace.twoFingerTravel = focalTravel + spanDelta
                                // Resting-finger drift does NOT cancel
                                // the hold: real fingers drift past slop
                                // during a 500ms hold, and cancelling
                                // left no re-arm, so the slider only
                                // worked on a lucky still retry. Only a
                                // real pinch (below) kills the arm.
                                if (spanDelta >= twoFingerPinchSlopPx ||
                                    (zoom > 1f &&
                                        focalTravel >= twoFingerSwipeSlopPx)
                                ) {
                                    // A real pinch (span change, any zoom) or
                                    // the two-finger PAN path while zoomed.
                                    twoFingerMode = TwoFingerMode.PINCH
                                    cancelLongPressArm()
                                    twoFingerHoldJob?.cancel()
                                    twoFingerHoldJob = null
                                    holdGlowOn = false
                                    twoFingerHoldProgress = 0f
                                }
                            }
                            if (twoFingerMode == TwoFingerMode.PINCH &&
                                !transitioned && prevDist > 1f
                            ) {
                                val traveled =
                                    (focal - twoFingerOriginFocal).getDistance() +
                                        abs(dist - twoFingerOriginDist)
                                trace.twoFingerTravel = traveled
                                if (traveled > viewConfiguration.touchSlop) {
                                    significantMove = true
                                    cancelLongPressArm()
                                }
                                val scaleFactor =
                                    (dist / prevDist).coerceIn(0.5f, 2.5f)
                                // The transform math and the zoom-lock
                                // gate live in ZoomPan: while the lock is
                                // on the pinch returns the transform
                                // unchanged, so the scale and offset stay
                                // exactly as they were at lock time.
                                val t = ZoomPan.pinch(
                                    ZoomPan.Transform(zoom, panX, panY),
                                    scaleFactor,
                                    focal.x, focal.y, prevFocal.x, prevFocal.y,
                                    center.x, center.y, w, h,
                                    locked = gestures.zoomLocked,
                                )
                                zoom = t.zoom
                                panX = t.panX
                                panY = t.panY
                                trace.sample(now, 2, focal, zoom, panX, panY)
                            } else if (twoFingerMode == TwoFingerMode.SWIPE) {
                                // Armed vertical swipe: a full screen height
                                // of focal travel sweeps the whole brightness
                                // range, floor to 1; up brightens, down goes
                                // through the screen minimum into overlay
                                // negatives. Zoom and pan stay untouched. The
                                // level applies from the arm anchor on the
                                // first movement, with no travel threshold.
                                // The focal point is the mean of both fingers,
                                // so moving only one finger moves the focal
                                // point and adjusts brightness as well.
                                if (swipeContinuous == SwipeLiveMode.BRIGHTNESS) {
                                    applyBrightness(
                                        TwoFingerBrightness.brightness(
                                            swipeStartBrightness,
                                            swipeStartFocalY,
                                            a.y,
                                            b.y,
                                            h,
                                        )
                                    )
                                }
                                trace.sample(now, 2, focal, zoom, panX, panY)
                            }
                            prevDist = dist
                            prevFocal = focal
                            twoFingerLastFocal = focal
                            active.forEach { it.consume() }
                        } else if (count == 1) {
                            // The still-down pointer. Prefer this event's own
                            // change (same-device multitouch lists every
                            // pointer); fall back to the tracked position when
                            // the event came from another device (e.g. the
                            // other finger lifting).
                            val p = active.firstOrNull()?.position
                                ?: downIds.values.first()
                            // Arm-window slop cancellation, measured as
                            // TOTAL travel from this press's down point —
                            // not the per-frame delta the !seekMode branch
                            // below used to check. A slow swipe (the speed
                            // tap-swipe especially) moves only a few px per
                            // frame, so a per-frame check never trips, yet
                            // the finger has clearly left the still-hold
                            // position; and the scrub / pan-axis branches
                            // never checked at all. Once total travel
                            // passes touch slop this press IS a swipe,
                            // never a hold: latch significantMove (so the
                            // arm job's own still-check also fails) and
                            // kill the arming job + glow here, before the
                            // dtapHoldArmed branch or any fallback path
                            // below can claim the gesture, so brightness
                            // can never arm on a moving finger and no
                            // brightness HUD can follow from this press.
                            if (!dtapHoldArmed && dtapHoldJob != null &&
                                (p - first.position).getDistance() >
                                    twoFingerPinchSlopPx
                            ) {
                                significantMove = true
                                cancelLongPressArm()
                                cancelDtapHold()
                            }
                            if (transitioned && prevCount >= 2) {
                                // Dropped from two fingers to one. The old code
                                // compared the remaining finger against a stale
                                // `singlePrev` (last set *before* the pinch),
                                // which fed a large delta into panX/panY on the
                                // first post-pinch frame -> the "video jumps
                                // after I lift my fingers" bug. Record the
                                // magnitude that bug *would* have produced
                                // (telemetry), then re-anchor so the next move
                                // is zero-delta.
                                trace.jumpOnRelease =
                                    (p - singlePrev).getDistance()
                                trace.note(
                                    "2to1 wouldJump=${fmt(trace.jumpOnRelease)}"
                                )
                                singlePrev = p
                                velocity.addPosition(now, p)
                            } else if (dtapHoldArmed) {
                                // Armed double-tap-hold: the gesture owns the
                                // screen — vertical travel tracks brightness or
                                // volume (per the bound pair; a full screen
                                // height sweeps the whole range, up =
                                // brighter/louder) and nothing else applies: no
                                // tap-swipe, no pan, no scrub, no zoom. Real
                                // travel commits the sweep — resting drift
                                // applies nothing. A remapped (discrete) arm
                                // applies nothing live; the lift dispatches
                                // the step.
                                significantMove = true
                                if (!dtapHoldCommitted &&
                                    abs(p.y - dtapHoldStartY) >= tapSwipeSlopPx
                                ) {
                                    dtapHoldCommitted = true
                                    dtapHoldStartY = p.y
                                    dtapHoldStartBrightness = captureBrightnessStart()
                                    dtapHoldStartVolume = streamVolumeFraction()
                                }
                                if (dtapHoldCommitted) {
                                    when (dtapHoldContinuous) {
                                        SwipeLiveMode.BRIGHTNESS -> applyBrightness(
                                            (dtapHoldStartBrightness -
                                                (p.y - dtapHoldStartY) / h)
                                                .coerceIn(PlayerConfig.BrightnessMinValue, 1f)
                                        )
                                        SwipeLiveMode.VOLUME -> applyStreamVolume(
                                            (dtapHoldStartVolume -
                                                (p.y - dtapHoldStartY) / h)
                                                .coerceIn(0f, 1f)
                                        )
                                        SwipeLiveMode.NONE -> {}
                                    }
                                }
                                trace.sample(now, 1, p, zoom, panX, panY)
                            } else {
                                if (!tapSwipeActive && tapSwipeArmed) {
                                    // Dominant travel past slop commits the
                                    // swipe half of a tap-swipe (measured from
                                    // this gesture's own down, not per-frame).
                                    // Vertical = volume (default), horizontal
                                    // = speed (default); the axis is picked
                                    // once here and never switches.
                                    val totDy = p.y - first.position.y
                                    val totDx = p.x - first.position.x
                                    if (abs(totDy) >= tapSwipeSlopPx &&
                                        abs(totDy) > abs(totDx)
                                    ) {
                                        tapSwipeActive = true
                                        tapSwipeHorizontal = false
                                        cancelLongPressArm()
                                        cancelDtapHold()
                                        significantMove = true
                                        volumeSwipeStart = streamVolumeFraction()
                                        volumeSwipeStartY = p.y
                                        volumeHudLeft = first.position.x >= w / 2f
                                        if (tapSwipeContinuous == SwipeLiveMode.VOLUME) {
                                            swipingVolume = true
                                            interacting = true
                                        }
                                        trace.type = "tapSwipe"
                                        trace.note(
                                            "dir=${if (totDy < 0) "up" else "down"}" +
                                                " armed=${if (downForDoubleTap) "dtap" else "tap"}"
                                        )
                                    } else if (abs(totDx) >= tapSwipeSlopPx &&
                                        abs(totDx) > abs(totDy)
                                    ) {
                                        tapSwipeActive = true
                                        tapSwipeHorizontal = true
                                        cancelLongPressArm()
                                        cancelDtapHold()
                                        significantMove = true
                                        speedSwipeStart = speed
                                        // Anchor at the original touch-down
                                        // (not the commit position): the
                                        // whole PHYSICAL drag maps onto the
                                        // speed range, so a swipe across
                                        // exactly half the screen lands on
                                        // MaxPlaybackSpeed as advertised. The
                                        // pre-slop travel re-enters as a
                                        // tiny (~slop/sweep) jump at commit.
                                        speedSwipeStartX = first.position.x
                                        // Pill hugs the side the finger moves
                                        // AWAY from (right-swipe -> left),
                                        // same anti-occlusion rule as the
                                        // volume slider's edge pick.
                                        speedHudLeft = totDx > 0
                                        if (tapSwipeSpeedContinuous) {
                                            swipingSpeed = true
                                            interacting = true
                                        }
                                        trace.type = "tapSwipe"
                                        trace.note(
                                            "dir=${if (totDx > 0) "right" else "left"}" +
                                                " armed=${if (downForDoubleTap) "dtap" else "tap"}"
                                        )
                                    }
                                }
                                if (tapSwipeActive) {
                                    if (tapSwipeHorizontal) {
                                        // Live speed tracking: a full screen
                                        // width of travel sweeps the whole
                                        // 1x..2x range; right (positive dx) is
                                        // faster. The swipe owns the gesture —
                                        // pan/zoom/fling never apply, so a
                                        // sloppy swipe can't move even a
                                        // zoomed picture.
                                        if (tapSwipeSpeedContinuous) {
                                            val newSpeed = (
                                                speedSwipeStart +
                                                    (p.x - speedSwipeStartX) /
                                                    speedSweepPx *
                                                    (PlayerConfig.MaxPlaybackSpeed -
                                                        PlayerConfig.MinPlaybackSpeed)
                                                ).coerceIn(
                                                    PlayerConfig.MinPlaybackSpeed,
                                                    PlayerConfig.MaxPlaybackSpeed,
                                                )
                                            // Quantize to SpeedSwipeQuantumDenom
                                            // before touching anything. Raw
                                            // pixel->speed mapping changes on
                                            // EVERY pointer event — including
                                            // digitizer jitter while the thumb
                                            // merely holds position — so an
                                            // unquantized write-per-move re-
                                            // configures the audio time-stretch
                                            // pipeline at event rate and
                                            // crackles the audio even when the
                                            // speed looks frozen. The quantum
                                            // matches the pill's 2-decimal
                                            // label, so what the pill shows is
                                            // always exactly what applies.
                                            val quantized =
                                                (newSpeed * PlayerConfig.SpeedSwipeQuantumDenom)
                                                    .roundToInt()
                                                    .toFloat() /
                                                PlayerConfig.SpeedSwipeQuantumDenom
                                            if (quantized != speed) speed = quantized
                                            // Coalesce the player writes to
                                            // SpeedApplyMinIntervalMs: even a
                                            // real fast swipe crosses dozens of
                                            // quanta per event burst, and every
                                            // write re-rates the render. A
                                            // write the interval skips is not
                                            // lost — later moves re-evaluate,
                                            // and the lift path flushes the
                                            // final value unconditionally.
                                            if (quantized != lastAppliedSpeed &&
                                                now - lastSpeedApplyAt >=
                                                    PlayerConfig.SpeedApplyMinIntervalMs
                                            ) {
                                                c?.playbackParameters =
                                                    PlaybackParameters(quantized)
                                                lastAppliedSpeed = quantized
                                                lastSpeedApplyAt = now
                                                speedApplies++
                                                if (BuildConfig.DEBUG) {
                                                    Log.d(
                                                        "SpeedSwipe",
                                                        "apply=$quantized " +
                                                            "applies=$speedApplies",
                                                    )
                                                }
                                            }
                                        }
                                    } else if (tapSwipeContinuous == SwipeLiveMode.VOLUME) {
                                        // Live volume tracking: a full screen
                                        // height of travel sweeps the whole
                                        // 0..1 range; up (negative dy) is
                                        // louder. The swipe owns the gesture —
                                        // pan/zoom/fling never apply, so a
                                        // sloppy swipe can't move even a
                                        // zoomed picture.
                                        applyStreamVolume(
                                            (volumeSwipeStart -
                                                (p.y - volumeSwipeStartY) / h)
                                                .coerceIn(0f, 1f)
                                        )
                                    }
                                    trace.sample(now, 1, p, zoom, panX, panY)
                                } else {
                                    val dx = p.x - singlePrev.x
                                    val dy = p.y - singlePrev.y
                                    val totDx = p.x - first.position.x
                                    val totDy = p.y - first.position.y
                                    val slop = viewConfiguration.touchSlop
                                    // Controls visible: a horizontal slide
                                    // scrubs and owns the gesture (no pan, no
                                    // fling), even when zoomed. A vertical
                                    // slide still pans. Controls hidden, or a
                                    // finger that started on the chrome, or a
                                    // tap-swipe that's still armed: pan
                                    // immediately when zoomed, no-op at 1x.
                                    if (scrubbing) {
                                        trackScrub(p.x)
                                        trace.sample(now, 1, p, zoom, panX, panY)
                                    } else if (panAxisLocked) {
                                        panStep(dx, dy)
                                        velocity.addPosition(now, p)
                                        trace.sample(now, 1, p, zoom, panX, panY)
                                    } else if (seekMode && !twoFingerSeen &&
                                        abs(totDx) >= slop && abs(totDx) > abs(totDy)
                                    ) {
                                        scrubbing = true
                                        significantMove = true
                                        cancelLongPressArm()
                                        trace.type = "scrub"
                                        // Anchor at the moment the slide is
                                        // recognized, so the pre-slop travel
                                        // is not part of the seek.
                                        scrubAnchorMs = gestures.positionMs
                                            .coerceIn(0L, seekDurationMs)
                                        scrubAnchorX = p.x
                                        trackScrub(p.x)
                                        trace.sample(now, 1, p, zoom, panX, panY)
                                    } else if (seekMode && !twoFingerSeen &&
                                        abs(totDy) >= slop && abs(totDy) >= abs(totDx)
                                    ) {
                                        panAxisLocked = true
                                        significantMove = true
                                        cancelLongPressArm()
                                        panStep(totDx, totDy)
                                        velocity.addPosition(now, p)
                                        trace.sample(now, 1, p, zoom, panX, panY)
                                    } else if (!seekMode) {
                                        val moved = (p - singlePrev).getDistance()
                                        if (moved > slop) {
                                            significantMove = true
                                            cancelLongPressArm()
                                            // Moved past slop before the
                                            // arming hold completed — not the
                                            // held gesture; the arming glow
                                            // dies and the tap-swipe / pan
                                            // behavior below owns the touch
                                            // exactly as before.
                                            cancelDtapHold()
                                        }
                                        panStep(dx, dy)
                                        velocity.addPosition(now, p)
                                        trace.sample(now, 1, p, zoom, panX, panY)
                                    }
                                }
                            }
                            singlePrev = p
                        }
                        prevCount = count
                    } while (event.changes.any { it.pressed })
                    } finally {
                        // Cancellation (pointerInput restart mid-slide) must
                        // still release [dragging], or the position poller
                        // stays frozen and the controls never auto-hide.
                        if (scrubbing) commitScrub()
                        // A cancelled gesture never reaches the post-loop
                        // cleanup below, so the arm watches would survive a
                        // pointerInput restart and could fire against stale
                        // state long after the finger lifted. Kill them here
                        // as well (idempotent on the normal exit path).
                        cancelLongPressArm()
                        twoFingerHoldJob?.cancel()
                        cancelDtapHold()
                        holdGlowOn = false
                        twoFingerHoldProgress = 0f
                    }

                    cancelLongPressArm()
                    twoFingerHoldJob?.cancel()
                    cancelDtapHold()
                    holdGlowOn = false
                    twoFingerHoldProgress = 0f

                    // ---- all fingers up: gesture complete ----
                    trace.endT = SystemClock.uptimeMillis()
                    trace.maxPointers = maxPointers
                    trace.endZoom = zoom
                    trace.endPanX = panX
                    trace.endPanY = panY

                    // A one-finger scrub owns the gesture: no fling, no tap.
                    // A second finger already committed the seek and continues
                    // as pinch/pan below.
                    if (didScrub && maxPointers < 2 &&
                        twoFingerMode == TwoFingerMode.UNDECIDED
                    ) {
                        trace.type = "scrub"
                        telemetry.event("gesture", trace.toPayload())
                        return@awaitEachGesture
                    }

                    if (twoFingerMode == TwoFingerMode.SWIPE) {
                        // Gesture committed by HOLD as a vertical swipe. The
                        // continuous mapping has applied brightness
                        // frame-by-frame since the commit; other mappings
                        // dispatch once here.
                        if (swipeContinuous == SwipeLiveMode.BRIGHTNESS) {
                            swipingBrightness = false
                            interacting = false
                        }
                        trace.type = "twoFingerSwipe"
                        val dy = twoFingerLastFocal.y - swipeStartFocalY
                        if (swipeContinuous == SwipeLiveMode.BRIGHTNESS) {
                            // The drag already applied brightness from the
                            // first movement. A lift with no movement fires
                            // nothing: it is not a two-finger tap, because
                            // only a momentary tap that never armed toggles
                            // play/pause through the undecided path below.
                            if (dy == 0f) {
                                trace.note("armed=hold nodrag")
                            } else {
                                brightnessHudSeq++
                                trace.note("dir=${if (dy < 0) "up" else "down"}")
                                trace.note(
                                    "continuous=1 bright=%.2f".format(brightness)
                                )
                            }
                            telemetry.event("gesture", trace.toPayload())
                            return@awaitEachGesture
                        }
                        if (abs(dy) < twoFingerSwipeSlopPx) {
                            trace.note("armed=hold nodrag")
                            telemetry.event("gesture", trace.toPayload())
                            return@awaitEachGesture
                        }
                        val swipe = if (dy < 0) {
                            PlayerGesture.TWO_FINGER_SWIPE_UP
                        } else {
                            PlayerGesture.TWO_FINGER_SWIPE_DOWN
                        }
                        trace.note("dir=${if (dy < 0) "up" else "down"}")
                        trace.note("action=${gestures.map[swipe]}")
                        telemetry.event("gesture", trace.toPayload())
                        performGestureAction(
                            gestures.map[swipe] ?: PlayerAction.NONE,
                            twoFingerLastFocal, w, h, center,
                        )
                        return@awaitEachGesture
                    }

                    if (dtapHoldArmed) {
                        // Armed by the double-tap-hold: resolved by HOLD,
                        // not motion. Lift under the swipe slop fires
                        // NOTHING — in particular not the double-tap
                        // play/pause; past it, vertical direction picks the
                        // entry, and with a live mapping the drag has
                        // already applied brightness or volume
                        // frame-by-frame.
                        gestures.lastTapUpAt = 0L
                        gestures.consecutiveTaps = 0
                        trace.type = "doubleTapHoldSwipe"
                        val dy = singlePrev.y - dtapHoldStartY
                        when (dtapHoldContinuous) {
                            SwipeLiveMode.BRIGHTNESS -> {
                                swipingBrightness = false
                                interacting = false
                            }
                            SwipeLiveMode.VOLUME -> {
                                swipingVolume = false
                                interacting = false
                            }
                            SwipeLiveMode.NONE -> {}
                        }
                        if (!dtapHoldCommitted || abs(dy) < tapSwipeSlopPx) {
                            trace.note("armed=hold nodrag")
                            telemetry.event("gesture", trace.toPayload())
                            return@awaitEachGesture
                        }
                        val swipe = if (dy < 0) {
                            PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP
                        } else {
                            PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN
                        }
                        trace.note("dir=${if (dy < 0) "up" else "down"}")
                        when (dtapHoldContinuous) {
                            SwipeLiveMode.BRIGHTNESS -> {
                                brightnessHudSeq++ // linger pill ~2s past lift
                                trace.note(
                                    "continuous=1 bright=%.2f".format(brightness)
                                )
                                telemetry.event("gesture", trace.toPayload())
                            }
                            SwipeLiveMode.VOLUME -> {
                                volumeHudSeq++ // linger slider ~2s past lift
                                trace.note(
                                    "continuous=1 vol=${volumePct}%"
                                )
                                telemetry.event("gesture", trace.toPayload())
                            }
                            SwipeLiveMode.NONE -> {
                                trace.note("action=${gestures.map[swipe]}")
                                telemetry.event("gesture", trace.toPayload())
                                performGestureAction(
                                    gestures.map[swipe] ?: PlayerAction.NONE,
                                    singlePrev, w, h, center,
                                )
                            }
                        }
                        return@awaitEachGesture
                    }

                    if (tapSwipeActive) {
                        // Gesture committed live as a tap-swipe. Continuous
                        // mapping already tracked volume/speed frame-by-frame;
                        // other mappings dispatch once here by net direction.
                        if (tapSwipeHorizontal) {
                            if (tapSwipeSpeedContinuous) {
                                swipingSpeed = false
                                interacting = false
                                // Flush any min-interval-deferred write so
                                // the audio ends at the pill's final value
                                // (the per-file save reads the controller).
                                if (lastAppliedSpeed != speed) {
                                    c?.playbackParameters = PlaybackParameters(speed)
                                    lastAppliedSpeed = speed
                                    speedApplies++
                                }
                                speedHudSeq++ // linger the pill ~2s past lift
                                trace.note(
                                    "continuous=1 speed=%.2f applies=%d"
                                        .format(speed, speedApplies)
                                )
                            } else {
                                val dx = singlePrev.x - first.position.x
                                val swipe = if (dx > 0) {
                                    PlayerGesture.TAP_SWIPE_RIGHT
                                } else {
                                    PlayerGesture.TAP_SWIPE_LEFT
                                }
                                trace.note("action=${gestures.map[swipe]}")
                                performGestureAction(
                                    gestures.map[swipe] ?: PlayerAction.NONE,
                                    singlePrev, w, h, center,
                                )
                            }
                        } else if (tapSwipeContinuous == SwipeLiveMode.VOLUME) {
                            swipingVolume = false
                            interacting = false
                            volumeHudSeq++ // linger the slider ~2s past lift
                            trace.note("continuous=1 vol=${volumePct}%")
                        } else {
                            val dy = singlePrev.y - first.position.y
                            val swipe = if (dy < 0) {
                                PlayerGesture.TAP_SWIPE_UP
                            } else {
                                PlayerGesture.TAP_SWIPE_DOWN
                            }
                            trace.note("action=${gestures.map[swipe]}")
                            performGestureAction(
                                gestures.map[swipe] ?: PlayerAction.NONE,
                                singlePrev, w, h, center,
                            )
                        }
                        telemetry.event("gesture", trace.toPayload())
                        return@awaitEachGesture
                    }

                    if (significantMove) {
                        trace.type = if (maxPointers >= 2) "pinch" else "pan"
                        // A completed pinch overrides the single-tap zoom
                        // target so the next tap restores this level.
                        // Pinching all the way out leaves the previous target
                        // alone so tap can still zoom back in.
                        if (maxPointers >= 2 && zoom > 1f) savedZoom = zoom
                        // A single-finger pan (whether or not it followed a
                        // pinch) with enough speed gets inertia. Two-finger
                        // zoom/pan never feeds the velocity tracker, so a pure
                        // pinch can't spuriously fling.
                        if (singleFingerPanned) {
                            val v = velocity.calculateVelocity()
                            trace.releaseVelX = v.x
                            trace.releaseVelY = v.y
                            if (hypot(v.x, v.y) > PlayerConfig.MinFlingSpeed) {
                                trace.flung = true
                                val maxX = ((zoom - 1f) * w / 2f).toInt()
                                val maxY = ((zoom - 1f) * h / 2f).toInt()
                                val sx = panX.toInt()
                                val sy = panY.toInt()
                                flingJob = scope.launch {
                                    try {
                                        runFling(
                                            flingScroller, sx, sy,
                                            v.x.toInt(), v.y.toInt(),
                                            maxX, maxY,
                                        ) { x, y -> panX = x; panY = y }
                                    } finally {
                                        trace.flingEndX = panX
                                        trace.flingEndY = panY
                                        trace.flingDurationMs =
                                            SystemClock.uptimeMillis() - trace.endT
                                        telemetry.event("gesture", trace.toPayload())
                                    }
                                }
                                return@awaitEachGesture
                            }
                        }
                        telemetry.event("gesture", trace.toPayload())
                        return@awaitEachGesture
                    }

                    // No significant movement -> it's a tap / long-press.
                    if (maxPointers >= 2) {
                        val action = gestures.map[PlayerGesture.TWO_FINGER_TAP]
                            ?: PlayerAction.NONE
                        trace.type = "twoFingerTap"
                        trace.note("action=$action")
                        telemetry.event("gesture", trace.toPayload())
                        performGestureAction(action, twoFingerLastFocal, w, h, center)
                        return@awaitEachGesture
                    }
                    if (longPressFired) return@awaitEachGesture

                    // Single-finger tap. A tap that lands on the frosted-glass
                    // OSD chrome just refreshes the auto-hide timer — only
                    // taps on the video itself run the mapped action. (The
                    // chrome rects are only meaningful while the controls are
                    // visible; they would otherwise be stale when hidden.)
                    if (gestures.controlsVisible && osdHits.contains(first.position)) {
                        controlsActivity++
                        return@awaitEachGesture
                    }

                    val singleAction = gestures.map[PlayerGesture.SINGLE_TAP]
                        ?: PlayerAction.NONE
                    val doubleAction = gestures.map[PlayerGesture.DOUBLE_TAP]
                        ?: PlayerAction.NONE
                    trace.type = "singleTap"
                    trace.note("action=$singleAction")

                    if (downForDoubleTap) {
                        // Second tap inside the window: a double tap (its
                        // pending single-tap was cancelled at down). A
                        // second press that held still past the arming
                        // window armed brightness instead and was already
                        // resolved by the armed branch above, so reaching
                        // here means it stayed a tap.
                        gestures.lastTapUpAt = 0L
                        gestures.consecutiveTaps = 0
                        trace.type = "doubleTap"
                        trace.note("doubleAction=$doubleAction")
                        telemetry.event("gesture", trace.toPayload())
                        performGestureAction(
                            doubleAction, first.position, w, h, center,
                        )
                        return@awaitEachGesture
                    }

                    gestures.lastTapUpAt = SystemClock.uptimeMillis()
                    gestures.lastTapPos = first.position
                    gestures.consecutiveTaps = 1
                    if (doubleAction != PlayerAction.NONE) {
                        // A double tap is mapped, so the single tap must wait
                        // out the double-tap window before it confirms
                        // (standard single-tap-confirmed delay).
                        gestures.pendingTap = scope.launch {
                            delay(doubleTapTimeoutMs)
                            gestures.pendingTap = null
                            gestures.consecutiveTaps = 0
                            telemetry.event("gesture", trace.toPayload())
                            performGestureAction(
                                singleAction, first.position, w, h, center,
                            )
                        }
                    } else {
                        telemetry.event("gesture", trace.toPayload())
                        performGestureAction(singleAction, first.position, w, h, center)
                    }
                }
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.player_view, null) as PlayerView)
                    .also { playerView = it }
            },
            update = { view -> view.player = c }
        )

        // Seek-slide readout, center screen, only while the finger is down:
        // the signed delta on the same translucent pill the volume HUD uses.
        if (scrubOverlay && !inPip && !showTrim) {
            Text(
                formatSeekDelta(scrubDeltaMs),
                color = Color.White,
                fontSize = 28.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x88000000))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        // Gesture-brightness feedback: transient level pill, center screen.
        // (The OSD brightness slider row only exists while the controls are
        // visible, which they usually aren't when gesturing on the video.)
        AnimatedVisibility(
            visible = (brightnessHud || swipingBrightness) && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Text(
                "Brightness ${(brightness * 100).roundToInt()}%",
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x88000000))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        // Two-finger hold-to-arm glow: soft light at each resting fingertip
        // while the swipe mode charges (progress 0..1 over the hold), then a
        // brief ring flash at lock-in confirming the gesture owns the screen
        // from here on (pinch suspended; vertical drag adjusts brightness).
        // holdGlowSingle swaps the two-fingertip rings for the one-fingertip
        // ring of the double-tap-hold arming.
        if ((holdGlowOn || armedFlashAlpha > 0.01f) && !inPip && !showTrim) {
            Canvas(Modifier.fillMaxSize()) {
                val glowPoints =
                    if (holdGlowSingle) listOf(holdGlowA)
                    else listOf(holdGlowA, holdGlowB)
                if (holdGlowOn) {
                    val p = twoFingerHoldProgress
                    val r = (30.dp + 24.dp * p).toPx()
                    val a = 0.12f + 0.55f * p
                    glowPoints.forEach { c ->
                        drawCircle(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0f to Color.White.copy(alpha = a),
                                    1f to Color.White.copy(alpha = 0f),
                                ),
                                center = c,
                                radius = r,
                            ),
                            radius = r,
                            center = c,
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.25f + 0.6f * p),
                            radius = 2.5.dp.toPx(),
                            center = c,
                        )
                        // Thin ring outline around the fingertip while
                        // the hold charges, growing with progress — the
                        // same ring the lock-in flash draws, so the hold
                        // reads identically before and after arming.
                        drawCircle(
                            color = Color.White.copy(alpha = 0.15f + 0.7f * p),
                            radius = (34.dp + 24.dp * p).toPx(),
                            center = c,
                            style = Stroke(width = 2.5.dp.toPx()),
                        )
                    }
                }
                if (armedFlashAlpha > 0.01f) {
                    val a = armedFlashAlpha
                    val r = (58.dp + 22.dp * (1f - a)).toPx()
                    glowPoints.forEach { c ->
                        drawCircle(
                            color = Color.White.copy(alpha = 0.85f * a),
                            radius = r,
                            center = c,
                            style = Stroke(width = 2.5.dp.toPx()),
                        )
                    }
                }
            }
        }

        // Tap-swipe volume feedback: vertical level slider pinned to the
        // edge OPPOSITE the finger that summoned it (the volume-side
        // convention was fixed-to-right; a right-thumb swipe then hid the
        // slider under the hand). Live for the whole gesture and ~2s after
        // a discrete step. Drag-driven, not tappable.
        AnimatedVisibility(
            visible = (volumeHud || swipingVolume) && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(
                    if (volumeHudLeft) Alignment.CenterStart
                    else Alignment.CenterEnd
                )
                .padding(
                    start = if (volumeHudLeft) 28.dp else 0.dp,
                    end = if (volumeHudLeft) 0.dp else 28.dp
                )
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x88000000))
                    .padding(horizontal = 14.dp, vertical = 16.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = "Volume",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .width(8.dp)
                        .height(160.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(1f)
                            .fillMaxHeight(volumePct / 100f)
                            .align(Alignment.BottomCenter)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Volume ${volumePct}%",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        // Tap-swipe speed feedback: level pill pinned to the left/right
        // edge the swiping finger moves AWAY from (a right-swipe pins it
        // left). Live for the whole gesture and ~2s after a discrete step.
        // Drag-driven, not tappable.
        AnimatedVisibility(
            visible = (speedHud || swipingSpeed) && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(
                    if (speedHudLeft) Alignment.CenterStart
                    else Alignment.CenterEnd
                )
                .padding(
                    start = if (speedHudLeft) 28.dp else 0.dp,
                    end = if (speedHudLeft) 0.dp else 28.dp
                )
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x88000000))
                    .padding(horizontal = 14.dp, vertical = 16.dp)
            ) {
                Icon(
                    Icons.Filled.Speed,
                    contentDescription = "Speed",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(10.dp))
                // Horizontal fill bar — maps onto the gesture axis: left
                // edge = MinPlaybackSpeed, right edge = MaxPlaybackSpeed.
                Box(
                    modifier = Modifier
                        .width(160.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(
                                ((speed - PlayerConfig.MinPlaybackSpeed) /
                                    (PlayerConfig.MaxPlaybackSpeed -
                                        PlayerConfig.MinPlaybackSpeed))
                                    .coerceIn(0f, 1f)
                            )
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Speed ${MediaSupport.speedLabel(speed)}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !locked && !inPip && !showTrim,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x88000000))
                    .windowInsetsPadding(
                        WindowInsets.statusBars.union(WindowInsets.displayCutout)
                    )
                    .onGloballyPositioned { osdHits.top = it.boundsInRoot() }
                    .pointerInput(Unit) {
                        detectTapGestures { controlsActivity++ }
                    }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { controlsActivity++; onBack() }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Text(
                    text = displayTitle,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !locked && !inPip && !showTrim,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x88000000))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .onGloballyPositioned { osdHits.bottom = it.boundsInRoot() }
                    // Consume taps on the frosted chrome (including the area
                    // behind the speed/brightness sliders) so they refresh the
                    // auto-hide timer instead of falling through to the video
                    // tap handler and dismissing the OSD.
                    .pointerInput(Unit) {
                        detectTapGestures { controlsActivity++ }
                    }
                    // Bottom padding: 18dp + the 12dp a 24dp icon sits inside
                    // its 48dp IconButton = ~30dp from the buttons to the
                    // screen edge, matching the seek-line-to-buttons gap.
                    .padding(top = 12.dp, bottom = 18.dp, start = 16.dp, end = 16.dp)
            ) {
                AnimatedVisibility(visible = brightnessExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.BrightnessHigh,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Slider(
                            value = brightness,
                            valueRange = PlayerConfig.BrightnessMinValue..1f,
                            onValueChange = { v ->
                                applyBrightness(v)
                                interacting = true
                            },
                            onValueChangeFinished = { interacting = false },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        )
                        Text(
                            "${(brightness * 100).roundToInt()}%",
                            color = Color.White,
                            modifier = Modifier.width(56.dp)   // fits "-100%"
                        )
                    }
                }

                AnimatedVisibility(visible = gainExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Preamp", color = Color.White)
                        TextButton(onClick = {
                            // clear the override: follow the app default
                            uri?.let { App.get().positions.setGain(it, null) }
                            gainValue = App.get().settings.defaultGainDb
                            Preamp.set(gainValue)
                        }) {
                            Text(
                                "Default",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Slider(
                            value = gainValue.coerceIn(Preamp.MIN_DB, Preamp.MAX_DB),
                            valueRange = Preamp.MIN_DB..Preamp.MAX_DB,
                            steps = Preamp.sliderSteps(),
                            onValueChange = { v ->
                                gainValue = v
                                Preamp.set(v)
                                interacting = true
                            },
                            onValueChangeFinished = {
                                interacting = false
                                uri?.let { App.get().positions.setGain(it, gainValue) }
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        )
                        Text(
                            "${Preamp.formatDb(gainValue)} dB",
                            color = Color.White,
                            modifier = Modifier.width(64.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = speedExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Speed", color = Color.White)
                        Slider(
                            value = speed.coerceIn(
                                PlayerConfig.MinPlaybackSpeed,
                                PlayerConfig.MaxPlaybackSpeed,
                            ),
                            valueRange = PlayerConfig.MinPlaybackSpeed..PlayerConfig.MaxPlaybackSpeed,
                            steps = 19,
                            onValueChange = { v ->
                                // M3 Slider fires this per drag frame even
                                // when the stepped value is unchanged. The
                                // pill tracks every real change; the player
                                // write is throttled to
                                // SpeedApplyMinIntervalMs (each write pops
                                // the audio), and the final value lands via
                                // onValueChangeFinished below.
                                if (v != speed) {
                                    speed = v
                                    val now = SystemClock.uptimeMillis()
                                    if (v != sliderAppliedSpeed &&
                                        now - sliderApplyAt >=
                                            PlayerConfig.SpeedApplyMinIntervalMs
                                    ) {
                                        c?.playbackParameters =
                                            PlaybackParameters(v)
                                        sliderAppliedSpeed = v
                                        sliderApplyAt = now
                                    }
                                }
                                interacting = true
                            },
                            onValueChangeFinished = {
                                if (speed != sliderAppliedSpeed) {
                                    c?.playbackParameters = PlaybackParameters(speed)
                                    sliderAppliedSpeed = speed
                                }
                                interacting = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        )
                        Text(
                            MediaSupport.speedLabel(speed),
                            color = Color.White,
                            modifier = Modifier.width(48.dp)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTime(if (dragging) (dragValue * duration).toLong() else position),
                        color = Color.White
                    )
                    FineSeekBar(
                        progress = if (dragging) dragValue
                        else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f)
                        else 0f,
                        onValueChange = { v ->
                            dragging = true
                            dragValue = v
                        },
                        onValueChangeFinished = { v ->
                            if (duration > 0) {
                                val target = (v * duration).toLong()
                                c?.seekInCurrentItem(target)
                                position = target
                                connection.seekedTo(target)
                            }
                            dragging = false
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp)
                    )
                    Text(
                        if (duration > 0) formatTime(duration) else "--:--",
                        color = Color.White
                    )
                }
                // Transport (seek / play) and chrome (history / lock /
                // brightness / speed / pip) used to share one overlaid line,
                // but portrait ran out of width — the pip button sat exactly
                // on top of Back 30s. Phone-width screens therefore stack
                // them: transport (centered in landscape, end-aligned in
                // portrait), then chrome. Wide screens (unfolded foldables,
                // tablets) hold both groups on one bottom bar — chrome
                // start-aligned, transport end-aligned after a weighted
                // spacer — one row of video saved.
                val transportGroup: @Composable RowScope.() -> Unit = {
                    IconButton(onClick = { controlsActivity++; c?.seekBack() }) {
                        Icon(Icons.Filled.Replay30, contentDescription = "Back 30s", tint = Color.White)
                    }
                    IconButton(onClick = { controlsActivity++; c?.togglePlayPause() }) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    IconButton(onClick = { controlsActivity++; c?.seekForward() }) {
                        Icon(Icons.Filled.Forward30, contentDescription = "Forward 30s", tint = Color.White)
                    }
                }
                // The full-screen toggle rides with the transport group on
                // narrow screens (the chrome row has no spare width there —
                // one more 48dp button pushed the pip button off-screen on
                // 411dp phones — while the transport row has ~200dp of
                // slack) and with the chrome group on wide screens where the
                // shared bar fits everything.
                val fullScreenToggle: @Composable () -> Unit = {
                    IconButton(onClick = {
                        controlsActivity++
                        // One assignment both ways: leaving full screen
                        // sticks (the bars stay up through every fold and
                        // rotation until this flips back); pressing while
                        // already out re-arms the automatic rule, which
                        // immediately re-exits full screen when folded +
                        // portrait (intended — the icon then reflects
                        // whatever the rule decides).
                        manualFullScreenOut = fullScreen
                    }) {
                        Icon(
                            if (fullScreen) Icons.Filled.FullscreenExit
                            else Icons.Filled.Fullscreen,
                            contentDescription = if (fullScreen) "Exit full screen"
                            else "Enter full screen",
                            tint = Color.White
                        )
                    }
                }
                // Skip silence toggle, icon only (Option A): a pill in
                // the style of the speed and preamp controls, with no
                // text label. On: primary background, the Hearing icon.
                // Off: the faint pill background, white HearingDisabled
                // icon. A tap toggles the feature; a long press opens
                // the tuning sheet. Placed like the full-screen toggle:
                // with the transport group on narrow screens, with the
                // chrome group on wide ones.
                val skipSilenceToggle: @Composable () -> Unit = {
                    val on = skipSilence
                    // Match the speed/preamp pill height: their text
                    // line height plus the same 6.dp vertical padding
                    // top and bottom. An icon-only pill with just the
                    // padding renders shorter than the text pills, and
                    // the gap grows with the user's font scale, so the
                    // height is derived from the text style, not fixed.
                    val pillHeight = with(LocalDensity.current) {
                        MaterialTheme.typography.bodyLarge.lineHeight.toDp()
                    } + 12.dp
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (on) MaterialTheme.colorScheme.primary
                                else Color(0x33FFFFFF)
                            )
                            .semantics {
                                contentDescription =
                                    if (on) "Skip silence on" else "Skip silence off"
                                toggleableState = ToggleableState(on)
                            }
                            .combinedClickable(role = Role.Switch,
                                onClick = {
                                    controlsActivity++
                                    App.get().settings.setSkipSilence(!on)
                                },
                                onLongClick = {
                                    controlsActivity++
                                    showSkipTuning = true
                                })
                            .height(pillHeight)
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (on) Icons.Filled.Hearing else Icons.Filled.HearingDisabled,
                            contentDescription = null,
                            tint = if (on) MaterialTheme.colorScheme.onPrimary else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                // Autoplay toggle, icon only, same pill style as the
                // skip silence toggle next to it. On: primary background.
                // Off: the faint pill background. State is session-only
                // on PlayerConnection, so it reads off on a cold start
                // and stays as set across videos (autoplay advances
                // included) until tapped again. Placed like the skip
                // silence toggle: transport group on narrow screens,
                // chrome group on wide ones.
                val autoplayToggle: @Composable () -> Unit = {
                    val on = autoplayNext
                    // Same pill height as the skip silence toggle:
                    // the speed/preamp text line height + padding.
                    val pillHeight = with(LocalDensity.current) {
                        MaterialTheme.typography.bodyLarge.lineHeight.toDp()
                    } + 12.dp
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (on) MaterialTheme.colorScheme.primary
                                else Color(0x33FFFFFF)
                            )
                            .semantics {
                                contentDescription =
                                    if (on) "Autoplay on" else "Autoplay off"
                                toggleableState = ToggleableState(on)
                            }
                            .combinedClickable(role = Role.Switch,
                                onClick = {
                                    controlsActivity++
                                    connection.setAutoplayNext(!on)
                                })
                            .height(pillHeight)
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = null,
                            tint = if (on) MaterialTheme.colorScheme.onPrimary else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                // Targets a ~30dp visual gap between the drawn track and the
                // button glyphs: 14dp of slack below the track inside the
                // 32dp seek hit box + 12dp icon inset + this padding.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    if (!osdSingleRow) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            horizontalArrangement = if (landscape) Arrangement.Center else Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            transportGroup()
                            fullScreenToggle()
                            skipSilenceToggle()
                            autoplayToggle()
                        }
                    }

                    // Shared chrome tail — brightness / speed / preamp /
                    // clip / PiP, both layouts. (The wide layout puts the
                    // fold-sensitive toggles ahead of it, see below.)
                    val chromeTail: @Composable () -> Unit = {
                        // Both text pills pin their labels to the width of
                        // the widest label their range can produce (measured
                        // in the live text style): a label-sized pill would
                        // resize on every speed step ("1x" → "1.15x") and
                        // shift the clip and PiP controls with it.
                        val speedLabelWidth = rememberWidestLabelWidth(
                            // The slider and the gestures quantize to 0.05x,
                            // but stored or synced speeds can land anywhere
                            // in the range — measure the whole two-decimal
                            // space.
                            ((PlayerConfig.MinPlaybackSpeed * 100).toInt()
                                ..(PlayerConfig.MaxPlaybackSpeed * 100).toInt())
                                .map { MediaSupport.speedLabel(it / 100f) }
                        )
                        // Preamp readouts are 0.5 dB steps in
                        // -50..+5 dB (audio_preamp's floor and step;
                        // the boost cap is this app's; both stores
                        // coerce into that range). Widest
                        // label: "-50.0dB".
                        val gainLabelWidth =
                            rememberWidestLabelWidth(
                                listOf(
                                    Preamp.formatDb(Preamp.MIN_DB) + "dB",
                                    "0.0dB",
                                )
                            )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x33FFFFFF))
                                .clickable {
                                    controlsActivity++
                                    brightnessExpanded = !brightnessExpanded
                                    if (brightnessExpanded) {
                                        // The slider binds the slider state
                                        // seeded at player open; re-capture
                                        // at expand so the slider starts from
                                        // the mode-aware source (the app's
                                        // remembered value under adaptive,
                                        // the stored int under manual). No-op
                                        // once the app has set a brightness.
                                        captureBrightnessStart()
                                        speedExpanded = false
                                        gainExpanded = false
                                    }
                                }
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.BrightnessHigh,
                                contentDescription = "Brightness",
                                tint = Color.White,
                                modifier = Modifier.size(27.dp)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x33FFFFFF))
                                .clickable {
                                    controlsActivity++
                                    speedExpanded = !speedExpanded
                                    if (speedExpanded) {
                                        brightnessExpanded = false
                                        gainExpanded = false
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Speed, contentDescription = "Speed", tint = Color.White, modifier = Modifier.size(18.dp))
                            // Fixed-width, centred: the pill keeps one
                            // width through every speed change, so the
                            // controls to its right never move.
                            Text(
                                MediaSupport.speedLabel(speed),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .width(speedLabelWidth)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x33FFFFFF))
                                .clickable {
                                    controlsActivity++
                                    telemetry.event("toolbar_click", mapOf("control" to "preamp"))
                                    gainExpanded = !gainExpanded
                                    if (gainExpanded) {
                                        brightnessExpanded = false
                                        speedExpanded = false
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.GraphicEq, contentDescription = "Preamp", tint = Color.White, modifier = Modifier.size(18.dp))
                            // Same fixed-width treatment as the speed pill.
                            Text(
                                Preamp.formatDb(gainValue) + "dB",
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .width(gainLabelWidth)
                            )
                        }
                        if (duration > 0 && uri != null) {
                            IconButton(onClick = {
                                controlsActivity++
                                telemetry.event("toolbar_click", mapOf("control" to "clip"))
                                controlsVisible = false
                                showTrim = true
                            }) {
                                Icon(
                                    Icons.Filled.ContentCut,
                                    contentDescription = "Make a clip",
                                    tint = Color.White
                                )
                            }
                        }
                        if (pipSupported) {
                            IconButton(onClick = {
                                controlsActivity++
                                telemetry.event("toolbar_click", mapOf("control" to "pip"))
                                // Strip the chrome immediately so the pop-out
                                // transition animates from bare video.
                                controlsVisible = false
                                (context as? MainActivity)?.maybeEnterPip()
                            }) {
                                Icon(
                                    Icons.Filled.PictureInPictureAlt,
                                    contentDescription = "Picture in picture",
                                    tint = Color.White
                                )
                            }
                        }
                        // Ask agent, voice first: tap pauses, captures
                        // file/position at that moment, and starts
                        // recording immediately (the frame decodes
                        // while the recording runs). Long-press opens
                        // the text composer directly, no recording —
                        // the old capture-then-compose flow. While the
                        // frame decodes the icon swaps to a spinner.
                        if (uri != null) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .combinedClickable(
                                        onClick = {
                                            controlsActivity++
                                            telemetry.event("toolbar_click", mapOf("control" to "agent"))
                                            val ctrl = c ?: return@combinedClickable
                                            if (ask.phase != AskAgentPhase.IDLE || showAgent || agentCapturing) {
                                                return@combinedClickable
                                            }
                                            val pos = ctrl.currentPosition
                                            val captured = AgentCapture(
                                                videoPath = uri,
                                                videoTitle = displayTitle,
                                                positionMs = pos,
                                                wasPlaying = isPlaying,
                                            )
                                            ctrl.pause()
                                            if (androidx.core.content.ContextCompat.checkSelfPermission(
                                                    context, Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED
                                            ) {
                                                startAskRecording(captured)
                                            } else {
                                                ask.pendingCapture = captured
                                                askPermission.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        onLongClick = {
                                            controlsActivity++
                                            telemetry.event("toolbar_click", mapOf("control" to "agent"))
                                            val ctrl = c ?: return@combinedClickable
                                            if (ask.phase != AskAgentPhase.IDLE || showAgent || agentCapturing) {
                                                return@combinedClickable
                                            }
                                            agentCapturing = true
                                            val pos = ctrl.currentPosition
                                            agentWasPlaying = isPlaying
                                            agentPositionMs = pos
                                            agentPath = uri
                                            agentTitle = displayTitle
                                            agentInitialError = null
                                            ctrl.pause()
                                            scope.launch {
                                                val frame = captureAgentFrame(context, uri, pos)
                                                agentFrame = frame?.let {
                                                    android.graphics.BitmapFactory.decodeFile(it.absolutePath)
                                                }
                                                agentCapturing = false
                                                if (agentFrame == null) {
                                                    Toast.makeText(
                                                        context,
                                                        "Could not capture the video frame",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                } else {
                                                    showAgent = true
                                                }
                                            }
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (agentCapturing) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                } else {
                                    Icon(
                                        painter = androidx.compose.ui.res.painterResource(
                                            com.connor.movieplayer.R.drawable.ic_snowflake
                                        ),
                                        contentDescription = "Ask agent",
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }
                    // Chrome head — history + lock, both layouts.
                    val chromeHead: @Composable () -> Unit = {
                        Box {
                            IconButton(onClick = {
                                controlsActivity++
                                val id = c?.currentMediaItem?.mediaId
                                historyList = if (!id.isNullOrEmpty()) App.get().positions.mergedHistory(id)
                                else emptyList()
                                showHistory = true
                            }) {
                                Icon(
                                    Icons.Filled.History,
                                    contentDescription = "Previous positions",
                                    tint = Color.White
                                )
                            }
                            DropdownMenu(
                                expanded = showHistory,
                                onDismissRequest = { showHistory = false }
                            ) {
                                if (historyList.isEmpty()) {
                                    Text(
                                        "No previous positions",
                                        modifier = Modifier.padding(16.dp),
                                        color = Color.White
                                    )
                                } else {
                                    historyList.forEach { ms ->
                                        DropdownMenuItem(
                                            text = { Text(formatTime(ms)) },
                                            onClick = {
                                                controlsActivity++
                                                c?.seekInCurrentItem(ms)
                                                position = ms
                                                showHistory = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(onClick = {
                            controlsActivity++
                            locked = true
                            controlsVisible = false
                        }) {
                            Icon(Icons.Filled.Lock, contentDescription = "Lock", tint = Color.White)
                        }
                        // Zoom lock: freezes the current zoom scale and
                        // pan offset. The button carries the frame-and-
                        // lock icon Connor picked from the mockups; the
                        // locked state is shown with a filled primary
                        // background so it reads as on while the toolbar
                        // is up, the unlocked state is the plain icon.
                        IconButton(
                            onClick = {
                                controlsActivity++
                                zoomLocked = !zoomLocked
                            },
                            modifier = if (zoomLocked) {
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.primary)
                            } else {
                                Modifier
                            },
                        ) {
                            Icon(
                                painter = androidx.compose.ui.res.painterResource(
                                    com.connor.movieplayer.R.drawable.ic_zoom_lock
                                ),
                                contentDescription = if (zoomLocked) {
                                    "Zoom lock on"
                                } else {
                                    "Zoom lock off"
                                },
                                tint = if (zoomLocked) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    Color.White
                                },
                            )
                        }
                    }

                    // Wide layout: one bottom bar — the chrome group
                    // scrolls (only when it truly overflows, see
                    // ChromeScroller), start-aligned, and the transport
                    // group FIXED at the bar's end, outside the scroller.
                    // The transport used to sit inside the scrollable row
                    // behind a weight(1f) spacer: a weight inside a
                    // horizontally scrollable Row measures against
                    // unbounded width and collapses to zero, so the
                    // transport hugged PiP and — at tighter widths — fell
                    // out of the window entirely.
                    if (osdSingleRow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ChromeScroller(modifier = Modifier.weight(1f)) {
                                chromeHead()
                                fullScreenToggle()
                                skipSilenceToggle()
                                autoplayToggle()
                                chromeTail()
                            }
                            transportGroup()
                        }
                    } else {
                        ChromeScroller(modifier = Modifier.fillMaxWidth()) {
                            chromeHead()
                            chromeTail()
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && locked && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(20.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x88000000))
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                val job = scope.launch {
                                    holdProgress.snapTo(0f)
                                    holdProgress.animateTo(1f, tween(PlayerConfig.UnlockHoldMs))
                                    locked = false
                                    controlsVisible = true
                                }
                                tryAwaitRelease()
                                job.cancel()
                                scope.launch { holdProgress.animateTo(0f, tween(150)) }
                            }
                        )
                    }
            ) {
                CircularProgressIndicator(
                    progress = { holdProgress.value },
                    color = Color.White,
                    strokeWidth = 4.dp,
                    modifier = Modifier.size(52.dp)
                )
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = "Hold to unlock",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        if (showSkipTuning) {
            SkipSilenceTuningSheet(onDismiss = { showSkipTuning = false })
        }

        if (showTrim && c != null && duration > 0 && uri != null) {
            TrimOverlay(
                controller = c,
                durationMs = duration,
                title = displayTitle,
                srcUri = uri,
                onDismiss = {
                    showTrim = false
                    controlsVisible = true
                },
            )
        }

        // Ask agent composer: a fixed panel over the paused video.
        // Dismissing resumes only if playback was running at tap time.
        // It is the fallback path now: reached by cancelling a
        // recording ("type instead"), long-pressing the snowflake, or
        // a denied RECORD_AUDIO grant (which shows the raw error).
        if (showAgent) {
            val app = App.get()
            // One tracker per composer open (remembered): the attempt
            // count per send_id survives recomposition while the panel
            // is up. Typed sends mint a fresh send_id per Send click,
            // so the retry event fires only where a send_id repeats
            // (the voice sheet's Retry).
            val trackedSend = remember {
                com.connor.movieplayer.data.trackedAgentSend("typed") { payload ->
                    com.connor.movieplayer.data.sendToAgent(
                        app.settings.agentUrl,
                        app.settings.agentToken,
                        payload,
                    )
                }
            }
            AgentComposer(
                frameBitmap = agentFrame,
                fileName = agentTitle,
                videoPath = agentPath,
                videoTitle = agentTitle,
                positionMs = agentPositionMs,
                initialError = agentInitialError,
                onDismiss = {
                    showAgent = false
                    agentFrame = null
                    agentInitialError = null
                    if (agentWasPlaying) c?.play()
                },
                send = trackedSend,
            )
        }

        // Voice-first Ask agent recording sheet: the tap path. The
        // confirmation auto-dismisses; onDone resumes the paused video
        // only if it was playing when the snowflake was tapped.
        if (ask.phase != AskAgentPhase.IDLE) {
            AskAgentRecordingSheet(controller = ask)
        }

        // Below-minimum dimming, the Screen Filter method: the backlight
        // floor is a software clamp apps cannot push through, so screen
        // filter apps go darker by compositing a translucent BLACK overlay
        // over the rendered output — alpha blending multiplies what's under
        // it by (1 - alpha), which scales the window's light output without
        // touching the backlight. Here the overlay is an in-window Box
        // instead of a SYSTEM_ALERT_WINDOW layer: same compositing, scoped
        // to the player only, no permission. It covers the whole player
        // (video AND OSD/HUD — uniform dimming preserves contrast, so the
        // chrome stays usable relative to the picture) and is draw-only:
        // no pointerInput, so gestures and controls underneath still work.
        // -brightness is the alpha (continuous across the floor: 0% = floor
        // with no overlay, -100% = fully black). The condition mirrors the
        // window override above exactly, so overlay and backlight always
        // agree — cleared in PiP/background where the system slider owns
        // the screen.
        if (brightnessModified && foreground && !inPip) {
            val dimAlpha = (-brightness).coerceIn(0f, 1f)
            if (dimAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = dimAlpha))
                )
            }
        }

        // Finish bar: a downloaded catalog video that just ended
        // offers Remove download and Delete everywhere in a
        // non-blocking bar over the player. Auto-dismisses; autoplay
        // advance changes the item and hides it.
        FinishRemoveBar(ended = ended, uri = uri)

    }
}

/**
 * Layout rects for the player OSD chrome. Plain vars (not snapshot state) so a
 * long-running [androidx.compose.ui.input.pointer.pointerInput] coroutine can
 * read the current overlay size — including when the speed/brightness sliders
 * expand the bottom bar.
 */
private class OsdHitRects {
    var top: Rect? = null
    var bottom: Rect? = null
    fun contains(p: Offset): Boolean =
        top?.contains(p) == true || bottom?.contains(p) == true
}

/**
 * Live classification of an in-progress two-finger gesture on the player
 * surface. Committed mid-gesture by the pointerInput classifier in
 * [PlayerScreen]; see the comment there for the disambiguation rules.
 */
private enum class TwoFingerMode { UNDECIDED, PINCH, SWIPE }

/**
 * Gesture dispatch bookkeeping for the player's video surface. Held in a
 * plain object (not snapshot state) so the long-running pointerInput
 * coroutine and the delayed single-tap job always see the latest mapping —
 * same pattern as [OsdHitRects].
 */
private class GestureDispatch {
    var map: Map<PlayerGesture, PlayerAction> = GestureDefaults.MAP

    /** Delayed single-tap action, waiting out the double-tap window. */
    var pendingTap: Job? = null
    // Completed quick taps in the current tap chain (reset when the
    // chain resolves or times out). The press after one of them is
    // the held second press that arms the brightness hold.
    var consecutiveTaps = 0
    var lastTapUpAt = 0L
    var lastTapPos = Offset.Zero

    /** Mirrors of snapshot state the gesture coroutine must see live. */
    var controlsVisible: Boolean = true
    var brightnessHoldMs: Long = BrightnessHold.DEFAULT_MS
    var zoomLocked: Boolean = false
    var positionMs: Long = 0L
    var durationMs: Long = 0L
    var densityDpi: Int = 440
}

/**
 * Where a controls-visible horizontal slide lands, in milliseconds.
 * [dxPx] is travel since the slide was recognized; positive seeks forward.
 * Matches MX Player: `dx / (densityDpi * 39.3701) * secPerCm * 100000`,
 * which is seconds-per-centimeter of finger travel and does not depend on
 * how long the file is. Default [secPerCm] is 10.
 */
private fun controlsSeekTargetMs(
    anchorMs: Long,
    dxPx: Float,
    densityDpi: Int,
    durationMs: Long,
    secPerCm: Float = PlayerConfig.ControlsSeekSecPerCm,
): Long {
    if (densityDpi <= 0 || durationMs <= 0L) {
        return anchorMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
    }
    val deltaMs = (dxPx / (densityDpi * 39.3701)) * secPerCm * 100000.0
    return (anchorMs + deltaMs.toLong()).coerceIn(0L, durationMs)
}

/** Signed seek delta, e.g. `+5s`, `-10s`, or `+2m14s`. */
private fun formatSeekDelta(deltaMs: Long): String {
    val sign = if (deltaMs >= 0) "+" else "-"
    val total = abs(deltaMs) / 1000
    val m = total / 60
    val s = total % 60
    return if (m > 0) "$sign${m}m${s}s" else "$sign${s}s"
}

/**
 * Drives [OverScroller] (Android's native scroll / fling physics) to
 * completion, emitting pan updates per display frame. Cancels cleanly if the
 * coroutine is cancelled (e.g. a new touch lands mid-fling).
 */
private suspend fun runFling(
    scroller: OverScroller,
    startX: Int, startY: Int,
    velX: Int, velY: Int,
    maxX: Int, maxY: Int,
    onUpdate: (Float, Float) -> Unit,
) {
    scroller.abortAnimation()
    scroller.fling(startX, startY, velX, velY, -maxX, maxX, -maxY, maxY)
    while (coroutineContext[Job]?.isActive == true) {
        val more = scroller.computeScrollOffset()
        onUpdate(scroller.currX.toFloat(), scroller.currY.toFloat())
        if (!more) break
        withFrameNanos { }
    }
}

private fun fmt(f: Float): String =
    if (f.isNaN()) "NaN" else "%.0f".format(f)

/**
 * Suspend until at least [holdMs] of real time has elapsed since
 * [startUptimeMs]. Hold-to-arm gestures gate on this wall-clock wait,
 * never on a frame-driven animation: on some stacks the frame clock
 * hands a tween its whole duration in one tick (the API 24 MediaPad
 * finished every v172 hold glow ~20ms into the touch, so every tap
 * fired the long-press zoom), and only [SystemClock.uptimeMillis] is
 * trusted as the hold threshold. The delay hop re-reads the clock, so
 * an overshot hop can never end the wait early; a short tap simply
 * cancels out of the first hop when the lift kills the arm job.
 */
internal fun twoFingerTakeover(count: Int, transitioned: Boolean): Boolean =
    count >= 2 && transitioned

internal suspend fun driveHoldGlow(startMs: Long, holdMs: Long, set: (Float) -> Unit) {
    while (true) {
        val elapsed = SystemClock.uptimeMillis() - startMs
        set((elapsed.toFloat() / holdMs).coerceIn(0f, 1f))
        if (elapsed >= holdMs) return
        delay(16L)
    }
}

internal suspend fun awaitHoldMs(
    startUptimeMs: Long,
    holdMs: Long,
    nowMs: () -> Long = SystemClock::uptimeMillis,
) {
    while (true) {
        val remaining = holdMs - (nowMs() - startUptimeMs)
        if (BuildConfig.DEBUG) {
            Log.w(
                "GestureHold",
                "hop remaining=$remaining (now-start=" +
                    (nowMs() - startUptimeMs) + ")",
            )
        }
        if (remaining <= 0L) return
        delay(remaining)
    }
}

/**
 * Lightweight per-gesture accumulator. One of these is serialized into a single
 * telemetry document when a gesture ends, so high-frequency pointer motion is
 * never posted frame-by-frame — only one enqueue per gesture. [Telemetry]
 * batches the CouchDB POST off the UI thread.
 */
private class GestureTrace {
    var type = ""
    var startT = 0L
    var endT = 0L
    var maxPointers = 1
    var startZoom = 1f
    var endZoom = 1f
    var startPanX = 0f
    var startPanY = 0f
    var endPanX = 0f
    var endPanY = 0f
    // The pan delta the stale-singlePrev bug *would* have injected at the
    // 2->1 finger transition. Should stay ~0 now that we re-anchor; a spike
    // here flags a regression of the "jumps after lifting fingers" bug.
    var jumpOnRelease = 0f
    var releaseVelX = 0f
    var releaseVelY = 0f
    var flung = false
    var flingEndX = 0f
    var flingEndY = 0f
    var flingDurationMs = 0L
    // Cumulative two-finger travel from the second-finger-down origin
    // (focal displacement + pinch-span change). Used to tell a pan/pinch
    // from a two-finger tap; a spike here on type=twoFingerTap means the
    // slop check failed to classify a real pan.
    var twoFingerTravel = 0f
    private val notes = ArrayList<String>()
    private val frames = ArrayList<FloatArray>()
    private var lastSampleT = 0L

    fun sample(
        now: Long,
        pointers: Int,
        pos: Offset,
        z: Float,
        px: Float,
        py: Float,
    ) {
        if (frames.isNotEmpty() && now - lastSampleT < SAMPLE_MS) return
        if (frames.size >= CAP) decimate()
        frames.add(
            floatArrayOf(
                (now - startT).toFloat(),
                pointers.toFloat(),
                pos.x,
                pos.y,
                z,
                px,
                py,
            )
        )
        lastSampleT = now
    }

    private fun decimate() {
        var i = 0
        val it = frames.iterator()
        while (it.hasNext()) {
            it.next()
            if (i % 2 == 1) it.remove()
            i++
        }
    }

    fun note(s: String) {
        if (notes.size < 16) notes.add(s)
    }

    fun toPayload(): Map<String, Any?> = buildMap {
        put("type", type)
        put("maxPointers", maxPointers)
        put("durationMs", endT - startT)
        put("startZoom", startZoom)
        put("endZoom", endZoom)
        put("startPan", listOf(startPanX, startPanY))
        put("endPan", listOf(endPanX, endPanY))
        put("jumpOnRelease", jumpOnRelease)
        put("releaseVel", listOf(releaseVelX, releaseVelY))
        put("flung", flung)
        put("flingEndPan", listOf(flingEndX, flingEndY))
        put("flingDurationMs", flingDurationMs)
        put("twoFingerTravel", twoFingerTravel)
        put(
            "frames",
            frames.map { listOf(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }
        )
        put("notes", notes)
    }

    private companion object {
        const val SAMPLE_MS = 40L
        const val CAP = 80
    }
}

/**
 * Width of the widest string in [labels] as rendered in the ambient text
 * style, measured once per [labels] change. Readouts whose text changes
 * with state (speed "1x" ↔ "1.95x", gain "0dB" ↔ "-25dB") use this as a
 * fixed Text width so the swap never resizes the control or shifts its
 * neighbours; the text is centred inside the width.
 */
@Composable
internal fun rememberWidestLabelWidth(labels: List<String>): Dp {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    val maxWidthPx = remember(labels) {
        labels.maxOf { measurer.measure(AnnotatedString(it), style).size.width }
    }
    return with(LocalDensity.current) { maxWidthPx.toDp() }
}

/**
 * The OSD chrome row: a plain Row while the controls fit the row's width,
 * horizontally scrollable only once they overflow it by more than
 * [PlayerConfig.ChromeOverflowToleranceDp].
 *
 * Why not always scrollable: a horizontalScroll with no travel still arms
 * its drag detector over every control, and any touch that drifts
 * horizontally past touch slop — a normal thumb-roll on a phone — is then
 * claimed by the scroller, cancelling the click of the control under the
 * finger. With content that fits, the row cannot even move to show why.
 * That exact silent theft is the v132 dead-buttons bug (preamp pill, clip
 * and PiP ignored on the real device while every synthetic
 * `input tap` — which never drifts — worked in the e2e). Controls are
 * 48dp icon buttons and ~40-55dp pills, so below the tolerance the
 * overflow only eats the trailing control's invisible touch padding; at
 * or above it the icons themselves would clip, and a scrollable row with
 * real, visible travel is the right tool.
 *
 * The content measures itself unbounded (wrapContentSize(unbounded)),
 * which is what makes the overflow check work BEFORE any scroller
 * exists: a plain child of a bounded Row would report the clamped width
 * and always look like it fits.
 */
@Composable
internal fun ChromeScroller(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val tolerancePx = remember(density) {
        with(density) { PlayerConfig.ChromeOverflowToleranceDp.dp.roundToPx() }
    }
    var viewportWidth by remember { mutableIntStateOf(0) }
    var contentWidth by remember { mutableIntStateOf(0) }
    val overflow = contentWidth - viewportWidth > tolerancePx
    Row(
        modifier = modifier
            .onSizeChanged { viewportWidth = it.width }
            .then(if (overflow) Modifier.horizontalScroll(state) else Modifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                .onSizeChanged { contentWidth = it.width }
        ) {
            content()
        }
    }
}

/** What the finish bar was told to do. */
internal enum class FinishBarChoice { REMOVE_DOWNLOAD, DELETE_EVERYWHERE, DISMISS }

/**
 * Run one finish bar choice against [relpath]. The bar passes the
 * catalog store's two deletes; [FinishBarChoice.DISMISS] runs
 * neither, so dismissing changes nothing on the device or the
 * server. Split out so tests can record which delete, if any, a
 * choice runs.
 */
internal suspend fun applyFinishBarChoice(
    choice: FinishBarChoice,
    relpath: String,
    removeDownload: suspend (String) -> Unit,
    deleteEverywhere: suspend (String) -> Unit,
) {
    when (choice) {
        FinishBarChoice.REMOVE_DOWNLOAD -> removeDownload(relpath)
        FinishBarChoice.DELETE_EVERYWHERE -> deleteEverywhere(relpath)
        FinishBarChoice.DISMISS -> Unit
    }
}

/**
 * Non-blocking bar over the player when a downloaded catalog video
 * finishes: Remove download frees the device copy and keeps the
 * server copy, and Delete everywhere deletes the server copy and
 * the device copy (confirmed first with the same
 * [DeleteEverywhereDialog] the library screens use). Shows only
 * for a video in the catalog, and auto-dismisses after a few
 * seconds.
 */
@Composable
private fun BoxScope.FinishRemoveBar(ended: Boolean, uri: String?) {
    val app = App.get()
    // The scope and the delete confirmation state sit above the
    // early returns below: hiding the bar must not cancel a delete
    // the user just confirmed. A scope created below those returns
    // leaves composition when the bar hides, which is the same trap
    // as a dialog launching its own delete (see the learnings).
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val catalog by app.catalog.items.collectAsState()
    val relpath = remember(uri) {
        val root = app.library.roots().firstOrNull()
        if (root == null || uri == null) null
        else com.connor.movieplayer.data.Relpath.of(root, uri)
    }
    val inCatalog = relpath != null && catalog.any { it.relpath == relpath }
    var dismissedFor by remember { mutableStateOf<String?>(null) }
    var removedFor by remember { mutableStateOf<String?>(null) }
    var deleteConfirmFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ended, uri, deleteConfirmFor) {
        if (ended && uri != null && deleteConfirmFor == null) {
            delay(8000)
            dismissedFor = uri
        }
    }
    if (deleteConfirmFor == uri && relpath != null) {
        DeleteEverywhereDialog(
            name = relpath.substringAfterLast('/'),
            onDismiss = { deleteConfirmFor = null },
            onConfirm = {
                removedFor = uri
                scope.launch {
                    val error = runCatching {
                        applyFinishBarChoice(
                            FinishBarChoice.DELETE_EVERYWHERE,
                            relpath,
                            removeDownload = { app.catalog.removeDownload(it) },
                            deleteEverywhere = { app.catalog.deleteEverywhere(it) },
                        )
                    }.exceptionOrNull()
                    if (error != null) {
                        // The store deletes the server copy first,
                        // so a failure keeps the local copy too.
                        // Show the raw error and bring the bar back
                        // so the choice can be retried or dismissed.
                        removedFor = null
                        Toast.makeText(
                            context, error.toString(), Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
        )
    }
    if (!ended || !inCatalog || uri == null) return
    if (dismissedFor == uri || removedFor == uri) return
    Surface(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 96.dp),
        shape = RoundedCornerShape(24.dp),
        color = Color.Black.copy(alpha = 0.78f),
        contentColor = Color.White,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Finished", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(12.dp))
            TextButton(onClick = {
                removedFor = uri
                scope.launch {
                    applyFinishBarChoice(
                        FinishBarChoice.REMOVE_DOWNLOAD,
                        relpath!!,
                        removeDownload = { app.catalog.removeDownload(it) },
                        deleteEverywhere = { app.catalog.deleteEverywhere(it) },
                    )
                }
            }) {
                Text("Remove download")
            }
            TextButton(onClick = { deleteConfirmFor = uri }) {
                Text("Delete everywhere")
            }
            IconButton(onClick = { dismissedFor = uri }) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss")
            }
        }
    }
}


/** Fixed orientation matching a display rotation, for locking in place. */
internal fun orientationForRotation(rotation: Int): Int = when (rotation) {
    android.view.Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    android.view.Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
    android.view.Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}
