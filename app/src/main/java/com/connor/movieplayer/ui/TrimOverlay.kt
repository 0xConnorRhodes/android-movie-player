package com.connor.movieplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import com.connor.movieplayer.data.ClipExporter
import com.connor.movieplayer.player.seekInCurrentItem
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.LinkedHashMap
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/** Clip spans shorter than this are rejected. */
private const val MIN_CLIP_MS = 500L

/** Narrowest timeline window (zoom limit) — 2s across the screen width. */
private const val MIN_WINDOW_MS = 2_000L

private enum class StripMode { HANDLE_A, HANDLE_B, PAN, ZOOM }

/**
 * Filmstrip trim editor: full-screen overlay over the player. The video keeps
 * rendering behind it for auditioning. Two drag handles set the span (A =
 * start, B = end); pinch zooms the timeline window down to seconds-wide for
 * precise edges; the transport plays the selection — auto-pausing at B —
 * with ±30s / ±1s shuttle buttons. Save stream-copies the span to a new file
 * via [ClipExporter] (no transcode).
 */
@Composable
fun TrimOverlay(
    controller: MediaController,
    durationMs: Long,
    title: String,
    srcUri: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // The selection defaults to the 15s ending at the playhead — the usual
    // ask is "clip out the thing I just heard".
    val initialPos = remember { controller.currentPosition.coerceIn(0L, durationMs) }
    var aMs by remember { mutableLongStateOf((initialPos - 15_000L).coerceAtLeast(0L)) }
    var bMs by remember {
        mutableLongStateOf(maxOf(initialPos, aMs + 15_000L).coerceAtMost(durationMs))
    }
    var winStart by remember { mutableLongStateOf(0L) }
    var winDur by remember { mutableLongStateOf(durationMs) }

    var posMs by remember { mutableLongStateOf(initialPos) }
    var playing by remember { mutableStateOf(controller.isPlaying) }

    // Strip geometry for the gesture loop — plain holder (always-fresh reads
    // inside the long-lived pointerInput, same rationale as OsdHitRects).
    // (LocalDensity must be read outside remember — its calculation lambda
    // isn't composable.)
    val density = LocalDensity.current
    val geom = remember { StripGeom(with(density) { 34.dp.toPx() }) }
    var stripWidthPx by remember { mutableIntStateOf(0) }

    val defaultName = remember {
        title.substringBeforeLast('.') + "_" + stampForName(aMs) + "_" + stampForName(bMs)
    }
    var clipName by remember { mutableStateOf(defaultName) }
    var exporting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Playhead tracking + auto-pause at B: pressing play inside the span
    // plays up to the right anchor and stops there, so the end is exactly
    // what you heard. (Playing from outside the span jumps to A first.)
    LaunchedEffect(Unit) {
        while (true) {
            posMs = controller.currentPosition.coerceAtLeast(0L)
            playing = controller.isPlaying
            if (playing && posMs >= bMs) {
                controller.pause()
                controller.seekInCurrentItem(bMs)
            }
            delay(80)
        }
    }

    BackHandler { onDismiss() }

    fun togglePlay() {
        if (controller.isPlaying) {
            controller.pause()
        } else {
            if (posMs < aMs || posMs >= bMs) controller.seekInCurrentItem(aMs)
            controller.play()
        }
    }

    fun skip(deltaMs: Long) {
        controller.seekInCurrentItem(
            (controller.currentPosition + deltaMs).coerceIn(0L, durationMs)
        )
    }

    fun save() {
        if (exporting) return
        exporting = true
        error = null
        scope.launch {
            try {
                val res = ClipExporter.export(
                    context, srcUri, clipName.trim().ifEmpty { defaultName }, aMs, bMs,
                )
                Toast.makeText(context, "Clip saved: ${res.name}", Toast.LENGTH_LONG).show()
                onDismiss()
            } catch (e: ClipExporter.ExportException) {
                error = e.message
            } catch (e: Exception) {
                error = "Couldn't save the clip: ${e.message}"
            } finally {
                exporting = false
            }
        }
    }

    // --- timeline mutation, called from the strip's gesture loop ---

    fun clampWindow(start: Long, dur: Long): Pair<Long, Long> {
        val d = dur.coerceIn(minOf(MIN_WINDOW_MS, durationMs), durationMs)
        // Keep the selection's center in view: zooming/panning must never
        // strand the handles off-screen (they'd collapse onto the edge
        // invisible, and you'd edit blind).
        val center = (aMs + bMs) / 2
        val lo = (center - d).coerceAtLeast(0L)
        val hi = minOf(center, durationMs - d)
        return start.coerceIn(lo, hi) to d
    }

    // Start zoomed to ~5x the selection width around the span.
    LaunchedEffect(Unit) {
        val clip = (bMs - aMs).coerceAtLeast(1L)
        val (s, d) = clampWindow(aMs - clip / 2, clip * 5)
        winStart = s
        winDur = d
    }

    fun panTimelinePx(dxPx: Float) {
        val w = geom.widthPx
        if (w <= 0f || winDur <= 0L) return
        val (s, d) = clampWindow(winStart - (dxPx / w * winDur).toLong(), winDur)
        winStart = s
        winDur = d
    }

    fun zoomTimeline(scale: Float, centroidX: Float) {
        val w = geom.widthPx
        if (w <= 0f) return
        val frac = (centroidX / w).coerceIn(0f, 1f)
        val anchor = winStart + (frac * winDur).toLong()
        val (s, d) = clampWindow(
            anchor - (frac * winDur / scale).toLong(),
            (winDur / scale).toLong(),
        )
        winStart = s
        winDur = d
    }

    /** Moves handle 0 (A) or 1 (B); the video frame under the handle previews. */
    fun dragHandle(which: Int, dxFraction: Float) {
        if (controller.isPlaying) controller.pause()
        val dMs = (dxFraction * winDur).toLong()
        if (which == 0) {
            aMs = (aMs + dMs).coerceIn(0L, bMs - MIN_CLIP_MS)
            controller.seekInCurrentItem(aMs)
        } else {
            bMs = (bMs + dMs).coerceIn(aMs + MIN_CLIP_MS, durationMs)
            controller.seekInCurrentItem(bMs)
        }
    }

    val loader = remember(srcUri) {
        ThumbLoader(context.applicationContext, srcUri)
    }
    DisposableEffect(Unit) { onDispose { loader.release() } }

    val cellPx = with(LocalDensity.current) { 60.dp.toPx() }
    val cells = (stripWidthPx / cellPx).toInt().coerceIn(4, 16)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            // Swallow stray taps so they can't reach the video underneath.
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            Spacer(Modifier.weight(1f))

            // --- times row: START | length chip | END ---
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("START", color = Color(0xFFB3AEBC), fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Text(
                        formatTimeTenth(aMs),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        formatTimeTenth(bMs - aMs),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("END", color = Color(0xFFB3AEBC), fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Text(
                        formatTimeTenth(bMs),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // --- filmstrip: thumbnails, A/B handles, playhead; drag handles
            // or pan, pinch to zoom, tap to seek ---
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .clip(RectangleShape)
                    .onSizeChanged { stripWidthPx = it.width }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val w = geom.widthPx.takeIf { it > 0f }
                                ?: size.width.toFloat().also { geom.widthPx = it }
                            val x0 = down.position.x
                            val axPx = (aMs - winStart).toFloat() / winDur * w
                            val bxPx = (bMs - winStart).toFloat() / winDur * w
                            var mode = when {
                                abs(x0 - axPx) <= geom.handleTouchPx -> StripMode.HANDLE_A
                                abs(x0 - bxPx) <= geom.handleTouchPx -> StripMode.HANDLE_B
                                else -> StripMode.PAN
                            }
                            var lastX = x0
                            var lastY = down.position.y
                            var totalMove = 0f
                            var zoomed = false
                            var twoInit = false
                            var prevSpan = 0f
                            var prevFocalX = 0f
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    val a = pressed[0].position
                                    val b = pressed[1].position
                                    val span = (a - b).getDistance()
                                    val focalX = (a.x + b.x) / 2f
                                    if (!twoInit) {
                                        twoInit = true
                                        prevSpan = span
                                        prevFocalX = focalX
                                    } else {
                                        if (prevSpan > 1f && span > 1f) {
                                            zoomed = true
                                            zoomTimeline(span / prevSpan, focalX)
                                        }
                                        panTimelinePx(focalX - prevFocalX)
                                        prevSpan = span
                                        prevFocalX = focalX
                                    }
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                                val ch = pressed.first()
                                val x = ch.position.x
                                val dx = x - lastX
                                val dy = ch.position.y - lastY
                                lastX = x
                                lastY = ch.position.y
                                totalMove += abs(dx) + abs(dy)
                                val slop = viewConfiguration.touchSlop
                                when (mode) {
                                    StripMode.HANDLE_A -> if (totalMove > slop) {
                                        dragHandle(0, dx / w)
                                        ch.consume()
                                    }

                                    StripMode.HANDLE_B -> if (totalMove > slop) {
                                        dragHandle(1, dx / w)
                                        ch.consume()
                                    }

                                    StripMode.PAN -> if (totalMove > slop) {
                                        panTimelinePx(dx)
                                        ch.consume()
                                    }

                                    StripMode.ZOOM -> {}
                                }
                            }
                            // A clean tap seeks the playhead to that time.
                            if (!zoomed && totalMove <= viewConfiguration.touchSlop &&
                                mode != StripMode.ZOOM
                            ) {
                                controller.seekInCurrentItem(
                                    (winStart + (x0 / w * winDur).toLong()).coerceIn(0L, durationMs)
                                )
                            }
                        }
                    }
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    repeat(cells) { i ->
                        val t = winStart + (((i + 0.5) / cells) * winDur).toLong()
                        StripCell(loader, i, t.coerceIn(0L, durationMs), Modifier.weight(1f))
                    }
                }
                val fracA = ((aMs - winStart).toFloat() / winDur).coerceIn(0f, 1f)
                val fracB = ((bMs - winStart).toFloat() / winDur).coerceIn(0f, 1f)
                if (fracA > 0f) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fracA)
                            .align(Alignment.CenterStart)
                            .background(Color(0xC0080810))
                    )
                }
                if (fracB < 1f) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(1f - fracB)
                            .align(Alignment.CenterEnd)
                            .background(Color(0xC0080810))
                    )
                }
                val fracP = (posMs - winStart).toFloat() / winDur
                if (fracP in 0f..1f && stripWidthPx > 0) {
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .offset { IntOffset((fracP * stripWidthPx).roundToInt(), 0) }
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(Color.White)
                    )
                }
                if (stripWidthPx > 0) {
                    Handle(fracA, stripWidthPx, Modifier.align(Alignment.CenterStart))
                    Handle(fracB, stripWidthPx, Modifier.align(Alignment.CenterStart))
                }
            }

            // Window boundary labels + hint
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(formatTime(winStart), color = Color(0xFF8B8794), fontSize = 11.sp)
                Text(
                    "pinch to zoom · drag to pan · tap to seek",
                    color = Color(0xFF8B8794),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    formatTime((winStart + winDur).coerceAtMost(durationMs)),
                    color = Color(0xFF8B8794),
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(6.dp))

            // --- transport: from A, ±30s, ±1s, play/pause ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "▶ From A",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                        .clickable {
                            controller.seekInCurrentItem(aMs)
                            controller.play()
                        }
                        .padding(horizontal = 12.dp, vertical = 11.dp)
                )
                Spacer(Modifier.width(8.dp))
                TransportIcon(Icons.Filled.Replay30, "Back 30 seconds") { skip(-30_000) }
                TransportIcon(Icons.Filled.FastRewind, "Back 1 second") { skip(-1_000) }
                IconButton(onClick = { togglePlay() }) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                TransportIcon(Icons.Filled.FastForward, "Forward 1 second") { skip(1_000) }
                TransportIcon(Icons.Filled.Forward30, "Forward 30 seconds") { skip(30_000) }
            }

            Spacer(Modifier.height(8.dp))

            // --- name + save ---
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = clipName,
                    onValueChange = { clipName = it.take(120) },
                    label = { Text("Clip name") },
                    singleLine = true,
                    enabled = !exporting,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            if (exporting) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.primary
                        )
                        .clickable(enabled = !exporting) { save() }
                        .padding(horizontal = 22.dp, vertical = 14.dp)
                ) {
                    if (exporting) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                "Save",
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            error?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }

        // --- top bar ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x88000000))
                .windowInsetsPadding(WindowInsets.displayCutout)
                .align(Alignment.TopCenter)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.ContentCut,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        "  New clip",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Text(
                    title,
                    color = Color(0xFFB3AEBC),
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
    }
}

