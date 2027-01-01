package ai.ava.livevoice.audio

import java.util.ArrayDeque

/**
 * Converts VAD-marked PCM frames into bounded speech chunks.
 *
 * Keeps a short pre-roll so the first syllable is less likely to be clipped.
 * A long utterance is emitted in bounded chunks instead of growing memory
 * without limit. All methods are intended to be called from one capture thread.
 */
class PcmSpeechSegmenter(
    private val sampleRate: Int = 16_000,
    private val frameSamples: Int = 320,
    preRollMillis: Int = 120,
    maxSegmentMillis: Int = 15_000,
    minSegmentMillis: Int = 200
) {
    private val preRollFrameCount = ((preRollMillis * sampleRate) / 1000 / frameSamples)
        .coerceAtLeast(0)
    private val maxSamples = (maxSegmentMillis * sampleRate / 1000).coerceAtLeast(frameSamples)
    private val minSamples = (minSegmentMillis * sampleRate / 1000).coerceAtLeast(1)
    private val preRoll = ArrayDeque<ShortArray>()
    private val segment = ShortArray(maxSamples)
    private var segmentSize = 0
    private var active = false

    init {
        require(sampleRate > 0)
        require(frameSamples > 0)
        require(preRollMillis >= 0)
        require(maxSegmentMillis > 0)
        require(minSegmentMillis >= 0)
        require(preRollMillis < maxSegmentMillis)
    }

    data class Result(
        val speechStarted: Boolean,
        val speechEnded: Boolean,
        /** Completed chunk; null means there is no chunk ready yet. */
        val completedPcm: ShortArray?
    )

    fun process(
        frame: ShortArray,
        length: Int,
        vadResult: EnergyVad.Result
    ): Result {
        require(length in 1..frame.size)

        var started = false
        var ended = false
        var completed: ShortArray? = null

        if (vadResult.speechStarted && !active) {
            active = true
            started = true
            for (savedFrame in preRoll) append(savedFrame, savedFrame.size)
            preRoll.clear()
            append(frame, length)
        } else if (active && vadResult.isSpeech) {
            append(frame, length)
        }

        // If a speaker talks for a long time, flush a bounded chunk and keep
        // collecting the next one without allocating an ever-growing buffer.
        if (active && segmentSize >= maxSamples) {
            completed = takeSegment()
        }

        if (vadResult.speechEnded && active) {
            active = false
            ended = true
            if (completed == null) completed = takeSegment()
            else segmentSize = 0
            preRoll.clear()
        } else if (!active) {
            rememberPreRoll(frame, length)
        }

        return Result(started, ended, completed)
    }

    /** Flushes a partial utterance when capture is stopped manually. */
    fun finish(): ShortArray? {
        val completed = if (active) takeSegment() else null
        active = false
        preRoll.clear()
        segmentSize = 0
        return completed
    }

    fun reset() {
        active = false
        segmentSize = 0
        preRoll.clear()
    }

    private fun append(samples: ShortArray, length: Int) {
        val count = minOf(length, maxSamples - segmentSize)
        if (count > 0) {
            samples.copyInto(segment, segmentSize, 0, count)
            segmentSize += count
        }
    }

    private fun takeSegment(): ShortArray? {
        if (segmentSize < minSamples) {
            segmentSize = 0
            return null
        }
        val result = segment.copyOf(segmentSize)
        segmentSize = 0
        return result
    }

    private fun rememberPreRoll(frame: ShortArray, length: Int) {
        if (preRollFrameCount == 0) return
        preRoll.addLast(frame.copyOf(length))
        while (preRoll.size > preRollFrameCount) preRoll.removeFirst()
    }
}
