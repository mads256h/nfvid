package io.github.mads256h.nfvid.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The RPUs profile5, profile7-fel and profile84 are from dovi_tool's tests (MIT
 * license); profile7-fel-frames from a Blu-ray remux, -81 converted by dovi_tool.
 */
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

    /** The RPUs of a file from `dovi_tool extract-rpu`: each after a 4-byte start code, without its NAL header. */
    private fun frames(name: String): List<ByteArray> {
        val data = rpu(name)
        val starts =
            (0..data.size - 4).filter {
                data[it] == 0.toByte() && data[it + 1] == 0.toByte() && data[it + 2] == 0.toByte() && data[it + 3] == 1.toByte()
            }
        return starts.mapIndexed { i, start -> byteArrayOf(0x7C, 1) + data.copyOfRange(start + 4, starts.getOrElse(i + 1) { data.size }) }
    }

    @Test
    fun convertsProfile7LikeDoviTool() {
        // The first 40 RPUs of a FEL Blu-ray remux, and `dovi_tool -m 2 extract-rpu` of them.
        val profile7 = frames("profile7-fel-frames")
        val expected = frames("profile7-fel-frames-81")
        assertEquals(40, profile7.size)
        profile7.zip(expected).forEachIndexed { i, (from, to) ->
            assertArrayEquals("frame $i", to, DolbyVisionRpu.toProfile81(from))
        }
    }

    @Test
    fun convertedProfile7StaysReadable() {
        for (name in listOf("profile7", "profile7-fel")) {
            val converted = DolbyVisionRpu.toProfile81(rpu(name))
            assertNotNull(name, converted)
            // A valid profile 8.1 RPU: brightened (checksum checked), not converted again.
            assertNotNull(name, DolbyVisionRpu.brighten(converted!!, BrightnessCurve(0.2)))
            assertNull(name, DolbyVisionRpu.toProfile81(converted))
        }
        for (name in listOf("profile5", "profile8", "profile8-trims", "profile84")) {
            assertNull(name, DolbyVisionRpu.toProfile81(rpu(name)))
        }
    }

    @Test
    fun makesMetadataForHdr10() {
        assertEquals(0.7518, pq(1000), 0.0001)
        val rpu = DolbyVisionRpu.make(pq(4000), BrightnessCurve(0.0))
        assertEquals(pq(4000), DolbyVisionRpu.brighten(rpu, BrightnessCurve(0.0))!!.scenePeak!!, 0.001)
    }
}
