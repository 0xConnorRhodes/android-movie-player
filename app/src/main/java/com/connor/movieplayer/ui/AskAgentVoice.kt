package com.connor.movieplayer.ui

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.connor.movieplayer.data.AgentSendPayload
import com.connor.movieplayer.data.AgentSendResult
import com.connor.movieplayer.data.newAgentSendId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

/**
 * Voice-first Ask agent. Tapping the snowflake pauses playback,
 * captures the video context at that moment, and starts recording
 * immediately; the composer is the fallback ("type instead"), opened
 * by cancelling the recording or long-pressing the snowflake.
 *
 * Recorder setup matches the Notes app's send-voice-message flow:
 * MediaRecorder, MIC source, the same 10-minute cap at which the
 * clip auto-stops and sends. Container and encoder are chosen per
 * device ([RecordFormat.preferenceOrder]): OGG/Opus where the
 * platform records it, MPEG-4/AAC below API 29 and as the immediate
 * fallback, 3GP/AMR-NB last — the sample rate is picked from what
 * the device's encoders advertise. The endpoint transcribes the
 * audio and composes the movie message from the transcript, so a
 * voice send carries an empty message field.
 */

/** Longest single recording; at the cap the clip auto-stops and sends
 *  (same cap as the Notes app recorder). */
const val AGENT_MAX_RECORD_MS = 600_000L

/** How long the sent confirmation (transcript + context) stays up
 *  before the sheet dismisses itself and playback resumes. Debug
 *  builds may override per test via the global setting
 *  movieplayer_debug_confirm_ms (the e2e's dumps are slower than 2s
 *  under load); release builds always use this value. */
const val AGENT_CONFIRM_MS = 2_000L

/** Level-indicator poll interval. */
private const val LEVEL_TICK_MS = 100L

/** Encoder mimes the format probes ask about. */
internal val OPUS_MIME = "audio/opus"
internal val AAC_MIME = "audio/mp4a-latm"

/** One voice/composer session's captured video context: everything
 *  read at the moment the snowflake was tapped. */
data class AgentCapture(
    val videoPath: String,
    val videoTitle: String,
    val positionMs: Long,
    val wasPlaying: Boolean,
    /** Decoded thumbnail shown in the sheet / composer; null while
     *  still decoding or when no frame could be read. */
    val frame: android.graphics.Bitmap? = null,
    /** The compressed JPEG that rides the send. */
    val frameFile: java.io.File? = null,
)

/** Phases of the voice sheet. The text composer is not a phase here:
 *  it is the player screen's existing composer state, reached by
 *  cancelling ("type instead") or long-pressing the snowflake. */
enum class AskAgentPhase { IDLE, RECORDING, SENDING, SENT, ERROR }

/** The recorder surface the controller drives; [AgentVoiceRecorder]
 *  is the production implementation, tests substitute a fake. */
interface AgentClipRecorder {
    fun start(): java.io.File?
    fun stop()
    fun discard()
    fun file(): java.io.File?
    fun level(): Float
    val lastError: String?
    val capReached: Boolean
}

/**
 * The voice recorder, wired like the Notes app's send-voice-message
 * recorder (same source, cap) with the container/encoder/sample-rate
 * triple chosen per device. Each format in
 * [RecordFormat.preferenceOrder] gets its own recorder and file: a
 * failed attempt releases the recorder and deletes its partial file,
 * and the next format is tried, so a device without OGG/Opus support
 * records AAC/AMR instead of crashing with "Invalid output format".
 * [start] returns the recording file, or null when every attempt
 * failed ([lastError] then holds the raw message of the last try).
 */
class AgentVoiceRecorder(private val context: Context) : AgentClipRecorder {
    private var rec: MediaRecorder? = null
    private var file: java.io.File? = null
    override var lastError: String? = null
        private set

    /** Set by the recorder's info listener at the duration cap;
     *  the controller polls it from its ticker. */
    @Volatile
    override var capReached: Boolean = false
        private set

