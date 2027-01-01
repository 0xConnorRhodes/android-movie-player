package com.connor.movieplayer

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import com.connor.movieplayer.data.FolderCache
import com.connor.movieplayer.data.LibraryStore
import com.connor.movieplayer.data.PendingSyncStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentsRepository
import com.connor.movieplayer.data.RecentStore
import com.connor.movieplayer.data.RemoteWatchStore
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.data.StarredFolders
import com.connor.movieplayer.downloads.CatalogApi
import com.connor.movieplayer.downloads.CatalogStore
import com.connor.movieplayer.downloads.DownloadLocation
import com.connor.movieplayer.downloads.DownloadQueue
import com.connor.movieplayer.net.NetworkMonitor
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.TlsStack
import com.connor.movieplayer.net.Telemetry
import com.connor.movieplayer.player.PlayerConnection
import com.connor.movieplayer.sync.PlaybackSync
import com.connor.movieplayer.ui.treeIdOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A settings bundle opened from outside the app (the synced
     *  settings folder, any file manager): MainActivity captures the
     *  VIEW intent here, navigation pushes Settings, and the import
     *  section takes the file with one approval tap, then this clears. */
    val pendingImportUri = mutableStateOf<Uri?>(null)

    lateinit var library: LibraryStore
        private set
    lateinit var folderCache: FolderCache
        private set
    lateinit var positions: PositionStore
        private set
    lateinit var remoteWatch: RemoteWatchStore
        private set
    lateinit var starredFolders: StarredFolders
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
    lateinit var catalogApi: CatalogApi
        private set
    lateinit var catalog: CatalogStore
        private set
    lateinit var downloads: DownloadQueue
        private set

    override fun onCreate() {
        super.onCreate()
        // Conscrypt + bundled roots before anything that can open a
        // connection (Android 7 platform TLS fails current handshakes).
        TlsStack.install(this)
        instance = this
        library = LibraryStore(this)
        folderCache = FolderCache(this)
        positions = PositionStore(this)
        remoteWatch = RemoteWatchStore(this)
        starredFolders = StarredFolders(this)
        recents = RecentStore(this)
        settings = SettingsStore(this)
        network = NetworkMonitor(this).also { it.register() }
        // The sync root is auto-derived, never persisted: it's the first
        // folder the user granted through the picker — the same folder the
        // app browses. Resolved live so it stays locked to where the user
        // actually browses/plays, can't drift out of sync with the browse
        // root, and a folder granted mid-session (e.g. on first run) takes
        // effect without a restart.
        val browseRoot: () -> String? = { library.roots().firstOrNull() }
        // The app's directory on a removable SD card, when one is
        // mounted: the second download location. Resolved live so a
        // card inserted or removed mid-session is honored at once.
        val cardRoot: () -> String? = { DownloadLocation.cardRoot(this) }
        // Every root downloads may live in: the library folder plus
        // the card dir. Existence checks, deletes, listings, and the
        // mirror rule cover all of them.
        val downloadRoots: () -> List<String> = {
            listOfNotNull(browseRoot(), cardRoot()).distinct()
        }
        sync = PlaybackSync(
            settings,
            PlaybackApi(
                baseProvider = { settings.apiBase },
                credentials = { settings.syncCredentials() },
            ),
            PendingSyncStore(this),
            positions,
            remoteWatch,
            network,
            browseRoot,
            cardRootProvider = cardRoot,
        )
        // Telemetry is initialized before the flush collector below is
        // launched: the collector runs on Dispatchers.IO and can reach
        // flush() (and its telemetry call) immediately when the device is
        // already online, which raced this assignment on slow hardware.
        telemetry = Telemetry(this) { settings.loggingEnabled }.also {
            val roots = library.roots().map { uri ->
                "uri=$uri | treeId=${treeIdOf(uri)}"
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
                ) + network.classify().evidence(),
            )
        }
        // Offline-first replay: deliver any positions queued while offline as
        // soon as there's a usable network (including right now, if online).
        syncScope.launch {
            network.online.collect { online ->
                if (online) sync.flush()
            }
        }
        installCrashHandler()
        recentsRepo = RecentsRepository(
            this, recents, positions, sync, remoteWatch,
            catalogRelpaths = {
                catalog.items.value.map { it.relpath }.toSet()
            },
        )
        player = PlayerConnection(this, positions, recents, sync)
        player.connect()
        // Downloads: catalog cache, mirror rule, and the background
        // queue. The catalog refreshes in the background on app open
        // and queued downloads resume where they stopped.
        catalogApi = CatalogApi(config = { settings.catalogConfig() })
        lateinit var queueRef: DownloadQueue
        catalog = CatalogStore(
            this, catalogApi, downloadRoots,
            downloads = { queueRef },
            onLocalChanged = { },
        )
        downloads = DownloadQueue(
            this, catalogApi, settings, network,
            telemetry = telemetry,
            rootProvider = {
                DownloadLocation.choose(
                    settings.sdCardDownloads, cardRoot(), browseRoot()
                )
            },
            allRoots = downloadRoots,
            onLocalChanged = { catalog.bumpLocalRevision() },
        )
        queueRef = downloads
        settings.onConnectionChanged = {
            catalog.clearError()
            catalog.refreshInBackground()
        }
        catalog.refreshInBackground()
        downloads.kick()
        syncScope.launch {
            network.unmetered.collect { unmetered ->
                if (unmetered) downloads.kick()
            }
        }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { telemetry.reportCrash(thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
        initDone.countDown()
    }

    companion object {
        private lateinit var instance: App
        fun get(): App = instance

        /** Set when onCreate has finished wiring the stores. A content
         *  provider call can land on a binder thread BEFORE onCreate is
         *  done (the provider binds during app start), so the ADB import
         *  waits here instead of tripping a lateinit property. */
        private val initDone = java.util.concurrent.CountDownLatch(1)

        /** Blocks until App.onCreate finished (true), or times out
         *  (false) — the caller refuses the import either way. */
        fun awaitInit(timeoutSeconds: Long = 15): Boolean =
            initDone.await(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
    }
}
