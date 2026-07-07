package com.connor.movieplayer.net

import com.connor.movieplayer.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Playback state read back from the server. */
data class PlaybackState(
    val positionMs: Long,
    val speed: Float,
    val updatedAt: String,
    val finished: Boolean,
    val snapshots: List<Long>
)

/** A single entry in the server's most-recently-updated list. */
data class ServerRecent(
    val relpath: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: String,
    val finished: Boolean
)

/**
 * Thin HTTP client for the playback gateway at api.example.com.
 * All calls are best-effort: failures return null/false so playback never
 * breaks on a network error.
 */
class PlaybackApi(baseOverride: String? = null) {
    private val base = (baseOverride ?: DEFAULT_BASE).trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun recent(limit: Int = 50): List<ServerRecent> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$base/playback/recent?limit=$limit")
                .header("x-api-key", BuildConfig.PLAYBACK_API_KEY)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string() ?: return@use emptyList()
                val arr = JSONArray(body)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val rp = o.optString("relpath", "")
                        if (rp.isEmpty()) continue
                        add(
                            ServerRecent(
                                relpath = rp,
                                positionMs = o.optLong("positionMs", 0L),
                                durationMs = o.optLong("durationMs", 0L),
                                updatedAt = o.optString("updatedAt", ""),
                                finished = o.optBoolean("finished", false)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun get(relpath: String): PlaybackState? = withContext(Dispatchers.IO) {        try {
            val req = Request.Builder()
                .url("${base}/playback?relpath=${enc(relpath)}")
                .header("x-api-key", BuildConfig.PLAYBACK_API_KEY)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404 || !resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                parse(JSONObject(body))
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun put(
        relpath: String,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
        device: String,
        finished: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("relpath", relpath)
                put("positionMs", positionMs)
                put("speed", speed)
                if (durationMs > 0) put("durationMs", durationMs)
                put("device", device)
                if (finished) put("finished", true)
            }
            val req = Request.Builder()
                .url("$base/playback")
                .header("x-api-key", BuildConfig.PLAYBACK_API_KEY)
                .header("Content-Type", "application/json")
                .put(json.toString().toRequestBody(JSON))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun postHistory(
        relpath: String,
        positionMs: Long,
        kind: String,
        device: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("relpath", relpath)
                put("positionMs", positionMs)
                put("kind", kind)
                put("device", device)
            }
            val req = Request.Builder()
                .url("$base/playback/history")
                .header("x-api-key", BuildConfig.PLAYBACK_API_KEY)
                .header("Content-Type", "application/json")
                .post(json.toString().toRequestBody(JSON))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    private fun parse(o: JSONObject): PlaybackState {
        val snaps = ArrayList<Long>()
        val arr = o.optJSONArray("snapshots")
        if (arr != null) for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val p = item.optLong("positionMs", -1L)
            if (p >= 0) snaps.add(p)
        }
        return PlaybackState(
            positionMs = o.optLong("positionMs", 0L),
            speed = o.optDouble("speed", 1.0).toFloat(),
            updatedAt = o.optString("updatedAt", ""),
            finished = o.optBoolean("finished", false),
            snapshots = snaps
        )
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        const val DEFAULT_BASE = "https://api.example.com"
    }
}
