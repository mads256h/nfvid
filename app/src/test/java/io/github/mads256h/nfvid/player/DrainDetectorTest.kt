package io.github.mads256h.nfvid.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrainDetectorTest {
    /** Feeds one sample a second; returns the seconds at which it reported. */
    private fun run(detector: DrainDetector, samples: List<Pair<Boolean, Long>>): List<Int> =
        samples.mapIndexedNotNull { second, (active, buffered) ->
            second.takeIf { detector.update(second * 1000L, active, buffered) }
        }

    @Test
    fun burstyDownloadsThatKeepTheBufferDoNotReport() {
        // WiFi: the buffer swings by 5 s in 8 s bursts but holds around 15 s.
        val samples = (0..300).map { true to 15_000L + if (it % 8 < 4) -3_000L else 2_000L }
        assertEquals(emptyList<Int>(), run(DrainDetector(), samples))
    }

    @Test
    fun shrinkingBufferWhileLoadingReports() {
        // Downloads at 70 % of the bitrate: the buffer loses 0.3 s a second.
        val samples = (0..70).map { true to 25_000L - it * 300L }
        val detector = DrainDetector()
        assertEquals(listOf(30, 60), run(detector, samples))
        assertEquals(14_500L, detector.drainedFromMs) // lowest of 30-35 s
    }

    @Test
    fun loadingPauseStartsANewWindow() {
        val detector = DrainDetector()
        val samples = (0..40).map { true to 25_000L - it * 300L }
        samples.forEachIndexed { second, (active, buffered) ->
            if (second == 20) detector.pause()
            assertFalse(detector.update(second * 1000L, active, buffered))
        }
        // The window started again at 20 s (19 s buffered, lowest to 25 s: 17.5 s).
        assertTrue(detector.update(50_000, true, 10_000))
        assertEquals(17_500L, detector.drainedFromMs)
    }

    @Test
    fun notPlayingStartsANewWindow() {
        val samples = (0..40).map { (it != 20) to 25_000L - it * 300L }
        assertEquals(emptyList<Int>(), run(DrainDetector(), samples))
    }

    @Test
    fun smallDrainDoesNotReport() {
        val detector = DrainDetector()
        assertFalse(detector.update(0, true, 20_000))
        assertFalse(detector.update(30_000, true, 16_000))
    }
}
