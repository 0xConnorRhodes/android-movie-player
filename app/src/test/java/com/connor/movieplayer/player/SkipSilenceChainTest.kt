package com.connor.movieplayer.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Regression test for the skip-silence A/V desync.
 *
 * DefaultAudioSink computes the media position as the AudioTrack
 * position plus the chain's skipped-frame count, and the video
 * renderer syncs to that position. The count may only reset when the
 * sink reconfigures and re-bases its position. The v122 chain swapped
 * in a fresh processor on every retune, resetting the count to 0
 * mid-stream: the reported position fell back by all the silence
 * skipped so far while the track kept playing, so audio ran ahead of
 * video by that amount.
 */
@RunWith(RobolectricTestRunner::class)
class SkipSilenceChainTest {

    private val sampleRate = 48_000
    private val channels = 2
    private val bytesPerFrame = channels * 2

    private fun pcm(seconds: Double, amplitude: Int): ByteBuffer {
        val frames = (sampleRate * seconds).toInt()
        val buf = ByteBuffer.allocate(frames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            for (c in 0 until channels) buf.putShort(amplitude.toShort())
        }
        buf.flip()
        return buf
    }

    /** Feed 1s tone, 12s silence, 1s tone through the chain's silence processor. */
    private fun feed(chain: TunableSilenceSkippingChain) {
        val proc = chain.getAudioProcessors()
            .filterIsInstance<SilenceSkippingAudioProcessor>().single()
        proc.configure(AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
        proc.flush()
        val chunks = mutableListOf<ByteBuffer>()
        repeat(4) { chunks += pcm(0.25, 8000) }
        repeat(48) { chunks += pcm(0.25, 0) }
        repeat(4) { chunks += pcm(0.25, 8000) }
        for (chunk in chunks) {
            while (chunk.hasRemaining()) {
                proc.queueInput(chunk)
                while (true) {
                    val out = proc.getOutput()
                    if (!out.hasRemaining()) break
                    out.position(out.limit())
                }
            }
        }
        proc.queueEndOfStream()
    }

    @Test
    fun `retune does not reset the skipped frame count mid-stream`() {
        val chain = TunableSilenceSkippingChain(SkipSilencePreset.AGGRESSIVE.tuning, enabled = true)
        feed(chain)
        val skipped = chain.getSkippedOutputFrameCount()
        assertTrue("silence should have been skipped (skipped=$skipped)", skipped > sampleRate * 5)

        chain.retune(SkipSilencePreset.GENTLE.tuning)

        assertEquals(
            "retune must not reset the skipped count the sink adds to the track position",
            skipped, chain.getSkippedOutputFrameCount(),
        )
    }

    @Test
    fun `retune keeps the same processor until the sink reconfigures`() {
        val chain = TunableSilenceSkippingChain(SkipSilencePreset.BALANCED.tuning, enabled = true)
        val before = chain.getAudioProcessors()
            .filterIsInstance<SilenceSkippingAudioProcessor>().single()

        chain.retune(SkipSilencePreset.AGGRESSIVE.tuning)
        // No getAudioProcessors call yet (the sink has not reconfigured):
        // the counting processor is still the one in the pipeline.
        assertEquals(0L, chain.getSkippedOutputFrameCount())

        val after = chain.getAudioProcessors()
            .filterIsInstance<SilenceSkippingAudioProcessor>().single()
        assertTrue("promotion at configure swaps in the retuned processor", before !== after)
    }

    @Test
    fun `skipped count follows the processor returned for the pipeline`() {
        val chain = TunableSilenceSkippingChain(SkipSilencePreset.AGGRESSIVE.tuning, enabled = true)
        val proc = chain.getAudioProcessors()
            .filterIsInstance<SilenceSkippingAudioProcessor>().single()
        feed(chain)
        assertSame(proc, chain.getAudioProcessors()
            .filterIsInstance<SilenceSkippingAudioProcessor>().single())
        assertEquals(proc.skippedFrames, chain.getSkippedOutputFrameCount())
    }
}
