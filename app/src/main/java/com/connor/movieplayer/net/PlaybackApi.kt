package com.connor.movieplayer.net

import com.connor.movieplayer.data.SyncCredentials
import com.connor.movieplayer.sync.parseSyncTimestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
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
 * Thin CouchDB REST client for the `media-playback_history` database.
 * Replaces the former api.example.com/playback gateway: all
 * reads/writes go directly to CouchDB over HTTP Basic auth.
 *
 * Mirrors the upsert / history-append semantics that the gateway implemented
 * (last-writer-wins on updatedAt, snapshots capped at 50, newest first).
 *
 * The server URL and credentials come from the once-only on-device setup
 * (SettingsStore): [baseProvider] and [credentials] are read on every
 * call, so edits in Settings apply without a restart. Until setup is
 * complete [credentials] returns null and every call no-ops (returns its
 * failure value) before any network traffic, so playback never breaks
 * and nothing is sent anywhere.
 *
 * All calls are best-effort: failures return null/false so playback never
 * breaks on a network error. Open only so Robolectric tests can stub reads.
 */
open class PlaybackApi(
    private val baseProvider: () -> String,
    private val credentials: () -> SyncCredentials?,
) {
    /** Test/stub constructor: fixed base, no credentials (all calls
     *  no-op unless a subclass overrides them). */
    constructor(baseOverride: String? = null) : this({ baseOverride ?: "" }, { null })

    private val base: String get() = baseProvider().trimEnd('/')
    private val dbPath: String get() = "$base/$DB_NAME"
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .bundledTls()
        .build()

    private val authHeader: String?
        get() = credentials()?.let { Credentials.basic(it.username, it.password) }

    /**
     * One-shot connectivity probe for the Settings screen: GET
     * {base}/media-playback_history with the credentials as typed in
     * the fields (saved or not). Read-only — it writes nothing to the
     * database. Unlike the sync calls it does not swallow failures:
     * the raw HTTP status or exception text comes back so the user
     * can see exactly what went wrong.
     */
    suspend fun testConnection(
        base: String,
        username: String,
        password: String,
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val url = base.trim().trimEnd('/') + "/" + DB_NAME
        try {
            val req = Request.Builder()
                .url(url)
                .header("Authorization", Credentials.basic(username, password))
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) ConnectionTestResult.Success(resp.code)
                else ConnectionTestResult.Failure("HTTP ${resp.code} ${resp.message}".trim())
            }
        } catch (e: Exception) {
            ConnectionTestResult.Failure(e.toString())
        }
    }

    /** Open so a fake can serve canned recents in tests. */
    open suspend fun recent(limit: Int = 50): List<ServerRecent> = withContext(Dispatchers.IO) {
        try {
            val auth = authHeader ?: return@withContext emptyList()
            val n = limit.coerceIn(1, 500)
            val req = Request.Builder()
                .url("$dbPath/_all_docs?include_docs=true&limit=$n")
                .header("Authorization", auth)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string() ?: return@use emptyList()
                val rows = JSONObject(body).optJSONArray("rows") ?: return@use emptyList()
                val docs = ArrayList<JSONObject>()
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val doc = row.optJSONObject("doc") ?: continue
                    if (doc.optString("_id").startsWith("_design")) continue
                    docs.add(doc)
                }
                docs.sortByDescending { it.optString("updatedAt", "") }
                buildList {
                    for (d in docs) {
                        val rp = d.optString("relpath", "")
                        if (rp.isEmpty()) continue
                        add(
                            ServerRecent(
                                relpath = rp,
                                positionMs = d.optLong("positionMs", 0L),
                                durationMs = d.optLong("durationMs", 0L),
                                updatedAt = d.optString("updatedAt", ""),
                                finished = d.optBoolean("finished", false)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun get(relpath: String): PlaybackState? = withContext(Dispatchers.IO) {
        try {
            val doc = findByRelpath(relpath) ?: return@withContext null
            parse(doc)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * PUT playback state. Returns the [updatedAt] timestamp the doc was written
     * with (success), or null on any failure. Callers record it as their
     * lastSync so a later reconcile can tell "server moved because I pushed"
     * apart from "another device pushed".
     */
    /**
     * Server state for many relpaths in one request: a mango `_find` over the
     * folder's relpaths (`$in`). Returns only the relpaths that have a doc.
     * Used by the folder-open reconcile so a ~75-file folder costs one HTTP
     * round-trip, not 75.
     */
    open suspend fun getMany(relpaths: List<String>): Map<String, PlaybackState> =
        withContext(Dispatchers.IO) {
            val rps = relpaths.map { it.trim().trim('/') }.filter { it.isNotEmpty() }.distinct()
            if (rps.isEmpty()) return@withContext emptyMap()
            try {
                val auth = authHeader ?: return@withContext emptyMap()
                val selector = JSONObject().put(
                    "relpath", JSONObject().put("${'$'}in", JSONArray(rps))
                )
                // Headroom for duplicate docs per relpath (see findByRelpath).
                val body = JSONObject().put("selector", selector).put("limit", rps.size * 5)
                val req = Request.Builder()
                    .url("$dbPath/_find")
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyMap()
                    val docs = JSONObject(resp.body!!.string()).optJSONArray("docs")
                        ?: return@use emptyMap()
                    // Newest doc per relpath — the same newest-wins rule
                    // findByRelpath applies for a single relpath (ties keep
                    // the first-seen doc).
                    val out = HashMap<String, PlaybackState>()
                    val newestAt = HashMap<String, java.time.Instant>()
                    for (i in 0 until docs.length()) {
                        val d = docs.optJSONObject(i) ?: continue
                        val rp = d.optString("relpath", "")
                        if (rp.isEmpty()) continue
                        val at = parseSyncTimestamp(d.optString("updatedAt", ""))
                            ?: java.time.Instant.EPOCH
                        val prev = newestAt[rp]
                        if (prev == null || at.isAfter(prev)) {
                            newestAt[rp] = at
                            out[rp] = parse(d)
                        }
                    }
                    out
                }
            } catch (_: Exception) {
                emptyMap()
            }
        }

    open suspend fun put(
        relpath: String,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
        device: String,
        finished: Boolean
    ): String? = withContext(Dispatchers.IO) {
        try {
            val rp = relpath.trim().trim('/')
            if (rp.isEmpty()) return@withContext null
            val auth = authHeader ?: return@withContext null
            val now = Instant.now().toString()

            val existing = findByRelpath(rp)
            if (existing != null) {
                existing.put("positionMs", positionMs)
                existing.put("updatedAt", now)
                existing.put("speed", speed)
                existing.put("device", device)
                if (durationMs > 0) existing.put("durationMs", durationMs)
                if (finished) existing.put("finished", true)
                if (!existing.has("snapshots") || existing.optJSONArray("snapshots") == null) {
                    existing.put("snapshots", JSONArray())
                }
                val req = Request.Builder()
                    .url("$dbPath/${enc(existing.getString("_id"))}")
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .put(existing.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { if (it.isSuccessful) now else null }
            } else {
                val doc = JSONObject().apply {
                    put("_id", docId(rp))
                    put("relpath", rp)
                    put("positionMs", positionMs)
                    put("updatedAt", now)
                    put("speed", speed)
                    put("device", device)
                    if (durationMs > 0) put("durationMs", durationMs)
                    if (finished) put("finished", true)
                    put("snapshots", JSONArray())
                }
                val req = Request.Builder()
                    .url(dbPath)
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .post(doc.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { if (it.isSuccessful) now else null }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun postHistory(
        relpath: String,
        positionMs: Long,
        kind: String,
        device: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (kind !in VALID_KINDS) return@withContext false
            val rp = relpath.trim().trim('/')
            if (rp.isEmpty()) return@withContext false

            val auth = authHeader ?: return@withContext false
            val snap = JSONObject().apply {
                put("positionMs", positionMs)
                put("kind", kind)
                put("at", Instant.now().toString())
                if (device.isNotEmpty()) put("device", device)
            }

            val existing = findByRelpath(rp)
            if (existing != null) {
                val arr = existing.optJSONArray("snapshots") ?: JSONArray()
                val combined = JSONArray()
                combined.put(snap)
                val keep = minOf(arr.length(), SNAPSHOT_LIMIT - 1)
                for (i in 0 until keep) combined.put(arr.opt(i) ?: continue)
                existing.put("snapshots", combined)
                val req = Request.Builder()
                    .url("$dbPath/${enc(existing.getString("_id"))}")
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .put(existing.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { it.isSuccessful }
            } else {
                val doc = JSONObject().apply {
                    put("_id", docId(rp))
                    put("relpath", rp)
                    put("snapshots", JSONArray().put(snap))
                }
                val req = Request.Builder()
                    .url(dbPath)
                    .header("Authorization", auth)
                    .header("Content-Type", "application/json")
                    .post(doc.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { it.isSuccessful }
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Mango _find by relpath, returns the raw CouchDB doc or null. When
     * duplicate docs exist for a relpath (a client race can POST twice before
     * either write is visible), the newest by updatedAt wins — that's the
     * doc live playback keeps touching. Newness is compared on parsed
     * instants: sync clients write two different ISO-8601 spellings and raw
     * string comparison misorders them (see Timestamps.kt).
     */
    private fun findByRelpath(relpath: String): JSONObject? {
        val rp = relpath.trim().trim('/')
        if (rp.isEmpty()) return null
        val auth = authHeader ?: return null
        val selector = JSONObject().put("relpath", rp)
        val body = JSONObject().put("selector", selector).put("limit", 5)
        val req = Request.Builder()
            .url("$dbPath/_find")
            .header("Authorization", auth)
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val docs = JSONObject(resp.body!!.string()).optJSONArray("docs") ?: return null
            var best: JSONObject? = null
            var bestAt: java.time.Instant? = null
            for (i in 0 until docs.length()) {
                val d = docs.optJSONObject(i) ?: continue
                val at = parseSyncTimestamp(d.optString("updatedAt", ""))
                    ?: java.time.Instant.EPOCH
                if (best == null || bestAt == null || at.isAfter(bestAt)) {
                    best = d
                    bestAt = at
                }
            }
            return best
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

    /** Deterministic doc id for a relpath, so two racing writers can't create
     *  duplicate docs for the same file (a plain POST lets CouchDB assign
     *  random ids; the loser of the race then maintains a second doc forever). */
    private fun docId(relpath: String): String {
        val md = java.security.MessageDigest.getInstance("MD5")
            .digest(relpath.toByteArray())
        return md.joinToString("") { "%02x".format(it) }.let { "rp-$it" }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val DB_NAME = "media-playback_history"
        private const val SNAPSHOT_LIMIT = 50
        private val VALID_KINDS = setOf("seek", "pause", "stop")
    }
}

/** Result of [PlaybackApi.testConnection]: the raw outcome, shown as-is
 *  in Settings. Failure carries the HTTP status line or the exception
 *  text verbatim — no sanitizing. */
sealed interface ConnectionTestResult {
    data class Success(val code: Int) : ConnectionTestResult
    data class Failure(val message: String) : ConnectionTestResult
}
