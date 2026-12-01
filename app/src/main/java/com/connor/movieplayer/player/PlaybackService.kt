package com.connor.movieplayer.player

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
                attach(audioSessionId)
            }

            override fun onEvents(
                p: androidx.media3.common.Player,
                events: androidx.media3.common.Player.Events
            ) {
                // Player has no audioSessionId; read it off the raw ExoPlayer.
                val sid = exo.audioSessionId
                if (sid != C.AUDIO_SESSION_ID_UNSET && sid != lastSessionId) {
                    lastSessionId = sid
                    attach(sid)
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

    private fun attach(sessionId: Int) {
        try {
            preamp?.release()
            preamp = SessionPreamp(sessionId)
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
 * the primary path — per-session LoudnessEnhancer with a negative target
 * gain grossly over-attenuates on current stacks (a -5 dB dial measured
 * ~-56 dB of real attenuation on an AVD; see
 * apps/android/learnings/preamp-db-standard.md). LE is the fallback below
 * API 28 / when DP won't construct, where only small negative trims are
 * considered safe.
 */
private class SessionPreamp(sessionId: Int) {
    private val dp: DynamicsProcessing?
    private val le: LoudnessEnhancer?

    init {
        var d: DynamicsProcessing? = null
        if (Build.VERSION.SDK_INT >= 28) {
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
        val d = dp
        if (d != null) {
            d.setInputGainAllChannelsTo(db)
            return
        }
        le?.setTargetGain(Preamp.toTargetGain(db))
    }

    fun release() {
        runCatching { dp?.release() }
        runCatching { le?.release() }
    }
}
