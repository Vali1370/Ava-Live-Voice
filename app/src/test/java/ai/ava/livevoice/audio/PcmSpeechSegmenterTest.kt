package ai.ava.livevoice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmSpeechSegmenterTest {
    @Test
    fun includesPreRollAndReturnsCompletedSpeechSegment() {
        val segmenter = PcmSpeechSegmenter(
            sampleRate = 1_000,
            frameSamples = 4,
            preRollMillis = 8,
            maxSegmentMillis = 40,
            minSegmentMillis = 1
        )
        val vad = EnergyVad.Result(
            isSpeech = false,
            speechStarted = false,
            speechEnded = false,
            levelDb = -80f
        )

        segmenter.process(shortArrayOf(1, 1, 1, 1), 4, vad)
        segmenter.process(shortArrayOf(2, 2, 2, 2), 4, vad)

        val started = segmenter.process(
            shortArrayOf(3, 3, 3, 3),
            4,
            vad.copy(isSpeech = true, speechStarted = true)
        )
        assertTrue(started.speechStarted)
        assertNull(started.completedPcm)

        segmenter.process(
            shortArrayOf(4, 4, 4, 4),
            4,
            vad.copy(isSpeech = true)
        )
        val ended = segmenter.process(
            shortArrayOf(0, 0, 0, 0),
            4,
            vad.copy(speechEnded = true)
        )

        assertTrue(ended.speechEnded)
        assertNotNull(ended.completedPcm)
        assertArrayEquals(
            shortArrayOf(1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4),
            ended.completedPcm
        )
    }

    @Test
    fun splitsLongSpeechIntoBoundedChunks() {
        val segmenter = PcmSpeechSegmenter(
            sampleRate = 1_000,
            frameSamples = 4,
            preRollMillis = 0,
            maxSegmentMillis = 8,
            minSegmentMillis = 1
        )
        val quiet = EnergyVad.Result(false, false, false, -80f)
        val active = EnergyVad.Result(true, false, false, -20f)

        segmenter.process(shortArrayOf(1, 1, 1, 1), 4, active.copy(speechStarted = true))
        val fullChunk = segmenter.process(shortArrayOf(2, 2, 2, 2), 4, active)
        assertArrayEquals(shortArrayOf(1, 1, 1, 1, 2, 2, 2, 2), fullChunk.completedPcm)

        segmenter.process(shortArrayOf(3, 3, 3, 3), 4, active)
        val finalChunk = segmenter.process(shortArrayOf(0, 0, 0, 0), 4, quiet.copy(speechEnded = true))
        assertArrayEquals(shortArrayOf(3, 3, 3, 3), finalChunk.completedPcm)
        assertTrue(finalChunk.speechEnded)
    }

    @Test
    fun finishFlushesPartialSpeechWhenCaptureStops() {
        val segmenter = PcmSpeechSegmenter(
            sampleRate = 1_000,
            frameSamples = 4,
            preRollMillis = 0,
            maxSegmentMillis = 40,
            minSegmentMillis = 1
        )
        val active = EnergyVad.Result(true, true, false, -20f)

        segmenter.process(shortArrayOf(7, 7, 7, 7), 4, active)
        val partial = segmenter.finish()

        assertArrayEquals(shortArrayOf(7, 7, 7, 7), partial)
        assertNull(segmenter.finish())
    }
}
