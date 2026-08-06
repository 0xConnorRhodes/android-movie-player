package com.connor.movieplayer

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import com.connor.movieplayer.data.LibraryStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentsRepository
import com.connor.movieplayer.data.RecentStore
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.player.PlayerConnection
import com.connor.movieplayer.sync.PlaybackSync
import com.connor.movieplayer.ui.isMoviesRoot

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

        private fun treeIdOf(uri: String): String =
            runCatching {
                DocumentsContract.getTreeDocumentId(Uri.parse(uri))
            }.getOrDefault("")
    }
}
