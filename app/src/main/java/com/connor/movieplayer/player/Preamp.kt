package com.connor.movieplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared preamp state + the fleet-wide dB→gain conversion.
 *
 * STANDARD (apps/android/learnings/preamp-db-standard.md):
 * per-app preamps attach per-session DynamicsProcessing input gain (true
 * dB) with LoudnessEnhancer fallback; a dB value means the same thing in
 * every app (movie_player, podcasts, audiobook_player, audio_preamp).
 * audio_preamp is the benchmark app; its 0.5 dB step and -50 floor are
 * the slider contract here too (the standard grandfathered the old ±25 dB,
 * the 2026-12 MediaPad over-attenuation report retired that). This app
 * caps boosts at +5 dB, below the fleet contract's +15 ceiling — Connor's
 * 2026-12 call for the movie player; stored gains above +5 clamp on save
 * and on read.
 *
 * Sub-DynamicsProcessing stacks (below API 28, or wherever the DP
 * constructor fails) never feed negative gains to a per-session
 * LoudnessEnhancer: a -5 dB dial measured ~-56 dB of real attenuation
 * there (the 2026-12-20 MediaPad report: -1..-2 "drastic", -5..-10
 * "effectively silent"). Negatives go through [toPlayerVolume] — the
 * player's own volume scalar, exact true dB on every stack — and the LE
 * carries boosts only, pinned to 0 when idle.
 */
object Preamp {
    /** Slider range and step — floor and step from audio_preamp's
     *  slider contract; the +5 boost ceiling is this app's own cap. */
    const val MIN_DB = -50f
    const val MAX_DB = 5f
    const val STEP_DB = 0.5f

    /** E2E lever (same pattern as audio_preamp's force_le): when true,
     *  SessionPreamp skips the DynamicsProcessing attempt so the
     *  fallback path runs on any API — that is the only way to measure
     *  the fallback's behavior on a modern AVD, where DP always
     *  constructs. Set from MainActivity's force_fallback_effect
     *  intent extra; normal launches never touch it. */
    @Volatile
    var forceFallbackEffect: Boolean = false

    private val _gainDb = MutableStateFlow(0f)
    val gainDb: StateFlow<Float> = _gainDb

    fun set(gainDb: Float) {
        _gainDb.value = gainDb
    }

    /** Compose Slider `steps` for the 0.5 dB grid (gaps between stops). */
    fun sliderSteps(): Int = ((MAX_DB - MIN_DB) / STEP_DB).toInt() - 1

    /** True millibels for [android.media.audiofx.LoudnessEnhancer.setTargetGain]
     *  — FEEDS THE LE FALLBACK ONLY (per-session LE with negative targets
     *  over-attenuates grossly; DP takes true dB directly). */
    fun toTargetGain(db: Float): Int = Math.round(db * 1000f)

    /** Amplitude scalar (10^(dB/20)) that applies [db] as true dB through
     *  the player volume — the negative-gain path where no
     *  DynamicsProcessing exists. Positive dials return 1f: boosts go
     *  through the LE, never a >1.0 volume (clipping), and the scalar
     *  must neutralize to exactly unity first so the two paths never
     *  stack. */
    fun toPlayerVolume(db: Float): Float =
        if (db <= 0f) Math.pow(10.0, (db / 20.0).toDouble()).toFloat() else 1f

    /** Pill/readout label: explicit sign, one decimal, no unit — the
     *  callers append "dB". Matches audio_preamp's PreampMath.formatDb
     *  number format. */
    fun formatDb(db: Float): String =
        if (db == 0f) "0.0" else String.format(java.util.Locale.US, "%+.1f", db)
}
