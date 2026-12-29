package com.webstream.shared

/** Why a stream could not be played. Those that explain most to the user come first. */
enum class PlaybackFailure {
    PROTECTED,
    REFUSED,
    UNSUPPORTED,
    /** The server answered, but with a fault of its own. */
    SERVER_ERROR,
    OTHER,
    /** The server was not reached, which says nothing about the stream itself. */
    CONNECTION;

    companion object {
        fun ofHttpStatus(status: Int): PlaybackFailure = when (status) {
            408 -> CONNECTION // The server gave up waiting for the request.
            in 400..499 -> REFUSED
            in 500..599 -> SERVER_ERROR
            else -> OTHER
        }
    }
}

/**
 * Decides which of a page's streams to play, in the order of [playbackOrder]. It only moves forward
 * by itself, so it always comes to an end; starting over is left to the user.
 */
class StreamQueue(
    private val streams: List<DetectedStream>,
    current: Int = 0,
    failure: PlaybackFailure? = null,
) {
    /** Index of the stream to play. */
    var current = current
        private set

    /** What to tell the user, once there is nothing left to try. */
    var failure = failure
        private set

    /** The most telling failure among the streams given up on. */
    private var reason: PlaybackFailure? = null
    private var timesUnreachable = 0

    /** Returns whether [current] should be played now; otherwise [failure] is set. */
    fun onFailed(cause: PlaybackFailure): Boolean {
        if (cause == PlaybackFailure.CONNECTION) {
            // The other streams would most likely fail too, so keep this one for when the connection is back.
            timesUnreachable++
            failure = cause
            return false
        }
        val worst = minOf(cause, reason ?: cause)
        reason = worst
        if (current < streams.lastIndex) {
            moveTo(current + 1)
            return true
        }
        failure = worst
        return false
    }

    fun onPlaying() {
        timesUnreachable = 0
    }

    /** Called when the user asks to try again. [current] should be played then. */
    fun retry() {
        if (failure != PlaybackFailure.CONNECTION) {
            startOver()
        } else if (timesUnreachable > 1) {
            // Perhaps only this server is down, which must not keep streams on others from being tried.
            val others = (streams.indices - (0..current)) + (0 until current)
            others.firstOrNull { hostOf(it) != hostOf(current) }?.let(::moveTo)
        }
        failure = null
    }

    private fun hostOf(index: Int) = WebAddress.hostOf(streams[index].url)

    private fun startOver() {
        reason = null
        moveTo(0)
    }

    private fun moveTo(index: Int) {
        current = index
        timesUnreachable = 0
    }

    companion object {
        /** Enough for any page, while keeping well within what Android can pass between screens. */
        const val MAX_STREAMS = 10

        /** [chosen] first if given, then adaptive streams before files, as they suit any connection. */
        fun playbackOrder(found: Collection<DetectedStream>, chosen: DetectedStream? = null): List<DetectedStream> =
            (listOfNotNull(chosen) + found.sortedBy { it.type == StreamType.FILE })
                .distinctBy { it.url }
                .take(MAX_STREAMS)
    }
}
