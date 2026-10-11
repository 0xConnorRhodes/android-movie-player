package com.connor.movieplayer.sync

import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Parse an ISO-8601 instant from a `media-playback_history` doc's `updatedAt`
 * field.
 *
 * Sync clients write timestamps in two different (but both valid ISO-8601)
 * shapes:
 *  - Android (`java.time.Instant.toString`): `2026-10-11T01:48:50.473563Z`
 *  - Emacs / mpv Lua (manual format):        `2026-10-11T01:48:33+00:00`
 *
 * String-comparing these is wrong: `'+'` (0x2B) sorts before `'.'` (0x2E), so
 * an mpv write at `...T01:48:33+00:00` compares "older" than an Android write
 * at `...T01:48:33.5Z` — and more generally any comparison inside the same
 * whole-second window, or across formats with different suffix spellings,
 * misorders. That is how Emacs-side progress got masked by the phone's own
 * slightly-later pushes (see
 * $home_repo/apps/android/learnings/progress-sync-one-direction.md). Always parse to an [Instant] and
 * compare numerically instead.
 */
fun parseSyncTimestamp(raw: String): Instant? {
    if (raw.isBlank()) return null
    // OffsetDateTime.parse accepts both the `Z` and the `+00:00` offset
    // spellings as well as optional fractional seconds.
    return try {
        OffsetDateTime.parse(raw).toInstant()
    } catch (_: DateTimeParseException) {
        try {
            Instant.parse(raw)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

/**
 * True when [candidate] is strictly newer than [previous] (both CouchDB
 * `updatedAt` strings). A blank/missing previous value means "no known
 * state", so any parseable candidate counts as newer. An unparseable
 * candidate is treated as not newer so a malformed doc can never clobber
 * fresh local state.
 */
fun isNewerTimestamp(candidate: String, previous: String?): Boolean {
    val cand = parseSyncTimestamp(candidate) ?: return false
    if (previous.isNullOrEmpty()) return true
    val prev = parseSyncTimestamp(previous) ?: return true
    return cand.isAfter(prev)
}
