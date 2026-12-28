package io.github.mads256h.nfvid.player

/**
 * Tells whether downloads fall behind playback, by what they do to the
 * buffer: over [windowMs] of playing while the player loads without a pause,
 * the buffer shrank by at least [minDrainMs].
 *
 * Comparing the download speed with the video's bitrate instead warned all
 * the time on WiFi: its speed comes in bursts, often dipping below the
 * bitrate for seconds while the buffer stays full. When downloads keep up,
 * the buffer fills to its limit and loading pauses ([pause]), which starts a
 * new window; so does a pause in playing. To ride out bursts the window
 * compares the lowest buffer level of its first [edgeMs] with the highest of
 * its last [edgeMs].
 */
class DrainDetector(
    private val windowMs: Long = 30_000,
    private val minDrainMs: Long = 5_000,
    private val edgeMs: Long = 5_000,
) {
    private var startAt = -1L
    private var startLowMs = 0L
    private val times = LongArray(CAPACITY)
    private val levels = LongArray(CAPACITY)
    private var count = 0

    /** Lowest buffer at the start of the window that last reported, in ms. */
    var drainedFromMs = 0L
        private set

    /** Loading paused (the buffer is full): start a new window. */
    fun pause() {
        startAt = -1
    }

    /**
     * One sample, at [now] (ms), about once a second. [active] is whether the
     * video plays and the player loads. Returns true when a window just ended
     * with the buffer drained; the next window starts here.
     */
    fun update(now: Long, active: Boolean, bufferedMs: Long): Boolean {
        if (!active) {
            startAt = -1
            return false
        }
        if (startAt < 0) {
            startAt = now
            startLowMs = bufferedMs
            count = 0
        }
        if (now - startAt <= edgeMs) startLowMs = minOf(startLowMs, bufferedMs)
        if (count < CAPACITY) {
            times[count] = now
            levels[count] = bufferedMs
            count++
        }
        if (now - startAt < windowMs) return false
        var endHighMs = bufferedMs
        for (i in 0 until count) if (now - times[i] <= edgeMs) endHighMs = maxOf(endHighMs, levels[i])
        val drained = startLowMs - endHighMs >= minDrainMs
        drainedFromMs = startLowMs
        startAt = -1
        update(now, true, bufferedMs)
        return drained
    }

    private companion object {
        /** Samples kept per window: one a second, with room for faster ticks. */
        const val CAPACITY = 128
    }
}
