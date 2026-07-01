package com.connor.movieplayer.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class PlayerConnection(
    private val app: Context,
    val positions: PositionStore,
    private val recents: RecentStore
) {
    val controller: StateFlow<MediaController?> get() = _controller
    private val _controller = MutableStateFlow<MediaController?>(null)

    private var pendingPlay: Pair<String, String>? = null
    private var saveJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun connect() {
        if (_controller.value != null) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                c.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) {
                            currentItemUri()?.let { positions.clear(it) }
                        }
                        saveCurrent()
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) = saveCurrent()

                    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) =
                        saveCurrent()
                })
                _controller.value = c
                startSaving()
                pendingPlay?.let { (uri, title) ->
                    pendingPlay = null
                    play(uri, title)
                } ?: run {
                    // Cold start with nothing queued: auto-resume the last-played
                    // file so the player screen has content. Don't autoplay — the
                    // user just opened the app, let them hit play.
                    if (c.currentMediaItem == null) {
                        recents.last()?.let { r -> play(r.uri, r.title, autoplay = false) }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to connect MediaController", e)
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun currentItemUri(): String? =
        _controller.value?.currentMediaItem?.mediaId?.takeIf { it.isNotEmpty() }

    fun play(uri: String, title: String, autoplay: Boolean = true) {
        val c = _controller.value
        if (c == null) {
            pendingPlay = uri to title
            return
        }
        val resume = positions.get(uri)
        val startMs = if (resume > 1000) resume else 0L
        val savedSpeed = positions.getSpeed(uri)
        val item = MediaItem.Builder()
            .setMediaId(uri)
            .setUri(Uri.parse(uri))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
        // Bundle the start position into the media item. On a cold start the
        // MediaController reconnects to a freshly created service player; issuing a
        // separate seekTo() in that window can be dropped during the session
        // handshake, so playback resumed from 0. setMediaItem(item, startMs) is
        // applied atomically and survives the reconnect race.
        c.setMediaItem(item, startMs)
        c.prepare()
        // Restore this file's saved playback speed (persists across app restarts).
        c.playbackParameters = PlaybackParameters(savedSpeed)
        if (autoplay) c.play()
        recents.record(uri, title)
        saveCurrent()
    }

    fun setSpeed(speed: Float) {
        _controller.value?.playbackParameters = PlaybackParameters(speed)
    }

    fun stop() {
        _controller.value?.run {
            saveCurrent()
            stop()
        }
    }

    private fun startSaving() {
        saveJob?.cancel()
        saveJob = scope.launch {
            while (true) {
                delay(SAVE_INTERVAL_MS)
                saveCurrent()
            }
        }
    }

    private fun saveCurrent() {
        val c = _controller.value ?: return
        val uri = c.currentMediaItem?.mediaId ?: return
        if (uri.isEmpty()) return
        positions.set(uri, c.currentPosition)
        positions.setSpeed(uri, c.playbackParameters.speed)
    }

    companion object {
        private const val TAG = "PlayerConnection"
        private const val SAVE_INTERVAL_MS = 5000L
    }
}
