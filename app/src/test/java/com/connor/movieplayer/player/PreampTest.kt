package com.connor.movieplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the fleet preamp conversions at values that die under the
 * historical unit confusions (the audio_preamp v16 100x bug, the
 * audiobook player's value*100 dialect, and the per-session
 * LoudnessEnhancer negatives that grossly over-attenuated on the
 * MediaPad — see apps/android/learnings/preamp-db-standard.md).
 *
 * audio_preamp (PreampMath) is the benchmark: 1 slider unit = 1 true dB,
 * slider -50..+5 in 0.5 dB steps (the boost cap is this app's, below the
 * fleet contract's +15), millibels only ever enter the LE.
 */
class PreampTest {

    @Test
    fun `slider floor and step match the audio_preamp benchmark, boosts cap at +5`() {
        assertEquals(-50f, Preamp.MIN_DB, 0f)
        assertEquals(5f, Preamp.MAX_DB, 0f)
        assertEquals(0.5f, Preamp.STEP_DB, 0f)
        // 55 dB span / 0.5 dB steps -> 110 stops -> 109 gaps between them
        assertEquals(109, Preamp.sliderSteps())
    }

    @Test
    fun `millibel conversion is true millibels, rounded like audio_preamp`() {
        // (db * 1000).toInt() truncation vs Math.round differs on halves
        // and below-zero fractions; audio_preamp uses Math.round.
        assertEquals(-500, Preamp.toTargetGain(-0.5f))
        assertEquals(-2000, Preamp.toTargetGain(-2f))
        assertEquals(-5000, Preamp.toTargetGain(-5f))
        assertEquals(-15000, Preamp.toTargetGain(-15f))
        assertEquals(0, Preamp.toTargetGain(0f))
        assertEquals(500, Preamp.toTargetGain(0.5f))
        assertEquals(7841, Preamp.toTargetGain(7.8414f))
        assertEquals(1, Preamp.toTargetGain(0.0005f))
    }

    @Test
    fun `player-volume scalar applies true dB attenuation`() {
        val eps = 1e-3f
        assertEquals(1f, Preamp.toPlayerVolume(0f), eps)
        assertEquals(0.891f, Preamp.toPlayerVolume(-1f), eps)
        assertEquals(0.794f, Preamp.toPlayerVolume(-2f), eps)
        assertEquals(0.562f, Preamp.toPlayerVolume(-5f), eps)
        assertEquals(0.316f, Preamp.toPlayerVolume(-10f), eps)
        assertEquals(0.003f, Preamp.toPlayerVolume(-50f), eps)
    }

    @Test
    fun `player-volume scalar never boosts - boosts belong to the LE`() {
        assertEquals(1f, Preamp.toPlayerVolume(0.5f), 0f)
        assertEquals(1f, Preamp.toPlayerVolume(15f), 0f)
    }

    @Test
    fun `volume scalar and millibels agree on the same dial`() {
        // -5 dB must read -5.00 dB whichever sub-DP path carries it.
        val dial = -5f
        val byVolume = 20 * Math.log10(Preamp.toPlayerVolume(dial).toDouble())
        val byLe = Preamp.toTargetGain(dial) / 1000.0
        assertTrue(Math.abs(byVolume - byLe) < 0.01)
    }

    @Test
    fun `readout format is signed one-decimal, zero unsigned`() {
        assertEquals("0.0", Preamp.formatDb(0f))
        assertEquals("+0.5", Preamp.formatDb(0.5f))
        assertEquals("-1.5", Preamp.formatDb(-1.5f))
        assertEquals("-50.0", Preamp.formatDb(Preamp.MIN_DB))
        assertEquals("+5.0", Preamp.formatDb(Preamp.MAX_DB))
    }
}
