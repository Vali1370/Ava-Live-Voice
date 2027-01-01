package ai.ava.livevoice.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Offline Persian VITS speech synthesis using the Gyro voice. */
object PersianSpeechSynthesizer {
    private val cancellationRequested = AtomicBoolean(false)
    private val activeTrack = AtomicReference<AudioTrack?>(null)

    fun stop() {
        cancellationRequested.set(true)
        runCatching { activeTrack.get()?.pause() }
        runCatching { activeTrack.get()?.flush() }
        runCatching { activeTrack.get()?.stop() }
    }

    suspend fun speak(context: Context, text: String) = withContext(Dispatchers.IO) {
        cancellationRequested.set(false)
        require(text.isNotBlank()) { "There is no text to speak." }
        require(text.length <= 700) { "Please split speech into 700 characters or fewer." }
        check(PersianTtsModelStore.isInstalledAndValid(context)) {
            "The Persian voice model is not installed."
        }
        piperPhonemizeInitialize(context)
        val model = PersianTtsModelStore.modelFile(context)
        val tokens = PersianTtsModelStore.tokensFile(context)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = model.absolutePath,
                    tokens = tokens.absolutePath,
                    noiseScale = 0.667f,
                    noiseScaleW = 0.8f,
                    lengthScale = 1.0f
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )
        )
        val tts = OfflineTts(config = config)
        try {
            val language = tts.lang().ifBlank { "fa" }
            val phonemeResult = piperPhonemizeText(text.trim(), language)
                ?: error("Persian text phonemization failed.")
            val phonemes = try {
                Array(phonemeResult.numSentences) { index -> phonemeResult.getPhonemes(index) }
            } finally {
                phonemeResult.close()
            }
            check(phonemes.isNotEmpty()) { "No phonemes were generated." }
            val generated = tts.generateWithConfig(
                text = "",
                config = com.k2fsa.sherpa.onnx.GenerationConfig(phonemeCodepoints = phonemes)
            )
            check(generated.samples.isNotEmpty() && generated.sampleRate > 0) {
                "The voice model returned no audio."
            }
            playSamples(generated.samples, generated.sampleRate)
        } finally {
            tts.release()
        }
    }

    private fun playSamples(samples: FloatArray, sampleRate: Int) {
        check(!cancellationRequested.get()) { "پاسخ آوا توسط کاربر متوقف شد." }
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT
        )
        check(minBuffer > 0) { "PCM audio output is unavailable." }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuffer, 16_384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        activeTrack.set(track)
        try {
            check(!cancellationRequested.get()) { "پاسخ آوا توسط کاربر متوقف شد." }
            check(track.state == AudioTrack.STATE_INITIALIZED) { "Could not initialize audio output." }
            track.play()
            var offset = 0
            while (offset < samples.size) {
                check(!cancellationRequested.get()) { "پاسخ آوا توسط کاربر متوقف شد." }
                val count = track.write(
                    samples, offset, minOf(4_096, samples.size - offset), AudioTrack.WRITE_BLOCKING
                )
                check(count > 0) { "Audio playback stopped: $count" }
                offset += count
            }
            track.stop()
        } finally {
            activeTrack.compareAndSet(track, null)
            track.release()
        }
    }
}
