package com.connor.movieplayer.downloads

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.NetworkMonitor
import com.connor.movieplayer.net.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, FAILED }

/** One queued download. Persisted, so the queue and partial progress
 *  survive app and device restarts. [bytesDone] is the last reported
 *  progress; the partial file's real length is the resume truth. */
data class DownloadRecord(
    val relpath: String,
    val size: Long,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDone: Long = 0L,
    /** Download now: ignore the Wi-Fi-only wait for this one. */
    val overrideNetwork: Boolean = false,
    val error: String? = null,
) {
    val name: String get() = relpath.substringAfterLast('/')
}

sealed class EnqueueResult {
    data object Queued : EnqueueResult()
    data object AlreadyDownloaded : EnqueueResult()
    data class Blocked(val message: String) : EnqueueResult()
}

/**
 * The background download queue: one download at a time, Wi-Fi only
 * by default, resumable from the partial file after any interruption.
 * Downloads land at the catalog relpath under the granted root,
 * creating subfolders. A partial file carries a .part suffix and is
 * renamed only when complete, so it never appears as playable.
 */
class DownloadQueue(
    context: Context,
    private val api: CatalogApi,
    private val settings: SettingsStore,
    private val network: NetworkMonitor,
    /** Where new downloads write: the SD card app dir when the
     *  toggle is on and a card is present, else the library root.
     *  Resolved live per download, so a toggle flip takes effect in
     *  the running process and a missing card falls back to internal
     *  storage. */
    private val rootProvider: () -> String?,
    /** Every root downloads may already live in: the library root
     *  plus the SD card dir. Existence checks and deletes try them
     *  all, so a library can span both locations. */
    private val allRoots: () -> List<String> = { listOfNotNull(rootProvider()) },
    private val onLocalChanged: () -> Unit,
    /** Local-only diagnostics; absent in tests. */
    private val telemetry: Telemetry? = null,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences("movie_downloads", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<DownloadRecord>> = _records

    /** Called on every queue change so the foreground service can
     *  keep its progress notification current. */
    var onQueueChanged: ((List<DownloadRecord>) -> Unit)? = null

    private var engineJob: Job? = null
    @Volatile private var pauseRequested: String? = null
    @Volatile private var cancelRequested: String? = null

    init {
        // A record left DOWNLOADING by a dead process resumes as queued.
        val reset = _records.value.map {
            if (it.status == DownloadStatus.DOWNLOADING) {
                it.copy(status = DownloadStatus.QUEUED)
            } else it
        }
        if (reset != _records.value) update(reset)
    }

    fun recordFor(relpath: String): DownloadRecord? =
        _records.value.firstOrNull { it.relpath == relpath }

    fun byRelpath(): Map<String, DownloadRecord> =
        _records.value.associateBy { it.relpath }

    /** True when [record] is queued but held by the Wi-Fi-only rule. */
    fun waitingForWifi(record: DownloadRecord): Boolean =
        record.status == DownloadStatus.QUEUED &&
            settings.wifiOnlyDownloads &&
            !record.overrideNetwork &&
            !network.unmetered.value

    /**
     * Queue [item] for download. Blocked with a plain size message
     * when it will not fit; nothing is auto-deleted to make room.
     */
    fun enqueue(item: CatalogItem, downloadNow: Boolean = false): EnqueueResult {
        val roots = allRoots()
        if (roots.isEmpty()) {
            return EnqueueResult.Blocked(
                "No videos folder is granted on this device yet."
            )
        }
        // Already on this device, in either location: never re-download
        // a copy into the other one.
        if (roots.any { SafFiles.exists(appContext, it, item.relpath) }) {
            return EnqueueResult.AlreadyDownloaded
        }
        val root = rootProvider()
            ?: return EnqueueResult.Blocked(
                "No videos folder is granted on this device yet."
            )
        val existing = recordFor(item.relpath)
        if (existing != null) {
            if (downloadNow && !existing.overrideNetwork) {
                update(_records.value.map {
                    if (it.relpath == item.relpath) {
                        it.copy(
                            overrideNetwork = true,
                            status = DownloadStatus.QUEUED,
                            error = null,
                        )
                    } else it
                })
            } else if (existing.status == DownloadStatus.FAILED ||
                existing.status == DownloadStatus.PAUSED
            ) {
                update(_records.value.map {
                    if (it.relpath == item.relpath) {
                        it.copy(status = DownloadStatus.QUEUED, error = null)
                    } else it
                })
            }
            kick()
            return EnqueueResult.Queued
        }
        val free = SafFiles.freeBytes(appContext, root)
        val queuedBytes = _records.value
            .filter { it.status != DownloadStatus.FAILED }
            .sumOf { (it.size - it.bytesDone).coerceAtLeast(0L) }
        if (free >= 0 && item.size > free - queuedBytes) {
            return EnqueueResult.Blocked(
                notEnoughSpaceMessage(item.size, (free - queuedBytes).coerceAtLeast(0L))
            )
        }
        update(
            _records.value + DownloadRecord(
                relpath = item.relpath,
                size = item.size,
                overrideNetwork = downloadNow,
            )
        )
        kick()
        return EnqueueResult.Queued
    }

    fun pause(relpath: String) {
        val record = recordFor(relpath) ?: return
        if (record.status == DownloadStatus.DOWNLOADING) {
            pauseRequested = relpath
        } else {
            update(_records.value.map {
                if (it.relpath == relpath) {
                    it.copy(status = DownloadStatus.PAUSED)
                } else it
            })
        }
    }

    fun resume(relpath: String) {
        update(_records.value.map {
            if (it.relpath == relpath) {
                it.copy(status = DownloadStatus.QUEUED, error = null)
            } else it
        })
        kick()
    }

    /** Download now: resume and ignore the Wi-Fi-only wait. */
    fun downloadNow(relpath: String) {
        update(_records.value.map {
            if (it.relpath == relpath) {
                it.copy(
                    status = DownloadStatus.QUEUED,
                    overrideNetwork = true,
                    error = null,
                )
            } else it
        })
        kick()
    }

    /** Cancel and delete the partial file, wherever it is: a paused
     *  download may predate a toggle flip that moved new downloads
     *  to the other location. */
    fun cancel(relpath: String) {
        val record = recordFor(relpath) ?: return
        if (record.status == DownloadStatus.DOWNLOADING) {
            cancelRequested = relpath
        } else {
            scope.launch {
                for (root in allRoots()) {
                    SafFiles.delete(appContext, root, relpath + SafFiles.PART_SUFFIX)
                }
                update(_records.value.filterNot { it.relpath == relpath })
                onLocalChanged()
            }
        }
    }

    /** Drop a record without touching files (mirror cleanup). */
    fun forget(relpath: String) {
        update(_records.value.filterNot { it.relpath == relpath })
    }

    /** Start the engine if there is runnable work. Safe to call often:
     *  on enqueue, on network change, on app open. */
    fun kick() {
        if (engineJob?.isActive == true) return
        if (_records.value.none { it.status == DownloadStatus.QUEUED }) return
        DownloadService.start(appContext)
        engineJob = scope.launch { runEngine() }
    }

    private suspend fun runEngine() {
        while (true) {
            val next = _records.value.firstOrNull {
                if (it.status != DownloadStatus.QUEUED) {
                    false
                } else {
                    val held = waitingForWifi(it)
                    if (held) logGate(it, held = true)
                    !held
                }
            } ?: return
            logGate(next, held = false)
            downloadOne(next)
        }
    }

    /** The gate's decision with the evidence behind it: the next
     *  "Wi-Fi read as cellular" report must be diagnosable from the
     *  events export alone, not guessed at. */
    private fun logGate(record: DownloadRecord, held: Boolean) {
        telemetry?.event(
            "download_gate",
            mapOf(
                "relpath" to record.relpath,
                "held" to held,
                "wifiOnly" to settings.wifiOnlyDownloads,
                "override" to record.overrideNetwork,
            ) + network.classify().evidence(),
        )
    }

    private suspend fun downloadOne(record: DownloadRecord) {
        // The root is chosen when the download starts, so a toggle
        // flip and a card (un)plug between enqueue and start are
        // both honored; this download keeps writing to it once begun.
        val root = rootProvider() ?: run {
            fail(record, "No videos folder is granted on this device yet.")
            return
        }
        setStatus(record.relpath, DownloadStatus.DOWNLOADING, error = null)
        try {
            withContext(Dispatchers.IO) { transferWithRetry(root, record) }
            when {
                cancelRequested == record.relpath -> {
                    cancelRequested = null
                    deletePartEverywhere(record.relpath)
                    update(_records.value.filterNot { it.relpath == record.relpath })
                }
                pauseRequested == record.relpath -> {
                    pauseRequested = null
                    setStatus(record.relpath, DownloadStatus.PAUSED)
                }
                else -> {
                    // Complete: the partial was renamed by transfer().
                    update(_records.value.filterNot { it.relpath == record.relpath })
                }
            }
            onLocalChanged()
        } catch (e: Exception) {
            when {
                cancelRequested == record.relpath -> {
                    cancelRequested = null
                    deletePartEverywhere(record.relpath)
                    update(_records.value.filterNot { it.relpath == record.relpath })
                    onLocalChanged()
                }
                pauseRequested == record.relpath -> {
                    pauseRequested = null
                    setStatus(record.relpath, DownloadStatus.PAUSED)
                }
                else -> fail(record, e.toString())
            }
        }
    }

    /**
     * Run [transfer], retrying transient failures (a reset stream,
     * a dropped connection, an early end of body, a server error)
     * with backoff. Each attempt resumes from the partial file's
     * real length, so a reset at 30 percent continues at 30
     * percent. Gives up only after repeated failures that move no
     * bytes, on a failure retrying cannot fix, or when paused or
     * cancelled.
     */
    private fun transferWithRetry(root: String, record: DownloadRecord) {
        var failuresWithoutProgress = 0
        var lastDone = record.bytesDone
        while (true) {
            try {
                transfer(root, record)
                return
            } catch (e: Exception) {
                if (pauseRequested == record.relpath ||
                    cancelRequested == record.relpath
                ) throw e
                val done = recordFor(record.relpath)?.bytesDone ?: 0L
                val madeProgress = done > lastDone
                lastDone = done
                val count = DownloadRetry.nextFailureCount(
                    failuresWithoutProgress, madeProgress, e
                ) ?: throw e
                failuresWithoutProgress = count
                // Back off, but stay responsive to pause and cancel.
                var waited = 0L
                val backoff = DownloadRetry.backoffMs(count)
                while (waited < backoff) {
                    if (pauseRequested == record.relpath ||
                        cancelRequested == record.relpath
                    ) return
                    Thread.sleep(250)
                    waited += 250
                }
            }
        }
    }

    /**
     * Stream the file into its .part sibling, resuming from the
     * partial's real length. Returns when complete (renamed into
     * place), paused, or cancelled; throws on failure with the
     * partial kept for a later resume. Progress is reported as
     * bytes land, including on the failure path, so the retry
     * loop can tell a progressing attempt from a stuck one.
     */
    private fun transfer(root: String, record: DownloadRecord) {
        val folderRelpath = record.relpath.substringBeforeLast('/', "")
        val folder = SafFiles.folderFor(appContext, root, folderRelpath, create = true)
            ?: throw NonRetryableDownloadException(
                "Could not create the download folder. " +
                    "The granted folder may be read-only."
            )
        val partName = record.name + SafFiles.PART_SUFFIX
        var part = folder.findFile(partName)?.takeIf { it.isFile }
        var offset = part?.length() ?: 0L
        if (record.size > 0 && offset > record.size) {
            // Stale partial from a different file: start over.
            part?.delete()
            part = null
            offset = 0L
        }
        if (record.size > 0 && offset == record.size && part != null) {
            finishFile(folder, part, record)
            return
        }
        val free = SafFiles.freeBytes(appContext, root)
        if (free >= 0 && record.size - offset > free) {
            throw NonRetryableDownloadException(
                notEnoughSpaceMessage(record.size - offset, free)
            )
        }
        reportProgress(record.relpath, offset)
        api.openDownload(record.relpath, offset).use { stream ->
            if (stream.restarted) {
                part?.delete()
                part = null
                offset = 0L
            }
            val target = part ?: folder.createFile(
                "application/octet-stream", partName
            ) ?: throw NonRetryableDownloadException(
                "Could not create the download file. " +
                    "The granted folder may be read-only."
            )
            part = target
            val resolver = appContext.contentResolver
            val out = resolver.openOutputStream(
                target.uri, if (offset > 0) "wa" else "w"
            ) ?: throw NonRetryableDownloadException(
                "Could not open the download file for writing."
            )
            var done = offset
            var lastReport = 0L
            try {
            out.use { output ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    if (pauseRequested == record.relpath ||
                        cancelRequested == record.relpath
                    ) {
                        output.flush()
                        reportProgress(record.relpath, done)
                        return
                    }
                    val read = stream.body.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    done += read
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 500) {
                        lastReport = now
                        reportProgress(record.relpath, done)
                    }
                }
                output.flush()
            }
            } catch (e: Exception) {
                reportProgress(record.relpath, done)
                throw e
            }
            reportProgress(record.relpath, done)
            if (record.size > 0 && done < record.size) {
                throw IOException(
                    "Download stopped at ${formatSize(done)} of " +
                        "${formatSize(record.size)}. Retry to resume."
                )
            }
            finishFile(folder, target, record)
        }
    }

    /** Delete a partial from every root it may sit in. */
    private fun deletePartEverywhere(relpath: String) {
        for (root in allRoots()) {
            SafFiles.delete(appContext, root, relpath + SafFiles.PART_SUFFIX)
        }
    }

    /** Rename a complete partial into its final name. */
    private fun finishFile(folder: DocumentFile, part: DocumentFile, record: DownloadRecord) {
        folder.findFile(record.name)?.takeIf { it.isFile }?.delete()
        val renamed = runCatching {
            DocumentsContract.renameDocument(
                appContext.contentResolver, part.uri, record.name
            )
        }.getOrNull()
        if (renamed == null && !part.renameTo(record.name)) {
            throw NonRetryableDownloadException(
                "Download finished but could not be moved into place."
            )
        }
    }

    private fun reportProgress(relpath: String, done: Long) {
        update(_records.value.map {
            if (it.relpath == relpath) it.copy(bytesDone = done) else it
        }, persist = false)
    }

    private fun setStatus(
        relpath: String,
        status: DownloadStatus,
        error: String? = null,
    ) {
        update(_records.value.map {
            if (it.relpath == relpath) it.copy(status = status, error = error) else it
        })
    }

    private fun fail(record: DownloadRecord, message: String) {
        setStatus(record.relpath, DownloadStatus.FAILED, error = message)
    }

    @Synchronized
    private fun update(records: List<DownloadRecord>, persist: Boolean = true) {
        _records.value = records
        if (persist) {
            prefs.edit { putString(KEY, encode(records)) }
        }
        onQueueChanged?.invoke(records)
    }

    /** Persist current progress (called when the service stops). */
    fun persistNow() {
        prefs.edit { putString(KEY, encode(_records.value)) }
    }

    private fun load(): List<DownloadRecord> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching { decode(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY = "queue"

        fun encode(records: List<DownloadRecord>): String {
            val arr = JSONArray()
            for (r in records) {
                arr.put(
                    JSONObject()
                        .put("relpath", r.relpath)
                        .put("size", r.size)
                        .put("status", r.status.name)
                        .put("bytesDone", r.bytesDone)
                        .put("override", r.overrideNetwork)
                        .put("error", r.error ?: JSONObject.NULL)
                )
            }
            return arr.toString()
        }

        fun decode(raw: String): List<DownloadRecord> {
            val arr = JSONArray(raw)
            val out = ArrayList<DownloadRecord>()
            run {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val relpath = o.optString("relpath")
                    if (relpath.isEmpty()) continue
                    out.add(
                        DownloadRecord(
                            relpath = relpath,
                            size = o.optLong("size"),
                            status = runCatching {
                                DownloadStatus.valueOf(o.optString("status"))
                            }.getOrDefault(DownloadStatus.QUEUED),
                            bytesDone = o.optLong("bytesDone"),
                            overrideNetwork = o.optBoolean("override"),
                            error = o.optString("error").ifEmpty { null },
                        )
                    )
                }
            }
            return out
        }
    }
}
