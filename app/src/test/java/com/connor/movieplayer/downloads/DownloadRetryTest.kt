package com.connor.movieplayer.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class DownloadRetryTest {

    @Test
    fun streamResetIsTransient() {
        // The reported failure: the server or a proxy reset the
        // HTTP/2 stream partway through a large download.
        val reset = IOException(
            "stream was reset: INTERNAL_ERROR"
        )
        assertTrue(DownloadRetry.isTransient(reset))
        assertEquals(1, DownloadRetry.nextFailureCount(0, false, reset))
    }

    @Test
    fun socketAndEarlyEndAreTransient() {
        assertTrue(DownloadRetry.isTransient(SocketTimeoutException("timeout")))
        assertTrue(
            DownloadRetry.isTransient(
                IOException("Download stopped at 10 MB of 40 MB. Retry to resume.")
            )
        )
    }

    @Test
    fun serverErrorsRetryClientErrorsDoNot() {
        assertTrue(DownloadRetry.isTransient(IOException("HTTP 503 Service Unavailable")))
        assertTrue(DownloadRetry.isTransient(IOException("HTTP 429 Too Many Requests")))
        assertTrue(DownloadRetry.isTransient(IOException("HTTP 408 Request Timeout")))
        assertFalse(DownloadRetry.isTransient(IOException("HTTP 404 Not Found")))
        assertFalse(DownloadRetry.isTransient(IOException("HTTP 401 Unauthorized")))
    }

    @Test
    fun localFailuresDoNotRetry() {
        val local = NonRetryableDownloadException("Not enough space")
        assertFalse(DownloadRetry.isTransient(local))
        assertNull(DownloadRetry.nextFailureCount(0, true, local))
    }

    @Test
    fun nonIoFailuresDoNotRetry() {
        assertFalse(DownloadRetry.isTransient(IllegalStateException("bug")))
    }

    @Test
    fun progressResetsTheFailureCount() {
        val reset = IOException("stream was reset: INTERNAL_ERROR")
        // Repeated resets that each move bytes never give up.
        var count = 0
        repeat(20) {
            count = DownloadRetry.nextFailureCount(count, true, reset)!!
            assertEquals(1, count)
        }
    }

    @Test
    fun stuckDownloadGivesUp() {
        val reset = IOException("stream was reset: INTERNAL_ERROR")
        var count = 0
        repeat(DownloadRetry.MAX_FAILURES_WITHOUT_PROGRESS) {
            count = DownloadRetry.nextFailureCount(count, false, reset)!!
        }
        assertNull(DownloadRetry.nextFailureCount(count, false, reset))
    }

    @Test
    fun backoffGrowsAndCaps() {
        assertEquals(2_000L, DownloadRetry.backoffMs(1))
        assertEquals(5_000L, DownloadRetry.backoffMs(2))
        assertEquals(10_000L, DownloadRetry.backoffMs(3))
        assertEquals(20_000L, DownloadRetry.backoffMs(4))
        assertEquals(30_000L, DownloadRetry.backoffMs(5))
        assertEquals(30_000L, DownloadRetry.backoffMs(6))
    }
}
