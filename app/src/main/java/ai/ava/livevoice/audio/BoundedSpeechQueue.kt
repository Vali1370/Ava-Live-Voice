package ai.ava.livevoice.audio

import java.util.ArrayDeque

/**
 * A small thread-safe queue for completed speech chunks awaiting ASR.
 *
 * When full, the oldest pending chunk is discarded so the recognizer works
 * on recent speech instead of accumulating latency. The queue is deliberately
 * bounded because a 15-second 16 kHz mono PCM16 chunk is about 480 KB.
 */
class BoundedSpeechQueue(
    private val maxChunks: Int = 2
) {
    private val chunks = ArrayDeque<SpeechChunk>()

    init {
        require(maxChunks > 0) { "maxChunks must be greater than zero" }
    }

    enum class EnqueueResult {
        ENQUEUED,
        ENQUEUED_DROPPING_OLDEST
    }

    data class SpeechChunk(
        val pcm16: ShortArray,
        val sampleRate: Int
    ) {
        init {
            require(pcm16.isNotEmpty()) { "Speech audio must not be empty" }
            require(sampleRate > 0) { "sampleRate must be greater than zero" }
        }
    }

    /**
     * Adds a defensive copy. If capacity is reached, drops the oldest chunk
     * and returns ENQUEUED_DROPPING_OLDEST.
     */
    @Synchronized
    fun offer(pcm16: ShortArray, sampleRate: Int): EnqueueResult {
        val chunk = SpeechChunk(pcm16.copyOf(), sampleRate)
        val droppedOldest = chunks.size >= maxChunks
        if (droppedOldest) chunks.removeFirst()
        chunks.addLast(chunk)
        return if (droppedOldest) {
            EnqueueResult.ENQUEUED_DROPPING_OLDEST
        } else {
            EnqueueResult.ENQUEUED
        }
    }

    /** Returns the oldest pending chunk, or null when the queue is empty. */
    @Synchronized
    fun poll(): SpeechChunk? = chunks.pollFirst()

    @Synchronized
    fun size(): Int = chunks.size

    @Synchronized
    fun isEmpty(): Boolean = chunks.isEmpty()

    @Synchronized
    fun clear() {
        chunks.clear()
    }
}
