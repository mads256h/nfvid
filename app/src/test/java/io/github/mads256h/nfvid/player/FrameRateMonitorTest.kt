package io.github.mads256h.nfvid.player

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateMonitorTest {
    /** Frame durations of a [fps] video whose timestamps are rounded to whole milliseconds. */
    private fun millisecondDeltas(fps: Double, frames: Int): LongArray {
        val pts = (0..frames).map { Math.round(it * 1000.0 / fps) * 1000 }
        return LongArray(frames) { pts[it + 1] - pts[it] }
    }

    @Test
    fun distinguishes23976From24WithMillisecondTimestamps() {
        assertEquals(23.976f, FrameRateMonitor.estimate(millisecondDeltas(24000.0 / 1001, 240)), 0.005f)
        assertEquals(24f, FrameRateMonitor.estimate(millisecondDeltas(24.0, 240)), 0.005f)
    }

    @Test
    fun ignoresGapsFromDroppedFrames() {
        val deltas = millisecondDeltas(25.0, 240)
        deltas[10] *= 2
        deltas[100] *= 3
        assertEquals(25f, FrameRateMonitor.estimate(deltas), 0.01f)
    }

    @Test
    fun fiftyNineNineFour() {
        assertEquals(59.94f, FrameRateMonitor.estimate(millisecondDeltas(60000.0 / 1001, 240)), 0.02f)
    }
}
