package com.connor.movieplayer

import android.app.Application
import com.connor.movieplayer.data.LibraryStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentsRepository
import com.connor.movieplayer.data.RecentStore
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.Telemetry
import com.connor.movieplayer.player.PlayerConnection
import com.connor.movieplayer.sync.PlaybackSync
import com.connor.movieplayer.ui.isMoviesRoot
import com.connor.movieplayer.ui.treeIdOf

class App : Application() {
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
        sync = PlaybackSync(settings, PlaybackApi(settings.apiBase))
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
            // Prefer the primary Movies root (primary:Movies) by full tree id
            // so a folder like sync/movies isn't picked by its last segment.
            return roots.firstOrNull { isMoviesRoot(it) }
                ?: roots.firstOrNull {
                    treeIdOf(it).contains("movie", ignoreCase = true)
                }
        }
    }
}
