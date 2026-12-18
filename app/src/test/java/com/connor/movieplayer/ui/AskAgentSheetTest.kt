package com.connor.movieplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.AgentSendPayload
import com.connor.movieplayer.data.AgentSendResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The recording sheet body (rung 1): the recording state shows the
 * elapsed timer, the level meter, "Stop and send" as the primary
 * action, and Cancel labeled "type instead"; a failed send keeps the
 * sheet with the RAW error and a Retry; a sent confirmation shows the
 * echoed transcript (or confirms without one on an older server).
 * Rendered without the modal window around it (library plumbing);
 * the live ticker is cancelled after each state is reached so the
 * layout under test is static.
 */
// A bare Application: the sheet is pure Compose; the recorder and the
// send lambda are fakes, nothing from the app graph is touched.
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, sdk = [35])
class AskAgentSheetTest {

    @get:Rule
    val rule = createComposeRule()

    private fun capture() = AgentCapture(
        videoPath = "/storage/emulated/0/Movies/course-lesson-3.mp4",
        videoTitle = "course-lesson-3.mp4",
        positionMs = 75_400L,
        wasPlaying = false,
    )

    /** A recorder double that starts successfully. */
    private class OkRecorder : AgentClipRecorder {
        override val lastError: String? = null
        override val capReached: Boolean = false
        override fun start(): File? = File.createTempFile("rec", ".ogg")
        override fun stop() {}
        override fun discard() {}
        override fun file(): File? = null
        override fun level(): Float = 0.6f
    }

    private fun controller(result: AgentSendResult): AskAgentController =
        AskAgentController(
            CoroutineScope(Dispatchers.Unconfined),
            recorderFactory = { OkRecorder() },
            send = { _: AgentSendPayload -> result },
        )

    /** A dispatcher that queues launches forever: the recording-state
     *  layout test gets phase=RECORDING with no live ticker writing
     *  state behind it, so every compose idle sync is instant. */
    private object NeverDispatch : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {}
    }

    private fun setContent(controller: AskAgentController) {
        rule.setContent { Box { AskAgentSheetContent(controller) } }
    }

    @Test
    fun recordingShowsTimerLevelsAndActions() {
        val controller = AskAgentController(
            CoroutineScope(NeverDispatch),
            recorderFactory = { OkRecorder() },
            send = { _: AgentSendPayload -> AgentSendResult.Success(null) },
        )
        setContent(controller)
        rule.runOnIdle { controller.start(capture()) }
        rule.onNodeWithTag("agent_elapsed").assertIsDisplayed()
        rule.onNodeWithTag("agent_levels").assertIsDisplayed()
        rule.onNodeWithTag("agent_stop_send").assertIsDisplayed()
        rule.onNodeWithText("type instead").assertIsDisplayed()
        rule.onNodeWithText("Stop and send").assertIsDisplayed()
        rule.onNodeWithText("course-lesson-3.mp4").assertIsDisplayed()
        rule.onNodeWithText("Position: 1:15").assertIsDisplayed()
    }

    @Test
    fun typeInsteadDiscardsAndOpensComposer() {
        var opened: Pair<AgentCapture, String?>? = null
        val controller = controller(AgentSendResult.Success(null))
        controller.onComposer = { c, e -> opened = c to e }
        setContent(controller)
        rule.runOnIdle { controller.start(capture()) }
        rule.onNodeWithTag("agent_type_instead").performClick()
        rule.runOnIdle {
            assertEquals(AskAgentPhase.IDLE, controller.phase)
            assertEquals(75_400L, opened?.first?.positionMs)
            assertNull(opened?.second)
        }
    }

    @Test
    fun errorShowsRawBodyWithRetry() {
        val controller = controller(
            AgentSendResult.Failure(401, "{\"detail\":\"Invalid notes token\"}")
        )
        setContent(controller)
        rule.runOnIdle { controller.start(capture()) }
        rule.runOnIdle { controller.stopAndSend() }
        rule.waitUntil(5_000) { controller.phase == AskAgentPhase.ERROR }
        rule.onNodeWithTag("agent_error").assertIsDisplayed()
        rule.onNodeWithText("Invalid notes token", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("agent_retry").assertIsDisplayed()
        rule.onNodeWithTag("agent_type_instead").assertIsDisplayed()
    }

    @Test
    fun sentConfirmationShowsTranscript() {
        val controller = controller(AgentSendResult.Success("E2E test: transcript echoed"))
        setContent(controller)
        rule.runOnIdle { controller.start(capture()) }
        rule.runOnIdle { controller.stopAndSend() }
        rule.waitUntil(5_000) { controller.phase == AskAgentPhase.SENT }
        rule.runOnIdle { controller.confirmJob?.cancel() }  // pin the confirmation
        // The transcript is rendered quoted; match its text content.
        rule.onNodeWithTag("agent_sent").assertExists()
        rule.onNodeWithText("E2E test: transcript echoed", substring = true).assertExists()
    }

    @Test
    fun sentWithoutTranscriptFieldStillConfirms() {
        val controller = controller(AgentSendResult.Success(null))
        setContent(controller)
        rule.runOnIdle { controller.start(capture()) }
        rule.runOnIdle { controller.stopAndSend() }
        rule.waitUntil(5_000) { controller.phase == AskAgentPhase.SENT }
        rule.runOnIdle { controller.confirmJob?.cancel() }  // pin the confirmation
        rule.onNodeWithTag("agent_sent").assertExists()
        rule.onNodeWithTag("agent_transcript").assertDoesNotExist()
        assertTrue(controller.transcript == null)
    }
}
