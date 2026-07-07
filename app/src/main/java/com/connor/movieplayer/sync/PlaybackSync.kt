package com.connor.movieplayer.sync

import com.connor.movieplayer.data.Relpath
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.PlaybackState
import com.connor.movieplayer.net.ServerRecent

/**
 * Coordinates cross-device playback sync via the gateway. Knows whether a given
 * file uri participates in sync (it must live under the configured sync root)
 * and exposes pull / push / pushHistory. All network errors are swallowed by
 * [PlaybackApi]; this layer never throws.
 */
class PlaybackSync(
    private val settings: SettingsStore,
    private val api: PlaybackApi
) {
    /** Relative path for [uri] under the sync root, or null if sync is off / uri is outside the root. */
    fun relpath(uri: String): String? {
        if (!settings.syncEnabled) return null
        val root = settings.syncRoot ?: return null
        if (root.isEmpty()) return null
        return Relpath.of(root, uri)
    }

    fun isActive(uri: String): Boolean = relpath(uri) != null

    /** Sync root tree uri, or null if sync is off / unconfigured. */
    fun syncRoot(): String? = if (!settings.syncEnabled) null else settings.syncRoot?.takeIf { it.isNotEmpty() }

    /** Resolve a server relpath back to an on-device SAF uri, or null if sync is off. */
    fun uriForRelpath(relpath: String): String? {
        val root = syncRoot() ?: return null
        return Relpath.uriFor(root, relpath)?.toString()
    }

    suspend fun recent(limit: Int = 50): List<ServerRecent> {
        if (syncRoot() == null) return emptyList()
        return api.recent(limit)
    }

    suspend fun pull(uri: String): PlaybackState? {
        val rp = relpath(uri) ?: return null
        return api.get(rp)
    }

    suspend fun push(
        uri: String,
        positionMs: Long,
        speed: Float,
        durationMs: Long,
        finished: Boolean
    ) {
        val rp = relpath(uri) ?: return
        api.put(rp, positionMs, speed, durationMs, settings.deviceName, finished)
    }

    suspend fun pushHistory(uri: String, positionMs: Long, kind: String) {
        val rp = relpath(uri) ?: return
        api.postHistory(rp, positionMs, kind, settings.deviceName)
    }
}
