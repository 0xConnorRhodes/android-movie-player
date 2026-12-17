package com.connor.movieplayer.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.UUID

/**
 * "Ask Winter": capture the current video frame and send it to the
 * assistant with the playback context, through the same notes/send
 * endpoint the Notes app's Send to Agent uses (source=movie_player).
 *
 * The endpoint URL and token are user-entered in Settings (nothing
 * baked into the app); the token is stored Keystore-encrypted like
 * the sync password.
 */

/** Everything one send carries, captured at tap time. */
data class WinterSendPayload(
    val sendId: String,
    val message: String,
    val videoPath: String,
    val videoTitle: String,
    val positionMs: Long,
    val imageFile: File?,
)

/** One send attempt's outcome: 2xx done; anything else keeps the
 *  composer open with the raw error text shown. */
sealed class WinterSendResult {
    data object Success : WinterSendResult()
    data class Failure(val httpCode: Int?, val rawError: String) : WinterSendResult()
}

object WinterSendDefaults {
    /** musegadget's --image cap; the endpoint enforces the same. */
    const val MAX_IMAGE_BYTES = 2 * 1024 * 1024

    /** Longest edge of the captured frame; larger frames scale down. */
    const val MAX_FRAME_EDGE = 1920

    /** JPEG quality steps tried, in order, before shrinking the frame. */
    val JPEG_QUALITY_STEPS = intArrayOf(85, 65, 45)
}

/** Multipart body exactly as the endpoint's contract reads it. The
 *  notes fields ride along empty (source selects the movie path). */
internal fun winterRequestBody(payload: WinterSendPayload): MultipartBody {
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
    return body.build()
}

/**
 * One POST to the configured endpoint. Returns [WinterSendResult.Failure]
 * with the RAW response body (or the exception text) on any failure —
 * the composer shows it verbatim, never a sanitized message.
 */
suspend fun sendToWinter(
    endpoint: String,
    token: String,
    payload: WinterSendPayload,
    client: OkHttpClient = OkHttpClient(),
): WinterSendResult = withContext(Dispatchers.IO) {
    if (endpoint.isBlank() || token.isBlank()) {
        return@withContext WinterSendResult.Failure(
            null, "Ask Winter is not configured: set the endpoint URL and token in Settings."
        )
    }
    try {
        val request = Request.Builder()
            .url(endpoint)
            .header("x-agent-token", token)
            .post(winterRequestBody(payload))
            .build()
        client.newCall(request).execute().use { resp ->
            if (resp.isSuccessful) WinterSendResult.Success
            else WinterSendResult.Failure(resp.code, resp.body?.string()?.ifBlank { "HTTP ${resp.code}" }
                ?: "HTTP ${resp.code}")
        }
    } catch (e: Exception) {
        WinterSendResult.Failure(null, "${e.javaClass.simpleName}: ${e.message}")
    }
}

/** The frame file lives in cacheDir for the life of one composer
 *  session; a new capture overwrites it. */
fun winterFrameFile(context: Context): File =
    File(context.cacheDir, "winter_frame.jpg")

/**
 * The video frame at [positionMs], exact (OPTION_CLOSEST — the frame
 * Connor is looking at, not the nearest keyframe), scaled to at most
 * [WinterSendDefaults.MAX_FRAME_EDGE] on the long edge and compressed
 * JPEG under [WinterSendDefaults.MAX_IMAGE_BYTES]. Returns null when
 * no frame can be read (the caller surfaces that in the UI).
 */
suspend fun captureWinterFrame(
    context: Context,
    videoUri: String,
    positionMs: Long,
    outFile: File = winterFrameFile(context),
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
            val scaled = scaleBitmap(frame, WinterSendDefaults.MAX_FRAME_EDGE)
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
        for (quality in WinterSendDefaults.JPEG_QUALITY_STEPS) {
            outFile.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            if (outFile.length() <= WinterSendDefaults.MAX_IMAGE_BYTES) return outFile
        }
        if (maxOf(bmp.width, bmp.height) <= 480) break
        bmp = scaleBitmap(bmp, maxOf(bmp.width, bmp.height) / 2)
    }
    return null
}

/** A fresh send id, minted once per send (the endpoint dedupes on it). */
fun newWinterSendId(): String = UUID.randomUUID().toString()
