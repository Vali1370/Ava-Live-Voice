package ai.ava.livevoice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedSpeechQueueTest {
    @Test
    fun preservesFifoOrder() {
        val queue = BoundedSpeechQueue(maxChunks = 2)
        queue.offer(shortArrayOf(1, 2), 16_000)
        queue.offer(shortArrayOf(3, 4), 16_000)

        assertArrayEquals(shortArrayOf(1, 2), queue.poll()?.pcm16)
        assertArrayEquals(shortArrayOf(3, 4), queue.poll()?.pcm16)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun dropsOldestChunkWhenCapacityIsReached() {
        val queue = BoundedSpeechQueue(maxChunks = 2)
        queue.offer(shortArrayOf(1), 16_000)
        queue.offer(shortArrayOf(2), 16_000)

        val result = queue.offer(shortArrayOf(3), 16_000)

        assertSame(BoundedSpeechQueue.EnqueueResult.ENQUEUED_DROPPING_OLDEST, result)
        assertEquals(2, queue.size())
        assertArrayEquals(shortArrayOf(2), queue.poll()?.pcm16)
        assertArrayEquals(shortArrayOf(3), queue.poll()?.pcm16)
        assertNull(queue.poll())
    }

    @Test
    fun copiesAudioWhenEnqueued() {
        val queue = BoundedSpeechQueue()
        val original = shortArrayOf(10, 20)
        queue.offer(original, 16_000)
        original[0] = 99

        assertArrayEquals(shortArrayOf(10, 20), queue.poll()?.pcm16)
    }

    @Test
    fun clearRemovesPendingChunks() {
        val queue = BoundedSpeechQueue()
        queue.offer(shortArrayOf(1), 16_000)
        queue.clear()

        assertEquals(0, queue.size())
        assertNull(queue.poll())
    }
}
