package ai.ava.livevoice.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Lightweight energy-based voice activity detector.
 *
 * Feed fixed-size PCM16 frames (for example, 320 samples = 20 ms at 16 kHz).
 * This is a first-stage VAD, not a speech recognizer. Real-world thresholds
 * should be calibrated on the target device and environment.
 */
class EnergyVad(
    private val speechThresholdDb: Float = -42f,
    private val silenceFramesToEnd: Int = 12,
    private val speechFramesToStart: Int = 2
) {
    data class Result(
        val isSpeech: Boolean,
        val speechStarted: Boolean,
        val speechEnded: Boolean,
        val levelDb: Float
    )

    private var active = false
    private var speechCount = 0
    private var silenceCount = 0

    init {
        require(silenceFramesToEnd > 0) { "silenceFramesToEnd must be positive" }
        require(speechFramesToStart > 0) { "speechFramesToStart must be positive" }
    }

    @Synchronized
    fun process(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset): Result {
        require(offset >= 0 && length > 0 && offset + length <= samples.size) {
            "Invalid PCM frame range"
        }

        var sumSquares = 0.0
        for (i in offset until offset + length) {
            val normalized = samples[i] / 32768.0
            sumSquares += normalized * normalized
        }

        val rms = sqrt(sumSquares / length)
        val levelDb = if (rms <= 0.000001) -120f
            else (20.0 * log10(rms)).toFloat()
        val aboveThreshold = levelDb >= speechThresholdDb

        var started = false
        var ended = false

        if (!active) {
            if (aboveThreshold) {
                speechCount++
                if (speechCount >= speechFramesToStart) {
                    active = true
                    started = true
                    silenceCount = 0
                }
            } else {
                speechCount = 0
            }
        } else {
            if (aboveThreshold) {
                silenceCount = 0
            } else {
                silenceCount++
                if (silenceCount >= silenceFramesToEnd) {
                    active = false
                    ended = true
                    speechCount = 0
                    silenceCount = 0
                }
            }
        }

        return Result(
            isSpeech = active,
            speechStarted = started,
            speechEnded = ended,
            levelDb = levelDb
        )
    }

    @Synchronized
    fun reset() {
        active = false
        speechCount = 0
        silenceCount = 0
    }
}
