package com.connor.movieplayer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.connor.movieplayer.sync.PlaybackSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Builds the Recents list shown on the home tab: locally-played files merged
 * with files recently watched on any device (pulled from the server), keeping
 * only server entries that also exist on this device's sync root. Most-recent
 * first.
 */
class RecentsRepository(
    private val context: Context,
    private val recents: RecentStore,
    private val positions: PositionStore,
    private val sync: PlaybackSync,
    /** Catalog relpaths, for Continue Watching in selective-
     *  downloads mode. Empty when the setting is off. */
    private val catalogRelpaths: () -> Set<String> = { emptySet() },
) {
    /** Fast local-only load — no network. For showing cached data immediately. */
    suspend fun loadLocal(): List<RecentEntry> = withContext(Dispatchers.IO) {
        presentLocal().map { e ->
            RecentEntry(e.uri, e.title, e.timestampMs, positions.get(e.uri))
        }
    }

    suspend fun load(): List<RecentEntry> = withContext(Dispatchers.IO) {
        val byUri = LinkedHashMap<String, RecentEntry>()
        for (e in presentLocal()) {
            byUri[e.uri] = RecentEntry(e.uri, e.title, e.timestampMs, positions.get(e.uri))
        }

        val hidden = recents.hidden()
        for (s in sync.recent()) {
            val uriStr = sync.uriForRelpath(s.relpath) ?: continue
            if (uriStr in hidden) continue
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

    /** Local recents whose files still exist on device; prunes ghosts from the store. */
    private fun presentLocal(): List<RecentEntry> {
        recents.pruneAbsent { uri -> exists(Uri.parse(uri)) }
        return recents.all()
    }

    private fun exists(uri: Uri): Boolean = try {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null, null, null
        )?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) {
        false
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
