package com.connor.movieplayer.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.WinterSendPayload
import com.connor.movieplayer.data.WinterSendResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Winter composer (rung 1): renders the video context (file name,
 * position) beside the frame, requires a message before Send, and on
 * a failed send shows the RAW error and keeps the draft for a retry.
 * A successful send dismisses the panel.
 */
// A bare Application: the composer is pure Compose (the send lambda
// is injected; nothing from the app graph is touched).
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class WinterComposerTest {

    @get:Rule
    val rule = createComposeRule()

    private val sent = mutableListOf<WinterSendPayload>()

    private fun setContent(
        result: WinterSendResult,
        bitmap: Bitmap? = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888),
    ) {
        val open = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent {
            if (open.value) {
                WinterComposer(
                    frameBitmap = bitmap,
                    fileName = "course-lesson-3.mp4",
                    videoPath = "/storage/emulated/0/Movies/course-lesson-3.mp4",
                    videoTitle = "course-lesson-3.mp4",
                    positionMs = 75_400,
                    onDismiss = { open.value = false },
                    send = { payload ->
                        sent.add(payload)
                        result
                    },
                )
            }
        }
    }

    @Test
    fun rendersContextAndRequiresMessage() {
        setContent(WinterSendResult.Success)
        rule.onNodeWithText("course-lesson-3.mp4").assertIsDisplayed()
        rule.onNodeWithText("Position: 1:15").assertIsDisplayed()
        rule.onNodeWithText("Send").assertIsNotEnabled()
        rule.onNodeWithTag("winter_message_field").performTextInput("Transcribe the code")
        rule.onNodeWithText("Send").assertIsEnabled()
    }

    @Test
    fun failedSendShowsRawErrorAndKeepsDraft() {
        setContent(
            WinterSendResult.Failure(401, "{\"detail\":\"Invalid notes token\"}")
        )
        rule.onNodeWithTag("winter_message_field").performTextInput("Transcribe the code")
        rule.onNodeWithTag("winter_send_button").performClick()
        // The RAW server body is on screen, nothing sanitized.
        rule.onNodeWithTag("winter_error")
            .assertIsDisplayed()
        rule.onNodeWithText("Invalid notes token", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Transcribe the code").assertIsDisplayed()
        assertEquals(1, sent.size)
    }

    @Test
    fun successfulSendDismisses() {
        setContent(WinterSendResult.Success)
        rule.onNodeWithTag("winter_message_field").performTextInput("hello")
        rule.onNodeWithTag("winter_send_button").performClick()
        rule.waitUntil(5_000) { sent.isNotEmpty() }
        rule.onNodeWithTag("winter_composer").assertDoesNotExist()
        assertEquals(75_400L, sent.single().positionMs)
        assertTrue(sent.single().videoPath.endsWith("course-lesson-3.mp4"))
    }

    @Test
    fun payloadCarriesFileAndTitle() {
        setContent(WinterSendResult.Success)
        rule.onNodeWithTag("winter_message_field").performTextInput("hello")
        rule.onNodeWithTag("winter_send_button").performClick()
        rule.waitUntil(5_000) { sent.isNotEmpty() }
        val p = sent.single()
        assertEquals("course-lesson-3.mp4", p.videoTitle)
        assertTrue(p.message == "hello")
    }
}