    override fun start(): java.io.File? {
        lastError = null
        capReached = false
        val formats = RecordFormat.preferenceOrder(
            Build.VERSION.SDK_INT,
            opusEncoder = hasEncoder(OPUS_MIME),
            aacEncoder = hasEncoder(AAC_MIME),
        )
        var lastFailure: Exception? = null
        for ((index, format) in formats.withIndex()) {
            val out = java.io.File(
                context.cacheDir,
                "agent_send_rec_${System.currentTimeMillis()}_$index.${format.fileExtension}",
            )
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION") MediaRecorder()
            }
            try {
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(format.outputFormat)
                r.setAudioEncoder(format.audioEncoder)
                pickSampleRate(advertisedSampleRates(format.encoderMime))?.let {
                    r.setAudioSamplingRate(it)
                }
                r.setOutputFile(out.absolutePath)
                r.setMaxDuration(AGENT_MAX_RECORD_MS.toInt())
                r.setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                        capReached = true
                    }
                }
                r.prepare()
                r.start()
                rec = r
                file = out
                return out
            } catch (e: Exception) {
                lastFailure = e
                runCatching { r.release() }
                out.delete()
            }
        }
        lastError = lastFailure?.let { "${it.javaClass.simpleName}: ${it.message}" }
            ?: "no supported record format"
        return null
    }

    /** Stops and releases the recorder; the file is kept (send or
     *  discard is the controller's decision). Safe to call twice. */
    override fun stop() {
        rec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        rec = null
    }

    override fun discard() {
        file?.delete()
        file = null
    }

    override fun file(): java.io.File? = file?.takeIf { it.isFile && it.length() > 0 }

    /** Peak amplitude since the previous call, normalized 0f..1f. */
    override fun level(): Float {
        val r = rec ?: return 0f
        return runCatching { r.maxAmplitude }.getOrDefault(0) / 32767f
    }
}

/**
 * The voice state machine: record, cancel to the composer, stop and
 * send, error with retry (the same send_id — the endpoint dedupes on
 * it, so a retry after a lost response cannot double-send), and the
 * sent confirmation with the echoed transcript. Framework-free core:
 * recorder, clock, scope, and the send call are injected, so the
 * state machine is unit-testable end to end.
 */
