package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class RecentEntry(
    val uri: String,
    val title: String,
    val timestampMs: Long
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
    }

    fun remove(uri: String) {
        write(all().filterNot { it.uri == uri })
    }

    fun clear() = write(emptyList())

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
        private const val MAX = 50
    }
}
