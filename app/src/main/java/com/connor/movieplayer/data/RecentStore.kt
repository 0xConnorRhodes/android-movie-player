package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class RecentEntry(
    val uri: String,
    val title: String,
    val timestampMs: Long,
    val positionMs: Long = 0L,
    /** Catalog relpath when known (selective downloads). */
    val relpath: String? = null,
    /** False for a catalog video not on this device yet. */
    val downloaded: Boolean = true,
)

class RecentStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_recents", Context.MODE_PRIVATE)

    fun all(): List<RecentEntry> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        RecentEntry(
                            uri = o.getString("uri"),
                            title = o.optString("title"),
                            timestampMs = o.optLong("ts")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun last(): RecentEntry? = all().firstOrNull()

    fun record(uri: String, title: String) {
        val current = all().filterNot { it.uri == uri }.toMutableList()
        current.add(0, RecentEntry(uri, title, System.currentTimeMillis()))
        write(current.take(MAX))
        // Recording means the user played it again, so clear any prior hide.
        unhide(uri)
    }

    fun remove(uri: String) {
        write(all().filterNot { it.uri == uri })
        hide(uri)
    }

    /**
     * Drop entries whose files are gone. Unlike [remove], does not mark them
     * hidden — a later re-download / sync can show them again via the server.
     */
    fun pruneAbsent(exists: (String) -> Boolean) {
        val current = all()
        val kept = current.filter { exists(it.uri) }
        if (kept.size != current.size) write(kept)
    }

    fun clear() = write(emptyList())

    /** Uris the user dismissed; used to suppress server-synced recents. */
    fun hidden(): Set<String> = prefs.getStringSet(KEY_HIDDEN, emptySet()) ?: emptySet()

    private fun hide(uri: String) {
        prefs.edit { putStringSet(KEY_HIDDEN, hidden() + uri) }
    }

    private fun unhide(uri: String) {
        val next = hidden() - uri
        prefs.edit { putStringSet(KEY_HIDDEN, next) }
    }

    private fun write(entries: List<RecentEntry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("uri", e.uri)
                    put("title", e.title)
                    put("ts", e.timestampMs)
                }
            )
        }
        prefs.edit { putString(KEY, arr.toString()) }
    }

    companion object {
        private const val KEY = "recents"
        private const val KEY_HIDDEN = "recents_hidden"
        private const val MAX = 50
    }
}
