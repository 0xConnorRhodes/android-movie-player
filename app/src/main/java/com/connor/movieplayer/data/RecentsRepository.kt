package com.connor.movieplayer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.connor.movieplayer.sync.PlaybackSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Builds the Recents list shown on the home tab: locally-played files merged
 * with files recently watched on any device (pulled from the server), keeping
 * only server entries that also exist on this device's sync root. Most-recent
 * first. Finished videos keep out: the list is what you resume, and a finished
 * video has nothing to resume — they stay reachable in Folders and search,
 * with the same watched dimming as before.
 */
class RecentsRepository(
    private val context: Context,
    private val recents: RecentStore,
    private val positions: PositionStore,
    private val sync: PlaybackSync,
    private val remoteWatch: RemoteWatchStore,
    /** Catalog relpaths, for Continue Watching: a video watched on
     *  another device that is in the catalog but not downloaded here
     *  still shows, marked as such. */
    private val catalogRelpaths: () -> Set<String> = { emptySet() },
) {
    /** Fast local-only load — no network. For showing cached data immediately. */
    suspend fun loadLocal(): List<RecentEntry> = withContext(Dispatchers.IO) {
        presentLocal().filterNot { isFinished(it) }.map { e ->
            RecentEntry(
                e.uri, e.title, e.timestampMs, positions.get(e.uri),
                relpath = e.relpath, downloaded = e.downloaded,
            )
        }
    }

    suspend fun load(): List<RecentEntry> = withContext(Dispatchers.IO) {
        val byUri = LinkedHashMap<String, RecentEntry>()
        val serverRows = sync.recent()
        for (e in presentLocal()) {
            // A finished video keeps out of Recents: this device's marker,
            // the server row's flag (a finish on any client), or the watched
            // store for a known relpath. presentLocal keeps the relpath only
            // for files not on the device, so the wider rule re-derives it.
            val relpath = sync.relpath(e.uri)
            if (isFinished(e)) continue
            if (relpath != null &&
                (remoteWatch.isFinished(relpath) ||
                    serverRows.any { it.relpath == relpath && it.finished })
            ) continue
            byUri[e.uri] = RecentEntry(
                e.uri, e.title, e.timestampMs, positions.get(e.uri),
                relpath = e.relpath, downloaded = e.downloaded,
            )
        }

        val hidden = recents.hidden()
        for (s in serverRows) {
            val uriStr = sync.uriForRelpath(s.relpath) ?: continue
            if (uriStr in hidden) continue
            if (s.finished) {
                // A finish on any client hides the video here too — including
                // a local entry recorded before the finish synced down. A
                // rewatch already in progress locally (position past the
                // resume threshold) keeps its slot.
                val local = byUri[uriStr]
                if (local == null || local.positionMs <= PositionStore.RESUME_MIN_MS) {
                    byUri.remove(uriStr)
                }
                continue
            }
            val onDevice = exists(Uri.parse(uriStr))
            // Continue Watching includes undownloaded catalog videos,
            // marked as such.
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
     * Local recents still worth showing; prunes ghosts from the store.
     * A recent whose file was removed but whose catalog entry remains
     * stays, marked not downloaded, so Continue Watching includes
     * undownloaded videos.
     */
    private fun presentLocal(): List<RecentEntry> {
        val catalog = catalogRelpaths()
        recents.pruneAbsent { uri ->
            exists(Uri.parse(uri)) ||
                (catalog.isNotEmpty() && sync.relpath(uri) in catalog)
        }
        return recents.all().map { e ->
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

    /**
     * The finished rule for a recent entry: this device's finished marker
     * (playback here, or a folder reconcile adopting a newer server doc),
     * the server row's own flag (checked by the caller against the fetched
     * rows), or the watched store for a known relpath whose file is not on
     * this device.
     */
    private fun isFinished(entry: RecentEntry): Boolean =
        positions.isFinished(entry.uri)
            || entry.relpath?.let { remoteWatch.isFinished(it) } == true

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
