package com.connor.movieplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The clip-export telemetry payload shapes: what an attempt, a
 * success, and a failure record, and the stage names a failure
 * carries, so the next clip failure like 2026-12-30's is diagnosable
 * from the events export alone.
 */
class ClipExportTraceTest {

    @Test
    fun `attempt payload carries range, api, destination, codecs, transcode flag`() {
        val t = ClipExportTrace(5_000, 15_000, api = 24)
        t.destKind = "saf"
        t.container = "mp4"
        t.videoCodec = "video/hevc"
        t.audioCodec = "audio/opus"
        t.transcodeAudio = true
        val p = t.attemptPayload()
        assertEquals(5_000L, p["startMs"])
        assertEquals(15_000L, p["endMs"])
        assertEquals(10_000L, p["durationMs"])
        assertEquals(24, p["api"])
        assertEquals("saf", p["dest"])
        assertEquals("mp4", p["container"])
        assertEquals("video/hevc", p["videoCodec"])
        assertEquals("audio/opus", p["audioCodec"])
        assertEquals(true, p["transcodeAudio"])
    }

    @Test
    fun `context not yet known stays null so Telemetry drops it from the JSON`() {
        val p = ClipExportTrace(0, 1_000, api = 30).attemptPayload()
        assertEquals(null, p["videoCodec"])
        assertEquals(null, p["audioCodec"])
        assertEquals(null, p["dest"])
        assertEquals(null, p["container"])
        assertEquals(false, p["transcodeAudio"])
    }

    @Test
    fun `ok payload carries bytes, duration, cache-muxer flag`() {
        val t = ClipExportTrace(0, 4_000, api = 24)
        t.cacheMuxer = true
        val p = t.okPayload(bytes = 123_456L, elapsedMs = 890L)
        assertEquals(123_456L, p["bytes"])
        assertEquals(890L, p["durationMs"])
        assertEquals(true, p["cacheMuxer"])
    }

    @Test
    fun `fail payload names stage and exception over the attempt context`() {
        val t = ClipExportTrace(1_000, 6_000, api = 24)
        t.videoCodec = "video/avc"
        t.audioCodec = "audio/mp4a-latm"
        t.stage = ClipExportTrace.STAGE_AUDIO_TRANSCODE
        val p = t.failPayload(IllegalStateException("audio transcode made no progress"))
        assertEquals(ClipExportTrace.STAGE_AUDIO_TRANSCODE, p["stage"])
        assertEquals("java.lang.IllegalStateException", p["exception"])
        assertEquals("audio transcode made no progress", p["message"])
        assertEquals("video/avc", p["videoCodec"])
        assertEquals("audio/mp4a-latm", p["audioCodec"])
        assertEquals(5_000L, p["durationMs"])
    }

    @Test
    fun `fail without a message records an empty message, not null`() {
        val p = ClipExportTrace(0, 1_000, api = 24)
            .failPayload(IllegalStateException())
        assertEquals("", p["message"])
    }

    @Test
    fun `stage constants name the export stages`() {
        assertEquals("validate_range", ClipExportTrace.STAGE_VALIDATE_RANGE)
        assertEquals("resolve_folder", ClipExportTrace.STAGE_RESOLVE_FOLDER)
        assertEquals("open_source", ClipExportTrace.STAGE_OPEN_SOURCE)
        assertEquals("create_destination", ClipExportTrace.STAGE_CREATE_DESTINATION)
        assertEquals("add_track", ClipExportTrace.STAGE_ADD_TRACK)
        assertEquals("start_muxer", ClipExportTrace.STAGE_START_MUXER)
        assertEquals("copy_samples", ClipExportTrace.STAGE_COPY_SAMPLES)
        assertEquals("audio_transcode", ClipExportTrace.STAGE_AUDIO_TRANSCODE)
        assertEquals("finish_muxer", ClipExportTrace.STAGE_FINISH_MUXER)
        assertEquals("copy_cache_file", ClipExportTrace.STAGE_COPY_CACHE_FILE)
    }
}
