package io.github.mads256h.nfvid.player

/**
 * Measures download speed from the reads of a stream.
 *
 * Only reading without a break says something about the network. With a full
 * buffer the player reads in short bursts, and the system keeps receiving in
 * between: the next reads get that data from memory, far faster than the
 * network. So after a break (longer than [BREAK_NS]) the first [BACKLOG_BYTES] are not counted, and
 * a measurement never spans a break. While there are only bursts, [speed] stays
 * at what was last measured.
 */
internal class SpeedMeter {
    /** In bit/s, 0 until known. */
    @Volatile
    var speed = 0L
        private set

    private var uncounted = 0L
    private var lastEndNs = 0L
    private var windowBytes = 0L
    private var windowNs = 0L

    /** [bytes] were read; the reader waited for them from [startNs] to [endNs]. */
    fun read(bytes: Int, startNs: Long, endNs: Long) {
        val since = endNs - lastEndNs
        if (startNs - lastEndNs > BREAK_NS) {
            uncounted = BACKLOG_BYTES
            windowBytes = 0
            windowNs = 0
        }
        lastEndNs = endNs
        if (uncounted > 0) {
            uncounted -= bytes
            return
        }
        windowBytes += bytes
        windowNs += since
        if (windowNs < WINDOW_NS) return
        val rate = windowBytes * 8 * 1_000_000_000L / windowNs
        speed = if (speed == 0L) rate else (speed * 2 + rate) / 3
        windowBytes = 0
        windowNs = 0
    }

    private companion object {
        const val WINDOW_NS = 1_000_000_000L

        /** Parsing the data between two reads takes far less. */
        const val BREAK_NS = 30_000_000L

        /** More than the system holds for a connection (tcp_rmem: at most 3 MB on the test TV). */
        const val BACKLOG_BYTES = 4L * 1024 * 1024
    }
}
