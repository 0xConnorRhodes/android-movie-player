package com.connor.movieplayer.net

import com.connor.movieplayer.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Best-effort telemetry into a dedicated CouchDB database
 * (`telemetry-movie_player_android`), separate from the playback DB. Fire-and-
 * forget on a private IO scope with short timeouts so it can never affect the
 * UI or playback. Added to diagnose which SAF folder the user grants and why
 * it isn't matching primary:Movies.
 */
class Telemetry {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rng = SecureRandom()

    private val endpoint = "${BuildConfig.COUCH_URL.trimEnd('/')}/$DB_NAME"
    private val auth = Credentials.basic(BuildConfig.COUCH_USER, BuildConfig.COUCH_PASSWORD)
    private val device: String = android.os.Build.MODEL ?: "android-device"
    private val session: String = newId()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /** Create the DB if missing (idempotent; 412 if it already exists). */
    fun ensureDb() {
        scope.launch {
            try {
                val req = Request.Builder().url(endpoint)
                    .header("Authorization", auth)
                    .put(EMPTY_BODY.toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }
    }

    /** Fire-and-forget event; one JSON document per call. */
    fun event(type: String, payload: Map<String, Any?> = emptyMap()) {
        scope.launch { post(endpoint, baseDoc(type, payload)) }
    }

    private fun baseDoc(type: String, payload: Map<String, Any?>): JSONObject {
        val doc = JSONObject()
        doc.put("type", type)
        doc.put("device", device)
        doc.put("session", session)
        doc.put("ts", Instant.now().toString())
        if (payload.isNotEmpty()) doc.put("payload", JSONObject(payload))
        return doc
    }

    private fun post(url: String, doc: JSONObject) {
        try {
            val req = Request.Builder().url(url)
                .header("Authorization", auth)
                .header("Content-Type", "application/json; charset=utf-8")
                .post(doc.toString().toRequestBody(JSON))
                .build()
            client.newCall(req).execute().close()
        } catch (_: Exception) {
        }
    }

    private fun newId(): String {
        val bytes = ByteArray(8)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val DB_NAME = "telemetry-movie_player_android"
        const val EMPTY_BODY = ""
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
