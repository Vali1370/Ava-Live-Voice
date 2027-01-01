package ai.ava.livevoice.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor

/**
 * Continuously captures 16 kHz, mono, PCM16 microphone audio and forwards
 * speech frames detected by [EnergyVad].
 *
 * Callbacks run on the capture thread. Keep them lightweight; send expensive
 * ASR work to a separate worker/queue. This class does not perform ASR.
 */
class ContinuousAudioCapture(
    private val vad: EnergyVad = EnergyVad(),
    private val sampleRate: Int = 16_000,
    private val frameSamples: Int = 320,
    private val listener: Listener
) {
    interface Listener {
        fun onSpeechStarted() {}
        fun onSpeechSegment(pcm16: ShortArray, sampleRate: Int) {}
        fun onSpeechEnded() {}
        fun onStopped() {}
        fun onError(message: String) {}
    }

    private val lock = Any()

    @Volatile
    private var running = false

    private var recorder: AudioRecord? = null
    private var captureThread: Thread? = null

    val isRunning: Boolean
        get() = running

    /**
     * Starts microphone capture. Returns false if already running or if the
     * recorder cannot be initialized. RECORD_AUDIO permission must be granted.
     */
    fun start(): Boolean = synchronized(lock) {
        if (running || captureThread?.isAlive == true) return false

        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBufferBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            channelConfig,
            encoding
        )
        if (minBufferBytes <= 0) {
            listener.onError("AudioRecord buffer setup failed: $minBufferBytes")
            return false
        }

        val bufferBytes = maxOf(minBufferBytes, frameSamples * 2 * 4)
        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                channelConfig,
                encoding,
                bufferBytes
            )
        } catch (error: SecurityException) {
            listener.onError("Microphone permission is missing.")
            return false
        } catch (error: Exception) {
            listener.onError("Could not create microphone recorder: ${error.message}")
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            listener.onError("Microphone recorder could not be initialized.")
            return false
        }

        val echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(audioRecord.audioSessionId)?.apply { enabled = true } }
                .getOrNull()
        } else null
        val noiseSuppressor = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(audioRecord.audioSessionId)?.apply { enabled = true } }
                .getOrNull()
        } else null
        val gainControl = if (AutomaticGainControl.isAvailable()) {
            runCatching { AutomaticGainControl.create(audioRecord.audioSessionId)?.apply { enabled = true } }
                .getOrNull()
        } else null

        try {
            vad.reset()
            audioRecord.startRecording()
        } catch (error: Exception) {
            runCatching { echoCanceler?.release() }
            runCatching { noiseSuppressor?.release() }
            runCatching { gainControl?.release() }
            runCatching { audioRecord.release() }
            listener.onError("Could not start microphone: ${error.message}")
            return false
        }

        recorder = audioRecord
        running = true
        captureThread = Thread({
            captureLoop(audioRecord, echoCanceler, noiseSuppressor, gainControl)
        }, "AvaAudioCapture").also {
            it.start()
        }
        true
    }

    /**
     * Requests capture to stop. AudioRecord is stopped to unblock a pending read.
     * The capture thread releases the recorder in its finally block.
     */
    fun stop() {
        val audioRecord = synchronized(lock) {
            if (!running) return
            running = false
            recorder
        }
        runCatching { audioRecord?.stop() }
    }

    private fun captureLoop(
        audioRecord: AudioRecord,
        echoCanceler: AcousticEchoCanceler?,
        noiseSuppressor: NoiseSuppressor?,
        gainControl: AutomaticGainControl?
    ) {
        val frame = ShortArray(frameSamples)
        val segmenter = PcmSpeechSegmenter(sampleRate, frameSamples)
        try {
            while (running) {
                val count = audioRecord.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (!running) break
                if (count < 0) {
                    listener.onError("Microphone read failed: $count")
                    break
                }
                if (count == 0) continue

                val vadResult = vad.process(frame, 0, count)
                val segmentResult = segmenter.process(frame, count, vadResult)
                if (segmentResult.speechStarted) listener.onSpeechStarted()
                segmentResult.completedPcm?.let { listener.onSpeechSegment(it, sampleRate) }
                if (segmentResult.speechEnded) listener.onSpeechEnded()
            }
        } catch (error: Exception) {
            if (running) listener.onError("Microphone capture failed: ${error.message}")
        } finally {
            running = false
            segmenter.finish()?.let { listener.onSpeechSegment(it, sampleRate) }
            runCatching { audioRecord.stop() }
            runCatching { echoCanceler?.release() }
            runCatching { noiseSuppressor?.release() }
            runCatching { gainControl?.release() }
            runCatching { audioRecord.release() }
            synchronized(lock) {
                if (recorder === audioRecord) recorder = null
                captureThread = null
            }
            listener.onStopped()
        }
    }
}
