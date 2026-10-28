package com.connor.movieplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared preamp state + the fleet-wide dB→gain conversion.
 *
 * STANDARD (apps/android/learnings/preamp-db-standard.md):
 * LoudnessEnhancer.setTargetGain takes true millibels; a dB value means the
 * same thing in every app (movie_player, podcasts2, audiobook_player,
 * audio_preamp). Range -25..+25 dB, per-file override over the app default.
 */
object Preamp {
    private val _gainDb = MutableStateFlow(0f)
    val gainDb: StateFlow<Float> = _gainDb

    fun set(gainDb: Float) {
        _gainDb.value = gainDb
    }

    /** True millibels for [android.media.audiofx.LoudnessEnhancer.setTargetGain]. */
    fun toTargetGain(db: Float): Int = (db * 1000).toInt()
}
