package com.connor.movieplayer.data

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.App
import java.io.File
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
 * VP8/VP9/AV1 + Vorbis/Opus go into WebM. The VIDEO codec picks the container
 * (the video is always stream-copied); an MP4 whose audio is not AAC (Opus,
 * Vorbis, MP3, ...) still exports as MP4 — the video stream-copies and only
 * the audio is transcoded to AAC. Anything else fails with a clear error
 * rather than producing a broken file.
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

            // The VIDEO codec picks the container: it is always
            // stream-copied, and each muxer only accepts its own video
            // family. (An earlier version let the audio codec pick, so an
            // Opus track forced the WebM muxer for an HEVC video and
            // addTrack rejected the video track: "Failed to add the
            // track to the muxer".)
            val webm = isWebmVideo(videoMime)
            val container = if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            val ext = if (webm) "webm" else "mp4"
            val mime = if (webm) "video/webm" else "video/mp4"

            if (!webm && !isMp4Video(videoMime)) {
                throw ExportException("Video codec $videoMime can't be copied without re-encoding")
            }
            // Audio the chosen container cannot stream-copy: WebM drops
            // it (a track the container can't hold is dropped rather than
            // failing the export, as before); MP4 transcodes it to AAC
            // in copyRangeTranscodingAudio instead of dropping or failing.
            var includeAudio = false
            var transcodeAudio = false
            if (audioTrack >= 0) {
                when {
                    webm -> includeAudio = audioMime != null && isWebmAudio(audioMime)
                    isMp4Audio(audioMime ?: "") -> includeAudio = true
                    else -> transcodeAudio = true
                }
            }

            val name = uniqueName(destDir, nameBase, ext)
            val dest = destDir.createFile(mime, name)
                ?: throw ExportException("Couldn't create the clip file — folder may be read-only")

            try {
                val bytes = if (transcodeAudio) {
                    copyRangeTranscodingAudio(
                        context, extractor, srcUri, dest.uri,
                        videoTrack, audioTrack,
                        startMs * 1000, endMs * 1000,
                    )
                } else {
                    copyRange(
                        context, extractor, dest.uri, container,
                        videoTrack, if (includeAudio) audioTrack else -1,
                        startMs * 1000, endMs * 1000,
                    )
                }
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
        DestMuxer(context, destUri, container).use { dest ->
            val muxer = dest.muxer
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
                dest.finish()
                return bytes
            } finally {
                dest.close()
            }
        }
    }

    /**
     * Like [copyRange], but for an MP4 whose audio track the MP4 muxer
     * cannot stream-copy (Opus, Vorbis, MP3, ...): the video is still
     * stream-copied while the audio is decoded and re-encoded to AAC
     * with MediaCodec, interleaved with the video by presentation time.
     * Both tracks are rebased onto the first video sample (the sync
     * frame at or before [startUs]) — the same zero [copyRange] uses —
     * and cut at [endUs].
     */
    private fun copyRangeTranscodingAudio(
        context: Context,
        videoExtractor: MediaExtractor,
        srcUri: String,
        destUri: Uri,
        videoTrack: Int,
        audioTrack: Int,
        startUs: Long,
        endUs: Long,
    ): Long {
        DestMuxer(context, destUri, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).use { dest ->
            val muxer = dest.muxer
            val audioExtractor = MediaExtractor()
            var decoder: MediaCodec? = null
            var encoder: MediaCodec? = null
            try {
                // Video track: stream copy, added up front.
                val videoFormat = videoExtractor.getTrackFormat(videoTrack)
                val muxVideoIdx = muxer.addTrack(videoFormat)
                var maxBuf = 1 shl 20
                val vCap = runCatching {
                    videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                }.getOrDefault(0)
                if (vCap > maxBuf) maxBuf = vCap
                videoExtractor.selectTrack(videoTrack)
                videoExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                // Both tracks rebase onto the first video sample's time.
                val baseUs = videoExtractor.sampleTime.coerceAtLeast(0)

                // Audio pipeline: extractor -> decoder -> AAC encoder.
                audioExtractor.setDataSource(context, Uri.parse(srcUri), null)
                val srcAudioFormat = audioExtractor.getTrackFormat(audioTrack)
                val srcAudioMime = srcAudioFormat.getString(MediaFormat.KEY_MIME)!!
                audioExtractor.selectTrack(audioTrack)
                audioExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

                decoder = MediaCodec.createDecoderByType(srcAudioMime)
                decoder.configure(srcAudioFormat, null, null, 0)
                decoder.start()

                val sampleRate = srcAudioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = srcAudioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val encFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels,
                ).apply {
                    setInteger(
                        MediaFormat.KEY_AAC_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AACObjectLC,
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, if (channels >= 2) 128_000 else 96_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 14)
                }
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()

                val pump = AudioTranscodePump(
                    audioExtractor, decoder, encoder,
                    baseUs = baseUs, endUs = endUs,
                    sampleRate = sampleRate, channels = channels,
                )

                // The muxer needs the encoder's real output format (it
                // carries the AAC codec-specific data) before start().
                var muxAudioIdx = -1
                var stalls = 0
                while (muxAudioIdx < 0) {
                    val moved = pump.pumpOnce()
                    val f = pump.outputFormat
                    if (f != null) {
                        muxAudioIdx = muxer.addTrack(f)
                    } else if (pump.finished) {
                        throw ExportException("No audio could be transcoded from this file")
                    } else if (!moved && ++stalls > 1000) {
                        throw IllegalStateException("audio transcode made no progress")
                    }
                }
                muxer.start()

                val buf = ByteBuffer.allocateDirect(maxBuf)
                val info = MediaCodec.BufferInfo()
                var bytes = 0L
                var videoDone = false
                stalls = 0
                while (!videoDone || pump.pending != null || !pump.finished) {
                    var progressed = false
                    if (pump.pending == null && !pump.finished) {
                        if (pump.pumpOnce()) progressed = true
                    }
                    val pending = pump.pending
                    val nextVideoUs = if (videoDone) -1L else videoExtractor.sampleTime
                    val videoWritable = !videoDone && nextVideoUs >= 0 && nextVideoUs <= endUs
                    if (!videoDone && !videoWritable) videoDone = true
                    when {
                        pending != null &&
                            (!videoWritable ||
                                pending.second.presentationTimeUs <= nextVideoUs - baseUs) -> {
                            muxer.writeSampleData(muxAudioIdx, pending.first, pending.second)
                            bytes += pending.second.size
                            pump.pending = null
                            progressed = true
                        }
                        videoWritable -> {
                            buf.clear()
                            val size = videoExtractor.readSampleData(buf, 0)
                            if (size < 0) {
                                videoDone = true
                            } else {
                                val flags =
                                    if ((videoExtractor.sampleFlags and
                                            MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                                    ) {
                                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                                    } else 0
                                info.set(0, size, (nextVideoUs - baseUs).coerceAtLeast(0), flags)
                                muxer.writeSampleData(muxVideoIdx, buf, info)
                                bytes += size
                                videoExtractor.advance()
                                progressed = true
                            }
                        }
                    }
                    if (!progressed && ++stalls > 1000) {
                        throw IllegalStateException("audio transcode made no progress")
                    }
                    if (progressed) stalls = 0
                }
                muxer.stop()
                dest.finish()
                return bytes
            } finally {
                runCatching { decoder?.stop() }
                runCatching { decoder?.release() }
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                audioExtractor.release()
                dest.close()
            }
        }
    }

    /**
     * The clip file's muxer. API 26+ writes straight into the
     * destination document's file descriptor. API 24/25 has no
     * FileDescriptor MediaMuxer constructor, so the muxer writes to a
     * cache file that [finish] copies into the document and removes.
     * close() is idempotent (the finally blocks close it, and so does
     * use{}) and releases the muxer before the cache file goes away.
     */
    private class DestMuxer(
        context: Context,
        private val destUri: Uri,
        container: Int,
    ) : AutoCloseable {
        private val resolver = context.contentResolver
        private val pfd: ParcelFileDescriptor?
        private val cache: File?
        val muxer: MediaMuxer
        private var closed = false

        init {
            if (Build.VERSION.SDK_INT >= 26) {
                pfd = resolver.openFileDescriptor(destUri, "rw")
                    ?: throw ExportException("Couldn't open the clip file for writing")
                cache = null
                muxer = MediaMuxer(pfd.fileDescriptor, container)
            } else {
                pfd = null
                cache = File.createTempFile("clip-export", ".tmp", context.cacheDir)
                muxer = MediaMuxer(cache.path, container)
            }
        }

        /** Call after [muxer].stop(): drains the API 24/25 cache file
         * into the destination document. */
        fun finish() {
            val f = cache ?: return
            try {
                resolver.openOutputStream(destUri, "w")?.use { out ->
                    f.inputStream().use { it.copyTo(out) }
                } ?: throw ExportException("Couldn't write the clip file")
            } finally {
                f.delete()
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            runCatching { muxer.release() }
            runCatching { pfd?.close() }
            cache?.delete()
        }
    }

    /**
     * One decode -> encode chain for a single audio track, stepped by
     * [pumpOnce]. Encoded AAC samples surface one at a time in [pending]
     * with timestamps already rebased onto [baseUs] (samples entirely
     * before [baseUs] are dropped; nothing past [endUs] is produced).
     * [finished] is set once the encoder has emitted its end-of-stream
     * sample or the stream ran past [endUs].
     */
    private class AudioTranscodePump(
        private val extractor: MediaExtractor,
        private val decoder: MediaCodec,
        private val encoder: MediaCodec,
        private val baseUs: Long,
        private val endUs: Long,
        private val sampleRate: Int,
        private val channels: Int,
    ) {
        var pending: Pair<ByteBuffer, MediaCodec.BufferInfo>? = null
        var outputFormat: MediaFormat? = null
        var finished = false

        private var inputEos = false
        private var decodeEos = false
        private var encoderEosQueued = false
        private var pcmBuf: ByteBuffer? = null
        private var pcmInfo: MediaCodec.BufferInfo? = null
        private val decInfo = MediaCodec.BufferInfo()
        private val encInfo = MediaCodec.BufferInfo()

        /** One step of the chain; true if any buffer moved. */
        fun pumpOnce(): Boolean {
            if (finished) return false
            var moved = false
            if (drainEncoder()) moved = true
            if (moveDecodedToEncoder()) moved = true
            if (drainDecoder()) moved = true
            if (feedDecoder()) moved = true
            return moved
        }

        private fun feedDecoder(): Boolean {
            if (inputEos) return false
            val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
            if (inIdx < 0) return false
            val inBuf = decoder.getInputBuffer(inIdx) ?: return false
            val size = extractor.readSampleData(inBuf, 0)
            val t = extractor.sampleTime
            if (size < 0 || t > endUs) {
                // Source exhausted or past the clip end: end the stream.
                decoder.queueInputBuffer(
                    inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                inputEos = true
                return true
            }
            decoder.queueInputBuffer(inIdx, 0, size, t, 0)
            extractor.advance()
            return true
        }

        private fun drainDecoder(): Boolean {
            if (decodeEos || pcmBuf != null) return false
            val outIdx = decoder.dequeueOutputBuffer(decInfo, 0)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) return true
            if (outIdx < 0) return false
            val outBuf = decoder.getOutputBuffer(outIdx)
            val eos = decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (outBuf != null && decInfo.size > 0) {
                outBuf.position(decInfo.offset)
                outBuf.limit(decInfo.offset + decInfo.size)
                val copy = ByteBuffer.allocate(decInfo.size)
                copy.put(outBuf)
                copy.flip()
                val bi = MediaCodec.BufferInfo()
                bi.set(0, decInfo.size, decInfo.presentationTimeUs, 0)
                pcmBuf = copy
                pcmInfo = bi
            }
            decoder.releaseOutputBuffer(outIdx, false)
            if (eos) {
                decodeEos = true
                if (pcmBuf == null) queueEncoderEos()
            }
            return true
        }

        private fun moveDecodedToEncoder(): Boolean {
            val pcm = pcmBuf ?: return if (decodeEos) queueEncoderEos() else false
            val inIdx = encoder.dequeueInputBuffer(TIMEOUT_US)
            if (inIdx < 0) return false
            val inBuf = encoder.getInputBuffer(inIdx) ?: return false
            val info = pcmInfo!!
            // Keep whole PCM sample frames (16-bit samples x channels).
            val frameBytes = 2 * channels.coerceAtLeast(1)
            var size = minOf(info.size, inBuf.remaining())
            size -= size % frameBytes
            if (size <= 0) return false
            val slice = pcm.duplicate()
            slice.limit(slice.position() + size)
            inBuf.clear()
            inBuf.put(slice)
            val last = size == info.size
            val flags = if (last && decodeEos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
            encoder.queueInputBuffer(inIdx, 0, size, info.presentationTimeUs, flags)
            if (flags != 0) encoderEosQueued = true
            if (last) {
                pcmBuf = null
                pcmInfo = null
            } else {
                pcm.position(pcm.position() + size)
                val rest = ByteBuffer.allocate(info.size - size)
                rest.put(pcm)
                rest.flip()
                val bi = MediaCodec.BufferInfo()
                bi.set(0, info.size - size, info.presentationTimeUs, 0)
                pcmBuf = rest
                pcmInfo = bi
            }
            return true
        }

        private fun queueEncoderEos(): Boolean {
            if (encoderEosQueued) return false
            val inIdx = encoder.dequeueInputBuffer(TIMEOUT_US)
            if (inIdx < 0) return false
            encoder.queueInputBuffer(
                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            encoderEosQueued = true
            return true
        }

        private fun drainEncoder(): Boolean {
            if (finished || pending != null) return false
            val outIdx = encoder.dequeueOutputBuffer(encInfo, TIMEOUT_US)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outputFormat = encoder.outputFormat
                return true
            }
            if (outIdx < 0) return false
            val outBuf = encoder.getOutputBuffer(outIdx)
            val eos = encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            var moved = eos
            if (outBuf != null && encInfo.size > 0) {
                val rawPts = encInfo.presentationTimeUs
                if (rawPts > endUs) {
                    // Past the clip end; nothing later can be in range.
                    finished = true
                } else {
                    // One AAC frame is 1024 samples; a frame that ends
                    // before the clip zero contributes nothing.
                    val frameDurUs = 1024L * 1_000_000L / sampleRate
                    if (rawPts + frameDurUs > baseUs) {
                        outBuf.position(encInfo.offset)
                        outBuf.limit(encInfo.offset + encInfo.size)
                        val copy = ByteBuffer.allocate(encInfo.size)
                        copy.put(outBuf)
                        copy.flip()
                        val bi = MediaCodec.BufferInfo()
                        bi.set(
                            0, encInfo.size,
                            (rawPts - baseUs).coerceAtLeast(0),
                            encInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME,
                        )
                        pending = copy to bi
                    }
                    moved = true
                }
            }
            encoder.releaseOutputBuffer(outIdx, false)
            if (eos) finished = true
            return moved
        }

        private companion object {
            const val TIMEOUT_US = 10_000L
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
        val srcPath = FileRoots.pathOf(u)
        if (srcPath != null) {
            val parent = File(srcPath).parentFile
                ?: throw ExportException("Can't resolve the video's folder — set a Clips folder in Settings")
            val dir: DocumentFile = DocumentFile.fromFile(parent)
            return dir.findFile("Clips")?.takeIf { it.isDirectory }
                ?: runCatching { dir.createDirectory("Clips") }
                    .onFailure { Log.w(TAG, "createDirectory(Clips) failed", it) }
                    .getOrNull()
                ?: throw ExportException("Couldn't create the Clips folder — set one in Settings")
        }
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
