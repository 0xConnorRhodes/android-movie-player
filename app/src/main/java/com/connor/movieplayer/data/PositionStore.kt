package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray

class PositionStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_positions", Context.MODE_PRIVATE)

    fun get(uri: String): Long = prefs.getLong(key(uri), 0L)

    fun set(uri: String, positionMs: Long) {
        prefs.edit { putLong(key(uri), positionMs.coerceAtLeast(0L)) }
    }

    fun clear(uri: String) {
        prefs.edit { remove(key(uri)) }
    }

    /** Last-used playback speed for [uri], default 1x. Preserved across sessions. */
    fun getSpeed(uri: String): Float = prefs.getFloat(speedKey(uri), 1f)

    fun setSpeed(uri: String, speed: Float) {
        prefs.edit { putFloat(speedKey(uri), speed) }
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

    private fun key(uri: String) = "pos:$uri"
    private fun historyKey(uri: String) = "hist:$uri"
    private fun speedKey(uri: String) = "spd:$uri"

    companion object {
        private const val MAX_HISTORY = 20
        private const val DEDUP_MS = 1000L
    }
}
