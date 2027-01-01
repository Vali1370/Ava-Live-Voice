package ai.ava.livevoice.asr

import android.content.Context
import ai.ava.livevoice.audio.BoundedSpeechQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Serializes ASR inference away from the microphone capture thread.
 *
 * The bounded queue drops its oldest pending chunk under load so latency and
 * memory use stay bounded. Listener callbacks run on Dispatchers.IO.
 */
class PersianAsrWorker(
    context: Context,
    private val listener: Listener,
    maxPendingChunks: Int = 2
) {
    interface Listener {
        fun onTranscript(text: String) {}
        fun onChunkDropped() {}
        fun onError(message: String) {}
        fun onIdle() {}
    }

    private val appContext = context.applicationContext
    private val queue = BoundedSpeechQueue(maxPendingChunks)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var workerActive = false
    private var closed = false

    /**
     * Enqueues 16 kHz mono PCM16 speech. Returns false if the worker is closed.
     * If full, the oldest pending chunk is discarded and reported to listener.
     */
    fun submit(pcm16: ShortArray, sampleRate: Int = 16_000): Boolean {
        require(sampleRate == 16_000) { "Persian ASR expects 16 kHz audio." }
        if (pcm16.isEmpty()) return true
        synchronized(lock) {
            if (closed) return false
            val result = queue.offer(pcm16, sampleRate)
            if (result == BoundedSpeechQueue.EnqueueResult.ENQUEUED_DROPPING_OLDEST) {
                listener.onChunkDropped()
            }
            if (!workerActive) {
                workerActive = true
                scope.launch { drainQueue() }
            }
        }
        return true
    }

    private suspend fun drainQueue() {
        while (true) {
            val chunk = queue.poll()
            if (chunk == null) {
                synchronized(lock) {
                    if (queue.isEmpty()) {
                        workerActive = false
                        listener.onIdle()
                        return
                    }
                }
                continue
            }

            try {
                val transcript = LocalPersianAsr.transcribe(appContext, chunk.pcm16)
                if (transcript.isNotBlank()) listener.onTranscript(transcript)
            } catch (error: Exception) {
                listener.onError(error.localizedMessage ?: "Persian speech recognition failed.")
            }
        }
    }

    /** Stops accepting new work and cancels pending inference. */
    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            queue.clear()
        }
        scope.cancel()
    }
}
