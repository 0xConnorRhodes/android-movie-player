package com.connor.movieplayer.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.AgentSendPayload
import com.connor.movieplayer.data.AgentSendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The voice-first Ask agent state machine: tap records immediately,
 * "type instead" discards and opens the composer, stop-and-send posts
 * the audio with an empty message, a failed send keeps the recording
 * and Retry resends with the SAME send_id (the endpoint dedupes on
 * it), and the sent confirmation shows the echoed transcript (or
 * confirms without one when the server sends no transcript field)
 * before auto-dismissing and resuming playback.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AskAgentControllerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** Recorder double: canned start results, levels, and cap. */
    private class FakeRecorder(
        private val startFile: File? = File("/dev/null"),
        override val lastError: String? = null,
    ) : AgentClipRecorder {
        var started = false
        var stopped = false
        var discarded = false
        var level = 0f
        var cap = false
        override val capReached: Boolean get() = cap
        override fun start(): File? { started = true; return startFile }
        override fun stop() { stopped = true }
        override fun discard() { discarded = true }
        override fun file(): File? = startFile
        override fun level(): Float = level
    }

    private fun capture(wasPlaying: Boolean = true) = AgentCapture(
        videoPath = "/storage/emulated/0/Movies/course-lesson-3.mp4",
        videoTitle = "course-lesson-3.mp4",
        positionMs = 75_400L,
        wasPlaying = wasPlaying,
    )

    private class Harness(
        val scope: TestScope,
        val recorder: FakeRecorder,
        val sends: MutableList<AgentSendPayload>,
        var result: AgentSendResult,
        var now: Long,
    ) {
        var doneResumes: Boolean? = null
        var composerCaptures = mutableListOf<Pair<AgentCapture, String?>>()
        val controller = AskAgentController(
            scope,
            clock = { now },
            recorderFactory = { recorder },
            send = { payload ->
                sends.add(payload)
                result
            },
        )

        fun run() {
            controller.onDone = { doneResumes = it }
            controller.onComposer = { c, e -> composerCaptures.add(c to e) }
        }
    }

    private fun harness(result: AgentSendResult): Triple<TestScope, Harness, FakeRecorder> {
        lateinit var h: Harness
        val rec = FakeRecorder()
        val scope = TestScope()
        h = Harness(scope, rec, mutableListOf(), result, 1_000L)
        h.run()
        return Triple(scope, h, rec)
    }

    @Test
    fun tapStartsRecordingImmediatelyWithCapturedContext() = runTest {
        val (scope, h, rec) = harness(AgentSendResult.Success(null))
        assertTrue(h.controller.start(capture()))
        assertEquals(AskAgentPhase.RECORDING, h.controller.phase)
        assertTrue(rec.started)
        assertEquals(0L, h.controller.elapsedMs)
        // The ticker advances the elapsed readout on virtual time.
        h.now = 1_700L
        scope.advanceTimeBy(200)
        assertEquals(700L, h.controller.elapsedMs)
        h.controller.dismiss()
    }

    @Test
    fun cancelToComposerStopsDiscardsAndOpensComposer() = runTest {
        val (_, h, rec) = harness(AgentSendResult.Success(null))
        val cap = capture()
        h.controller.start(cap)
        h.controller.cancelToComposer()
        assertEquals(AskAgentPhase.IDLE, h.controller.phase)
        assertTrue(rec.stopped)
        assertTrue(rec.discarded)
        assertEquals(1, h.composerCaptures.size)
        val (opened, err) = h.composerCaptures.single()
        assertEquals(cap.positionMs, opened.positionMs)
        assertEquals(cap.videoTitle, opened.videoTitle)
        assertNull(err)
    }

    @Test
    fun stopAndSendPostsAudioWithEmptyMessageAndContext() = runTest {
        val (_, h, _) = harness(AgentSendResult.Success(null))
        val cap = capture()
        h.controller.start(cap)
        h.controller.stopAndSend()
        assertEquals(AskAgentPhase.SENDING, h.controller.phase)
        h.scope.testScheduler.runCurrent()
        assertEquals(AskAgentPhase.SENT, h.controller.phase)
        val payload = h.sends.single()
        assertEquals("", payload.message)  // the endpoint composes from the transcript
        assertNotNull(payload.audioFile)
        assertEquals(cap.videoPath, payload.videoPath)
        assertEquals(cap.positionMs, payload.positionMs)
        assertNotNull(payload.sendId)
        h.controller.dismiss()
    }

    @Test
    fun errorKeepsRecordingAndRetryReusesSameSendId() = runTest {
        val (scope, h, rec) = harness(
            AgentSendResult.Failure(401, "{\"detail\":\"Invalid notes token\"}")
        )
        h.controller.start(capture())
        h.controller.stopAndSend()
        scope.testScheduler.runCurrent()
        assertEquals(AskAgentPhase.ERROR, h.controller.phase)
        assertTrue(h.controller.error!!.contains("Invalid notes token"))
        assertTrue(h.controller.error!!.contains("401"))
        // The recording is kept: not discarded, file still in hand.
        assertFalse(rec.discarded)
        val firstId = h.sends.single().sendId
        // Retry resends the same payload: same send_id, same audio.
        h.result = AgentSendResult.Success(null)  // second attempt succeeds
        h.controller.retry()
        scope.testScheduler.runCurrent()
        assertEquals(2, h.sends.size)
        assertEquals(firstId, h.sends[1].sendId)
        assertEquals(h.sends[0].audioFile, h.sends[1].audioFile)
        // A success on the retry confirms sent.
        assertEquals(AskAgentPhase.SENT, h.controller.phase)
        h.controller.dismiss()
    }

    @Test
    fun sentConfirmationShowsTranscriptThenAutoDismisses() = runTest {
        val (scope, h, _) = harness(AgentSendResult.Success("E2E test: check the frame"))
        h.controller.start(capture(wasPlaying = true))
        h.controller.stopAndSend()
        scope.testScheduler.runCurrent()
        assertEquals(AskAgentPhase.SENT, h.controller.phase)
        assertEquals("E2E test: check the frame", h.controller.transcript)
        assertNull(h.doneResumes)
        // The confirmation auto-dismisses after ~2s and resumes playback.
        scope.advanceTimeBy(2_500)
        assertEquals(AskAgentPhase.IDLE, h.controller.phase)
        assertEquals(true, h.doneResumes)
    }

    @Test
    fun transcriptAbsentStillConfirmsSent() = runTest {
        val (scope, h, _) = harness(AgentSendResult.Success(null))
        h.controller.start(capture(wasPlaying = false))
        h.controller.stopAndSend()
        scope.testScheduler.runCurrent()
        assertEquals(AskAgentPhase.SENT, h.controller.phase)
        assertNull(h.controller.transcript)
        assertNull(h.controller.error)
        scope.advanceTimeBy(2_500)
        assertEquals(AskAgentPhase.IDLE, h.controller.phase)
        // Was not playing at tap time: nothing resumes.
        assertEquals(false, h.doneResumes)
    }

    @Test
    fun recorderStartFailureFallsBackToComposerWithRawError() = runTest {
        val scope = TestScope()
        val bad = FakeRecorder(startFile = null, lastError = "IOException: Mic busy")
        val sends = mutableListOf<AgentSendPayload>()
        val h = Harness(scope, bad, sends, AgentSendResult.Success(null), 1_000L)
        h.run()
        val cap = capture()
        assertFalse(h.controller.start(cap))
        assertEquals(AskAgentPhase.IDLE, h.controller.phase)
        val (opened, err) = h.composerCaptures.single()
        assertEquals(cap.positionMs, opened.positionMs)
        assertEquals("IOException: Mic busy", err)
    }

    @Test
    fun durationCapAutoStopsAndSends() = runTest {
        val (scope, h, rec) = harness(AgentSendResult.Success(null))
        h.controller.start(capture())
        rec.cap = true
        scope.advanceTimeBy(300)
        h.scope.testScheduler.runCurrent()
        assertEquals(AskAgentPhase.SENT, h.controller.phase)
        assertEquals(1, h.sends.size)
        h.controller.dismiss()
    }

    @Test
    fun dismissDuringRecordingDiscardsAndReportsWasPlaying() = runTest {
        val (_, h, rec) = harness(AgentSendResult.Success(null))
        h.controller.start(capture(wasPlaying = true))
        h.controller.dismiss()
        assertEquals(AskAgentPhase.IDLE, h.controller.phase)
        assertTrue(rec.discarded)
        assertEquals(true, h.doneResumes)
        assertEquals(0, h.sends.size)
    }
}
