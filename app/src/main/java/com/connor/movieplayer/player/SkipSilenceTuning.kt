package com.connor.movieplayer.player

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import kotlin.math.roundToLong

/**
 * User tuning for skip silence, and its mapping onto Media3's
 * [SilenceSkippingAudioProcessor] (the processor behind ExoPlayer's
 * built-in skipSilenceEnabled in v121, whose parameters are fixed).
 *
 * Two user settings, in seconds:
 *  - keptSeconds: silence retained around each cut, i.e. how much of a
 *    skipped silent segment is still played.
 *  - shortestSeconds: the shortest pause worth skipping; silent
 *    segments shorter than this play in full. Floor 0.1s (Connor).
 *
 * Mapping to the processor's 5-arg constructor:
 *  - minimumSilenceDurationUs = shortestSeconds, in microseconds.
 *  - maxSilenceToKeepDurationUs = keptSeconds, in microseconds. This is
 *    the processor's absolute cap on retained silence per segment:
 *    shortened length = min(retentionRatio * segment, maxToKeep - ...).
 *  - silenceRetentionRatio = 1.0 when keptSeconds > 0, else 0. With a
 *    ratio of 1 the shortened length reaches the absolute cap for any
 *    segment longer than keptSeconds, so the slider reads as an
 *    absolute amount kept, not a proportion of each segment. (The
 *    built-in default is ratio 0.2 capped at 2s.)
 *  - minVolumeToKeepPercentage and silenceThresholdLevel keep the
 *    processor defaults: threshold 1024 (of 32767) is what counts as
 *    silent, same as v121.
 */
data class SkipSilenceTuning(val keptSeconds: Float, val shortestSeconds: Float) {
    fun coerced(): SkipSilenceTuning = SkipSilenceTuning(
        keptSeconds.coerceIn(MIN_KEPT_SECONDS, MAX_KEPT_SECONDS),
        shortestSeconds.coerceIn(MIN_SHORTEST_SECONDS, MAX_SHORTEST_SECONDS),
    )

    /** The preset these values match (within slider float error), or null for custom. */
    fun preset(): SkipSilencePreset? {
        val t = coerced()
        return SkipSilencePreset.entries.firstOrNull {
            kotlin.math.abs(it.tuning.keptSeconds - t.keptSeconds) < 0.001f &&
                kotlin.math.abs(it.tuning.shortestSeconds - t.shortestSeconds) < 0.001f
        }
    }

    fun toProcessorParams(): ProcessorParams {
        val t = coerced()
        return ProcessorParams(
            minimumSilenceDurationUs = (t.shortestSeconds * 1_000_000f).roundToLong(),
            silenceRetentionRatio = if (t.keptSeconds > 0f) 1.0f else 0.0f,
            maxSilenceToKeepDurationUs = (t.keptSeconds * 1_000_000f).roundToLong(),
            minVolumeToKeepPercentage =
                SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE,
            silenceThresholdLevel =
                SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL,
        )
    }

    fun createProcessor(): SilenceSkippingAudioProcessor {
        val p = toProcessorParams()
        return SilenceSkippingAudioProcessor(
            p.minimumSilenceDurationUs,
            p.silenceRetentionRatio,
            p.maxSilenceToKeepDurationUs,
            p.minVolumeToKeepPercentage,
            p.silenceThresholdLevel,
        )
    }

    data class ProcessorParams(
        val minimumSilenceDurationUs: Long,
        val silenceRetentionRatio: Float,
        val maxSilenceToKeepDurationUs: Long,
        val minVolumeToKeepPercentage: Int,
        val silenceThresholdLevel: Short,
    )

    companion object {
        const val MIN_KEPT_SECONDS = 0.0f
        const val MAX_KEPT_SECONDS = 2.0f
        const val MIN_SHORTEST_SECONDS = 0.1f
        const val MAX_SHORTEST_SECONDS = 3.0f
        val DEFAULT = SkipSilencePreset.BALANCED.tuning
    }
}

