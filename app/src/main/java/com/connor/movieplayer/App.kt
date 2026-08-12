package com.connor.movieplayer

import android.app.Application
import com.connor.movieplayer.data.LibraryStore
import com.connor.movieplayer.data.PendingSyncStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentsRepository
import com.connor.movieplayer.data.RecentStore
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.NetworkMonitor
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.Telemetry
import com.connor.movieplayer.player.PlayerConnection
import com.connor.movieplayer.sync.PlaybackSync
import com.connor.movieplayer.ui.defaultBrowseTarget
import com.connor.movieplayer.ui.isMoviesRoot
import com.connor.movieplayer.ui.treeIdOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var library: LibraryStore
        private set
    lateinit var positions: PositionStore
        private set
    lateinit var recents: RecentStore
        private set
    lateinit var recentsRepo: RecentsRepository
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var sync: PlaybackSync
        private set
    lateinit var network: NetworkMonitor
        private set
    lateinit var telemetry: Telemetry
        private set
    lateinit var player: PlayerConnection
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        library = LibraryStore(this)
        positions = PositionStore(this)
        recents = RecentStore(this)
        settings = SettingsStore(this)
        if (settings.syncEnabled && settings.syncRoot == null) {
            pickDefaultSyncRoot(library.roots())?.let { settings.setSyncRoot(it) }
        }
        network = NetworkMonitor(this).also { it.register() }
        sync = PlaybackSync(
            settings,
            PlaybackApi(settings.apiBase),
            PendingSyncStore(this),
            network,
        )
        // Offline-first replay: deliver any positions queued while offline as
        // soon as there's a usable network (including right now, if online).
        syncScope.launch {
            network.online.collect { online ->
                if (online) sync.flush()
            }
        }
        telemetry = Telemetry().also {
            it.ensureDb()
            val roots = library.roots().map { uri ->
                "uri=$uri | treeId=${treeIdOf(uri)} | moviesRoot=${isMoviesRoot(uri)}"
            }
            it.event(
                "app_start",
                mapOf(
                    "rootCount" to roots.size,
                    "roots" to roots,
                    "syncEnabled" to settings.syncEnabled,
                    "syncRoot" to (settings.syncRoot ?: "null"),
                    "syncRootTreeId" to (settings.syncRoot?.let { u -> treeIdOf(u) }
                        ?: "null"),
                    "online" to network.online.value,
                    "pending" to sync.pendingCount(),
                ),
            )
        }
        recentsRepo = RecentsRepository(this, recents, positions, sync)
        player = PlayerConnection(this, positions, recents, sync)
        player.connect()
    }

    companion object {
        private lateinit var instance: App
        fun get(): App = instance

        private fun pickDefaultSyncRoot(roots: List<String>): String? {
            // The sync root must be the granted folder that mirrors /server/videos
            // — the same folder we browse (defaultBrowseTarget). Locking them
            // together prevents the silent relpath-null failure mode where sync
            // points at one granted folder (e.g. sync/movies) while the user
            // browses/plays from another (Movies/vidsync): every relpath nulls
            // and no progress ever reaches CouchDB. The old `contains("movie")`
            // heuristic was order-dependent and picked sync/movies on some
            // builds, persisting a wrong root the fixed pick never re-runs over.
            defaultBrowseTarget(roots)?.rootUri
                ?: roots.firstOrNull { isMoviesRoot(it) }
        }
    }
}
