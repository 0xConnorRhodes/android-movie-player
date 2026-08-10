package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** One queued playback push, mirroring [com.connor.movieplayer.net.PlaybackApi.put]'s args. */
data class PendingPush(
    val relpath: String,
    val positionMs: Long,
    val speed: Float,
    val durationMs: Long,
    val device: String,
    val finished: Boolean,
    val queuedAt: Long = System.currentTimeMillis()
)

/**
 * Durable queue of playback positions that haven't reached CouchDB yet. This
 * is what makes the app work fully offline: every position is recorded locally
 * the instant it changes, then replayed to the server once connectivity returns.
 *
 * Keyed by relpath with last-writer-wins (matching the server's upsert), so at
 * most one pending entry per file survives — only the freshest position of a
 * file is ever synced. Drained by [com.connor.movieplayer.sync.PlaybackSync.flush].
 */
class PendingSyncStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_pending_sync", Context.MODE_PRIVATE)

    /** Upsert the latest payload for [relpath], replacing any prior pending entry. */
    fun enqueue(p: PendingPush) {
        val map = readMap()
        map[p.relpath] = p
        writeMap(map)
    }

    fun all(): List<PendingPush> = readMap().values.toList()

    fun remove(relpath: String) {
        val map = readMap()
        if (map.remove(relpath) != null) writeMap(map)
    }

    fun isEmpty(): Boolean = readMap().isEmpty()

    private fun readMap(): MutableMap<String, PendingPush> {
        val raw = prefs.getString(KEY, null) ?: return LinkedHashMap()
        return runCatching {
            val arr = JSONArray(raw)
            val out = LinkedHashMap<String, PendingPush>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val rp = o.optString("relpath")
                if (rp.isEmpty()) continue
                out[rp] = PendingPush(
                    relpath = rp,
                    positionMs = o.optLong("positionMs"),
                    speed = o.optDouble("speed", 1.0).toFloat(),
                    durationMs = o.optLong("durationMs"),
                    device = o.optString("device"),
                    finished = o.optBoolean("finished"),
                    queuedAt = o.optLong("queuedAt", System.currentTimeMillis())
                )
            }
            out
        }.getOrDefault(LinkedHashMap())
    }

    private fun writeMap(map: Map<String, PendingPush>) {
        val arr = JSONArray()
        map.values.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("relpath", p.relpath)
                    put("positionMs", p.positionMs)
                    put("speed", p.speed.toDouble())
                    put("durationMs", p.durationMs)
                    put("device", p.device)
                    put("finished", p.finished)
                    put("queuedAt", p.queuedAt)
                }
            )
        }
        prefs.edit { putString(KEY, arr.toString()) }
    }

    companion object {
        private const val KEY = "pending"
    }
}
