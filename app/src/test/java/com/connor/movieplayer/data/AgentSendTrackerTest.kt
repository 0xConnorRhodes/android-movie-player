package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.net.Telemetry
import com.connor.movieplayer.net.TelemetryLogWriter
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The tracked agent send: every POST is visible in the events file
 * with the fields a failure needs (send_id, source, byte counts,
 * duration, HTTP code, the exact error text, retry numbering), so
 * the next client-timeout failure like 2026-12-25's is diagnosable
 * from the events file alone.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgentSendTrackerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val eventsFile: File
        get() = File(
            File(Telemetry.resolveBaseDir(context), Telemetry.TELEMETRY_DIR),
            TelemetryLogWriter.CURRENT_NAME,
        )

    @Before
    fun setUp() {
        File(Telemetry.resolveBaseDir(context), Telemetry.TELEMETRY_DIR).deleteRecursively()
    }

    /** Recorded (type, payload) pairs, in write order. */
    private fun recordedEvents(): List<Pair<String, JSONObject>> =
        eventsFile.readLines().filter { it.isNotBlank() }.map { line ->
            val doc = JSONObject(line)
            doc.getString("type") to doc.getJSONObject("payload")
        }

    private fun payload(audio: File? = null, image: File? = null) =
        AgentSendPayload(
            sendId = "11111111-2222-3333-4444-555555555555",
            message = "",
            videoPath = "/storage/emulated/0/Movies/course.mp4",
            videoTitle = "course.mp4",
            positionMs = 75_400,
            imageFile = image,
            audioFile = audio,
        )

    private fun fileWithBytes(size: Int): File {
        val f = File.createTempFile("agent_tracker", ".bin")
        f.writeBytes(ByteArray(size))
        f.deleteOnExit()
        return f
    }

    /** A clock stepping 500 ms per read: two reads per send, so the
     *  recorded duration is a deterministic 500. */
    private fun steppingClock(): () -> Long {
        var t = 0L
        return { t += 500; t }
    }

    @Test
    fun voiceAttemptAndSuccessCarryTheDiagnosisFields() = runBlocking {
        val audio = fileWithBytes(1200)
        val image = fileWithBytes(3400)
        val telemetry = Telemetry(context) { true }
        val send = trackedAgentSend(
            "voice",
            telemetry = telemetry,
            clockMs = steppingClock(),
            send = { AgentSendResult.Success("hello", "sent") },
        )
        val result = send(payload(audio, image))
        assertTrue(result is AgentSendResult.Success)
        telemetry.flushNow()

        val events = recordedEvents()
        assertEquals(
            listOf("agent_send_attempt", "agent_send_ok"),
            events.map { it.first },
        )
        val attempt = events[0].second
        assertEquals("11111111-2222-3333-4444-555555555555", attempt.getString("send_id"))
        assertEquals("voice", attempt.getString("source"))
        assertEquals(1200L, attempt.getLong("audio_bytes"))
        assertEquals(3400L, attempt.getLong("image_bytes"))
        val ok = events[1].second
        assertEquals("11111111-2222-3333-4444-555555555555", ok.getString("send_id"))
        assertEquals(500L, ok.getLong("duration_ms"))
        assertEquals(false, ok.getBoolean("duplicate"))
    }

    @Test
    fun duplicateAnswerFlagsTheSuccessEvent() = runBlocking {
        val telemetry = Telemetry(context) { true }
        val send = trackedAgentSend(
            "voice",
            telemetry = telemetry,
            clockMs = steppingClock(),
            send = { AgentSendResult.Success(null, "duplicate") },
        )
        send(payload())
        telemetry.flushNow()
        val ok = recordedEvents().last().second
        assertEquals("agent_send_ok", recordedEvents().last().first)
        assertEquals(true, ok.getBoolean("duplicate"))
    }

    @Test
    fun httpFailureCarriesTheCodeAndTheRawBody() = runBlocking {
        val telemetry = Telemetry(context) { true }
        val send = trackedAgentSend(
            "typed",
            telemetry = telemetry,
            clockMs = steppingClock(),
            send = { AgentSendResult.Failure(502, "{\"detail\":\"upstream dead\"}") },
        )
        send(payload())
        telemetry.flushNow()
        val events = recordedEvents()
        assertEquals(
            listOf("agent_send_attempt", "agent_send_fail"),
            events.map { it.first },
        )
        assertEquals("typed", events[0].second.getString("source"))
        val fail = events[1].second
        assertEquals(502, fail.getInt("http_code"))
        assertEquals("{\"detail\":\"upstream dead\"}", fail.getString("error"))
        assertEquals(500L, fail.getLong("duration_ms"))
    }

    @Test
    fun clientFailureCarriesTheExceptionTextAndNoHttpCode() = runBlocking {
        val telemetry = Telemetry(context) { true }
        val send = trackedAgentSend(
            "voice",
            telemetry = telemetry,
            clockMs = steppingClock(),
            send = { AgentSendResult.Failure(null, "SocketTimeoutException: timeout") },
        )
        send(payload())
        telemetry.flushNow()
        val fail = recordedEvents()[1].second
        assertFalse(fail.has("http_code"))
        assertEquals("SocketTimeoutException: timeout", fail.getString("error"))
    }

    @Test
    fun retryNumbersRepostsOfTheSameSendId() = runBlocking {
        val telemetry = Telemetry(context) { true }
        var calls = 0
        val send = trackedAgentSend(
            "voice",
            telemetry = telemetry,
            clockMs = steppingClock(),
            send = {
                calls += 1
                if (calls == 1) {
                    AgentSendResult.Failure(null, "SocketTimeoutException: timeout")
                } else {
                    AgentSendResult.Success("hi", "sent")
                }
            },
        )
        send(payload())
        send(payload())  // the sheet's Retry: same send_id
        telemetry.flushNow()
        val events = recordedEvents()
        assertEquals(
            listOf(
                "agent_send_attempt", "agent_send_fail",
                "agent_send_retry", "agent_send_attempt", "agent_send_ok",
            ),
            events.map { it.first },
        )
        val retry = events[2].second
        assertEquals("11111111-2222-3333-4444-555555555555", retry.getString("send_id"))
        assertEquals(2, retry.getInt("attempt"))
    }

    @Test
    fun typedAttemptWithoutAttachmentsOmitsTheByteCounts() = runBlocking {
        val telemetry = Telemetry(context) { true }
        val send = trackedAgentSend(
            "typed",
            telemetry = telemetry,
            clockMs = steppingClock(),
            send = { AgentSendResult.Success(null, "sent") },
        )
        send(payload())
        telemetry.flushNow()
        val attempt = recordedEvents()[0].second
        assertFalse(attempt.has("audio_bytes"))
        assertFalse(attempt.has("image_bytes"))
        assertEquals("typed", attempt.getString("source"))
    }
}