class AskAgentController(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val recorderFactory: () -> AgentClipRecorder,
    private val send: suspend (AgentSendPayload) -> AgentSendResult,
    private val confirmMs: Long = AGENT_CONFIRM_MS,
) {
    var phase by mutableStateOf(AskAgentPhase.IDLE)
        private set
    var capture by mutableStateOf<AgentCapture?>(null)
        private set
    var elapsedMs by mutableLongStateOf(0L)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    /** What the endpoint echoed back; null when it sent no transcript
     *  field (the confirmation still shows, with the context only). */
    var transcript by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Captured context waiting for a RECORD_AUDIO grant. */
    var pendingCapture: AgentCapture? = null

    /** Confirmation ended (or the sheet was dismissed): close the
     *  sheet; the flag says playback was running at tap time and the
     *  player should resume. Read before the state resets. */
    var onDone: ((Boolean) -> Unit)? = null

    /** Recording cancelled ("type instead", or a failed recorder
     *  start): discard the audio, open the text composer with the
     *  same attachments; [String] is the raw error to show there. */
    var onComposer: ((AgentCapture, String?) -> Unit)? = null

    internal var sendId: String? = null
    internal var recorder: AgentClipRecorder? = null
    internal var lastPayload: AgentSendPayload? = null
    // The recording ticker and the sent-confirmation timer are
    // internal so tests can cancel them after reaching a phase.
    internal var ticker: Job? = null
    internal var confirmJob: Job? = null
    private var startedAt = 0L

    /** Tap: capture in hand, recording starts now. False when the
     *  recorder could not start — [onComposer] fires with the raw
     *  recorder error and the same capture. */
    fun start(captured: AgentCapture): Boolean {
        if (phase != AskAgentPhase.IDLE) return false
        capture = captured
        val rec = recorderFactory()
        val file = rec.start()
        if (file == null) {
            val raw = rec.lastError ?: "MediaRecorder failed to start"
            capture = null
            onComposer?.invoke(captured, raw)
            return false
        }
        recorder = rec
        sendId = newAgentSendId()
        transcript = null
        error = null
        elapsedMs = 0L
        level = 0f
        phase = AskAgentPhase.RECORDING
        startedAt = clock()
        ticker = scope.launch {
            while (phase == AskAgentPhase.RECORDING) {
                delay(LEVEL_TICK_MS)
                elapsedMs = clock() - startedAt
                level = recorder?.level() ?: 0f
                if (recorder?.capReached == true || elapsedMs >= AGENT_MAX_RECORD_MS) {
                    stopAndSend()
                }
            }
        }
        return true
    }

    /** The frame decode finished after the tap: swap the captured
     *  context for one that carries the frame. */
    fun attachFrame(frame: android.graphics.Bitmap?, frameFile: java.io.File?) {
        val c = capture ?: return
        capture = c.copy(
            frame = frame ?: c.frame,
            frameFile = frameFile ?: c.frameFile,
        )
    }

    /** Primary action: stop the recorder, keep the file, POST it.
     *  The send_id was minted at recording start and never changes,
     *  so a retry after a lost response cannot double-send. */
    fun stopAndSend() {
        if (phase != AskAgentPhase.RECORDING) return
        ticker?.cancel()
        ticker = null
        val rec = recorder
        rec?.stop()
        val c = capture ?: return
        val payload = AgentSendPayload(
            sendId = sendId ?: newAgentSendId(),
            message = "",  // the endpoint composes the message from the transcript
            videoPath = c.videoPath,
            videoTitle = c.videoTitle,
            positionMs = c.positionMs,
            imageFile = c.frameFile?.takeIf { it.isFile && it.length() > 0 },
            audioFile = rec?.file(),
        )
        lastPayload = payload
        dispatch(payload)
    }

    /** Error action: POST the kept recording again, same send_id. */
    fun retry() {
        val payload = lastPayload ?: return
        if (phase != AskAgentPhase.ERROR) return
        dispatch(payload)
    }

    private fun dispatch(payload: AgentSendPayload) {
        error = null
        phase = AskAgentPhase.SENDING
        confirmJob = scope.launch {
            when (val result = send(payload)) {
                is AgentSendResult.Success -> {
                    transcript = result.transcript
                    level = 0f
                    phase = AskAgentPhase.SENT
                    delay(confirmMs)
                    if (phase == AskAgentPhase.SENT) dismiss()
                }
                is AgentSendResult.Failure -> {
                    // Raw status + body verbatim; the recording is
                    // kept so Retry can resend it unchanged.
                    error = buildString {
                        result.httpCode?.let { append("HTTP $it — ") }
                        append(result.rawError)
                    }
                    phase = AskAgentPhase.ERROR
                }
            }
        }
    }

    /** Cancel ("type instead", and the error leg's typing fallback):
     *  discard the audio, keep the capture, open the composer. */
    fun cancelToComposer() {
        if (phase == AskAgentPhase.IDLE) return
        ticker?.cancel()
        ticker = null
        confirmJob?.cancel()
        confirmJob = null
        recorder?.stop()
        recorder?.discard()
        recorder = null
        val c = capture
        reset()
        // The typing fallback is today's composer, unchanged: the raw
        // error stays in the sheet's story, the composer shows only
        // the attachments.
        onComposer?.invoke(c ?: return, null)
    }

    /** Sheet closed without typing (back, scrim, confirmation
     *  timeout): discard everything; the player resumes if it was
     *  playing at tap time. */
    fun dismiss() {
        if (phase == AskAgentPhase.IDLE) return
        ticker?.cancel()
        ticker = null
        confirmJob?.cancel()
        confirmJob = null
        recorder?.stop()
        recorder?.discard()
        recorder = null
        val c = capture
        reset()
        onDone?.invoke(c?.wasPlaying ?: false)
    }

    /** Leaving composition with a recorder alive: release it, discard
     *  the clip, no callbacks (the screen is gone either way). */
    fun dispose() {
        ticker?.cancel()
        ticker = null
        confirmJob?.cancel()
        confirmJob = null
        recorder?.stop()
        recorder?.discard()
        recorder = null
        reset()
    }

    private fun reset() {
        phase = AskAgentPhase.IDLE
        capture = null
        transcript = null
        error = null
        elapsedMs = 0L
        level = 0f
        lastPayload = null
        sendId = null
    }
}

