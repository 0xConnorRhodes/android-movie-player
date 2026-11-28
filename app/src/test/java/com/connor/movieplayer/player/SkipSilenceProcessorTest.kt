package com.connor.movieplayer.player

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Feeds synthetic PCM (tone, 12s of digital silence, tone) through the
 * processor each preset builds and measures how much silence survives.
 * This is the deterministic check behind the e2e comparison, which can
 * only sample the player position coarsely on an emulator.
 */
@RunWith(RobolectricTestRunner::class)
class SkipSilenceProcessorTest {

    private fun feedAndMeasure(tuning: SkipSilenceTuning): Long {
        val sampleRate = 48_000
        val channels = 2
        val bytesPerFrame = channels * 2
        val proc: SilenceSkippingAudioProcessor = tuning.createProcessor()
        proc.setEnabled(true)
        val format = AudioProcessor.AudioFormat(sampleRate, channels, androidx.media3.common.C.ENCODING_PCM_16BIT)
        proc.configure(format)
        proc.flush()

        fun pcm(seconds: Double, amplitude: Int): ByteBuffer {
            val frames = (sampleRate * seconds).toInt()
            val buf = ByteBuffer.allocate(frames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
            for (f in 0 until frames) {
                for (c in 0 until channels) {
                    buf.putShort(amplitude.toShort())
                }
            }
            buf.flip()
            return buf
        }

        var outFrames = 0L
        fun drain() {
            while (true) {
                val out = proc.getOutput()
                if (!out.hasRemaining()) break
                outFrames += out.remaining() / bytesPerFrame
                out.position(out.limit())
            }
        }
        // 1s tone, 12s silence, 1s tone, in 0.25s chunks.
        val chunks = mutableListOf<ByteBuffer>()
        repeat(4) { chunks += pcm(0.25, 8000) }
        repeat(48) { chunks += pcm(0.25, 0) }
        repeat(4) { chunks += pcm(0.25, 8000) }
        for (chunk in chunks) {
            while (chunk.hasRemaining()) {
                proc.queueInput(chunk)
                drain()
            }
        }
        proc.queueEndOfStream()
        drain()
        check(proc.isEnded())
        return outFrames
    }

    @Test
    fun `aggressive keeps far less silence than gentle`() {
        val totalFrames = 14.0 * 48_000 // 1 + 12 + 1 seconds
        val gentle = feedAndMeasure(SkipSilencePreset.GENTLE.tuning)
        val aggressive = feedAndMeasure(SkipSilencePreset.AGGRESSIVE.tuning)
        val gentleKept = (gentle / 48_000.0) - 2.0
        val aggressiveKept = (aggressive / 48_000.0) - 2.0
        println("gentle kept ${gentleKept}s, aggressive kept ${aggressiveKept}s of 12s silence")
        assertTrue("gentle should keep about 1.5s (was ${gentleKept}s)", gentleKept in 1.0..2.0)
        assertTrue("aggressive should keep almost nothing (was ${aggressiveKept}s)", aggressiveKept in 0.0..0.5)
        assertTrue(
            "aggressive must skip at least 1s more than gentle",
            gentle - aggressive >= 48_000,
        )
        assertTrue("both must skip most of the silence", gentle < totalFrames)
    }
}
