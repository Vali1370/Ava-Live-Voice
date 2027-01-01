package ai.ava.livevoice.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyVadTest {
    private val speechFrame = ShortArray(320) { 6000 }
    private val silenceFrame = ShortArray(320)

    @Test
    fun startsAfterConfiguredSpeechFrames() {
        val vad = EnergyVad(speechFramesToStart = 2)

        val first = vad.process(speechFrame)
        val second = vad.process(speechFrame)

        assertFalse(first.isSpeech)
        assertTrue(second.isSpeech)
        assertTrue(second.speechStarted)
    }

    @Test
    fun endsAfterSilenceHangover() {
        val vad = EnergyVad(speechFramesToStart = 1, silenceFramesToEnd = 3)
        vad.process(speechFrame)

        assertFalse(vad.process(silenceFrame).speechEnded)
        assertFalse(vad.process(silenceFrame).speechEnded)

        val ended = vad.process(silenceFrame)
        assertTrue(ended.speechEnded)
        assertFalse(ended.isSpeech)
    }

    @Test
    fun resetClearsActiveSpeechState() {
        val vad = EnergyVad(speechFramesToStart = 1)
        assertTrue(vad.process(speechFrame).speechStarted)

        vad.reset()

        assertFalse(vad.process(silenceFrame).isSpeech)
    }
}
