package com.connor.movieplayer.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.net.ConnectionTestResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * testAgentConnection's contract: one POST through the same endpoint,
 * token header, and multipart shape the send path uses, carrying the
 * labeled no-action message; success only on 2xx; the raw status plus
 * body, or the exception text, on failure; blank fields fail without
 * a request. Nothing sanitized, nothing swallowed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgentSendConnectionProbeTest {

    /** One-shot HTTP server that answers a fixed status line + body
     *  and captures each request (head and body). */
    private class ProbeServer(
        private val statusLine: String,
        private val responseBody: String = "",
    ) {
        val socket = ServerSocket(0)
        val connections = AtomicInteger(0)
        val requests = CopyOnWriteArrayList<String>()
        @Volatile var stop = false

        val port: Int get() = socket.localPort
        val url: String get() = "http://127.0.0.1:$port/notes/send"

        val worker = thread(start = true, isDaemon = true) {
            while (!stop) {
                try {
                    socket.accept().use { conn ->
                        connections.incrementAndGet()
                        val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                        val head = StringBuilder()
                        var line = reader.readLine()
                        var contentLength = 0
                        while (line != null && line.isNotEmpty()) {
                            head.append(line).append('\n')
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toInt()
                            }
                            line = reader.readLine()
                        }
                        val buf = CharArray(contentLength.coerceAtMost(65536))
                        var read = 0
                        while (read < contentLength && read < buf.size) {
                            val n = reader.read(buf, read, buf.size - read)
                            if (n < 0) break
                            read += n
                        }
                        requests.add(head.toString() + String(buf, 0, read))
                        val body = responseBody
                        conn.getOutputStream().write(
                            ("$statusLine\r\nContent-Length: ${body.length}\r\n" +
                                "Connection: close\r\n\r\n$body").toByteArray(Charsets.UTF_8),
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

    @Test
    fun successOn200() = runBlocking {
        val server = ProbeServer("HTTP/1.1 200 OK")
        try {
            val result = testAgentConnection(server.url, "probe-token")
            assertEquals(ConnectionTestResult.Success(200), result)
            assertEquals(1, server.connections.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun requestCarriesTokenHeaderAndLabeledNoActionMessage() = runBlocking {
        val server = ProbeServer("HTTP/1.1 200 OK")
        try {
            testAgentConnection(server.url, "probe-token")
            val req = server.requests.first()
            assertTrue(req.contains("POST /notes/send"))
            assertTrue(req.contains("x-agent-token: probe-token"))
            assertTrue(req.contains("Connection test from Movie Player Settings"))
            assertTrue(req.contains("source=movie_player") || req.contains("movie_player"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun failureCarriesRawStatusAndBody() = runBlocking {
        val server = ProbeServer("HTTP/1.1 401 Unauthorized", "Invalid notes token")
        try {
            val result = testAgentConnection(server.url, "wrong-token")
            assertTrue(result is ConnectionTestResult.Failure)
            val msg = (result as ConnectionTestResult.Failure).message
            assertTrue("raw status missing: $msg", msg.contains("401"))
            assertTrue("raw body missing: $msg", msg.contains("Invalid notes token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unreachableEndpointGivesExceptionTextNotSilence() = runBlocking {
        // A port with no listener: bind then close, then use the port.
        val dead = ServerSocket(0)
        val port = dead.localPort
        dead.close()
        val result = testAgentConnection("http://127.0.0.1:$port/notes/send", "probe-token")
        assertTrue(result is ConnectionTestResult.Failure)
        val msg = (result as ConnectionTestResult.Failure).message
        assertTrue("expected the exception text, got: $msg", msg.isNotBlank())
    }

    @Test
    fun blankFieldsFailWithoutSendingARequest() = runBlocking {
        val server = ProbeServer("HTTP/1.1 200 OK")
        try {
            val blankToken = testAgentConnection(server.url, "")
            val blankUrl = testAgentConnection("", "probe-token")
            assertTrue(blankToken is ConnectionTestResult.Failure)
            assertTrue(blankUrl is ConnectionTestResult.Failure)
            assertTrue((blankToken as ConnectionTestResult.Failure).message.contains("token"))
            assertTrue((blankUrl as ConnectionTestResult.Failure).message.contains("endpoint URL"))
            assertEquals(0, server.connections.get())
        } finally {
            server.shutdown()
        }
    }
}
