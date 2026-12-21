package com.connor.movieplayer.player

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.connor.movieplayer.App
import com.connor.movieplayer.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var preamp: SessionPreamp? = null
    private var appliedGain = Float.NaN
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // Skip silence tuning: a custom audio sink whose processor
        // chain holds a SilenceSkippingAudioProcessor built from the
        // user's tuning (SkipSilenceTuning.kt), instead of the fixed
        // processor behind ExoPlayer's built-in skipSilenceEnabled.
        val silenceChain = TunableSilenceSkippingChain(
            App.get().settings.skipSilenceTuning.value,
            App.get().settings.skipSilence.value,
        )
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessorChain(silenceChain)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
        }
        val exo = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true
            )
            // Keep decoding (and the partial wakelock with it) while the
            // screen is off — locked-phone playback must not stall on CPU
            // suspend (WAKE_LOCK permission is already in the manifest).
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(30_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        val player = NoSeekBarPlayer(exo)

        // Autoplay advance, service side: the ended -> next-file trigger
        // listens on the raw player here, not on the UI-side
        // MediaController in PlayerConnection. A controller connection
        // is only serviced while the app side is awake; with the screen
        // off / phone locked that path can stall until wake, which is
        // the stall Connor reported (2026-12-01). This listener fires
        // on the player's own state change regardless of the UI.
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) advanceAutoplay(exo)
            }
        })

        val sessionActivity = Intent(this, MainActivity::class.java)
            .apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, sessionActivity,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(pendingIntent)
            .build()

        // Preamp (apps/android/learnings/preamp-db-standard.md): attach a
        // per-session preamp effect (DynamicsProcessing input gain, true
        // dB; LoudnessEnhancer fallback) and re-apply on every gain change.
        player.addListener(object : androidx.media3.common.Player.Listener {
            var lastSessionId = 0
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                attach(audioSessionId, exo)
            }

            override fun onEvents(
                p: androidx.media3.common.Player,
                events: androidx.media3.common.Player.Events
            ) {
                // Player has no audioSessionId; read it off the raw ExoPlayer.
                val sid = exo.audioSessionId
                if (sid != C.AUDIO_SESSION_ID_UNSET && sid != lastSessionId) {
                    lastSessionId = sid
                    attach(sid, exo)
                }
                applyGain()
            }
        })
        scope.launch {
            Preamp.gainDb.collect { applyGain() }
        }
        // Silence skipping, toggled live (same pattern as the podcasts
        // app). Set on the raw ExoPlayer: the session player is a
        // NoSeekBarPlayer wrapper around it. The flag reaches our chain
        // (applySkipSilenceEnabled), which enables the tuned processor.
        exo.skipSilenceEnabled = App.get().settings.skipSilence.value
        scope.launch {
            App.get().settings.skipSilence.collect {
                exo.skipSilenceEnabled = it
            }
        }
        // Tuning changes: record them in the chain. The chain promotes
        // the new processor only when the audio sink next reconfigures
        // (next item or app start), where its position is re-based.
        // Swapping the processor mid-item, or toggling the flag off and
        // on to force it, resets the sink's skipped-frame accounting
        // without re-basing and desyncs audio from video (see
        // TunableSilenceSkippingChain). The first emission is the value
        // the chain was built with, so it needs no retune.
        scope.launch {
            var first = true
            App.get().settings.skipSilenceTuning.collect { tuning ->
                if (first) { first = false; return@collect }
                silenceChain.retune(tuning)
            }
        }
    }

    /**
     * Play the next file in the ended item's folder on [exo] itself.
     * Same semantics as the old controller-side advance (AutoplayNext:
     * same folder, displayed order, videos only for a video, no wrap):
     * no next file means playback simply stays ended. Resume position,
     * per-file preamp, and the recents entry match PlayerConnection.play;
     * playback speed needs no handling, the player keeps its current
     * parameters across the item change (and PlayerConnection reapplies
     * the session speed on the transition when it is connected).
     */
    private fun advanceAutoplay(exo: ExoPlayer) {
        if (!AutoplayNext.shouldAutoAdvance(AutoplayState.enabled.value, isEnded = true)) return
        val endedUri = exo.currentMediaItem?.mediaId?.takeIf { it.isNotEmpty() } ?: return
        scope.launch {
            val next = withContext(Dispatchers.IO) {
                runCatching { AutoplayNext.resolveNext(this@PlaybackService, endedUri) }.getOrNull()
            } ?: return@launch
            if (!AutoplayState.enabled.value) return@launch
            if (!AutoplayNext.shouldApplyAdvance(
                    exo.currentMediaItem?.mediaId, endedUri,
                    exo.playbackState == Player.STATE_ENDED,
                )
            ) return@launch
            val app = App.get()
            // Played out: no resume position, grayed in the browser (the
            // controller side marks it too when its ENDED event is serviced).
            app.positions.markFinished(endedUri)
            Preamp.set(app.positions.getGain(next.uri) ?: app.settings.defaultGainDb)
            val resume = app.positions.get(next.uri)
            val startMs = if (resume > 1000) resume else 0L
            val item = MediaItem.Builder()
                .setMediaId(next.uri)
                .setUri(Uri.parse(next.uri))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(next.name).build())
                .build()
            exo.setMediaItem(item, startMs)
            exo.prepare()
            exo.play()
            app.recents.record(next.uri, next.name)
        }
    }

    private fun attach(sessionId: Int, exo: androidx.media3.exoplayer.ExoPlayer) {
        try {
            preamp?.release()
            preamp = SessionPreamp(sessionId) { exo.volume = it }
            appliedGain = Float.NaN
            applyGain()
        } catch (_: RuntimeException) {
            preamp = null
        }
    }

    private fun applyGain() {
        val target = Preamp.gainDb.value
        val e = preamp ?: return
        if (target == appliedGain) return
        try {
            e.setGainDb(target)
            appliedGain = target
        } catch (_: RuntimeException) {
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        scope.cancel()
        preamp?.release()
        preamp = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}

/**
 * Per-session preamp effect: DynamicsProcessing input gain (true dB) is
 * the primary path and the only path a negative dial may take through an
 * effect — per-session LoudnessEnhancer with a negative target gain
 * grossly over-attenuates on current stacks (a -5 dB dial measured
 * ~-56 dB of real attenuation; the MediaPad report that opened this bug
 * heard exactly that at -1..-10). So wherever DP is unavailable (below
 * API 28, or its constructor failed), negative dials go through the
 * player's volume scalar instead — exact true dB, no effect chain — and
 * the LE carries boosts only, pinned to 0 while the volume path is
 * active (neutralize first: the boost and the scalar must never stack).
 */
private class SessionPreamp(
    sessionId: Int,
    private val setPlayerVolume: (Float) -> Unit,
) {
    private val dp: DynamicsProcessing?
    private val le: LoudnessEnhancer?

    init {
        var d: DynamicsProcessing? = null
        if (Build.VERSION.SDK_INT >= 28 && !Preamp.forceFallbackEffect) {
            d = try {
                DynamicsProcessing(sessionId).apply { enabled = true }
            } catch (_: RuntimeException) {
                null
            }
        }
        dp = d
        le = if (d == null) {
            LoudnessEnhancer(sessionId).apply { enabled = true }
        } else null
    }

    fun setGainDb(db: Float) {
        // dp exists only when the SDK_INT >= 28 check in init passed;
        // lint cannot follow that across functions, so guard inline. The
        // fallback below also covers a DP constructor failure on 28+: the
        // volume scalar is exact everywhere, so a negative dial must
        // never fall through to the per-session LE just because DP was
        // unavailable.
        if (Build.VERSION.SDK_INT >= 28 && !Preamp.forceFallbackEffect) {
            val d = dp
            if (d != null) {
                d.setInputGainAllChannelsTo(db)
                setPlayerVolume(1f)   // heals a stale scalar if DP only
                                      // attached after a fallback leg
                return
            }
        }
        if (db <= 0f) {
            le?.setTargetGain(0)
            setPlayerVolume(Preamp.toPlayerVolume(db))
        } else {
            setPlayerVolume(1f)
            le?.setTargetGain(Preamp.toTargetGain(db))
        }
    }

    fun release() {
        runCatching { dp?.release() }
        runCatching { le?.release() }
    }
}
