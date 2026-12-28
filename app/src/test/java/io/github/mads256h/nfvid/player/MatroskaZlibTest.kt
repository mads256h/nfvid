package io.github.mads256h.nfvid.player

import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

// The extractor itself needs Android (its tracks are in a SparseArray): checked on the device.
class MatroskaZlibTest {
    private class Samples : TrackOutput {
        val samples = mutableListOf<String>()
        private val pending = ByteArrayOutputStream()

        override fun format(format: Format) = Unit

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            throw UnsupportedOperationException()

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buffer = ByteArray(length)
            data.readBytes(buffer, 0, length)
            pending.write(buffer)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            assertEquals(0, offset)
            assertEquals(pending.size(), size)
            samples.add(pending.toString(Charsets.UTF_8))
            pending.reset()
        }
    }

    private fun deflate(text: String): ByteArray {
        val deflater = Deflater()
        deflater.setInput(text.toByteArray())
        deflater.finish()
        val out = ByteArray(text.length * 2 + 64)
        val n = deflater.deflate(out)
        return out.copyOf(n)
    }

    /** Hands [bytes] over in parts, as the extractor reads them. */
    private fun reader(bytes: ByteArray, partSize: Int) = object : DataReader {
        var position = 0

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val n = minOf(length, partSize, bytes.size - position)
            bytes.copyInto(buffer, offset, position, position + n)
            position += n
            return n
        }
    }

    private fun TrackOutput.write(bytes: ByteArray, partSize: Int = 7) {
        val reader = reader(bytes, partSize)
        var left = bytes.size
        while (left > 0) left -= sampleData(reader, left, false)
    }

    @Test
    fun inflatesEachSample() {
        val samples = Samples()
        val output = InflatingTrackOutput(samples)
        val long = "Wubba lubba dub dub ".repeat(5000) // more than the first output buffer
        for (text in listOf("And that's the way the news goes", long)) {
            val compressed = deflate(text)
            output.write(compressed)
            output.sampleMetadata(0, 0, compressed.size, 0, null)
        }
        assertEquals(listOf("And that's the way the news goes", long), samples.samples)
    }

    @Test
    fun keepsTheNextSamplesBytes() {
        val samples = Samples()
        val output = InflatingTrackOutput(samples)
        val first = deflate("first")
        val second = deflate("second")
        output.write(first)
        output.sampleData(ParsableByteArray(second.copyOf(3)), 3)
        // The last 3 bytes belong to the next sample.
        output.sampleMetadata(0, 0, first.size, 3, null)
        output.sampleData(ParsableByteArray(second.copyOfRange(3, second.size)), second.size - 3)
        output.sampleMetadata(1, 0, second.size, 0, null)
        assertEquals(listOf("first", "second"), samples.samples)
    }

    @Test
    fun passesOtherDataUnchanged() {
        val samples = Samples()
        val output = InflatingTrackOutput(samples)
        output.write("not compressed".toByteArray())
        output.sampleMetadata(0, 0, 14, 0, null)
        assertEquals(listOf("not compressed"), samples.samples)
    }
}
