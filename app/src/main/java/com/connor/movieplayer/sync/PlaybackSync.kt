package com.connor.movieplayer.sync

import com.connor.movieplayer.App
import com.connor.movieplayer.data.PendingPush
import com.connor.movieplayer.data.PendingSyncStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RemoteWatchStore
import com.connor.movieplayer.data.Relpath
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.data.RemoteWatchStore.Companion.lookupWatched
import com.connor.movieplayer.data.RemoteWatchStore.Companion.normalizeWatchKey
import com.connor.movieplayer.net.NetworkMonitor
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.PlaybackState
import com.connor.movieplayer.net.ServerRecent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates cross-device playback sync via the gateway. Knows whether a given
 * file uri participates in sync (it must live under the configured sync root)
 * and exposes pull / push / pushHistory / flush.
 *
 * Offline-first: while offline, pulls return null instantly (so local playback
 * never blocks on a connect timeout) and pushes are written to [pending] so they
 * survive until [flush] replays them once [network] reports connectivity. All
 * network errors are swallowed by [PlaybackApi]; this layer never throws.
 */
class PlaybackSync(
    private val settings: SettingsStore,
    private val api: PlaybackApi,
    private val pending: PendingSyncStore,
    private val positions: PositionStore,
    private val remoteWatch: RemoteWatchStore,
    private val network: NetworkMonitor,
    /** Resolves the current sync-root tree uri — the folder the user picked
     *  through the picker (the first granted root), i.e. the browse target.
     *  Sourced live so it stays locked to the folder the user browses/plays
     *  from; never persisted, so it can't drift. */
    private val rootProvider: () -> String?,
    /** The app's SD card dir when a card is mounted, else null.
     *  Downloads living there key under the same relpath as the
     *  library-root copy, so their positions sync identically. */
    private val cardRootProvider: () -> String? = { null },
) {
    /** Current connectivity snapshot — safe to read from any thread. */
    val isOnline: Boolean get() = network.online.value

    private val flushMutex = Mutex()

    // Per-relpath dedupe so the first push success/failure per file is logged
    // once, not every PUSH_INTERVAL_MS tick while watching.
    private val loggedPushOk = HashSet<String>()
    private val loggedPushFail = HashSet<String>()

    /** Relative path for [uri] under the sync root, or null if sync is off / uri is outside the root.
     *  A copy living in the app's SD card dir keys under the same relpath. */
    fun relpath(uri: String): String? {
        if (!settings.syncEnabled) return null
        val root = rootProvider() ?: return null
        if (root.isEmpty()) return null
        return Relpath.of(root, uri) ?: cardRootProvider()?.let { Relpath.of(it, uri) }
    }

    fun isActive(uri: String): Boolean = relpath(uri) != null

    /** Sync root tree uri, or null if sync is off / no mirror folder is granted. */
    fun syncRoot(): String? =
        if (!settings.syncEnabled) null else rootProvider()?.takeIf { it.isNotEmpty() }

    /** Resolve a server relpath back to an on-device uri, or null if sync is off.
     *  The sync root copy wins; a copy in the app's SD card dir is the fallback. */
    fun uriForRelpath(relpath: String): String? {
        val root = syncRoot() ?: return null
        return Relpath.uriFor(root, relpath)?.toString()
            ?: cardRootProvider()?.let { Relpath.uriFor(it, relpath)?.toString() }
    }

    suspend fun recent(limit: Int = 50): List<ServerRecent> {
        if (syncRoot() == null) return emptyList()
        if (!isOnline) return emptyList()
        return api.recent(limit)
    }

    /**
     * Server playback state for [uri], or null when sync is off, the file is
     * outside the root, or the device is offline. Offline returns null at once
     * so the player resumes from the locally-saved position without delay.
     */
    suspend fun pull(uri: String): PlaybackState? {
        val rp = relpath(uri) ?: return null
        if (!isOnline) return null
        return api.get(rp)
    }

    /**
     * Folder-open reconcile: adopt each listed file's server state into
     * [positions] when that state is newer than the file's local last-sync
     * record (same newness discipline as [pull]-based player reconcile:
     * isNewerTimestamp over lastSyncUpdatedAt, adoptServer semantics), so the
     * folder list reflects what other clients wrote without opening each
     * file. Pull-only — nothing here ever writes to the server. Best-effort
     * and silent: sync off, offline, or a failed fetch leaves local state
     * untouched and the folder renders exactly as before. Returns the number
     * of files whose state was adopted.
     */
    suspend fun reconcileFolderUris(uris: List<String>): Int {
        if (!settings.syncEnabled) return 0
        if (!isOnline) return 0
        val pairs = uris.mapNotNull { uri -> relpath(uri)?.let { uri to it } }
        if (pairs.isEmpty()) return 0
        val server = api.getMany(pairs.map { it.second })
        if (server.isEmpty()) return 0
        var adopted = 0
        for ((uri, rp) in pairs) {
            val state = server[rp] ?: continue
            if (isNewerTimestamp(state.updatedAt, positions.lastSyncUpdatedAt(uri))) {
                positions.adoptServer(uri, state.finished, state.positionMs)
                adopted++
            }
            // Record what the server had, adopted or not, exactly like the
            // player reconcile: monotonic in updatedAt, so the next reconcile
            // (folder or player) never mistakes this same doc for newer.
            positions.setLastSync(uri, state.positionMs, state.updatedAt)
        }
        App.get().telemetry.event(
            "folder_reconcile",
            mapOf("files" to server.size, "adopted" to adopted)
        )
        return adopted
    }

    /**
     * Watched-state reconcile for catalog entries with no file on this
     * device: fetch the playback docs for [relpaths] (catalog relpaths —
     * the same library-root-relative keying progress sync uses) and record
     * each finished one in [remoteWatch], so rows for videos not on this
     * device — watched on another client, or watched here before the
     * download was removed — render the same watched dim as downloaded
     * rows. Pull-only, like [reconcileFolderUris]: nothing is ever pushed.
     * Best-effort and silent: sync off, offline, or a failed fetch leaves
     * the store untouched. Returns the number of relpaths found watched.
     */
    suspend fun reconcileCatalogRelpaths(relpaths: List<String>): Int {
        if (!settings.syncEnabled) return 0
        if (!isOnline) return 0
        val rps = relpaths.map { normalizeWatchKey(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (rps.isEmpty()) return 0
        val server = api.getMany(rps)
        if (server.isEmpty()) return 0
        val watched = rps.filter { lookupWatched(server, it)?.finished == true }
        if (watched.isNotEmpty()) remoteWatch.markFinished(watched)
        App.get().telemetry.event(
            "catalog_reconcile",
            mapOf("files" to rps.size, "watched" to watched.size)
        )
        return watched.size
    }

    /**
     * Record a position. Local-first: always writes to [pending] so the value
     * is never lost, then — only while online — attempts the immediate put and
     * clears the pending entry on success. While offline the call returns at
     * once and [flush] delivers the position later.
     *
     * Returns the updatedAt the server doc was written with, or null when
     * offline / failed / sync-ineligible. Callers feed it to
     * [PositionStore.setLastSync] so reconcile won't mistake this device's own
     * push for a newer remote position.
     */
    suspend fun push(
        uri: String,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
        finished: Boolean
    ): String? {
        val rp = relpath(uri) ?: return null
        pending.enqueue(
            PendingPush(rp, positionMs, speed, durationMs, settings.deviceName, finished)
        )
        if (!isOnline) return null
        val at = api.put(rp, positionMs, speed, durationMs, settings.deviceName, finished)
        if (at != null) {
            pending.remove(rp)
            // The write landed: the catalog can already trust it as watched,
            // so removing the download right after finishing does not lose
            // the dim while the next reconcile is still pending.
            if (finished) remoteWatch.markFinished(listOf(rp))
            if (loggedPushOk.add(rp)) {
                App.get().telemetry.event("push_ok", mapOf("relpath" to rp))
            }
        } else if (loggedPushFail.add(rp)) {
            App.get().telemetry.event("push_fail", mapOf("relpath" to rp))
        }
        return at
    }

    /** Number of positions queued locally that haven't reached CouchDB yet. */
    fun pendingCount(): Int = pending.all().size

    /**
     * Append a seek/pause/stop snapshot. Best-effort (not queued): the position
     * itself is already durable via [push]; these event snapshots are secondary.
     * Skipped entirely while offline.
     */
    suspend fun pushHistory(uri: String, positionMs: Long, kind: String) {
        val rp = relpath(uri) ?: return
        if (!isOnline) return
        api.postHistory(rp, positionMs, kind, settings.deviceName)
    }

    /**
     * Drain every pending push to CouchDB. Called on app start (when online)
     * and whenever connectivity is regained. Stops on the first failure so a
     * still-down server doesn't burn through the queue; surviving entries stay
     * pending for the next attempt.
     */
    suspend fun flush() {
        if (!settings.syncEnabled) return
        if (!isOnline) return
        flushMutex.withLock {
            val queued = pending.all()
            if (queued.isEmpty()) return@withLock
            var ok = 0
            var failed = 0
            for (p in queued) {
                if (!network.online.value) break
                val at = api.put(
                    p.relpath, p.positionMs, p.speed, p.durationMs, p.device, p.finished
                )
                if (at != null) {
                    pending.remove(p.relpath)
                    if (p.finished) remoteWatch.markFinished(listOf(p.relpath))
                    // Record the flushed state so the next reconcile doesn't
                    // mistake our own write for a newer remote position.
                    uriForRelpath(p.relpath)?.let {
                        positions.setLastSync(it, p.positionMs, at)
                    }
                    ok++
                } else {
                    failed++
                    break
                }
            }
            if (ok > 0 || failed > 0) {
                App.get().telemetry.event(
                    "flush",
                    mapOf("pending" to queued.size, "ok" to ok, "failed" to failed)
                )
            }
        }
    }
}
