package com.connor.movieplayer

import android.app.Application
import com.connor.movieplayer.data.LibraryStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentStore
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.player.PlayerConnection
import com.connor.movieplayer.sync.PlaybackSync

class App : Application() {
    lateinit var library: LibraryStore
        private set
    lateinit var positions: PositionStore
        private set
    lateinit var recents: RecentStore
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
        sync = PlaybackSync(settings, PlaybackApi(settings.apiBase))
        player = PlayerConnection(this, positions, recents, sync)
        player.connect()
    }

    companion object {
        private lateinit var instance: App
        fun get(): App = instance
    }
}
