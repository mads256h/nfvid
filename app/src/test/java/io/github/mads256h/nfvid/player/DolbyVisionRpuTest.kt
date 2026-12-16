package io.github.mads256h.nfvid.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The RPUs profile5, profile7-fel and profile84 are from dovi_tool's tests (MIT license). */
class DolbyVisionRpuTest {
    private val names = listOf("profile5", "profile7", "profile7-fel", "profile8", "profile8-trims", "profile84")

    private fun rpu(name: String) = javaClass.getResourceAsStream("/dolbyvision/$name.bin")!!.readBytes()

    @Test
    fun curveNeverClipsOrFlattens() {
        for (step in 0..10) {
            val curve = BrightnessCurve(step * 0.04)
            assertEquals(0.0, curve(0.0), 1e-9)
            assertEquals(1.0, curve(1.0), 1e-9)
            for (i in 0 until 1000) {
                val slope = (curve((i + 1) / 1000.0) - curve(i / 1000.0)) * 1000
                assertTrue("slope $slope at $i, step $step", slope > 0.39 && slope < 1.5)
            }
        }
    }

    @Test
    fun brightensAndKeepsTheChecksumValid() {
        for (name in names) {
            val result = DolbyVisionRpu.brighten(rpu(name), BrightnessCurve(0.2))
            assertNotNull(name, result)
            // Only an RPU with a valid checksum is read again; its peak is the raised one.
            val again = DolbyVisionRpu.brighten(result!!.nal, BrightnessCurve(0.0))!!
            assertEquals(name, BrightnessCurve(0.2)(result.scenePeak!!), again.scenePeak!!, 0.001)
        }
    }

    @Test
    fun rejectsDamagedData() {
        val damaged = rpu("profile8").also { it[20] = (it[20] + 1).toByte() }
        assertNull(DolbyVisionRpu.brighten(damaged, BrightnessCurve(0.2)))
        assertNull(DolbyVisionRpu.brighten(byteArrayOf(0x7C, 1, 25), BrightnessCurve(0.2)))
    }

    @Test
    fun makesMetadataForHdr10() {
        assertEquals(0.7518, pq(1000), 0.0001)
        val rpu = DolbyVisionRpu.make(pq(4000), BrightnessCurve(0.0))
        assertEquals(pq(4000), DolbyVisionRpu.brighten(rpu, BrightnessCurve(0.0))!!.scenePeak!!, 0.001)
    }
}