/** Sliding A/B handle: accent bar with grip lines, positioned by timeline fraction. */
@Composable
private fun Handle(frac: Float, stripWidthPx: Int, modifier: Modifier = Modifier) {
    val halfW = with(LocalDensity.current) { 13.dp.toPx() }
    Box(
        modifier = modifier
            .offset { IntOffset((frac * stripWidthPx - halfW).roundToInt(), 0) }
            .width(26.dp)
            .fillMaxHeight()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(3) {
                Box(
                    Modifier
                        .width(2.dp)
                        .height(26.dp)
                        .background(Color(0x55241A3E))
                )
            }
        }
    }
}

@Composable
private fun TransportIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = desc, tint = Color.White, modifier = Modifier.size(28.dp))
    }
}

/** One filmstrip cell; shows the last frame until the new one resolves. */
@Composable
private fun StripCell(loader: ThumbLoader, index: Int, timeMs: Long, modifier: Modifier) {
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(loader, timeMs) { bmp = loader.thumb(index, timeMs) }
    Box(modifier.background(Color(0xFF14162A))) {
        bmp?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** Plain holder so the gesture loop always reads current geometry. */
private class StripGeom(val handleTouchPx: Float) {
    var widthPx = 0f
}

/**
 * Serial filmstrip frame loader. One [MediaMetadataRetriever] driven by a
 * single-thread dispatcher; per-slot requests conflate (only the newest time
 * per strip cell is loaded) and results are cached by second-bucket.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private class ThumbLoader(
    context: Context,
    srcUri: String,
) {
    private val retriever = MediaMetadataRetriever()
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val requests = Channel<Pair<Int, Long>>(Channel.UNLIMITED)
    private val pending = HashMap<Int, CancellableContinuation<Bitmap?>>()
    private val cache = object : LinkedHashMap<Long, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Bitmap>) =
            size > 48
    }
    private var initialized = false

    private val releaseScope = CoroutineScope(SupervisorJob() + dispatcher)

    init {
        scope.launch {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    retriever.setDataSource(context, Uri.parse(srcUri))
                } else {
                    @Suppress("DEPRECATION")
                    retriever.setDataSource(srcUri)
                }
            }
            initialized = true
            while (true) {
                // Drain to the newest request per slot, then load each.
                val (slot, timeMs) = try {
                    requests.receive()
                } catch (_: Exception) {
                    break // closed -> releasing
                }
                val batch = HashMap<Int, Long>()
                batch[slot] = timeMs
                while (true) {
                    val next = requests.tryReceive().getOrNull() ?: break
                    batch[next.first] = next.second
                }
                for ((s, t) in batch) {
                    val bmp = load(t)
                    val cont = synchronized(pending) { pending.remove(s) }
                    if (bmp != null && cont != null && cont.isActive) cont.resume(bmp)
                }
            }
        }
    }

    /** Frame at [timeMs]; cancels any older pending request for [slot]. */
    suspend fun thumb(slot: Int, timeMs: Long): Bitmap? {
        val key = timeMs / 1000
        synchronized(cache) { cache[key] }?.let { return it }
        return suspendCancellableCoroutine { cont ->
            synchronized(pending) {
                pending[slot]?.cancel()
                pending[slot] = cont
            }
            requests.trySend(slot to timeMs)
            cont.invokeOnCancellation {
                synchronized(pending) { if (pending[slot] === cont) pending.remove(slot) }
            }
        }
    }

    private fun load(timeMs: Long): Bitmap? {
        if (!initialized) return null
        val key = timeMs / 1000
        synchronized(cache) { cache[key] }?.let { return it }
        val src = runCatching {
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(
                    timeMs * 1000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    CELL_W_PX, CELL_H_PX,
                )
            } else {
                @Suppress("DEPRECATION")
                retriever.getFrameAtTime(
                    timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
            }
        }.getOrNull() ?: return null
        val out = if (src.width > CELL_W_PX || src.height > CELL_H_PX) {
            Bitmap.createScaledBitmap(src, CELL_W_PX, CELL_H_PX, true)
                .also { if (it !== src) src.recycle() }
        } else src
        synchronized(cache) { cache[key] = out }
        return out
    }

    /**
     * Release runs on the same serial dispatcher as the loads, so it can
     * never tear down the retriever mid-frame (a native crash otherwise).
     */
    fun release() {
        requests.close()
        releaseScope.launch { runCatching { retriever.release() } }
    }

    companion object {
        // Thumbnail decode target, px (60dp x 72dp at any density).
        private const val CELL_W_PX = 180
        private const val CELL_H_PX = 216
    }
}

/** tenth-precision clip timestamps: m:ss.t (h:mm:ss.t past an hour). */
internal fun formatTimeTenth(ms: Long): String {
    val tenths = ms.coerceAtLeast(0L) / 100
    val s = tenths / 10
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d.%d".format(h, m, sec, tenths % 10)
    else "%d:%02d.%d".format(m, sec, tenths % 10)
}

/** filename stamp: h-m-s zero-padded, dashes for filesystem safety. */
private fun stampForName(ms: Long): String {
    val s = ms / 1000
    return "%02d-%02d-%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}
