package com.connor.movieplayer.net

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.connor.movieplayer.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local-only diagnostic logging: events and the crash record, written to
 * files in the app's external files folder
 * (`Android/data/com.connor.movieplayer/files/` on shared storage), so
 * the files can be opened and shared from a file manager. Nothing is
 * ever sent anywhere by this code; there is no network path in it at
 * all. The files exist so a failure reproducible away from adb still
 * leaves evidence on the device for manual retrieval. When the
 * external files folder is unavailable, this falls back to the app's
 * internal storage.
 *
 * On the first run after the move to external storage, a crash record
 * or events file left in the old internal location is copied to the
 * new location when the new location does not already have one, so a
 * crash recorded before the update is not stranded.
 *
 * Everything this class writes is gated by the user's logging toggle
 * ([enabled], wired to SettingsStore.loggingEnabled, default OFF). While
 * the toggle is off, [event] is a no-op and [reportCrash] writes nothing:
 * no events file, no crash file, nothing on disk from this code. While
 * on, events are buffered and appended on the dedicated telemetry thread
 * to `telemetry/events.jsonl` (rotated by [TelemetryLogWriter], ~5 MB
 * per file, at most two files), and a crash writes `last_crash.json`,
 * which stays on the device.
 *
 * [event] only enqueues on the caller, including the pinch/pan gesture
 * path, so JSON + file appends never run on the UI thread or steal
 * Dispatchers.IO from playback sync.
 */
