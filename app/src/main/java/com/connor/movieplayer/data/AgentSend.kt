package com.connor.movieplayer.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.connor.movieplayer.net.ConnectionTestResult
import com.connor.movieplayer.net.bundledTls
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * "Ask agent": capture the current video frame and send it to the
 * assistant with the playback context, through the same notes/send
 * endpoint the Notes app's Send to Agent uses (source=movie_player).
 *
 * The endpoint URL and token are user-entered in Settings (nothing
 * baked into the app); the token is stored Keystore-encrypted like
 * the sync password.
 */

/** Everything one send carries, captured at tap time. A voice send
 *  carries [audioFile] (recorded in the best format the device
 *  supports, per the recorder's format fallback) and an empty
 *  [message]: the endpoint transcribes the audio and composes the
 *  movie message from the transcript, so the two never ride
 *  together. */
data class AgentSendPayload(
    val sendId: String,
    val message: String,
    val videoPath: String,
    val videoTitle: String,
    val positionMs: Long,
    val imageFile: File?,
    val audioFile: File? = null,
)

/** One send attempt's outcome: 2xx done ([transcript] is what the
 *  endpoint echoed back for a voice send; typed sends get null —
 *  older servers answer without the field); anything else keeps the
 *  surface open with the raw error text shown. */
sealed class AgentSendResult {
    /** [status] is the endpoint's status field ("sent", or
     *  "duplicate" when the send_id was already delivered and dedupe
     *  answered instead), null when the body carries none; the send
     *  telemetry records it. */
    data class Success(
        val transcript: String? = null,
        val status: String? = null,
    ) : AgentSendResult()

    data class Failure(val httpCode: Int?, val rawError: String) : AgentSendResult()
}

object AgentSendDefaults {
    /** musegadget's --image cap; the endpoint enforces the same. */
    const val MAX_IMAGE_BYTES = 2 * 1024 * 1024

    /** Longest edge of the captured frame; larger frames scale down. */
    const val MAX_FRAME_EDGE = 1920

    /** JPEG quality steps tried, in order, before shrinking the frame. */
    val JPEG_QUALITY_STEPS = intArrayOf(85, 65, 45)

    /** Read timeout for one agent send. The endpoint answers only
     *  after all of its work is done — audio transcription first,
     *  then the musegadget delivery under a server-side timeout of
     *  SEND_TIMEOUT_S = 120 seconds — so a voice send routinely
     *  takes 20-30 seconds. The stock OkHttpClient's 10-second read
     *  timeout failed sends the server went on to deliver (dedupe on
     *  send_id kept the retries from doubling); this client must
     *  outlast the server's own delivery timeout. */
    const val READ_TIMEOUT_MS = 120_000L

    /** Write timeout: a frame JPEG (capped at MAX_IMAGE_BYTES) plus
     *  a recorded audio clip, over a local network. */
    const val WRITE_TIMEOUT_MS = 60_000L

    /** Connect timeout. */
    const val CONNECT_TIMEOUT_MS = 15_000L
}

/** The HTTP client for the agent send path and the Settings probe.
 *  One shared instance: the timeouts are the point, and OkHttp
 *  pools connections across sends. */
val agentHttpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(AgentSendDefaults.CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .writeTimeout(AgentSendDefaults.WRITE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .readTimeout(AgentSendDefaults.READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .bundledTls()
    .build()

/** Multipart body exactly as the endpoint's contract reads it. The
 *  notes fields ride along empty (source selects the movie path). */
internal fun agentRequestBody(payload: AgentSendPayload): MultipartBody {
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("send_id", payload.sendId)
        .addFormDataPart("message", payload.message)
        .addFormDataPart("source", "movie_player")
        .addFormDataPart("note_path", "")
        .addFormDataPart("video_path", payload.videoPath)
        .addFormDataPart("video_title", payload.videoTitle)
        .addFormDataPart("video_position_ms", payload.positionMs.toString())
    payload.imageFile?.let { f ->
        body.addFormDataPart(
            "image", f.name, f.asRequestBody("image/jpeg".toMediaType())
        )
    }
    payload.audioFile?.let { f ->
        body.addFormDataPart(
            "audio", f.name, f.asRequestBody(audioMime(f.name).toMediaType())
        )
    }
    return body.build()
}

/**
 * Multipart content type for a recorded clip, by file extension: the
 * recorder writes ogg, m4a, or 3gp depending on the device's
 * supported format, and the transcription side detects the format
 * from the part. Unknown extensions ride as audio/ogg (the original
 * voice-send type).
 */
internal fun audioMime(fileName: String): String =
    when (fileName.substringAfterLast('.', "").lowercase()) {
        "m4a" -> "audio/mp4"
        "3gp" -> "audio/3gpp"
        else -> "audio/ogg"
    }

/**
 * One POST to the configured endpoint. Returns [AgentSendResult.Failure]
 * with the RAW response body (or the exception text) on any failure —
 * the composer shows it verbatim, never a sanitized message.
 */
suspend fun sendToAgent(
    endpoint: String,
    token: String,
    payload: AgentSendPayload,
    client: OkHttpClient = agentHttpClient,
): AgentSendResult = withContext(Dispatchers.IO) {
    if (endpoint.isBlank() || token.isBlank()) {
        return@withContext AgentSendResult.Failure(
            null, "Ask agent is not configured: set the endpoint URL and token in Settings."
        )
    }
    try {
        val request = Request.Builder()
            .url(endpoint)
            .header("x-agent-token", token)
            .post(agentRequestBody(payload))
            .build()
        client.newCall(request).execute().use { resp ->
            if (resp.isSuccessful) {
                val body = resp.body?.string()
                AgentSendResult.Success(transcriptOf(body), responseStatusOf(body))
            } else {
                AgentSendResult.Failure(resp.code, resp.body?.string()?.ifBlank { "HTTP ${resp.code}" }
                    ?: "HTTP ${resp.code}")
            }
        }
    } catch (e: Exception) {
        AgentSendResult.Failure(null, "${e.javaClass.simpleName}: ${e.message}")
    }
}

/**
 * The Settings test probe: one POST through the same endpoint, token
 * header, and multipart shape the send path uses, carrying a clearly
 * labeled no-action message (the send endpoint is POST-only, so a GET
 * probe would report a misleading 405 on a perfectly working pair).
 * The point is timing: a bad endpoint URL or token shows up when the
 * button is tapped, in Settings, not the first time the user tries to
 * send. Success is the raw HTTP code; failure is the raw status plus
 * response body, or the exception text. Nothing is sanitized. Blank
 * fields fail without a request, naming what is missing.
 */
suspend fun testAgentConnection(
    endpoint: String,
    token: String,
    client: OkHttpClient = agentHttpClient,
): ConnectionTestResult = withContext(Dispatchers.IO) {
    if (endpoint.isBlank() || token.isBlank()) {
        val missing = buildList {
            if (endpoint.isBlank()) add("endpoint URL")
            if (token.isBlank()) add("token")
        }
        return@withContext ConnectionTestResult.Failure(
            "Not set: ${missing.joinToString(" and ")} blank. No request was sent."
        )
    }
    try {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("send_id", UUID.randomUUID().toString())
            .addFormDataPart("message", "Connection test from Movie Player Settings. No action needed.")
            .addFormDataPart("source", "movie_player")
            .addFormDataPart("note_path", "connection-test")
            .addFormDataPart("video_path", "connection-test")
            .addFormDataPart("video_title", "Connection test")
            .addFormDataPart("video_position_ms", "0")
            .build()
        val request = Request.Builder()
            .url(endpoint)
            .header("x-agent-token", token)
            .post(body)
            .build()
        client.newCall(request).execute().use { resp ->
            if (resp.isSuccessful) {
                ConnectionTestResult.Success(resp.code)
            } else {
                val text = resp.body?.string()?.trim().orEmpty()
                val status = "HTTP ${resp.code} ${resp.message}".trim()
                ConnectionTestResult.Failure(if (text.isEmpty()) status else "$status: $text")
            }
        }
    } catch (e: Exception) {
        ConnectionTestResult.Failure(e.toString())
    }
}

/** The frame file lives in cacheDir for the life of one composer
 *  session; a new capture overwrites it. */
fun agentFrameFile(context: Context): File =
    File(context.cacheDir, "agent_frame.jpg")

/**
 * The video frame at [positionMs], exact (OPTION_CLOSEST — the frame
 * Connor is looking at, not the nearest keyframe), scaled to at most
 * [AgentSendDefaults.MAX_FRAME_EDGE] on the long edge and compressed
 * JPEG under [AgentSendDefaults.MAX_IMAGE_BYTES]. Returns null when
 * no frame can be read (the caller surfaces that in the UI).
 */
suspend fun captureAgentFrame(
    context: Context,
    videoUri: String,
    positionMs: Long,
    outFile: File = agentFrameFile(context),
): File? = withContext(Dispatchers.IO) {
    runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            try {
                retriever.setDataSource(context, Uri.parse(videoUri))
            } catch (e: Exception) {
                retriever.setDataSource(videoUri)
            }
            val frame = retriever.getFrameAtTime(
                positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST
            ) ?: return@runCatching null
            val scaled = scaleBitmap(frame, AgentSendDefaults.MAX_FRAME_EDGE)
            compressUnderCap(scaled, outFile) ?: return@runCatching null
            outFile
        } finally {
            retriever.release()
        }
    }.getOrNull()
}

/** Long-edge scale to [maxEdge], aspect kept, no upscale. */
internal fun scaleBitmap(src: Bitmap, maxEdge: Int): Bitmap {
    val longest = maxOf(src.width, src.height)
    if (longest <= maxEdge) return src
    val scale = maxEdge.toFloat() / longest
    val w = (src.width * scale).toInt().coerceAtLeast(1)
    val h = (src.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(src, w, h, true)
}

/** Quality steps first, then halve the edge, until the file fits the
 *  cap. Null when even the smallest attempt exceeds it. */
internal fun compressUnderCap(src: Bitmap, outFile: File): File? {
    var bmp = src
    for (round in 0 until 3) {
        for (quality in AgentSendDefaults.JPEG_QUALITY_STEPS) {
            outFile.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            if (outFile.length() <= AgentSendDefaults.MAX_IMAGE_BYTES) return outFile
        }
        if (maxOf(bmp.width, bmp.height) <= 480) break
        bmp = scaleBitmap(bmp, maxOf(bmp.width, bmp.height) / 2)
    }
    return null
}

/** A fresh send id, minted once per send (the endpoint dedupes on it). */
fun newAgentSendId(): String = UUID.randomUUID().toString()

/** The endpoint's status field ("sent", "duplicate"), or null when
 *  the body carries none (older server) or is not JSON. Like the
 *  transcript, an absent status is not an error. */
internal fun responseStatusOf(responseBody: String?): String? {
    if (responseBody.isNullOrBlank()) return null
    return runCatching { JSONObject(responseBody).optString("status") }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
}

/** The transcript a voice send's response echoes back, or null when
 *  the body carries none (older server, or a typed send). A non-JSON
 *  body is not an error: the send succeeded, only the echo is absent. */
internal fun transcriptOf(responseBody: String?): String? {
    if (responseBody.isNullOrBlank()) return null
    return runCatching { JSONObject(responseBody).optString("transcript") }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
}
