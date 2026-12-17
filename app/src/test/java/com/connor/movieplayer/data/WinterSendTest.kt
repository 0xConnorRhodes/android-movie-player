package com.connor.movieplayer.data

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * WinterSend: the multipart body carries every contract field (the
 * movie source marker, video context, position, and the frame image);
 * the HTTP result keeps the RAW error text (never sanitized); frame
 * scaling never upscales; the compression loop stops at the cap.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class WinterSendTest {

    private fun payload(image: File? = null, message: String = "Transcribe the code") =
        WinterSendPayload(
            sendId = "11111111-2222-3333-4444-555555555555",
            message = message,
            videoPath = "/storage/emulated/0/Movies/course.mp4",
            videoTitle = "course.mp4",
            positionMs = 75_400,
            imageFile = image,
        )

    // --- multipart contract --------------------------------------------------

    @Test
    fun bodyCarriesAllContractFields() {
        val img = File.createTempFile("frame", ".jpg")
        val named = File(img.parentFile, "frame.jpg")
        img.renameTo(named)
        named.writeBytes(ByteArray(10))
        named.deleteOnExit()
        val body = winterRequestBody(payload(named))
        val buf = okio.Buffer()
        body.writeTo(buf)
        val text = buf.readUtf8()
        assertTrue("send_id", text.contains("name=\"send_id\"") && text.contains("11111111"))
        assertTrue("source", text.contains("name=\"source\""))
        assertTrue("source value", text.contains("movie_player"))
        assertTrue("video_path", text.contains("name=\"video_path\""))
        assertTrue("video_path value", text.contains("course.mp4"))
        assertTrue("position field", text.contains("name=\"video_position_ms\""))
        assertTrue("position value", text.contains("75400"))
        assertTrue("message", text.contains("name=\"message\""))
        assertTrue("message value", text.contains("Transcribe the code"))
        assertTrue("image", text.contains("name=\"image\""))
        assertTrue("image filename", text.contains("filename=\"frame.jpg\""))
    }

    @Test
    fun bodyWithoutImageOmitsImagePart() {
        val body = winterRequestBody(payload(null))
        val buf = okio.Buffer()
        body.writeTo(buf)
        val text = buf.readUtf8()
        assertFalse(text.contains("name=\"image\""))
    }

    // --- sendToWinter ---------------------------------------------------------

    @Test
    fun successOn2xx() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("{\"status\":\"sent\"}"))
        server.start()
        try {
            val result = runBlockingTest {
                sendToWinter(
                    server.url("/notes/send").toString(), "tok", payload(),
                    client = OkHttpClient(),
                )
            }
            assertEquals(WinterSendResult.Success, result)
            val sent = server.takeRequest()
            assertEquals("tok", sent.getHeader("x-agent-token"))
            assertTrue(sent.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun failureKeepsRawResponseBody() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("{\"detail\":\"Invalid notes token\"}")
        )
        server.start()
        try {
            val result = runBlockingTest {
                sendToWinter(
                    server.url("/notes/send").toString(), "wrong", payload(),
                    client = OkHttpClient(),
                )
            }
            assertTrue(result is WinterSendResult.Failure)
            result as WinterSendResult.Failure
            assertEquals(401, result.httpCode)
            assertTrue(result.rawError.contains("Invalid notes token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun networkFailureCarriesExceptionText() {
        // Port 1: nothing listens there; the call fails synchronously.
        val result = runBlockingTest {
            sendToWinter("http://127.0.0.1:1/notes/send", "tok", payload(), client = OkHttpClient())
        }
        assertTrue(result is WinterSendResult.Failure)
        result as WinterSendResult.Failure
        assertNull(result.httpCode)
        assertTrue(result.rawError.isNotBlank())
    }

    @Test
    fun unconfiguredEndpointFailsWithGuidance() {
        val result = runBlockingTest {
            sendToWinter("", "", payload(), client = OkHttpClient())
        }
        assertTrue(result is WinterSendResult.Failure)
        assertTrue((result as WinterSendResult.Failure).rawError.contains("not configured"))
    }

    // --- frame scaling / compression ------------------------------------------

    @Test
    fun scaleBitmapNeverUpscales() {
        val small = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val same = scaleBitmap(small, 1920)
        assertEquals(640, same.width)
        assertEquals(360, same.height)

        val big = Bitmap.createBitmap(3840, 2160, Bitmap.Config.ARGB_8888)
        val scaled = scaleBitmap(big, 1920)
        assertEquals(1920, scaled.width)
        assertEquals(1080, scaled.height)
    }

    @Test
    fun compressUnderCapProducesAFile() {
        // A noisy bitmap at 1920 wide: solid-color bitmaps compress too
        // well to exercise the loop, so vary the pixels.
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        for (x in 0 until bmp.width step 8) {
            for (y in 0 until bmp.height step 8) {
                bmp.setPixel(
                    x, y,
                    android.graphics.Color.rgb((x * 7) % 256, (y * 13) % 256, (x + y) % 256)
                )
            }
        }
        val out = File.createTempFile("frame", ".jpg")
        out.deleteOnExit()
        val result = compressUnderCap(bmp, out)
        assertNotNull(result)
        assertTrue(out.length() > 0)
        assertTrue(out.length() <= WinterSendDefaults.MAX_IMAGE_BYTES)
    }

    private fun runBlockingTest(block: suspend () -> WinterSendResult): WinterSendResult =
        kotlinx.coroutines.runBlocking { block() }
}
