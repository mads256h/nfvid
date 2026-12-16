package io.github.mads256h.nfvid.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedMeterTest {
    private val meter = SpeedMeter()
    private var now = 0L

    private fun read(megabytes: Double, mbps: Int) {
        repeat((megabytes * 1_000_000 / CHUNK).toInt()) {
            val start = now + 100_000 // parsing
            now += CHUNK * 8 * 1000L / mbps
            meter.read(CHUNK, minOf(start, now), now)
        }
    }

    @Test
    fun measuresContinuousReading() {
        read(megabytes = 40.0, mbps = 95)
        assertEquals(95.0, meter.speed / 1e6, 1.0)
    }

    @Test
    fun burstsFromMemoryDoNotCount() {
        read(megabytes = 40.0, mbps = 95)
        repeat(200) {
            now += 500_000_000 // the buffer is full
            read(megabytes = 3.0, mbps = 2000) // received in the meantime
        }
        assertEquals(95.0, meter.speed / 1e6, 1.0)
    }

    @Test
    fun noticesASlowdownAfterBursts() {
        read(megabytes = 40.0, mbps = 95)
        now += 500_000_000
        read(megabytes = 3.0, mbps = 2000)
        read(megabytes = 30.0, mbps = 20)
        assertEquals(20.0, meter.speed / 1e6, 2.0)
    }

    private companion object {
        const val CHUNK = 64 * 1024
    }
}
