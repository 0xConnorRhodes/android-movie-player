package com.connor.movieplayer.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.SyncCredentials
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
 * PlaybackApi's credential contract: with no completed on-device setup
 * every call no-ops before any network traffic; with setup complete it
 * sends exactly the configured credentials to the configured base.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PlaybackApiCredentialsTest {

    /** Minimal one-shot HTTP server: counts connections, captures the
     *  first request's head, and replies with a fixed JSON body. */
    private class CaptureServer(private val responseBody: String) {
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
                        // Drain the request body so the client sees a clean response.
                        var remaining = contentLength
                        val buf = CharArray(4096)
                        while (remaining > 0) {
                            val n = reader.read(buf, 0, minOf(buf.size, remaining))
                            if (n < 0) break
                            remaining -= n
                        }
                        requestHeads.add(head.toString())
                        val body = responseBody.toByteArray(Charsets.UTF_8)
                        val out = conn.getOutputStream()
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray(Charsets.UTF_8),
                        )
                        out.write(body)
                        out.flush()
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
    fun unconfiguredApiNeverTouchesTheNetwork() = runBlocking {
        val server = CaptureServer("{\"docs\":[]}")
        try {
            val api = PlaybackApi(
                baseProvider = { "http://127.0.0.1:${server.port}" },
                credentials = { null },
            )
            assertNull(api.get("show/01.mp4"))
            assertTrue(api.recent().isEmpty())
            assertNull(api.put("show/01.mp4", 1000L, 1.0f, 60000L, "dev", false))
            assertEquals(false, api.postHistory("show/01.mp4", 1000L, "pause", "dev"))
            // Give any (unexpected) connection attempt a moment to land.
            Thread.sleep(300)
            assertEquals(0, server.connections.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun configuredApiSendsExactlyTheConfiguredCredentials() = runBlocking {
        val server = CaptureServer("{\"docs\":[]}")
        try {
            val api = PlaybackApi(
                baseProvider = { "http://127.0.0.1:${server.port}" },
                credentials = { SyncCredentials("movie-player", "pw-123-secret") },
            )
            // _find answers no docs, so get() returns null — but the
            // request itself proves the wire behavior.
            assertNull(api.get("show/01.mp4"))
            assertEquals(1, server.requestHeads.size)
            val head = server.requestHeads[0]
            assertTrue(head.startsWith("POST /media-playback_history/_find"))
            val expected = Credentials.basic("movie-player", "pw-123-secret")
            assertTrue(
                "Authorization header carries the configured credentials",
                head.lines().any { it.equals("Authorization: $expected", ignoreCase = true) },
            )
        } finally {
            server.close()
        }
    }
}
