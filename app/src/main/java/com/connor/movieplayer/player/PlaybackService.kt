package com.connor.movieplayer.player

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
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
    private var enhancer: LoudnessEnhancer? = null
    private var appliedGain = Float.NaN
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val player = NoSeekBarPlayer(
            ExoPlayer.Builder(this)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    /* handleAudioFocus = */ true
                )
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(30_000)
                .setSeekForwardIncrementMs(30_000)
                .build()
        )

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
        // LoudnessEnhancer to whatever audio session the player uses and
        // re-apply on every gain change.
        val playerImpl = player
        playerImpl.addListener(object : androidx.media3.common.Player.Listener {
            var lastSessionId = 0
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                attach(audioSessionId)
            }

            override fun onEvents(
                player: androidx.media3.common.Player,
                events: androidx.media3.common.Player.Events
            ) {
                val sid = playerImpl.audioSessionId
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
    }

    private fun attach(sessionId: Int) {
        try {
            enhancer?.release()
            enhancer = LoudnessEnhancer(sessionId).apply { enabled = true }
            appliedGain = Float.NaN
            applyGain()
        } catch (_: RuntimeException) {
            enhancer = null
        }
    }

    private fun applyGain() {
        val target = Preamp.gainDb.value
        val e = enhancer ?: return
        if (target == appliedGain) return
        try {
            e.setTargetGain(Preamp.toTargetGain(target))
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
        enhancer?.release()
        enhancer = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