/**
 * The recording sheet: a bottom sheet sized to its content (never
 * scrolling) — the captured frame and position, the elapsed time and
 * level indicator, "Stop and send" as the primary action, and Cancel
 * labeled "type instead". A failed send keeps the sheet up with the
 * RAW error and offers Retry (same send_id) and the typing fallback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskAgentRecordingSheet(controller: AskAgentController) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = {
            // A send in flight cannot be cancelled from the sheet.
            if (controller.phase != AskAgentPhase.SENDING) controller.dismiss()
        },
        sheetState = sheetState,
    ) {
        AskAgentSheetContent(controller)
    }
}

/** The sheet's body, content-sized (never scrolling). Also rendered
 *  directly by the unit tests, without the modal window around it. */
@Composable
fun AskAgentSheetContent(controller: AskAgentController) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp)
            .testTag("agent_record_sheet"),
    ) {
            // Captured context: frame, file, position — visible the
            // whole time, exactly what the send will attach.
            AgentContextRow(controller.capture)
            Spacer(Modifier.height(16.dp))

            when (controller.phase) {
                AskAgentPhase.RECORDING, AskAgentPhase.SENDING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF8E1F1F)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Recording", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        Text(
                            formatElapsed(controller.elapsedMs),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.testTag("agent_elapsed"),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LevelIndicator(controller.level)
                }
                AskAgentPhase.SENT -> {
                    Text("Sent", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("agent_sent"))
                    controller.transcript?.let { t ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "\"$t\"",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("agent_transcript"),
                        )
                    }
                }
                AskAgentPhase.ERROR -> {
                    Text(
                        controller.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent_error"),
                    )
                }
                AskAgentPhase.IDLE -> {}
            }

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (controller.phase) {
                    AskAgentPhase.RECORDING -> {
                        TextButton(
                            onClick = { controller.cancelToComposer() },
                            modifier = Modifier.testTag("agent_type_instead"),
                        ) { Text("type instead") }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { controller.stopAndSend() },
                            modifier = Modifier.testTag("agent_stop_send"),
                        ) { Text("Stop and send") }
                    }
                    AskAgentPhase.SENDING -> {
                        TextButton(enabled = false, onClick = {}) { Text("type instead") }
                        Spacer(Modifier.width(8.dp))
                        Button(enabled = false, onClick = {}) { Text("Sending…") }
                    }
                    AskAgentPhase.ERROR -> {
                        TextButton(
                            onClick = { controller.cancelToComposer() },
                            modifier = Modifier.testTag("agent_type_instead"),
                        ) { Text("type instead") }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { controller.retry() },
                            modifier = Modifier.testTag("agent_retry"),
                        ) { Text("Retry") }
                    }
                    else -> {}
                }
            }
        }
}

/** The captured frame beside the file name and position (the same
 *  context line the text composer shows). */
@Composable
private fun AgentContextRow(capture: AgentCapture?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x33000000)),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = capture?.frame
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Captured video frame",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(84.dp),
                )
            } else {
                Text("…", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                capture?.videoTitle ?: "",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "Position: ${formatTime(capture?.positionMs ?: 0L)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Live level meter: one bar per band, heights following the polled
 *  mic amplitude; test-exposed as agent_levels. */
@Composable
private fun LevelIndicator(level: Float) {
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("agent_levels")
            .semantics { contentDescription = "Recording level" },
    ) { drawBars(level) }
}

private fun DrawScope.drawBars(level: Float) {
    val bars = 28
    val gap = 3.dp.toPx()
    val w = (size.width - gap * (bars - 1)) / bars
    val mid = size.height / 2
    val clamped = level.coerceIn(0f, 1f)
    for (i in 0 until bars) {
        // Deterministic per-bar wobble driven by the level itself, so
        // the meter visibly moves as the amplitude changes.
        val wobble = abs(sin(i * 12.9898 + clamped * 78.233)).toFloat()
        val h = size.height * (0.10f + 0.90f * clamped * (0.55f + 0.45f * wobble))
        drawRoundRect(
            color = Color(0xFF8E1F1F),
            topLeft = Offset(i * (w + gap), mid - h / 2),
            size = Size(w, h),
            cornerRadius = CornerRadius(w / 2, w / 2),
        )
    }
}

internal fun formatElapsed(ms: Long): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}