enum class SkipSilencePreset(val label: String, val tuning: SkipSilenceTuning) {
    // Gentle keeps noticeably more silence and only skips long pauses.
    GENTLE("Gentle", SkipSilenceTuning(keptSeconds = 1.5f, shortestSeconds = 2.0f)),
    // Balanced lands close to v121 for typical pauses: the built-in
    // kept 20% of a segment (0.2s of a 1s pause, 0.3s of a 1.5s one)
    // and started skipping at 0.1s; 0.4s kept / 0.6s shortest is the
    // same order, without skipping every short breath.
    BALANCED("Balanced", SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.6f)),
    // Aggressive sits on the shortest-pause floor: 0.1s pauses skip,
    // and almost nothing of a skipped segment is kept.
    AGGRESSIVE("Aggressive", SkipSilenceTuning(keptSeconds = 0.05f, shortestSeconds = 0.1f)),
}

/**
 * Audio processor chain carrying a [SilenceSkippingAudioProcessor]
 * built from the current tuning, plus the Sonic processor the default
 * chain uses for speed/pitch (same wiring as
 * DefaultAudioSink.DefaultAudioProcessorChain, except the silence
 * processor is ours and can be rebuilt).
 *
 * The stock processor's parameters are constructor-final, so a tuning
 * change needs a new processor instance. DefaultAudioSink computes
 * the media position as the AudioTrack position plus this chain's
 * skipped-frame count, and the video renderer syncs to that position.
 * The count is re-based only when the sink reconfigures or flushes
 * at a seek, where the track position resets with it. Swapping the
 * processor mid-stream (the v122 approach, with a skipSilenceEnabled
 * off/on toggle in PlaybackService) reset the count to 0 with no
 * re-base, and the swapped instance never entered the sink's
 * configured pipeline anyway: the reported position fell back by
 * all the silence skipped so far while the track kept playing at
 * the true position, so audio ran ahead of video by the accumulated
 * skipped duration. [retune] therefore only records the tuning; the
 * new processor is promoted in [getAudioProcessors], which the sink
 * calls exactly when it reconfigures and re-bases its position. A
 * tuning change takes effect at the next item or app start, not
 * mid-item.
 */
class TunableSilenceSkippingChain(
    tuning: SkipSilenceTuning,
    enabled: Boolean,
) : AudioProcessorChain {
    private val sonic = SonicAudioProcessor()
    private var silence: SilenceSkippingAudioProcessor =
        tuning.createProcessor().also { it.setEnabled(enabled) }
    private var processors: Array<AudioProcessor> = arrayOf(silence, sonic)
    private var enabled: Boolean = enabled

    private var pendingTuning: SkipSilenceTuning? = null

    @Synchronized
    fun retune(tuning: SkipSilenceTuning) {
        // Record only. Swapping the processor here would reset the
        // skipped-frame count the sink adds to the AudioTrack position
        // to compute the media position (see class doc): the position
        // would fall back by all silence skipped so far while the
        // track kept playing, desyncing audio from video by that
        // amount. The new processor is promoted in getAudioProcessors,
        // which the sink calls when it reconfigures and re-bases its
        // position.
        pendingTuning = tuning
    }

    @Synchronized
    override fun getAudioProcessors(): Array<AudioProcessor> {
        pendingTuning?.let { tuning ->
            pendingTuning = null
            silence = tuning.createProcessor().also { it.setEnabled(enabled) }
            processors = arrayOf(silence, sonic)
        }
        return processors
    }

    override fun applyPlaybackParameters(
        playbackParameters: PlaybackParameters,
    ): PlaybackParameters {
        sonic.setSpeed(playbackParameters.speed)
        sonic.setPitch(playbackParameters.pitch)
        return playbackParameters
    }

    @Synchronized
    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
        enabled = skipSilenceEnabled
        silence.setEnabled(skipSilenceEnabled)
        return skipSilenceEnabled
    }

    override fun getMediaDuration(mediaDurationUs: Long): Long =
        if (sonic.isActive) sonic.getMediaDuration(mediaDurationUs) else mediaDurationUs

    @Synchronized
    override fun getSkippedOutputFrameCount(): Long = silence.skippedFrames
}
