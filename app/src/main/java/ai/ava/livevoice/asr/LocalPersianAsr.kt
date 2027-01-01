package ai.ava.livevoice.asr

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CPU-only Persian ASR using Shenava Rizeh. The caller must pass mono PCM16
 * samples captured at 16 kHz. Model files must already be installed.
 */
object LocalPersianAsr {
    suspend fun transcribe(context: Context, pcm16: ShortArray): String =
        withContext(Dispatchers.Default) {
            require(pcm16.isNotEmpty()) { "No audio samples were provided." }
            val model = PersianAsrModelStore.modelFile(context)
            val tokens = PersianAsrModelStore.tokensFile(context)
            check(model.isFile && tokens.isFile) {
                "Download and validate the Persian ASR model before transcription."
            }

            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = model.absolutePath),
                    tokens = tokens.absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                    modelType = "nemo_ctc"
                )
            )
            val recognizer = OfflineRecognizer(config = config)
            val stream = recognizer.createStream()
            try {
                val samples = FloatArray(pcm16.size) { pcm16[it] / 32768.0f }
                stream.acceptWaveform(samples, sampleRate = 16_000)
                recognizer.decode(stream)
                recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
                recognizer.release()
            }
        }
}
