package com.webstream.shared

import com.webstream.shared.PlaybackFailure.CONNECTION
import com.webstream.shared.PlaybackFailure.OTHER
import com.webstream.shared.PlaybackFailure.PROTECTED
import com.webstream.shared.PlaybackFailure.REFUSED
import com.webstream.shared.PlaybackFailure.SERVER_ERROR
import com.webstream.shared.PlaybackFailure.UNSUPPORTED
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamQueueTest {

    private fun stream(name: String, type: StreamType) = DetectedStream("https://x.com/$name", type, emptyMap())

    private val file = stream("a.mp4", StreamType.FILE)
    private val hls = stream("b.m3u8", StreamType.HLS)
    private val file2 = stream("c.mp4", StreamType.FILE)
    private val dash = stream("d.mpd", StreamType.DASH)
    private val found = listOf(file, hls, file2, dash)

    @Test
    fun ordersAdaptiveStreamsBeforeFiles() {
        assertEquals(listOf(hls, dash, file, file2), StreamQueue.playbackOrder(found))
    }

    @Test
    fun putsTheChosenStreamFirst() {
        assertEquals(listOf(file2, hls, dash, file), StreamQueue.playbackOrder(found, file2))
    }

    @Test
    fun limitsTheNumberOfStreams() {
        val many = List(50) { stream("$it.m3u8", StreamType.HLS) }
        val order = StreamQueue.playbackOrder(many, many.last())
        assertEquals(StreamQueue.MAX_STREAMS, order.size)
        assertEquals(many.last(), order.first())
    }

    @Test
    fun triesEachStreamOnceThenStops() {
        val queue = StreamQueue(found.take(3))
        assertTrue(queue.onFailed(UNSUPPORTED))
        assertEquals(1, queue.current)
        queue.onPlaying() // Failing halfway must not lead back to the first either.
        assertTrue(queue.onFailed(REFUSED))
        assertEquals(2, queue.current)
        assertNull(queue.failure)
        assertFalse(queue.onFailed(OTHER))
        assertEquals(REFUSED, queue.failure)
    }

    @Test
    fun startsOverWhenAskedToRetry() {
        val queue = StreamQueue(found.take(2))
        queue.onFailed(PROTECTED)
        queue.onFailed(OTHER)
        queue.retry()
        assertEquals(0, queue.current)
        assertNull(queue.failure)
        assertTrue(queue.onFailed(OTHER))
        assertFalse(queue.onFailed(SERVER_ERROR))
        assertEquals(SERVER_ERROR, queue.failure, "earlier rounds are forgotten")
    }

    @Test
    fun keepsTheStreamWhenTheConnectionIsLost() {
        val queue = StreamQueue(found.take(3))
        queue.onFailed(UNSUPPORTED)
        repeat(3) {
            assertFalse(queue.onFailed(CONNECTION))
            assertEquals(CONNECTION, queue.failure)
            queue.retry()
            assertEquals(1, queue.current)
            assertNull(queue.failure)
            queue.onPlaying()
        }
    }

    /** The stream to be played after each of [times] retries without a connection. */
    private fun retriedOffline(streams: List<DetectedStream>, times: Int): List<Int> {
        val queue = StreamQueue(streams)
        return List(times) {
            queue.onFailed(CONNECTION)
            queue.retry()
            queue.current
        }
    }

    @Test
    fun retryLeavesAServerThatStaysUnreachable() {
        val elsewhere = DetectedStream("https://y.com/a.mp4", StreamType.FILE, emptyMap())
        assertEquals(listOf(0, 2, 2, 0, 0), retriedOffline(listOf(hls, dash, elsewhere), 5))
    }

    @Test
    fun retryKeepsTheStreamWhenAllShareAServer() {
        assertEquals(listOf(0, 0, 0, 0), retriedOffline(found, 4))
    }

    @Test
    fun resumesFromSavedState() {
        val queue = StreamQueue(found.take(3), current = 2, failure = CONNECTION)
        queue.retry()
        assertEquals(2, queue.current)
        assertFalse(queue.onFailed(REFUSED))
        assertEquals(REFUSED, queue.failure)
    }

    @Test
    fun classifiesHttpStatus() {
        assertEquals(REFUSED, PlaybackFailure.ofHttpStatus(403))
        assertEquals(REFUSED, PlaybackFailure.ofHttpStatus(404))
        assertEquals(CONNECTION, PlaybackFailure.ofHttpStatus(408))
        assertEquals(SERVER_ERROR, PlaybackFailure.ofHttpStatus(503))
        assertEquals(OTHER, PlaybackFailure.ofHttpStatus(302))
    }
}
