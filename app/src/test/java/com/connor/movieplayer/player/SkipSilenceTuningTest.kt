package com.connor.movieplayer.player

import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkipSilenceTuningTest {

    @Test
    fun `shortest pause maps to minimum silence duration`() {
        val p = SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.6f).toProcessorParams()
        assertEquals(600_000L, p.minimumSilenceDurationUs)
    }

    @Test
    fun `kept silence maps to absolute max silence to keep`() {
        val p = SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.6f).toProcessorParams()
        assertEquals(400_000L, p.maxSilenceToKeepDurationUs)
        // Ratio 1.0, so the shortened length reaches the absolute cap
        // for any segment longer than the kept amount.
        assertEquals(1.0f, p.silenceRetentionRatio, 0.0f)
    }

    @Test
    fun `zero kept means zero retention`() {
        val p = SkipSilenceTuning(keptSeconds = 0f, shortestSeconds = 0.5f).toProcessorParams()
        assertEquals(0L, p.maxSilenceToKeepDurationUs)
        assertEquals(0.0f, p.silenceRetentionRatio, 0.0f)
    }

    @Test
    fun `threshold and min volume keep the processor defaults`() {
        val p = SkipSilenceTuning.DEFAULT.toProcessorParams()
        assertEquals(
            SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL,
            p.silenceThresholdLevel,
        )
        assertEquals(
            SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE,
            p.minVolumeToKeepPercentage,
        )
    }

    @Test
    fun `shortest pause floor is a tenth of a second`() {
        val t = SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.0f).coerced()
        assertEquals(0.1f, t.shortestSeconds, 0.0f)
        assertEquals(100_000L, t.toProcessorParams().minimumSilenceDurationUs)
    }

    @Test
    fun `values are coerced into range`() {
        val t = SkipSilenceTuning(keptSeconds = 99f, shortestSeconds = 99f).coerced()
        assertEquals(SkipSilenceTuning.MAX_KEPT_SECONDS, t.keptSeconds, 0.0f)
        assertEquals(SkipSilenceTuning.MAX_SHORTEST_SECONDS, t.shortestSeconds, 0.0f)
        val low = SkipSilenceTuning(keptSeconds = -1f, shortestSeconds = -1f).coerced()
        assertEquals(SkipSilenceTuning.MIN_KEPT_SECONDS, low.keptSeconds, 0.0f)
        assertEquals(SkipSilenceTuning.MIN_SHORTEST_SECONDS, low.shortestSeconds, 0.0f)
    }

    @Test
    fun `presets are ordered gentle balanced aggressive`() {
        val g = SkipSilencePreset.GENTLE.tuning
        val b = SkipSilencePreset.BALANCED.tuning
        val a = SkipSilencePreset.AGGRESSIVE.tuning
        // Gentle keeps the most and needs the longest pause; aggressive
        // keeps the least and sits on the 0.1s floor.
        assert(g.keptSeconds > b.keptSeconds && b.keptSeconds > a.keptSeconds)
        assert(g.shortestSeconds > b.shortestSeconds && b.shortestSeconds > a.shortestSeconds)
        assertEquals(0.1f, a.shortestSeconds, 0.0f)
    }

    @Test
    fun `default is balanced`() {
        assertEquals(SkipSilencePreset.BALANCED.tuning, SkipSilenceTuning.DEFAULT)
        assertEquals(SkipSilencePreset.BALANCED, SkipSilenceTuning.DEFAULT.preset())
    }

    @Test
    fun `each preset matches itself and off preset values are custom`() {
        SkipSilencePreset.entries.forEach { assertEquals(it, it.tuning.preset()) }
        assertNull(SkipSilenceTuning(keptSeconds = 0.41f, shortestSeconds = 0.6f).preset())
        assertNull(SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.61f).preset())
    }

    @Test
    fun `created processor is disabled until enabled`() {
        val proc = SkipSilenceTuning.DEFAULT.createProcessor()
        assertEquals(false, proc.isActive)
        proc.setEnabled(true)
        // Still inactive until configured with a format, but creation
        // with the mapped parameters must not throw.
    }
}
