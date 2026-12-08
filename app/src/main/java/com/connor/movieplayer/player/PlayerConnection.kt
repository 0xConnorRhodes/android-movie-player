package com.connor.movieplayer.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.connor.movieplayer.App
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RecentStore
import com.connor.movieplayer.sync.PlaybackSync
import com.connor.movieplayer.sync.isNewerTimestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlayerConnection(
    private val app: Context,
    val positions: PositionStore,
    private val recents: RecentStore,
    private val sync: PlaybackSync
) {
    val controller: StateFlow<MediaController?> get() = _controller
    private val _controller = MutableStateFlow<MediaController?>(null)

    // Autoplay next video in the folder. The flag itself lives in
    // AutoplayState (shared with PlaybackService, which performs the
    // natural-end advance on its own player). Session state only: off
    // on cold start, never persisted, stays as the user left it across
    // videos until toggled again.
    val autoplayNext: StateFlow<Boolean> = AutoplayState.enabled

    fun setAutoplayNext(on: Boolean) {
        val wasOn = AutoplayState.enabled.value
        AutoplayState.enabled.value = on
        // Toggling on while stopped in the ended state resumes the
        // chain at once: play the next video after the ended one.
        // advanceToNextInFolder re-checks the ended state after its
        // folder listing, and does nothing when there is no next video
        // (last in folder). Any other toggle only arms/disarms autoplay.
        val ended = _controller.value?.playbackState == Player.STATE_ENDED
        if (!AutoplayNext.shouldAdvanceOnToggle(wasOn, on, ended)) return
        val endedUri = currentItemUri() ?: return
        advanceToNextInFolder(endedUri)
    }

    // Speed currently in effect for this session, learned from every
    // playbackParameters change the player reports (UI sliders and
    // gestures write to the controller directly, so the listener is
    // the one place that sees them all). Null until the first item
    // applies a speed; play() seeds it from that item's per-file saved
    // speed and carries it to every later item (see PlaybackSpeed).
    private var sessionSpeed: Float? = null

    private var pendingPlay: Pair<String, String>? = null
    private var saveJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Wall-clock (elapsedRealtime) of the last server push, for debouncing.
    private var lastPushAt = 0L

    // uri whose server state is currently being reconciled. Pushes are
    // suppressed meanwhile so a stale local position (e.g. 0 right after open)
    // can't clobber a newer server position before the seek lands.
    private var reconcilingUri: String? = null

    // Server seek deferred until the player reaches STATE_READY. A seekTo()
    // issued before READY is dropped when the player resets to the media
    // item's bundled start position on reaching READY.
    private var pendingServerSeekMs: Long? = null

    // Wall clock (elapsedRealtime) of the last reconcile start. Gates
    // resume-time pulls so the load-time reconcile (in play) and the play
    // that immediately follows it don't double-pull, while still catching a
    // remote position written by another device while this player sat
    // paused. Mirrors the audiobook player's RECONCILE_MIN_INTERVAL.
    private var lastReconcileAt = 0L

    fun connect() {
        if (_controller.value != null) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                c.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            pendingServerSeekMs?.let { target ->
                                pendingServerSeekMs = null
                                _controller.value?.seekInCurrentItem(target)
                            }
                            // A new item reaching READY must be playing
                            // at the session speed, whatever reset the
                            // item load performed on the player.
                            reapplySessionSpeed()
                        }
                        if (playbackState == Player.STATE_ENDED) {
                            // Only natural completion lands here: STATE_ENDED
                            // is the player reaching the end on its own.
                            // Backing out, pausing, or stop() never sets it.
                            // Bookkeeping only: the advance itself is done
                            // by PlaybackService on its own player, so it
                            // fires with the screen off even if this
                            // controller connection is not being serviced.
                            currentItemUri()?.let { pushNow(finished = true) }
                        }
                        saveCurrent()
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            // Pressing play on a still-loaded finished
                            // item is a rewatch, same as play(): lift the
                            // marker so this session's progress can save.
                            currentItemUri()?.let {
                                if (positions.isFinished(it)) positions.clearFinished(it)
                            }
                        }
                        saveCurrent()
                        if (isPlaying) {
                            // Progress made on another device (e.g. mpv on the
                            // laptop) while this player sat paused only shows
                            // up if we re-pull when playback restarts — the
                            // load-time reconcile alone misses it.
                            reconcileBeforeResume()
                        } else {
                            val c0 = _controller.value ?: return
                            // STATE_ENDED is handled above; avoid a double push.
                            if (c0.playbackState == Player.STATE_ENDED) return
                            pushNow(finished = false)
                        }
                    }

                    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                        sessionSpeed = playbackParameters.speed
                        saveCurrent()
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        // Any new item, however it was reached, gets the
                        // session speed reapplied and its own per-file
                        // preamp gain (the dB audit: gain is per-file by
                        // design, and play() already sets it; reapplying
                        // here keeps the effect and the UI, which is
                        // keyed by uri, in agreement on every path).
                        reapplySessionSpeed()
                        mediaItem?.mediaId?.takeIf { it.isNotEmpty() }?.let { uri ->
                            Preamp.set(positions.getGain(uri) ?: App.get().settings.defaultGainDb)
                        }
                    }
                })
                _controller.value = c
                startSaving()
                pendingPlay?.let { (uri, title) ->
                    pendingPlay = null
                    play(uri, title)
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
        // Diagnostic: capture whether this played file participates in sync.
        // The resolved relpath (or null) is the key signal — a null relpath
        // means the file lives outside the configured sync root, so no push
        // ever happens and CouchDB never learns about it.
        runCatching {
            val a = App.get()
            a.telemetry.event(
                "play",
                mapOf(
                    "uri" to uri,
                    "isActive" to sync.isActive(uri),
                    "relpath" to (sync.relpath(uri) ?: "null"),
                    "syncEnabled" to a.settings.syncEnabled,
                    "syncRoot" to (sync.syncRoot() ?: "null"),
                    "online" to sync.isOnline
                )
            )
        }
        val resume = positions.get(uri)
        // A fresh play of a finished video is a rewatch: lift the marker
        // now, because the savers below skip finished videos (that skip
        // is what stops a stale session resurrecting a marked-played
        // video), and this session's progress must be allowed to save.
        if (positions.isFinished(uri)) positions.clearFinished(uri)
        val startMs = if (resume > 1000) resume else 0L
        // Session speed wins over this file's saved speed: a speed set
        // on the previous video stays in effect across an autoplay
        // advance, a manual next, or a playlist tap. The per-file value
        // only seeds a session that has not applied a speed yet.
        val targetSpeed = PlaybackSpeed.forNewItem(sessionSpeed, positions.getSpeed(uri))
        sessionSpeed = targetSpeed
        // Preamp: this file's override or the app default (true dB).
        Preamp.set(positions.getGain(uri) ?: App.get().settings.defaultGainDb)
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
        // Apply the session speed (see above).
        c.playbackParameters = PlaybackParameters(targetSpeed)
        if (autoplay) c.play()
        recents.record(uri, title)
        // Suppress pushes until the server reconcile resolves, so opening a
        // file doesn't overwrite its server position with a stale local 0.
        // Skipped entirely while offline: there's nothing to reconcile and the
        // local position above already resumes playback.
        pendingServerSeekMs = null
        if (sync.isActive(uri) && sync.isOnline) {
            reconcilingUri = uri
            lastReconcileAt = SystemClock.elapsedRealtime()
            saveCurrent()
            reconcileWithServer(c, uri)
        } else {
            reconcilingUri = null
            saveCurrent()
        }
    }

    /**
     * Re-pull the server position when playback (re)starts after the
     * load-time reconcile went stale — e.g. the user watched in mpv on the
     * laptop and comes back to this app with the file still loaded, then
     * presses play. Suppressed within RESUME_RECONCILE_MIN_MS of the last
     * reconcile; also skipped while a reconcile is in flight via
     * [reconcilingUri]. The pending pull suppresses pushes meanwhile
     * (same as in play) so the stale local position can't clobber the newer
     * remote one while the pull is in flight.
     */
    private fun reconcileBeforeResume() {
        val c = _controller.value ?: return
        val uri = c.currentMediaItem?.mediaId?.takeIf { it.isNotEmpty() } ?: return
        if (!sync.isActive(uri) || !sync.isOnline) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastReconcileAt < RESUME_RECONCILE_MIN_MS) return
        if (reconcilingUri == uri) return
        lastReconcileAt = now
        reconcilingUri = uri
        reconcileWithServer(c, uri)
    }

    private fun reconcileWithServer(c: MediaController, uri: String) {
        if (!sync.isActive(uri) || !sync.isOnline) return
        scope.launch {
            try {
                val server = sync.pull(uri)
                if (server == null) {
                    Log.i(TAG, "reconcile: no server state for $uri")
                    return@launch
                }
                positions.setServerHistory(uri, server.snapshots)
                val lastAt = positions.lastSyncUpdatedAt(uri)
                val serverNewer = isNewerTimestamp(server.updatedAt, lastAt)
                Log.i(
                    TAG,
                    "reconcile $uri: pos=${server.positionMs}ms finished=${server.finished} " +
                        "updatedAt=${server.updatedAt} lastSync=$lastAt serverNewer=$serverNewer"
                )
                if (serverNewer) {
                    val ctrl = _controller.value
                    if (ctrl == null || ctrl.currentMediaItem?.mediaId != uri) {
                        Log.i(TAG, "reconcile: controller moved on; skip")
                        return@launch
                    }
                    // Local state first, so the row is right even while the
                    // seek below waits for READY.
                    when (val seekTo = positions.adoptServer(uri, server.finished, server.positionMs)) {
                        null -> Unit
                        0L -> {
                            ctrl.seekInCurrentItem(0)
                            Log.i(TAG, "reconcile: finished -> seekTo(0)")
                        }
                        else -> {
                            // Apply the server position only once the player is
                            // STATE_READY. A seekTo() issued earlier is discarded
                            // when the player resets to the media item's start
                            // position upon reaching READY.
                            if (ctrl.playbackState == Player.STATE_READY) {
                                ctrl.seekInCurrentItem(seekTo)
                                Log.i(TAG, "reconcile: seekTo($seekTo) (READY)")
                            } else {
                                pendingServerSeekMs = seekTo
                                Log.i(
                                    TAG,
                                    "reconcile: pending seek $seekTo (state=${ctrl.playbackState})"
                                )
                            }
                            if (server.speed > 0f) {
                                ctrl.playbackParameters = PlaybackParameters(server.speed)
                                sessionSpeed = server.speed
                                positions.setSpeed(uri, server.speed)
                            }
                        }
                    }
                }
                positions.setLastSync(uri, server.positionMs, server.updatedAt)
            } finally {
                if (reconcilingUri == uri) reconcilingUri = null
            }
        }
    }

    /**
     * Autoplay advance for the toggle-on-while-ended case (the
     * natural-completion advance lives in PlaybackService): list its
     * folder (IO) and play the next video the same way a tap in the
     * folder would (play() handles resume, speed, recents, sync). No
     * next video (last in folder, single-item folder, unresolvable
     * folder) means playback simply stops. The guard re-checks that
     * the player is still sitting ended on [endedUri], so a user who
     * started something else while the listing ran is not overridden.
     */
    private fun advanceToNextInFolder(endedUri: String) {
        scope.launch {
            val next = withContext(Dispatchers.IO) {
                runCatching { AutoplayNext.resolveNext(app, endedUri) }.getOrNull()
            } ?: return@launch
            val c = _controller.value ?: return@launch
            if (c.currentMediaItem?.mediaId != endedUri) return@launch
            if (c.playbackState != Player.STATE_ENDED) return@launch
            play(next.uri, next.name)
        }
    }

    /** Called by the seek bar after the user finishes a scrub. */
    fun seekedTo(target: Long) {
        val c = _controller.value ?: return
        val uri = c.currentMediaItem?.mediaId ?: return
        if (uri.isEmpty()) return
        positions.addSeek(uri, target)
        if (sync.isActive(uri)) {
            scope.launch { sync.pushHistory(uri, target, "seek") }
            pushNow(finished = false)
        }
    }

    fun setSpeed(speed: Float) {
        sessionSpeed = speed
        _controller.value?.playbackParameters = PlaybackParameters(speed)
    }

    /** Reapply [sessionSpeed] to the controller when it has drifted
     *  (a new media item load resets the player's parameters). No-op
     *  before the first item has applied a speed, and when the player
     *  already reports the session speed. */
    private fun reapplySessionSpeed() {
        val s = sessionSpeed ?: return
        val c = _controller.value ?: return
        if (c.playbackParameters.speed != s) {
            c.playbackParameters = PlaybackParameters(s)
        }
    }

    fun stop() {
        _controller.value?.run {
            pushNow(finished = false)
            stop()
        }
    }

    /**
     * PiP dismissal handoff: the video window is gone, but playback
     * continues audio-only in PlaybackService, whose media notification
     * carries the controls — the same background path locked-phone
     * playback already uses. Keeps [stop]'s position bookkeeping (the
     * dismissal must not lose the seconds watched up to it) without
     * stopping the service player.
     */
    fun continueInBackground() {
        pushNow(finished = false)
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
        // An ended player reports the duration as its position. Saved, that
        // read as "Resume at <end>" on finished videos (the old bug), so
        // the finished marker pushNow writes is the whole state here.
        if (c.playbackState == Player.STATE_ENDED) return
        // A finished video has no position to save. Without this guard
        // this tick (and pushNow on pause) rewrote the frozen position
        // of a video the user had marked played from a row menu while
        // it sat paused in the mini player: set() stored the position
        // again and lifted the finished marker, so the row kept its
        // "Resume at" hint (or flickered back to unplayed entirely).
        if (positions.isFinished(uri)) return
        val pos = c.currentPosition.coerceAtLeast(0L)
        val speed = c.playbackParameters.speed
        val dur = c.duration.coerceAtLeast(0L)
        // Debounced server push: no more often than PUSH_INTERVAL_MS, only
        // while actually playing (a paused player must not keep republishing
        // its frozen position — each write gets a fresh updatedAt, which both
        // clobbers a newer server position written by another device and
        // masks it from the next reconcile), not while a reconcile is in
        // flight (avoids clobbering a newer server position with a stale
        // local one right after open). Pause/stop/seek transitions still
        // push immediately via pushNow.
        val now = SystemClock.elapsedRealtime()
        val shouldPush = c.isPlaying && sync.isActive(uri) &&
            reconcilingUri != uri && now - lastPushAt > PUSH_INTERVAL_MS
        if (shouldPush) lastPushAt = now
        scope.launch(Dispatchers.IO) {
            positions.set(uri, pos, dur)
            positions.setSpeed(uri, speed)
            if (!shouldPush) return@launch
            val at = sync.push(uri, pos, speed, dur, finished = false)
            if (at != null) {
                // Record the state we just wrote so the next reconcile doesn't
                // mistake our own push for a newer remote position and seek
                // back to it (this is how an offline session's progress used
                // to get clobbered on the next play).
                positions.setLastSync(uri, pos, at)
            }
        }
    }

    /** Immediate push of the current position + a restorable history point. */
    fun pushNow(finished: Boolean) {
        val c = _controller.value ?: return
        val uri = c.currentMediaItem?.mediaId ?: return
        if (uri.isEmpty()) return
        val pos = c.currentPosition.coerceAtLeast(0L)
        val speed = c.playbackParameters.speed
        val dur = c.duration.coerceAtLeast(0L)
        // Ended: the position is the duration, not a resume point.
        val ended = c.playbackState == Player.STATE_ENDED
        val active = sync.isActive(uri)
        val reconciling = reconcilingUri == uri
        if (active && !reconciling) lastPushAt = SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.IO) {
            if (finished || ended) {
                positions.markFinished(uri)
            } else if (positions.isFinished(uri)) {
                // Stale push for a video marked played since this session
                // loaded it: writing the frozen position back would lift
                // the finished marker locally and un-finish it on the
                // server. The mark stands; nothing is pushed.
                return@launch
            } else {
                positions.set(uri, pos, dur)
            }
            positions.setSpeed(uri, speed)
            if (!active || reconciling) return@launch
            val at = sync.push(uri, pos, speed, dur, finished)
            if (at != null) positions.setLastSync(uri, pos, at)
            val kind = if (finished) "stop" else "pause"
            if (pos > 1000 || finished) sync.pushHistory(uri, pos, kind)
        }
    }

    companion object {
        private const val TAG = "PlayerConnection"
        private const val SAVE_INTERVAL_MS = 5000L
        private const val PUSH_INTERVAL_MS = 30_000L
        private const val RESUME_RECONCILE_MIN_MS = 5_000L
    }
}
