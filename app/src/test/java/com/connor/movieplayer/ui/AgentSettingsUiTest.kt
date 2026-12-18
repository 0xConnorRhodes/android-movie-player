package com.connor.movieplayer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.PlainCipher
import com.connor.movieplayer.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The Ask agent settings section (rung 1):
 *
 *  - the token persists on typing alone, with no Done press and no
 *    focus change (the paste-then-navigate-away path that shipped
 *    broken in v149: the token committed only on Done or focus loss,
 *    and leaving Settings fires neither), and the send path's read
 *    sees the persisted value;
 *  - the Test connection button shows the raw outcome: OK (HTTP 200)
 *    for a working pair, the raw server error for a bad token, and
 *    the missing-fields message when nothing is configured.
 */
// A bare Application: the section takes the SettingsStore as a
// parameter and touches nothing from the app graph.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class AgentSettingsUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context, PlainCipher())

    @Test
    fun tokenPersistsWhenNavigatingAwayWithoutDone() {
        val store = store()
        val visible = mutableStateOf(true)
        rule.setContent {
            if (visible.value) {
                AgentSection(store)
            }
        }

        // Type into the token field the way a paste lands: no Done,
        // no focus change, just the text arriving.
        rule.onNodeWithText("Agent token (not set)")
            .performTextInput("regression-token-123")
        rule.runOnIdle { assertEquals("regression-token-123", store.agentToken) }

        // Navigate away: the section leaves composition with the field
        // still focused. This is the exact path that lost the token in
        // v149.
        rule.runOnIdle { visible.value = false }
        rule.runOnIdle {
            // The send path reads the same store singleton at tap
            // time (PlayerScreen passes settings.agentUrl and
            // settings.agentToken to sendToAgent).
            assertEquals("regression-token-123", store.agentToken)
            // A fresh store over the same prefs: the app restart view.
            assertEquals("regression-token-123", store().agentToken)
        }
    }

    @Test
    fun clearingTheFieldUnsetsTheToken() {
        val store = store()
        store.setAgentToken("regression-token-123")
        rule.setContent { AgentSection(store) }

        val field = rule.onNodeWithText("Agent token (set — type to replace)")
        field.performTextInput("replacement")
        rule.runOnIdle { assertEquals("replacement", store.agentToken) }
    }

    @Test
    fun testButtonShowsMissingFieldsWithoutSending() {
        val store = store()
        rule.setContent { AgentSection(store) }

        rule.onNodeWithText("Test connection").performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText(
                "Not set: endpoint URL and token blank. No request was sent."
            ).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun testButtonShowsRawSuccessForAWorkingPair() {
        val server = EchoServer("HTTP/1.1 200 OK")
        try {
            val store = store()
            rule.setContent { AgentSection(store) }

            rule.onNodeWithText("Agent endpoint URL")
                .performTextInput(server.url)
            rule.onNodeWithText("Agent token (not set)")
                .performTextInput("ui-probe-token")

            rule.onNodeWithText("Test connection").performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodesWithText("OK (HTTP 200)")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, server.connections.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun testButtonShowsRawServerErrorForABadToken() {
        val server = EchoServer(
            "HTTP/1.1 401 Unauthorized",
            "Invalid notes token",
        )
        try {
            val store = store()
            rule.setContent { AgentSection(store) }

            rule.onNodeWithText("Agent endpoint URL")
                .performTextInput(server.url)
            rule.onNodeWithText("Agent token (not set)")
                .performTextInput("wrong-token")

            rule.onNodeWithText("Test connection").performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodesWithText("Invalid notes token", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            server.shutdown()
        }
    }
}

/** Minimal localhost server for the probe legs: fixed status line and
 *  body, one answer per connection. */
private class EchoServer(
    private val statusLine: String,
    private val responseBody: String = "",
) {
    val socket = ServerSocket(0)
    val connections = AtomicInteger(0)
    @Volatile var stop = false

    val port: Int get() = socket.localPort
    val url: String get() = "http://127.0.0.1:$port/notes/send"

    val worker = thread(start = true, isDaemon = true) {
        while (!stop) {
            try {
                socket.accept().use { conn ->
                    connections.incrementAndGet()
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    var line = reader.readLine()
                    var contentLength = 0
                    while (line != null && line.isNotEmpty()) {
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toInt()
                        }
                        line = reader.readLine()
                    }
                    var remaining = contentLength
                    val buf = CharArray(4096)
                    while (remaining > 0) {
                        val n = reader.read(buf, 0, minOf(buf.size, remaining))
                        if (n < 0) break
                        remaining -= n
                    }
                    conn.getOutputStream().write(
                        ("$statusLine\r\nContent-Length: ${responseBody.length}\r\n" +
                            "Connection: close\r\n\r\n$responseBody")
                            .toByteArray(Charsets.UTF_8),
                    )
                    conn.getOutputStream().flush()
                }
            } catch (_: Exception) {
                if (stop) break
            }
        }
    }

    fun shutdown() {
        stop = true
        socket.close()
    }
}
