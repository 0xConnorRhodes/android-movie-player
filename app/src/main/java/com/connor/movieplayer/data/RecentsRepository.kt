package com.connor.movieplayer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.connor.movieplayer.net.ServerRecent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * The slice of PlaybackSync the repository reads; [PlaybackSync] implements
 * it, unit tests fake it.
 */
interface RecentSyncSource {
    suspend fun recent(limit: Int = 50): List<ServerRecent>
    fun uriForRelpath(relpath: String): String?
    fun relpath(uri: String): String?
}

/**
 * Builds the Recents list shown on the home tab: locally-played files merged
 * with files recently watched on any device (pulled from the server), keeping
 * only server entries that also exist on this device's sync root. Most-recent
 * first.
 *
 * Finished videos stay out: a finished marker here, or a finished server
 * snapshot nobody is rewatching (the flag is sticky ever-finished, so an
 * in-progress position means the rewatch is live), hides the entry. The
 * stores keep it — search, the library and the folders' dimmed rows still
 * find it, and a rewatch past the resume threshold brings it back.
 */
class RecentsRepository(
    private val context: Context,
    private val recents: RecentStore,
    private val positions: PositionStore,
    private val sync: RecentSyncSource,
    /** Catalog relpaths, for Continue Watching in selective-
     *  downloads mode. Empty when the setting is off. */
    private val catalogRelpaths: () -> Set<String> = { emptySet() },
) {
    /** Fast local-only load — no network. For showing cached data immediately. */
    suspend fun loadLocal(): List<RecentEntry> = withContext(Dispatchers.IO) {
        presentLocal().map { e ->
            RecentEntry(
                e.uri, e.title, e.timestampMs, positions.get(e.uri),
                relpath = e.relpath, downloaded = e.downloaded,
            )
        }
    }

    suspend fun load(): List<RecentEntry> = withContext(Dispatchers.IO) {
        val byUri = LinkedHashMap<String, RecentEntry>()
        for (e in presentLocal()) {
            byUri[e.uri] = RecentEntry(
                e.uri, e.title, e.timestampMs, positions.get(e.uri),
                relpath = e.relpath, downloaded = e.downloaded,
            )
        }

        val hidden = recents.hidden()
        for (s in sync.recent()) {
            val uriStr = sync.uriForRelpath(s.relpath) ?: continue
            if (uriStr in hidden) continue
            if (positions.isFinished(uriStr)) continue
            if (s.finished && s.positionMs <= PositionStore.RESUME_MIN_MS) continue
            val onDevice = exists(Uri.parse(uriStr))
            // Continue Watching includes undownloaded catalog videos
            // in selective-downloads mode, marked as such.
            if (!onDevice && s.relpath !in catalogRelpaths()) continue
            val ts = parseIsoMillis(s.updatedAt).takeIf { it > 0 } ?: System.currentTimeMillis()
            val existing = byUri[uriStr]
            if (existing == null) {
                byUri[uriStr] = RecentEntry(
                    uriStr, titleOf(s.relpath), ts, s.positionMs,
                    relpath = s.relpath, downloaded = onDevice,
                )
            } else {
                byUri[uriStr] = existing.copy(
                    timestampMs = if (ts > existing.timestampMs) ts else existing.timestampMs,
                    positionMs = s.positionMs,
                    relpath = s.relpath,
                    downloaded = onDevice,
                )
            }
        }

        byUri.values.sortedByDescending { it.timestampMs }
    }

    /**
     * Local recents still worth showing; prunes ghosts from the store and
     * drops finished videos. In selective-downloads mode a recent whose file
     * was removed but whose catalog entry remains stays, marked not
     * downloaded, so Continue Watching includes undownloaded videos.
     */
    private fun presentLocal(): List<RecentEntry> {
        val catalog = catalogRelpaths()
        recents.pruneAbsent { uri ->
            exists(Uri.parse(uri)) ||
                (catalog.isNotEmpty() && sync.relpath(uri) in catalog)
        }
        return recents.all()
            .filterNot { positions.isFinished(it.uri) }
            .map { e ->
                val onDevice = exists(Uri.parse(e.uri))
                e.copy(
                    relpath = if (onDevice) null else sync.relpath(e.uri),
                    downloaded = onDevice,
                )
            }
    }

    private fun exists(uri: Uri): Boolean {
        val path = FileRoots.pathOf(uri)
        if (path != null) return File(path).exists()
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null, null, null
            )?.use { it.moveToFirst() } ?: false
        } catch (_: Exception) {
            false
        }
    }

    /** Display title for a server recent: the file name with extension. */
    private fun titleOf(relpath: String): String = relpath.substringAfterLast('/')

    private fun parseIsoMillis(iso: String): Long {
        if (iso.isEmpty()) return 0L
        return try {
            OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                Instant.parse(iso).toEpochMilli()
            } catch (_: DateTimeParseException) {
                0L
            }
        }
    }
}
