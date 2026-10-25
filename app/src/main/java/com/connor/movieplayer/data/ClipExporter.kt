package com.connor.movieplayer.data

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.App
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Stream-copy clip export: copies [startMs, endMs] of a video into a new file
 * WITHOUT re-encoding (MediaExtractor -> MediaMuxer, sample-by-sample), so a
 * 10-second clip out of a 2-hour lecture lands in well under a second.
 *
 * Container/codec reality: a stream copy can only land the source's compressed
 * samples in a container that muxer supports. H.264/HEVC + AAC go into MP4;
 * VP8/VP9/AV1 + Vorbis/Opus go into WebM. Anything else fails with a clear
 * error rather than producing a broken file.
 *
 * Start snapping: samples are copied from the sync (key) frame at or before
 * [startMs] — a stream copy cannot start mid-GOP, so the clip may include up
 * to one GOP of extra video before the chosen start. The end is exact (last
 * sample at or before [endMs]).
 */
object ClipExporter {

    private const val TAG = "ClipExporter"

    /** User-actionable export failure. */
    class ExportException(message: String) : Exception(message)

    data class Result(val uri: Uri, val name: String, val bytes: Long)

    /**
     * Copies the clip and writes it next to the source video (in a "Clips"
     * subfolder) or into the user-configured clips tree from Settings.
     *
     * [nameBase] is the file name WITHOUT extension (the trim UI prefills
     * "original_start-end" and lets the user replace it); the extension comes
     * from the container the source codecs can be muxed into.
     */
    suspend fun export(
        context: Context,
        srcUri: String,
        nameBase: String,
        startMs: Long,
        endMs: Long,
    ): Result = withContext(Dispatchers.IO) {
        if (endMs - startMs < 300) {
            throw ExportException("Clip is too short — pick at least 0.5s")
        }
        val destDir = clipsDir(context, srcUri)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, Uri.parse(srcUri), null)
            var videoTrack = -1
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                    ?: continue
                when {
                    videoTrack == -1 && mime.startsWith("video/") -> videoTrack = i
                    audioTrack == -1 && mime.startsWith("audio/") -> audioTrack = i
                }
            }
            if (videoTrack == -1) {
                throw ExportException("No video track — can't clip this file")
            }
            val videoMime = extractor.getTrackFormat(videoTrack)
                .getString(MediaFormat.KEY_MIME)!!
            val audioMime = if (audioTrack >= 0) {
                extractor.getTrackFormat(audioTrack).getString(MediaFormat.KEY_MIME)
            } else null

            // Pick the container both tracks can be muxed into; a webm video
            // never pairs with an mp4 muxer and vice versa.
            val webm = isWebmVideo(videoMime) ||
                (audioMime != null && isWebmAudio(audioMime))
            val container = if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            val ext = if (webm) "webm" else "mp4"
            val mime = if (webm) "video/webm" else "video/mp4"

            if (!webm) {
                if (!isMp4Video(videoMime)) {
                    throw ExportException("Video codec $videoMime can't be copied without re-encoding")
                }
                if (audioMime != null && !isMp4Audio(audioMime)) {
                    throw ExportException("Audio codec $audioMime can't be copied without re-encoding")
                }
            }
            // A track the chosen container can't hold (e.g. AAC audio in a
            // webm source) is dropped rather than failing the export.
            val includeAudio = audioTrack >= 0 &&
                (if (webm) audioMime != null && isWebmAudio(audioMime) else true)

            val name = uniqueName(destDir, nameBase, ext)
            val dest = destDir.createFile(mime, name)
                ?: throw ExportException("Couldn't create the clip file — folder may be read-only")

            try {
                val bytes = copyRange(
                    context, extractor, dest.uri, container,
                    videoTrack, if (includeAudio) audioTrack else -1,
                    startMs * 1000, endMs * 1000,
                )
                Result(dest.uri, dest.name ?: name, bytes)
            } catch (e: Exception) {
                runCatching { dest.delete() }
                Log.w(TAG, "clip export failed", e)
                throw ExportException(
                    e.message ?: "Couldn't copy the clip — this file's format may not support it"
                )
            }
        } finally {
            extractor.release()
        }
    }

    /** Samples [startUs, endUs] out of [extractor] into a new file at [destUri]. */
    private fun copyRange(
        context: Context,
        extractor: MediaExtractor,
        destUri: Uri,
        container: Int,
        videoTrack: Int,
        audioTrack: Int,
        startUs: Long,
        endUs: Long,
    ): Long {
        val pfd = context.contentResolver.openFileDescriptor(destUri, "rw")
            ?: throw ExportException("Couldn't open the clip file for writing")
        pfd.use {
            val muxer = MediaMuxer(it.fileDescriptor, container)
            try {
                val muxIdx = HashMap<Int, Int>()
                var maxBuf = 1 shl 20
                for (track in listOfNotNull(videoTrack, audioTrack.takeIf { t -> t >= 0 })) {
                    val format = extractor.getTrackFormat(track)
                    muxIdx[track] = muxer.addTrack(format)
                    val cap = runCatching {
                        format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                    }.getOrDefault(0)
                    if (cap > maxBuf) maxBuf = cap
                }
                muxer.start()

                extractor.selectTrack(videoTrack)
                if (audioTrack >= 0) extractor.selectTrack(audioTrack)
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

                val buf = ByteBuffer.allocateDirect(maxBuf)
                val info = MediaCodec.BufferInfo()
                var offsetUs = -1L
                var bytes = 0L
                while (true) {
                    buf.clear()
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) break
                    val t = extractor.sampleTime
                    if (t > endUs) break
                    val mi = muxIdx[extractor.sampleTrackIndex]
                    if (mi == null) {
                        extractor.advance()
                        continue
                    }
                    if (offsetUs < 0) offsetUs = t
                    val flags =
                        if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                    info.set(0, size, (t - offsetUs).coerceAtLeast(0), flags)
                    muxer.writeSampleData(mi, buf, info)
                    bytes += size
                    extractor.advance()
                }
                muxer.stop()
                return bytes
            } finally {
                runCatching { muxer.release() }
            }
        }
    }

    /**
     * Clips folder for [srcUri]: the user-configured tree from Settings, or a
     * "Clips" subfolder created next to the video.
     */
    private fun clipsDir(context: Context, srcUri: String): DocumentFile {
        val configured = App.get().settings.clipsTreeUri
        if (!configured.isNullOrEmpty()) {
            DocumentFile.fromTreeUri(context, Uri.parse(configured))?.let { return it }
        }
        // Fall back to <folder of the video>/Clips.
        val u = Uri.parse(srcUri)
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(u) }.getOrNull()
            ?: throw ExportException("Can't resolve the video's folder — set a Clips folder in Settings")
        val docId = runCatching { DocumentsContract.getDocumentId(u) }.getOrNull()
            ?: throw ExportException("Can't resolve the video's folder — set a Clips folder in Settings")
        val parentId =
            if (docId.contains('/')) docId.substringBeforeLast('/') else treeId
        // Build a CLEAN tree uri (no /document/ segment) — fromTreeUri on a
        // document uri would root the tree at the FILE itself.
        val treeUri = DocumentsContract.buildTreeDocumentUri(u.authority, treeId)
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw ExportException("Can't resolve the video's folder — set a Clips folder in Settings")
        var dir: DocumentFile = root
        val segments = parentId.removePrefix(treeId).split('/').filter { it.isNotEmpty() }
        for (seg in segments) {
            dir = dir.findFile(seg)?.takeIf { it.isDirectory }
                ?: throw ExportException("Can't resolve the video's folder — set a Clips folder in Settings")
        }
        return dir.findFile("Clips")?.takeIf { it.isDirectory }
            ?: runCatching { dir.createDirectory("Clips") }
                .onFailure { Log.w(TAG, "createDirectory(Clips) failed", it) }
                .getOrNull()
            ?: throw ExportException("Couldn't create the Clips folder — set one in Settings")
    }

    /** [base] with " (2)", " (3)"… appended until the name is free. */
    private fun uniqueName(dir: DocumentFile, base: String, ext: String): String {
        val clean = base.trim().ifEmpty { "clip" }
        var name = "$clean.$ext"
        var i = 2
        while (dir.findFile(name) != null) {
            name = "$clean ($i).$ext"
            i++
        }
        return name
    }

    private fun isWebmVideo(mime: String) =
        mime.contains("vp8") || mime.contains("vp9") || mime.contains("av01")
    private fun isWebmAudio(mime: String) =
        mime.contains("opus") || mime.contains("vorbis")
    private fun isMp4Video(mime: String) =
        mime in setOf("video/avc", "video/hevc", "video/mp4v-es", "video/3gpp")
    private fun isMp4Audio(mime: String) =
        mime == "audio/mp4a-latm" // AAC
}

/** Persistable SAF grants need flags; shared by the library root + clips pickers. */
internal fun persistUriWriteGrant(context: Context, uri: Uri) {
    val resolver = context.contentResolver
    for (flag in listOf(
        Intent.FLAG_GRANT_READ_URI_PERMISSION,
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
    )) {
        try {
            resolver.takePersistableUriPermission(uri, flag)
        } catch (_: SecurityException) {
        }
    }
}
