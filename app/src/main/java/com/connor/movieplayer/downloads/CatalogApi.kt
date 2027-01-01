package com.connor.movieplayer.downloads

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import okhttp3.Request
import okhttp3.Response
import com.connor.movieplayer.net.bundledTls
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Client for the catalog server API. The server URL comes from
 * Settings; auth is HTTP Basic with the sync username and password
 * the app already stores. Nothing is baked into the app.
 *
 * Contract (documented in the server repo README):
 * - GET  {base}/api/app/catalog        -> {generatedAt, probing,
 *        movies:[{relpath,size,durationMs,thumb,...}]}
 * - GET  {base}/api/app/thumb?path=    -> thumbnail JPEG, or 404
 *        while it is still generating
 * - GET  {base}/api/app/download?path= -> file bytes, Range honored
 *        (206 with Content-Range) so downloads resume
 * - POST {base}/api/app/delete {"relpath": ...} -> deletes the
 *        server copy; a missing file is a clean 404
 *
 * Failures throw with the raw HTTP status or exception text. Callers
 * show it verbatim; nothing is sanitized into a friendly message.
 */
class CatalogApi(
    private val config: () -> CatalogConfig?,
    private val client: OkHttpClient = defaultClient(),
) {
    private fun request(path: String): Request.Builder {
        val cfg = config() ?: throw IOException(
            "Catalog server is not set up: enter the catalog server " +
                "URL and your sync username and password in Settings."
        )
        return Request.Builder()
            .url(cfg.baseUrl.trimEnd('/') + path)
            .header("Authorization", Credentials.basic(cfg.username, cfg.password))
    }

    private fun relpathQuery(relpath: String): String =
        URLEncoder.encode(relpath, "UTF-8")

    /** The full catalog. Throws on any failure; a failed fetch must
     *  never be mistaken for an empty catalog (the mirror rule keys
     *  deletions off a completed fetch only). */
    suspend fun fetchCatalog(): List<CatalogItem> = withContext(Dispatchers.IO) {
        client.newCall(request("/api/app/catalog").get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw httpError(resp)
            parseCatalog(resp.body?.string() ?: throw IOException("Empty catalog response"))
        }
    }

    /** Thumbnail image bytes for [relpath], or null when the server
     *  has none (404). Other failures throw. */
    suspend fun fetchThumbnail(relpath: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val req = request("/api/app/thumb?path=${relpathQuery(relpath)}")
                .get().build()
            client.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful -> resp.body?.bytes()
                    resp.code == 404 -> null
                    else -> throw httpError(resp)
                }
            }
        }

    /**
     * Open a download stream for [relpath] starting at [offset].
     * Returns the response for the caller to consume and close. When
     * [offset] is past 0 the server must answer 206; a 200 means it
     * ignored the Range and the caller must restart from zero (the
     * returned [DownloadStream.restarted] says so).
     */
    fun openDownload(relpath: String, offset: Long): DownloadStream {
        val builder = request("/api/app/download?path=${relpathQuery(relpath)}").get()
        if (offset > 0) builder.header("Range", "bytes=$offset-")
        val resp = client.newCall(builder.build()).execute()
        if (!resp.isSuccessful) {
            val error = httpError(resp)
            resp.close()
            throw error
        }
        val body = resp.body ?: run {
            resp.close()
            throw IOException("Empty download response")
        }
        return DownloadStream(
            body = body.byteStream(),
            restarted = offset > 0 && resp.code == 200,
            totalSize = contentRangeTotal(resp) ?: body.contentLength()
                .takeIf { it > 0 }?.plus(if (resp.code == 206) offset else 0),
            closeAction = { resp.close() },
        )
    }

    /** Delete the server copy. A 404 (already gone) counts as done:
     *  Delete means everywhere, and everywhere already holds. */
    suspend fun deleteFile(relpath: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("relpath", relpath).toString()
            .toRequestBody("application/json".toMediaType())
        val req = request("/api/app/delete").post(body).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 404) throw httpError(resp)
        }
    }

    /** Settings probe with the values as typed, saved or not. */
    suspend fun testConnection(
        baseUrl: String,
        username: String,
        password: String,
    ): String =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(baseUrl.trim().trimEnd('/') + "/api/app/catalog")
                    .header("Authorization", Credentials.basic(username, password))
                    .get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val count = runCatching {
                            parseCatalog(resp.body?.string() ?: "").size
                        }.getOrDefault(-1)
                        if (count >= 0) "OK (HTTP ${resp.code}, $count videos)"
                        else "OK (HTTP ${resp.code})"
                    } else {
                        "HTTP ${resp.code} ${resp.message}".trim()
                    }
                }
            } catch (e: Exception) {
                e.toString()
            }
        }

    private fun httpError(resp: Response): IOException =
        IOException("HTTP ${resp.code} ${resp.message}".trim())

    private fun contentRangeTotal(resp: Response): Long? {
        val header = resp.header("Content-Range") ?: return null
        // bytes <start>-<end>/<total>
        return header.substringAfterLast('/').toLongOrNull()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .bundledTls()
            .build()
    }
}

class DownloadStream(
    val body: java.io.InputStream,
    /** True when the server ignored the Range and sent from zero. */
    val restarted: Boolean,
    val totalSize: Long?,
    private val closeAction: () -> Unit,
) : java.io.Closeable {
    override fun close() = closeAction()
}
