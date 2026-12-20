package com.connor.movieplayer.downloads

import java.io.IOException

/** A local failure retrying cannot fix: no space, a read-only
 *  folder, a file that cannot be created or moved into place. */
class NonRetryableDownloadException(message: String) : IOException(message)

/**
 * When a failed download attempt retries by itself instead of
 * landing in FAILED for a manual retry.
 *
 * A stream reset mid-transfer (the server or a proxy closing the
 * HTTP/2 stream) is transient: the partial file is intact and the
 * next attempt resumes from its length. The same holds for socket
 * and timeout failures and for a body that ends early. HTTP client
 * errors other than 408 and 429 will fail identically on retry, so
 * they surface at once, as do local file failures.
 *
 * Retries are bounded by consecutive failures without progress:
 * an attempt that moved bytes resets the count, so a large file
 * reset repeatedly still finishes, while a dead server gives up.
 */
object DownloadRetry {
    const val MAX_FAILURES_WITHOUT_PROGRESS = 6

    fun isTransient(error: Throwable): Boolean {
        if (error is NonRetryableDownloadException) return false
        if (error !is IOException) return false
        val httpCode = HTTP_ERROR.matchEntire(error.message ?: "")
            ?.groupValues?.get(1)?.toIntOrNull()
        if (httpCode != null) {
            return httpCode == 408 || httpCode == 429 || httpCode >= 500
        }
        return true
    }

    /** Backoff before the next attempt, by consecutive failure
     *  count starting at 1: 2s, 5s, 10s, 20s, then capped at 30s. */
    fun backoffMs(consecutiveFailures: Int): Long = when {
        consecutiveFailures <= 1 -> 2_000L
        consecutiveFailures == 2 -> 5_000L
        consecutiveFailures == 3 -> 10_000L
        consecutiveFailures == 4 -> 20_000L
        else -> 30_000L
    }

    /**
     * Decide after a failed attempt. [failuresWithoutProgress] is
     * the count before this failure; [madeProgress] says whether
     * this attempt wrote bytes. Returns the new count when another
     * attempt should run, or null to give up and surface [error].
     */
    fun nextFailureCount(
        failuresWithoutProgress: Int,
        madeProgress: Boolean,
        error: Throwable,
    ): Int? {
        if (!isTransient(error)) return null
        val count = if (madeProgress) 1 else failuresWithoutProgress + 1
        return count.takeIf { it <= MAX_FAILURES_WITHOUT_PROGRESS }
    }

    private val HTTP_ERROR = Regex("""HTTP (\d{3}).*""", RegexOption.DOT_MATCHES_ALL)
}
