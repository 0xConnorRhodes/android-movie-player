package com.connor.movieplayer.net

import androidx.test.ext.junit.runners.AndroidJUnit4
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
 * PlaybackApi.testConnection's contract: one authenticated GET against
 * {base}/media-playback_history using the credentials passed in (not
 * the instance's providers), success only on 2xx, and the raw HTTP
 * status or exception text on failure — nothing swallowed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PlaybackApiConnectionTest {

    /** One-shot HTTP server that answers a fixed status line and
     *  captures the first request head. */
    private class StatusServer(private val statusLine: String) {
        val socket = ServerSocket(0)
        val connections = AtomicInteger(0)
        val requestHeads = CopyOnWriteArrayList<String>()
        @Volatile var stop = false

        val port: Int get() = socket.localPort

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
                        var remaining = contentLength
                        val buf = CharArray(4096)
                        while (remaining > 0) {
                            val n = reader.read(buf, 0, minOf(buf.size, remaining))
                            if (n < 0) break
                            remaining -= n
                        }
                        requestHeads.add(head.toString())
                        conn.getOutputStream().write(
                            ("$statusLine\r\nContent-Length: 0\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8),
                        )
                        conn.getOutputStream().flush()
                    }
                } catch (_: Exception) {
                    if (stop) break
                }
            }
        }

        fun close() {
            stop = true
            runCatching { socket.close() }
        }
    }

    @Test
    fun testHitsTheDatabaseWithTheTypedCredentials() = runBlocking {
        val server = StatusServer("HTTP/1.1 200 OK")
        try {
            val api = PlaybackApi() // stub instance: providers unused by testConnection
            val result = api.testConnection(
                "http://127.0.0.1:${server.port}/",
                "movie-player",
                "pw-456-secret",
            )
            assertEquals(ConnectionTestResult.Success(200), result)
            assertEquals(1, server.requestHeads.size)
            val head = server.requestHeads[0]
            assertTrue(head.startsWith("GET /media-playback_history"))
            val expected = okhttp3.Credentials.basic("movie-player", "pw-456-secret")
            assertTrue(head.contains("Authorization: Basic"))
            assertTrue(head.contains(expected.split(" ")[1]))
        } finally {
            server.close()
        }
    }

    @Test
    fun unauthorizedAnswersWithTheRawStatus() = runBlocking {
        val server = StatusServer("HTTP/1.1 401 Unauthorized")
        try {
            val api = PlaybackApi()
            val result = api.testConnection(
                "http://127.0.0.1:${server.port}", "movie-player", "wrong-password",
            )
            assertEquals(ConnectionTestResult.Failure("HTTP 401 Unauthorized"), result)
        } finally {
            server.close()
        }
    }

    @Test
    fun unreachableServerAnswersWithTheExceptionText() = runBlocking {
        // Port 1 on loopback: nothing listens there; connect fails fast.
        val api = PlaybackApi()
        val result = api.testConnection("http://127.0.0.1:1", "u", "p")
        assertTrue(result is ConnectionTestResult.Failure)
        val message = (result as ConnectionTestResult.Failure).message
        assertTrue(message, message.contains("Exception") || message.contains("Error"))
    }
}
