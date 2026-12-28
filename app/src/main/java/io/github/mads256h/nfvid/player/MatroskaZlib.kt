package io.github.mads256h.nfvid.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import java.io.EOFException
import java.util.zip.DataFormatException
import java.util.zip.Inflater

private const val TAG = "nfvid.Player"

private const val ID_CONTENT_COMPRESSION = 0x5034
private const val ID_CONTENT_COMPRESSION_ALGORITHM = 0x4254
private const val ID_CONTENT_COMPRESSION_SETTINGS = 0x4255
private const val ID_TRACK_ENTRY = 0xAE
private const val ALGORITHM_ZLIB = 0L
private const val ALGORITHM_HEADER_STRIPPING = 3L

/**
 * Matroska tracks compressed with zlib: mkvmerge compresses PGS subtitles so
 * by default. Media3's extractor only supports header stripping and refuses
 * the whole file for any other compression ("ContentCompAlgo 0 not
 * supported"), even for a subtitle track nobody picked.
 *
 * [wrap] gives a factory whose Matroska extractor ([ZlibMatroskaExtractor])
 * inflates such tracks' samples instead.
 */
@OptIn(UnstableApi::class)
object MatroskaZlib {
    /**
     * [factory] with its Matroska extractor replaced. The player sets up
     * subtitle parsing through the factory, so this keeps those settings to
     * create the extractor like [androidx.media3.extractor.DefaultExtractorsFactory]
     * does.
     */
    fun wrap(factory: ExtractorsFactory): ExtractorsFactory = object : ExtractorsFactory {
        private var subtitleParserFactory: SubtitleParser.Factory = DefaultSubtitleParserFactory()
        private var textTrackTranscodingEnabled = true
        private var parseHagcMetadata = true

        override fun createExtractors() = replace(factory.createExtractors())

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>) =
            replace(factory.createExtractors(uri, responseHeaders))

        private fun replace(extractors: Array<Extractor>) = extractors.map {
            if (it.javaClass != MatroskaExtractor::class.java) return@map it
            var flags = 0
            if (!textTrackTranscodingEnabled) flags = flags or MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
            if (!parseHagcMetadata) flags = flags or MatroskaExtractor.FLAG_DISABLE_HAGC_METADATA
            ZlibMatroskaExtractor(subtitleParserFactory, flags)
        }.toTypedArray()

        @Deprecated("Deprecated in Media3")
        @Suppress("DEPRECATION")
        override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean) = apply {
            textTrackTranscodingEnabled = enabled
            factory.experimentalSetTextTrackTranscodingEnabled(enabled)
        }

        override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory) = apply {
            this.subtitleParserFactory = subtitleParserFactory
            factory.setSubtitleParserFactory(subtitleParserFactory)
        }

        override fun setParseHagcMetadata(parseHagcMetadata: Boolean) = apply {
            this.parseHagcMetadata = parseHagcMetadata
            factory.setParseHagcMetadata(parseHagcMetadata)
        }
    }
}

/**
 * Tells Media3's parser that zlib is header stripping without a header (so it
 * passes the samples on unchanged), and puts an [InflatingTrackOutput] behind
 * those tracks. A ContentCompression without an algorithm is zlib too: that is
 * the default, which mkvmerge relies on.
 */
