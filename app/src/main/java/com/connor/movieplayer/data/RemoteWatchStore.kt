package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import com.connor.movieplayer.net.PlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Watched state for catalog videos that have no file on this device,
 * keyed by relpath — the same library-root-relative path the playback
 * history in the document store is keyed by.
 *
 * A catalog row for a video that is not downloaded cannot read
 * [PositionStore] (that is keyed by on-device uri and written by this
 * device's playback). Its watched state comes from the synced playback
 * records instead: a finished doc for that relpath, written by any
 * client — this device before its download was removed, or another
 * device entirely. [com.connor.movieplayer.sync.PlaybackSync]
 * reconciles catalog relpaths into this store; rows read it and render
 * the same watched dimming as downloaded rows.
 *
 * Only finished=true is stored. The server-side finished flag is sticky
 * (a rewatch writes a newer position but never clears the flag), so a
 * present key means "watched" and absence means "no watched record".
 */
class RemoteWatchStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_remote_watch", Context.MODE_PRIVATE)

    // Advanced on every write. Rows read prefs (memory) and collect this
    // to re-read when a reconcile lands while their folder is on screen.
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes

    fun isFinished(relpath: String): Boolean =
        prefs.getBoolean(finishedKey(relpath), false)

    /**
     * Marks every relpath in [relpaths] watched. One prefs write and one
     * [changes] bump per batch; already-marked keys are skipped, so a
     * repeated reconcile with the same doc is a no-op.
     */
    fun markFinished(relpaths: Collection<String>) {
        val keys = relpaths.map { normalizeWatchKey(it) }
            .filter { it.isNotEmpty() && !prefs.getBoolean(finishedKey(it), false) }
            .distinct()
        if (keys.isEmpty()) return
        prefs.edit {
            for (k in keys) putBoolean(finishedKey(k), true)
        }
        _changes.update { it + 1 }
    }

    private fun finishedKey(relpath: String) = "fin:" + normalizeWatchKey(relpath)

    companion object {
        /**
         * Normalized relpath identity: trimmed of whitespace and leading or
         * trailing slashes. Both sides of every comparison go through this —
         * catalog entries and playback docs alike — so only path-shape
         * differences (a stray slash) can never split one video into two
         * identities.
         */
        fun normalizeWatchKey(relpath: String): String =
            relpath.trim().trim('/')

        /**
         * The playback state recorded for [relpath], or null when no doc
         * matches. Matching is by full normalized path only — the same
         * plain relpath on both sides (this app, mpv, and Emacs all write
         * the raw path; the catalog serves the same raw path it accepts
         * back on the download endpoint). There is deliberately no
         * filename, title, or fuzzy fallback: two videos named alike in
         * different folders must never mark each other watched.
         */
        fun lookupWatched(
            server: Map<String, PlaybackState>,
            relpath: String,
        ): PlaybackState? {
            val key = normalizeWatchKey(relpath)
            if (key.isEmpty()) return null
            return server[key]
        }
    }
}
