package com.connor.movieplayer

import android.app.Application
import com.connor.movieplayer.data.FolderCache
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
import com.connor.movieplayer.ui.isSyncShareRoot
import com.connor.movieplayer.ui.treeIdOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var library: LibraryStore
        private set
    lateinit var folderCache: FolderCache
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
        folderCache = FolderCache(this)
        positions = PositionStore(this)
        recents = RecentStore(this)
        settings = SettingsStore(this)
        network = NetworkMonitor(this).also { it.register() }
        // The sync root is auto-derived, never persisted: it's the granted
        // folder that mirrors the video library (/server/phone/sync/vids) — the same
        // folder we browse (defaultBrowseTarget). Resolved live so it stays
        // locked to where the user actually browses/plays, can't drift out of
        // sync with the browse root, and a folder granted mid-session (e.g. on
        // first run) takes effect without a restart.
        val browseRoot: () -> String? = { defaultBrowseTarget(library.roots())?.rootUri }
        sync = PlaybackSync(
            settings,
            PlaybackApi(
                baseProvider = { settings.apiBase },
                credentials = { settings.syncCredentials() },
            ),
            PendingSyncStore(this),
            positions,
            network,
            browseRoot,
        )
        // Offline-first replay: deliver any positions queued while offline as
        // soon as there's a usable network (including right now, if online).
        syncScope.launch {
            network.online.collect { online ->
                if (online) sync.flush()
            }
        }
        telemetry = Telemetry(this) { settings.loggingEnabled }.also {
            val roots = library.roots().map { uri ->
                "uri=$uri | treeId=${treeIdOf(uri)} | syncShareRoot=${isSyncShareRoot(uri)}"
            }
            val root = browseRoot()
            it.event(
                "app_start",
                mapOf(
                    "rootCount" to roots.size,
                    "roots" to roots,
                    "syncEnabled" to settings.syncEnabled,
                    "syncRoot" to (root ?: "null"),
                    "syncRootTreeId" to (root?.let { u -> treeIdOf(u) } ?: "null"),
                    "online" to network.online.value,
                    "pending" to sync.pendingCount(),
                ),
            )
        }
        installCrashHandler()
        recentsRepo = RecentsRepository(this, recents, positions, sync)
        player = PlayerConnection(this, positions, recents, sync)
        player.connect()
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { telemetry.reportCrash(thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private lateinit var instance: App
        fun get(): App = instance
    }
}
