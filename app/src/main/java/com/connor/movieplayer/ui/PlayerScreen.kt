package com.connor.movieplayer.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.LayoutInflater
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitPointerEvent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackParameters
import androidx.media3.ui.PlayerView
import com.connor.movieplayer.App
import com.connor.movieplayer.R
import com.connor.movieplayer.data.MediaSupport
import com.connor.movieplayer.player.seekInCurrentItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private sealed interface AdjustHud {
    val level: Float
    data class Volume(override val level: Float) : AdjustHud
    data class Brightness(override val level: Float) : AdjustHud
}

@Composable
fun PlayerScreen(
    title: String,
    onBack: () -> Unit
) {
    val connection = App.get().player
    val controller by connection.controller.collectAsState()
    val c = controller

    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(c?.playbackParameters?.speed ?: 1.0f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var speedExpanded by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    // True while the user is actively dragging the speed slider (or any other
    // control that should pause the auto-hide timer). The seek bar has its own
    // `dragging` flag for the same purpose.
    var interacting by remember { mutableStateOf(false) }

    var showHistory by remember { mutableStateOf(false) }
    var historyList by remember { mutableStateOf<List<Long>>(emptyList()) }

    var locked by remember { mutableStateOf(false) }
    val holdProgress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var hud by remember { mutableStateOf<AdjustHud?>(null) }
    var hudNonce by remember { mutableIntStateOf(0) }
    // Pinch-to-zoom / two-finger pan state. Applied to the PlayerView via
    // scaleX/scaleY/translation so the TextureView-surfaced video actually
    // scales (a SurfaceView would ignore these transforms).
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }

    val context = LocalContext.current
    val window = remember { (context as? Activity)?.window }
    val view = LocalView.current

    // Hide the status bar only while in the player; restore it on exit so the
    // library/browser file manager keeps its normal status bar.
    DisposableEffect(window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.statusBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    // Follow the device sensor for rotation in all four orientations,
    // regardless of the system auto-rotate toggle.
    DisposableEffect(context) {
        val activity = context as? Activity
        val original = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        onDispose {
            activity?.requestedOrientation = original
                ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Keep the screen awake while a video is actively playing. When paused or
    // on any other screen, the system's normal screen-off timeout applies.
    DisposableEffect(view) {
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(isPlaying, view) {
        view.keepScreenOn = isPlaying
    }

    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var brightness by remember { mutableFloatStateOf(0.5f) }
    var volumeFrac by remember {
        val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 1
        val cur = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        mutableFloatStateOf((cur.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f))
    }

    LaunchedEffect(c) {
        speed = c?.playbackParameters?.speed ?: 1.0f
        while (true) {
            val p = c
            if (p != null && !dragging) {
                position = p.currentPosition.coerceAtLeast(0L)
                duration = if (p.duration > 0) p.duration else 0L
                isPlaying = p.isPlaying
            }
            delay(300)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying, dragging, interacting, locked) {
        if (controlsVisible && isPlaying && !dragging && !interacting) {
            delay(4000)
            controlsVisible = false
        }
    }

    LaunchedEffect(controlsVisible) {
        if (!controlsVisible) speedExpanded = false
    }

    LaunchedEffect(hudNonce) {
        if (hud != null) {
            delay(1200)
            hud = null
        }
    }

    val uri = c?.currentMediaItem?.mediaId

    // Reset zoom/pan whenever the media item changes so a stale zoom from a
    // previous video doesn't carry over.
    LaunchedEffect(uri) {
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    LaunchedEffect(zoom, panX, panY, playerView) {
        val v = playerView ?: return@LaunchedEffect
        v.scaleX = zoom
        v.scaleY = zoom
        v.translationX = panX
        v.translationY = panY
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(locked, c) {
                if (locked) return@pointerInput
                awaitEachGesture {
                    val first = awaitFirstDown()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    var maxPointers = 1
                    var significantMove = false
                    // Once a second finger has been seen this gesture is a
                    // transform (zoom/pan); vol/brightness is disabled.
                    var transformMode = false
                    var prevCount = 1
                    var prevDist = 0f
                    var prevCentroid = first.position
                    // Single-pointer vertical adjust (vol/brightness) tracking.
                    var adjusting = false
                    var singlePrev = first.position

                    fun applyAdjust(pos: Offset, dy: Float) {
                        val y = pos.y
                        // Ignore the top 15% (notification shade) and bottom 15%
                        // (system swipe-up home/recents) so those gestures don't
                        // fight vol/brightness controls.
                        if (y <= h * 0.15f || y >= h * 0.85f) return
                        if (controlsVisible) {
                            if (y <= topBarHeightPx.toFloat() ||
                                y >= (h - bottomBarHeightPx).toFloat()
                            ) return
                        }
                        val am = audioManager ?: return
                        val delta = (-dy / h).coerceIn(-0.25f, 0.25f)
                        if (pos.x < w / 2f) {
                            brightness = (brightness + delta * GestureSensitivity)
                                .coerceIn(MinBrightness, 1f)
                            window?.let { win ->
                                win.attributes = win.attributes.apply {
                                    screenBrightness = brightness
                                }
                            }
                            hud = AdjustHud.Brightness(brightness)
                        } else {
                            volumeFrac = (volumeFrac + delta * GestureSensitivity)
                                .coerceIn(0f, 1f)
                            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                .coerceAtLeast(1)
                            am.setStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                (volumeFrac * max).roundToInt().coerceIn(0, max),
                                0
                            )
                            hud = AdjustHud.Volume(volumeFrac)
                        }
                        hudNonce++
                    }

                    do {
                        val event = awaitPointerEvent()
                        val active = event.changes.filter { it.pressed }
                        maxPointers = maxOf(maxPointers, active.size)

                        if (active.size >= 2) {
                            // Two-finger transform: pinch to zoom, drag to pan.
                            transformMode = true
                            adjusting = false
                            val a = active[0]
                            val b = active[1]
                            val dist = (a.position - b.position).getDistance()
                            val centroid = (a.position + b.position) / 2f
                            if (prevCount >= 2 && prevDist > 1f) {
                                val movedNow =
                                    (centroid - prevCentroid).getDistance() +
                                        kotlin.math.abs(dist - prevDist)
                                if (movedNow > viewConfiguration.touchSlop)
                                    significantMove = true
                                val scaleFactor = (dist / prevDist).coerceIn(0.5f, 2f)
                                val target = (zoom * scaleFactor).coerceIn(1f, MaxZoom)
                                if (target <= 1f) {
                                    zoom = 1f
                                    panX = 0f
                                    panY = 0f
                                } else {
                                    zoom = target
                                    val panDX = centroid.x - prevCentroid.x
                                    val panDY = centroid.y - prevCentroid.y
                                    // With a center pivot, translation can wander
                                    // at most (zoom-1)*size/2 before edges show.
                                    val maxX = (target - 1f) * w / 2f
                                    val maxY = (target - 1f) * h / 2f
                                    panX = (panX + panDX).coerceIn(-maxX, maxX)
                                    panY = (panY + panDY).coerceIn(-maxY, maxY)
                                }
                            }
                            prevDist = dist
                            prevCentroid = centroid
                            active.forEach { it.consume() }
                        } else if (active.size == 1) {
                            val p = active[0]
                            val dy = p.position.y - singlePrev.y
                            val totalMove = (p.position - singlePrev).getDistance()
                            if (totalMove > viewConfiguration.touchSlop)
                                significantMove = true
                            if (!transformMode) {
                                if (!adjusting &&
                                    kotlin.math.abs(dy) > viewConfiguration.touchSlop
                                ) {
                                    adjusting = true
                                }
                                if (adjusting) applyAdjust(p.position, dy)
                            }
                            singlePrev = p.position
                        }
                        prevCount = active.size
                    } while (event.changes.any { it.pressed })

                    if (significantMove) return@awaitEachGesture
                    if (maxPointers >= 2) c?.togglePlayPause()
                    else controlsVisible = !controlsVisible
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

        AnimatedVisibility(
            visible = hud != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            val h = hud
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x88000000))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val icon = when (h) {
                    is AdjustHud.Volume -> when {
                        h.level <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
                        h.level < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                        else -> Icons.AutoMirrored.Filled.VolumeUp
                    }
                    is AdjustHud.Brightness -> Icons.Filled.BrightnessHigh
                    null -> Icons.Filled.BrightnessHigh
                }
                Icon(icon, contentDescription = null, tint = Color.White)
                Spacer(Modifier.size(8.dp))
                Text("${((h?.level ?: 0f) * 100).toInt()}%", color = Color.White)
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !locked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x88000000))
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(horizontal = 4.dp, vertical = 8.dp)
                    .onGloballyPositioned { topBarHeightPx = it.size.height },
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !locked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x88000000))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .onGloballyPositioned { bottomBarHeightPx = it.size.height }
            ) {
                AnimatedVisibility(visible = speedExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Speed", color = Color.White)
                        Slider(
                            value = speed.coerceIn(1.0f, 2.0f),
                            valueRange = 1.0f..2.0f,
                            steps = 19,
                            onValueChange = { v ->
                                speed = v
                                c?.playbackParameters = PlaybackParameters(v)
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
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { c?.seekBack() }) {
                            Icon(Icons.Filled.Replay30, contentDescription = "Back 30s", tint = Color.White)
                        }
                        Spacer(Modifier.size(24.dp))
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(Color.White, RoundedCornerShape(50)),
                            contentAlignment = Alignment.Center
                        ) {
                            IconButton(onClick = { c?.togglePlayPause() }) {
                                Icon(
                                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.Black,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                        Spacer(Modifier.size(24.dp))
                        IconButton(onClick = { c?.seekForward() }) {
                            Icon(Icons.Filled.Forward30, contentDescription = "Forward 30s", tint = Color.White)
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            IconButton(onClick = {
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
                            locked = true
                            controlsVisible = false
                        }) {
                            Icon(Icons.Filled.Lock, contentDescription = "Lock", tint = Color.White)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x33FFFFFF))
                            .clickable { speedExpanded = !speedExpanded }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Speed, contentDescription = "Speed", tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(
                            MediaSupport.speedLabel(speed),
                            color = Color.White,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && locked,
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
                                    holdProgress.animateTo(1f, tween(HoldMs))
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
    }
}

private val GestureSensitivity = 1.5f
private const val MinBrightness = 0.05f
private const val HoldMs = 600
private const val MaxZoom = 6f