@OptIn(UnstableApi::class)
private class ZlibMatroskaExtractor(subtitleParserFactory: SubtitleParser.Factory, flags: Int) :
    MatroskaExtractor(subtitleParserFactory, flags) {
    private var algorithm = ALGORITHM_ZLIB
    private var hasSettings = false
    private var zlibTrack = false
    private val outputs = mutableListOf<InflatingTrackOutput>()

    override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
        when (id) {
            ID_TRACK_ENTRY -> zlibTrack = false

            ID_CONTENT_COMPRESSION -> {
                algorithm = ALGORITHM_ZLIB
                hasSettings = false
            }
        }
        super.startMasterElement(id, contentPosition, contentSize)
    }

    override fun integerElement(id: Int, value: Long) {
        if (id == ID_CONTENT_COMPRESSION_ALGORITHM) {
            algorithm = value
            if (value == ALGORITHM_ZLIB) return super.integerElement(id, ALGORITHM_HEADER_STRIPPING)
        }
        super.integerElement(id, value)
    }

    override fun binaryElement(id: Int, contentSize: Int, input: ExtractorInput) {
        if (id == ID_CONTENT_COMPRESSION_SETTINGS) {
            hasSettings = true
            // Settings only mean something for header stripping (the bytes to add back).
            if (algorithm == ALGORITHM_ZLIB) return input.skipFully(contentSize)
        }
        super.binaryElement(id, contentSize, input)
    }

    override fun endMasterElement(id: Int) {
        when (id) {
            // Settings without an algorithm: leave it to Media3 as header stripping.
            ID_CONTENT_COMPRESSION -> if (algorithm == ALGORITHM_ZLIB && !hasSettings) zlibTrack = true

            ID_TRACK_ENTRY -> if (zlibTrack) {
                val track = getCurrentTrack(id)
                super.endMasterElement(id)
                // Set by the super call, unless the codec isn't supported.
                val output: TrackOutput? = track.output
                if (output != null) {
                    Log.i(TAG, "Matroska track ${track.number} (${track.codecId}) is zlib compressed: inflating its samples")
                    track.output = InflatingTrackOutput(output).also { outputs.add(it) }
                }
                return
            }
        }
        super.endMasterElement(id)
    }

    override fun seek(position: Long, timeUs: Long) {
        super.seek(position, timeUs)
        outputs.forEach { it.reset() }
    }
}

/**
 * Collects each sample's bytes and passes the sample on inflated. A sample
 * that isn't zlib data passes unchanged.
 */
@OptIn(UnstableApi::class)
internal class InflatingTrackOutput(private val output: TrackOutput) : TrackOutput {
    private var data = ByteArray(16 * 1024)
    private var size = 0
    private val inflater = Inflater()
    private var inflated = ByteArray(64 * 1024)
    private val sample = ParsableByteArray()

    fun reset() {
        size = 0
    }

    override fun format(format: Format) = output.format(format)

    override fun durationUs(durationUs: Long) = output.durationUs(durationUs)

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        ensureCapacity(size + length)
        val read = input.read(data, size, length)
        if (read == C.RESULT_END_OF_INPUT) {
            if (allowEndOfInput) return C.RESULT_END_OF_INPUT
            throw EOFException()
        }
        size += read
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        ensureCapacity(size + length)
        data.readBytes(this.data, size, length)
        size += length
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        // The last `offset` bytes already belong to the next sample.
        val start = this.size - offset - size
        val length = inflate(start, size)
        if (length >= 0) {
            sample.reset(inflated, length)
        } else {
            sample.reset(data.copyOfRange(start, start + size))
        }
        val sampleSize = sample.limit()
        output.sampleData(sample, sampleSize)
        output.sampleMetadata(timeUs, flags, sampleSize, 0, cryptoData)
        System.arraycopy(data, this.size - offset, data, 0, offset)
        this.size = offset
    }

    /** Inflates into [inflated]: the length, or -1 when it isn't zlib data. */
    private fun inflate(start: Int, length: Int): Int {
        inflater.reset()
        inflater.setInput(data, start, length)
        var total = 0
        try {
            while (!inflater.finished()) {
                if (total == inflated.size) inflated = inflated.copyOf(inflated.size * 2)
                val n = inflater.inflate(inflated, total, inflated.size - total)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) return -1
                total += n
            }
        } catch (_: DataFormatException) {
            return -1
        }
        return total
    }

    private fun ensureCapacity(capacity: Int) {
        if (capacity > data.size) data = data.copyOf(maxOf(capacity, data.size * 2))
    }
}
