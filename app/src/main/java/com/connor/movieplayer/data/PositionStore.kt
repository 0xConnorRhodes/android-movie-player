package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import com.connor.movieplayer.player.Preamp
import com.connor.movieplayer.sync.isNewerTimestamp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray

/** Per-file playback state: resume position, finished marker, speed, gain, history. */
class PositionStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_positions", Context.MODE_PRIVATE)

    // Advanced on every progress write. Rows read prefs (memory) rather
    // than hold state, so they collect this to re-read when a write lands
    // from elsewhere — a video ending in the background while its folder
    // is on screen.
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes

    // Guards the finished/position pair: watch() reads both under this
    // lock and the writers below mutate under it, so a row can never
    // observe a torn state (finished = true alongside a resume position)
    // when a write from another thread lands between the two reads.
    private val lock = Any()

    /** A row's view of one file: finished, and where it would resume. */
    data class Watch(val finished: Boolean, val resumeMs: Long)

    /**
     * Atomic [Watch] for [uri]. A finished video reports no resume
     * position, matching [get]. Both fields are read under [lock] so a
     * concurrent [set] / [markFinished] cannot tear the pair.
     */
    fun watch(uri: String): Watch = synchronized(lock) {
        val finished = isFinished(uri)
        Watch(finished, if (finished) 0L else prefs.getLong(key(uri), 0L))
    }

    /**
     * Lifts the finished marker without touching anything else: a fresh
     * play of a finished video is a rewatch, so its new progress must be
     * allowed to save (the player savers skip finished videos, which is
     * what keeps a stale session from resurrecting a marked-played row).
     */
    fun clearFinished(uri: String) {
        synchronized(lock) { prefs.edit { remove(finishedKey(uri)) } }
        _changes.update { it + 1 }
    }

    /** Resume position in ms. 0 for a finished video: it restarts from the top. */
    fun get(uri: String): Long =
        if (isFinished(uri)) 0L else prefs.getLong(key(uri), 0L)

    /**
     * Records an in-progress position. Past [RESUME_MIN_MS] it is real
     * progress, which lifts the finished marker: the video is being
     * rewatched and has a resume point again.
     */
    fun set(uri: String, positionMs: Long, durationMs: Long = 0L) {
        val pos = positionMs.coerceAtLeast(0L)
        synchronized(lock) {
            prefs.edit {
                putLong(key(uri), pos)
                if (durationMs > 0) putLong(durationKey(uri), durationMs)
                if (pos > RESUME_MIN_MS) remove(finishedKey(uri))
            }
        }
        _changes.update { it + 1 }
    }

    /** Played to the end: no resume position, the browser row grays out. */
    fun markFinished(uri: String) {
        synchronized(lock) {
            prefs.edit {
                remove(key(uri))
                putBoolean(finishedKey(uri), true)
            }
        }
        _changes.update { it + 1 }
    }

    /**
     * Applies a server state known to be newer than everything local
     * (reconcile). Finished: mark it and restart from 0. In progress: adopt
     * the position. Returns the position the player should seek to, or null
     * when the server state implies none.
     */
    fun adoptServer(uri: String, finished: Boolean, positionMs: Long): Long? = when {
        finished -> {
            markFinished(uri)
            0L
        }
        positionMs > RESUME_MIN_MS -> {
            set(uri, positionMs)
            positionMs
        }
        else -> null
    }

    fun isFinished(uri: String): Boolean = prefs.getBoolean(finishedKey(uri), false)

    fun clear(uri: String) {
        prefs.edit {
            remove(key(uri))
            remove(finishedKey(uri))
        }
        _changes.update { it + 1 }
    }

    /** File duration in ms as last reported by the player or probed, 0 when unknown. */
    fun duration(uri: String): Long = prefs.getLong(durationKey(uri), 0L)

    fun setDuration(uri: String, durationMs: Long) {
        if (durationMs > 0) prefs.edit { putLong(durationKey(uri), durationMs) }
    }

    /** Last-used playback speed for [uri], default 1x. Preserved across sessions. */
    fun getSpeed(uri: String): Float = prefs.getFloat(speedKey(uri), 1f)

    fun setSpeed(uri: String, speed: Float) {
        prefs.edit { putFloat(speedKey(uri), speed) }
    }

    /** Per-file preamp override in dB, or null to follow the app default.
     *  True dB (apps/android/learnings/preamp-db-standard.md); coerced on
     *  read into the preamp slider range (stored values from the retired
     *  ±25 dB slider or the retired +15 dB-boost ceiling can sit above
     *  the +5 ceiling). */
    fun getGain(uri: String): Float? =
        if (prefs.contains(gainKey(uri)))
            prefs.getFloat(gainKey(uri), 0f).coerceIn(Preamp.MIN_DB, Preamp.MAX_DB)
        else null

    fun setGain(uri: String, gainDb: Float?) {
        if (gainDb == null) prefs.edit { remove(gainKey(uri)) }
        else prefs.edit { putFloat(gainKey(uri), gainDb.coerceIn(Preamp.MIN_DB, Preamp.MAX_DB)) }
    }

    /** Recent seek targets for [uri], newest first. */
    fun history(uri: String): List<Long> {
        val raw = prefs.getString(historyKey(uri), null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList { for (i in 0 until arr.length()) add(arr.getLong(i)) }
        }.getOrDefault(emptyList())
    }

    /** Records an explicit seek target, deduping near the most recent entry. */
    fun addSeek(uri: String, positionMs: Long) {
        if (positionMs <= 0) return
        val current = history(uri).toMutableList()
        if (current.isNotEmpty() && kotlin.math.abs(current.first() - positionMs) < DEDUP_MS) {
            current[0] = positionMs
        } else {
            current.add(0, positionMs)
        }
        val arr = JSONArray()
        current.take(MAX_HISTORY).forEach { arr.put(it) }
        prefs.edit { putString(historyKey(uri), arr.toString()) }
    }

    /** Cross-device history snapshot pulled from the server (positions, newest first). */
    fun setServerHistory(uri: String, positions: List<Long>) {
        val arr = JSONArray()
        positions.take(MAX_HISTORY).forEach { arr.put(it) }
        prefs.edit { putString(serverHistoryKey(uri), arr.toString()) }
    }

    fun serverHistory(uri: String): List<Long> {
        val raw = prefs.getString(serverHistoryKey(uri), null) ?: return emptyList()
        return parseLongArray(raw)
    }

    /**
     * Merged restore points (local seeks + server history), deduped near equal
     * values, newest first. Drives the "previous positions" restore UI.
     */
    fun mergedHistory(uri: String): List<Long> {
        val all = (history(uri) + serverHistory(uri)).filter { it > 0 }.toMutableList()
        if (all.isEmpty()) return emptyList()
        all.sortDescending()
        val out = ArrayList<Long>()
        for (v in all) {
            if (out.isEmpty() || kotlin.math.abs(out.last() - v) >= DEDUP_MS) out.add(v)
        }
        return out.take(MAX_HISTORY)
    }

    /**
     * Timestamp (ISO, server clock) of the last server state we reconciled for
     * [uri], plus the position that came with it. Used to detect whether a newly
     * pulled server state is newer than what we already applied.
     */
    fun lastSyncUpdatedAt(uri: String): String? =
        prefs.getString(syncAtKey(uri), null)

    fun lastSyncPos(uri: String): Long = prefs.getLong(syncPosKey(uri), 0L)

    /**
     * Record the newest state known to be on the server for [uri] — whether we
     * just pushed it or just pulled it. Monotonic in [updatedAtIso] so
     * concurrent push/pull completions can't record a stale value and make the
     * next reconcile mistake an older doc for a newer remote position.
     * Timestamps are parsed to Instants for the comparison (see
     * Timestamps.kt) — the Emacs/mpv clients write a different ISO-8601
     * spelling than `Instant.toString`, and comparing those as raw strings
     * misorders them.
     */
    fun setLastSync(uri: String, positionMs: Long, updatedAtIso: String) {
        val prev = prefs.getString(syncAtKey(uri), null)
        if (!prev.isNullOrEmpty() && !isNewerTimestamp(updatedAtIso, prev)) return
        prefs.edit {
            putString(syncAtKey(uri), updatedAtIso)
            putLong(syncPosKey(uri), positionMs)
        }
    }

    fun clearSync(uri: String) {
        prefs.edit {
            remove(syncAtKey(uri))
            remove(syncPosKey(uri))
            remove(serverHistoryKey(uri))
        }
    }

    private fun parseLongArray(raw: String): List<Long> = runCatching {
        val arr = JSONArray(raw)
        buildList { for (i in 0 until arr.length()) add(arr.getLong(i)) }
    }.getOrDefault(emptyList())

    private fun key(uri: String) = "pos:$uri"
    private fun finishedKey(uri: String) = "fin:$uri"
    private fun durationKey(uri: String) = "dur:$uri"
    private fun historyKey(uri: String) = "hist:$uri"
    private fun speedKey(uri: String) = "spd:$uri"
    private fun gainKey(uri: String) = "db:$uri"
    private fun serverHistoryKey(uri: String) = "shist:$uri"
    private fun syncAtKey(uri: String) = "syn:$uri"
    private fun syncPosKey(uri: String) = "syp:$uri"

    companion object {
        private const val MAX_HISTORY = 20
        private const val DEDUP_MS = 1000L

        /** Below this a position is not a resume point (same gate as the "Resume at" hint). */
        const val RESUME_MIN_MS = 1000L

        /** How far from the end still counts as the end (container vs player duration drift). */
        private const val ENDED_TOLERANCE_MS = 5000L

        /** A position this close to the end of the file means the video was played out. */
        fun isAtEnd(positionMs: Long, durationMs: Long): Boolean =
            durationMs > 0 && positionMs >= durationMs - ENDED_TOLERANCE_MS
    }
}