class Telemetry(
    context: Context,
    private val enabled: () -> Boolean = { false },
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val rng = SecureRandom()
    private val queue = ConcurrentLinkedQueue<PendingEvent>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val workerStarted = AtomicBoolean(false)

    private val device: String = android.os.Build.MODEL ?: "android-device"
    private val session: String = newId()
    private val internalDir: File = context.applicationContext.filesDir
    private val filesDir: File = resolveBaseDir(context)
    private val sourceHash: String = BuildConfig.SOURCE_HASH
    private val writer = TelemetryLogWriter(File(filesDir, TELEMETRY_DIR))

    init {
        migrateLegacyFiles()
        startWorker()
    }

    fun event(type: String, payload: Map<String, Any?> = emptyMap()) {
        if (!enabled()) return
        queue.add(
            PendingEvent(
                type = type,
                payload = if (payload.isEmpty()) emptyMap() else HashMap(payload),
                ts = Instant.now().toString(),
            ),
        )
        wake.trySend(Unit)
    }

    /**
     * The events log file to share, or null when nothing was recorded
     * yet (logging never on, or no event written). Never fabricates an
     * empty file.
     */
    fun eventsFile(): File? = shareableEventsFile(filesDir)

    fun reportCrash(thread: Thread, throwable: Throwable) {
        if (enabled()) {
            val payload = JSONObject().apply {
                put("thread", thread.name)
                put("exception", throwable.javaClass.name)
                put("message", throwable.message ?: "")
                put("stack", throwable.stackTraceToString())
            }
            val doc = baseDoc("crash", Instant.now().toString(), payload)
            runCatching {
                val f = File(filesDir, CRASH_FILE)
                f.parentFile?.mkdirs()
                f.writeText(doc.toString())
            }
        }
        Log.e(TAG, "crash on ${thread.name}: $throwable")
    }

    /**
     * Copy any telemetry files left in the old internal location to the
     * new external location, without overwriting files the new location
     * already has. Runs on construction, so it happens on the first run
     * after the update whether or not logging is currently enabled: a
     * crash recorded before the update stays reachable.
     */
    private fun migrateLegacyFiles() {
        if (filesDir == internalDir) return
        runCatching { migrateLegacyFiles(internalDir, filesDir) }
    }

    private fun startWorker() {
        if (!workerStarted.compareAndSet(false, true)) return
        scope.launch {
            for (signal in wake) {
                delay(COALESCE_MS)
                flushQueue()
            }
        }
    }

    private fun flushQueue() {
        while (true) {
            val batch = ArrayList<PendingEvent>(MAX_BATCH)
            while (batch.size < MAX_BATCH) {
                val next = queue.poll() ?: break
                batch.add(next)
            }
            if (batch.isEmpty()) return
            runCatching { writer.append(batch.map { docFrom(it).toString() }) }
        }
    }

    /** Drain the queue synchronously; for unit tests only. */
    @VisibleForTesting
    internal fun flushNow() = flushQueue()

    private fun docFrom(event: PendingEvent): JSONObject =
        baseDoc(event.type, event.ts, toJson(event.payload).takeIf { event.payload.isNotEmpty() })

    private fun baseDoc(type: String, ts: String, payloadJson: JSONObject?): JSONObject {
        val doc = JSONObject()
        doc.put("type", type)
        doc.put("device", device)
        doc.put("session", session)
        doc.put("ts", ts)
        doc.put("source_hash", sourceHash)
        if (payloadJson != null) doc.put("payload", payloadJson)
        return doc
    }

    private fun toJson(map: Map<String, Any?>): JSONObject {
        val o = JSONObject()
        for ((k, v) in map) {
            when (v) {
                null -> {}
                is Map<*, *> -> @Suppress("UNCHECKED_CAST") o.put(k, toJson(v as Map<String, Any?>))
                is List<*> -> o.put(k, JSONArray(v))
                is Number, is Boolean, is String -> o.put(k, v)
                else -> o.put(k, v.toString())
            }
        }
        return o
    }

    private fun newId(): String {
        val bytes = ByteArray(8)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private data class PendingEvent(
        val type: String,
        val payload: Map<String, Any?>,
        val ts: String,
    )

    companion object {
        const val TAG = "Telemetry"
        const val CRASH_FILE = "last_crash.json"
        const val TELEMETRY_DIR = "telemetry"

        /**
         * The events file under a telemetry base dir that is safe to
         * share, or null when nothing was recorded yet. The
         * missing-file case stays a null and is never turned into an
         * empty file; a lone rotated file does not count as shareable.
         */
        fun shareableEventsFile(baseDir: File): File? =
            File(File(baseDir, TELEMETRY_DIR), TelemetryLogWriter.CURRENT_NAME)
                .takeIf { it.isFile }

        const val COALESCE_MS = 75L
        const val MAX_BATCH = 64
        val dispatcher = Executors.newSingleThreadExecutor { r ->
            Thread(r, "telemetry").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }.asCoroutineDispatcher()

        /**
         * The directory telemetry files live in: the app's external
         * files folder when it is available, internal storage only as
         * a fallback. This matches the Music app, whose files sit in
         * `Android/data/<package>/files/` where a file manager can
         * reach them.
         */
        fun resolveBaseDir(context: Context): File {
            val appContext = context.applicationContext
            return appContext.getExternalFilesDir(null) ?: appContext.filesDir
        }

        /**
         * Copy the crash record and the events files from [fromDir]
         * (the old internal location) to [toDir] (the new external
         * location). A file is copied only when it exists at the source
         * and does not exist at the destination, so files already in
         * the new location are never overwritten.
         */
        fun migrateLegacyFiles(fromDir: File, toDir: File) {
            if (fromDir == toDir) return
            copyIfMissing(File(fromDir, CRASH_FILE), File(toDir, CRASH_FILE))
            val legacyTelemetry = File(fromDir, TELEMETRY_DIR)
            val newTelemetry = File(toDir, TELEMETRY_DIR)
            copyIfMissing(
                File(legacyTelemetry, TelemetryLogWriter.CURRENT_NAME),
                File(newTelemetry, TelemetryLogWriter.CURRENT_NAME),
            )
            copyIfMissing(
                File(legacyTelemetry, TelemetryLogWriter.ROTATED_NAME),
                File(newTelemetry, TelemetryLogWriter.ROTATED_NAME),
            )
        }

        private fun copyIfMissing(source: File, destination: File) {
            if (!source.isFile || destination.exists()) return
            destination.parentFile?.mkdirs()
            source.copyTo(destination, overwrite = false)
        }
    }
}
