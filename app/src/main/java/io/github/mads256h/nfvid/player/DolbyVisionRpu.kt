package io.github.mads256h.nfvid.player

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Brightens Dolby Vision video by changing its RPU, the metadata NAL unit that
 * comes with every frame. The TV applies it in its own video pipeline, so this
 * costs no GPU work and keeps 4K, Dolby Vision and tunneling.
 *
 * The RPU holds a curve for the luma signal (up to [MAX_PIECES] quadratic
 * pieces), which films mostly leave straight. [brighten] puts a
 * [BrightnessCurve] behind the one that is there. Color differences stay as
 * they are: PQ is close to logarithmic, so adding to the luma alone changes the
 * brightness and keeps the colors. The scene's brightness (level 1) and the
 * mastering display's are moved along, as the TV's tone mapping follows them.
 */
internal object DolbyVisionRpu {
    /**
     * @property nal The changed NAL unit.
     * @property scenePeak The scene's stated peak before the change, in PQ, if
     *   any. Not reliable: films state far too much or too little.
     */
    class Result(val nal: ByteArray, val scenePeak: Double?)

    /**
     * Applies [curve] to [nal], an HEVC NAL unit without start code, beginning
     * with its two header bytes 7C 01. Null if it is not an RPU this code
     * understands.
     */
    fun brighten(nal: ByteArray, curve: BrightnessCurve): Result? = change(nal, curve, null)

    /**
     * An RPU (with its NAL header) for HDR10 video graded up to [peak], in PQ,
     * with [curve] applied.
     */
    fun make(peak: Double, curve: BrightnessCurve): ByteArray =
        checkNotNull(change(PROFILE_8_RPU.hexToByteArray(), curve, peak)).nal

    /**
     * Converts a profile 7 RPU (base layer plus enhancement layer) to profile
     * 8.1, for decoding the base layer alone, like `dovi_tool -m 2`: no
     * enhancement layer (residual) and its NLQ data gone, mapping curves
     * no-op, the display management metadata kept. [nal] as for [brighten].
     * Null if it is no profile 7 RPU this code understands.
     */
    fun toProfile81(nal: ByteArray): ByteArray? {
        val rpu = unescape(nal)
        var end = rpu.size
        while (end > 0 && rpu[end - 1] == 0.toByte()) end--
        if (end < 12 || rpu[2].toInt() != RPU_PREFIX || rpu[end - 1] != 0x80.toByte()) return null
        val crcAt = end - 5
        if (BitReader(rpu, crcAt * 8).u(32) != crc32(rpu, 3, crcAt)) return null
        return try {
            val out = convert(rpu, crcAt) ?: return null
            out.align()
            out.put(32, crc32(out.data, 3, out.position / 8).toLong())
            out.put(8, 0x80)
            escape(out.data, out.position / 8)
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    private fun convert(rpu: ByteArray, end: Int): BitWriter? {
        val bits = BitReader(rpu, 3 * 8)
        if (bits.u(6) != 2) return null // rpu_type
        val format = bits.u(11)
        bits.skip(8) // profile, level
        if (!bits.flag()) return null // vdr_seq_info_present_flag
        bits.skip(1) // chroma_resampling_explicit_filter_flag
        if (bits.u(2) != 0) return null // coefficient_data_type: fixed point
        val fraction = bits.ue()
        bits.skip(3) // vdr_rpu_normalized_idc, bl_video_full_range_flag
        if (format and 0x700 != 0 || fraction !in 1..32) return null
        val baseDepth = bits.ue() + 8
        val enhancementDepth = (bits.ue() and 0xFF) + 8
        bits.ue() // vdr_bit_depth_minus8
        bits.skip(4) // spatial_resampling_filter_flag, reserved
        val flagsAt = bits.position
        val elResampling = bits.flag()
        val residual = !bits.flag() // disable_residual_flag
        if (!elResampling && !residual) return null // profile 8 already
        val dmPresent = bits.flag()
        val usePrevious = bits.flag()

        val out = BitWriter(rpu.size + MAX_CURVE_BYTES)
        out.copy(rpu, 0, flagsAt)
        out.put(1, 0) // el_spatial_resampling_filter_flag
        out.put(1, 1) // disable_residual_flag
        out.copy(rpu, flagsAt + 2, bits.position)
        if (usePrevious) {
            val from = bits.position
            bits.ue() // prev_vdr_rpu_id
            out.copy(rpu, from, bits.position)
        } else {
            val from = bits.position
            repeat(3) { bits.ue() } // rpu id, color space, chroma format
            out.copy(rpu, from, bits.position)
            skipMapping(bits, baseDepth, enhancementDepth, residual, fraction)
            out.noOpMapping(baseDepth, fraction)
        }
        if (!dmPresent) return out
        // Display management: copied. Its extension blocks start at a byte,
        // which the shorter mapping moved: re-aligned.
        val dmAt = bits.position
        repeat(3) { bits.ue() } // dm metadata ids, scene_refresh_flag
        bits.skip(9 * 16 + 3 * 32 + 9 * 16) // ycc_to_rgb, offsets, rgb_to_lms
        bits.skip(16 + 16 + 16 + 32) // signal_eotf and its parameters
        bits.skip(5 + 2 + 2 + 2 + 12 + 12 + 10) // signal format, source min / max / diagonal
        val blocks = bits.ue() // num_ext_blocks
        out.copy(rpu, dmAt, bits.position)
        if (blocks > 0) {
            bits.align()
            out.align()
        }
        if (bits.position > end * 8) return null
        out.copy(rpu, bits.position, end * 8)
        return out
    }

    /** Skips the mapping after its ids: pivots, NLQ pivots, partitions, curves (any kind) and NLQ data. */
    private fun skipMapping(bits: BitReader, baseDepth: Int, enhancementDepth: Int, residual: Boolean, fraction: Int) {
        val pieces = List(3) {
            val pivots = bits.ue() + 2
            bits.skip(pivots * baseDepth)
            pivots - 1
        }
        if (residual) {
            if (bits.u(3) != 0) unsupported("NLQ method") // nlq_method_idc: linear dead zone
            bits.skip(2 * baseDepth) // nlq_pred_pivot_value
        }
        if (bits.ue() != 0 || bits.ue() != 0) unsupported("partitions")
        for (count in pieces) {
            repeat(count) {
                if (bits.ue() == 0) { // polynomial
                    val order = bits.ue() + 1
                    if (order == 1 && bits.flag()) unsupported("linear interpolation")
                    repeat(order + 1) { bits.coefficient(fraction) }
                } else { // MMR
                    val order = bits.u(2) + 1
                    repeat(1 + order * 7) { bits.coefficient(fraction) }
                }
            }
        }
        if (residual) {
            repeat(3) {
                bits.skip(enhancementDepth) // nlq_offset
                bits.ue() // vdr_in_max_int
                bits.skip(fraction)
                repeat(2) { // slope, threshold
                    bits.ue()
                    bits.skip(fraction)
                }
            }
        }
    }

    /** @param newPeak replaces the stated peaks of the scene and the mastering display. */
    private fun change(nal: ByteArray, curve: BrightnessCurve, newPeak: Double?): Result? {
        val rpu = unescape(nal)
        // Header (2), prefix (1), the data, CRC-32 (4), 0x80.
        var end = rpu.size
        while (end > 0 && rpu[end - 1] == 0.toByte()) end--
        if (end < 12 || rpu[2].toInt() != RPU_PREFIX || rpu[end - 1] != 0x80.toByte()) return null
        val crcAt = end - 5
        if (BitReader(rpu, crcAt * 8).u(32) != crc32(rpu, 3, crcAt)) return null
        return try {
            val (out, peak) = rewrite(rpu, crcAt, curve, newPeak) ?: return null
            out.align()
            out.put(32, crc32(out.data, 3, out.position / 8).toLong())
            out.put(8, 0x80)
            Result(escape(out.data, out.position / 8), peak)
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    private fun rewrite(rpu: ByteArray, end: Int, curve: BrightnessCurve, newPeak: Double?): Pair<BitWriter, Double?>? {
        val bits = BitReader(rpu, 3 * 8)
        if (bits.u(6) != 2) return null // rpu_type
        val format = bits.u(11)
        bits.skip(8) // profile, level
        if (!bits.flag()) return null // vdr_seq_info_present_flag
        bits.skip(1) // chroma_resampling_explicit_filter_flag
        if (bits.u(2) != 0) return null // coefficient_data_type: fixed point
        val fraction = bits.ue()
        bits.skip(3) // vdr_rpu_normalized_idc, bl_video_full_range_flag
        if (format and 0x700 != 0 || fraction !in 1..32) return null
        val baseDepth = bits.ue() + 8
        val enhancementDepth = (bits.ue() and 0xFF) + 8
        bits.ue() // vdr_bit_depth_minus8
        bits.skip(5) // spatial resampling, reserved
        val residual = !bits.flag() // disable_residual_flag
        if (!bits.flag()) return null // vdr_dm_metadata_present_flag
        // Frames can repeat an earlier frame's curves: those are changed already.
        val mapping = if (bits.flag()) {
            bits.ue()
            null
        } else {
            readMapping(bits, baseDepth, enhancementDepth, residual, fraction)
        }

        repeat(3) { bits.ue() } // dm metadata ids, scene_refresh_flag
        val whiteScale = bits.u(16) / 8192.0 // ycc_to_rgb_coef0
        bits.skip(8 * 16)
        val black = bits.u(32) / (1L shl 28).toDouble() // ycc_to_rgb_offset0
        if (whiteScale !in 0.9..1.3 || black !in 0.0..0.1) return null
        bits.skip(2 * 32 + 9 * 16) // offsets, rgb_to_lms_coef
        bits.skip(16 + 16 + 16 + 32) // signal_eotf and its parameters
        bits.skip(5 + 2 + 2 + 2) // signal format
        val sourceMinAt = bits.position
        val sourceMin = bits.u(12)
        val sourceMax = bits.u(12)
        bits.skip(10) // source_diagonal
        val blocks = bits.ue()
        val blocksAt = bits.position

        val out = BitWriter(rpu.size + MAX_CURVE_BYTES)
        out.copy(rpu, 0, mapping?.pivotsAt ?: sourceMinAt)
        if (mapping != null) {
            val brightened = mapping.luma.then { black + curve((it - black) * whiteScale) / whiteScale }
            out.pivots(brightened, baseDepth)
            out.copy(rpu, mapping.pivotsEnd, mapping.curveAt)
            out.curve(brightened, fraction)
            out.copy(rpu, mapping.curveEnd, sourceMinAt)
        }
        fun map(pq: Int) = (curve(pq / 4095.0) * 4095).roundToInt().coerceIn(0, 4095).toLong()
        out.put(12, map(sourceMin))
        val peakCode = newPeak?.let { (it * 4095).roundToInt() }
        out.put(12, map(peakCode ?: sourceMax))
        out.copy(rpu, sourceMinAt + 24, blocksAt)

        // The rest starts at a byte, in both: copied with level 1 changed.
        bits.align()
        out.align()
        var peak: Double? = null
        var copied = bits.position
        repeat(blocks) {
            val length = bits.ue()
            val level = bits.u(8)
            val start = bits.position
            if (level == 1) {
                out.copy(rpu, copied, start)
                val (min, max, average) = List(3) { bits.u(12) }
                peak = max / 4095.0
                out.put(12, map(min))
                out.put(12, map(peakCode ?: max))
                out.put(12, map(average))
                copied = bits.position
            }
            bits.position = start + length * 8
        }
        if (bits.position > end * 8) return null
        out.copy(rpu, copied, end * 8)
        return out to peak
    }

    /** Where the luma curve's two parts are, in bits, and the curve itself. */
    private class Mapping(val pivotsAt: Int, val pivotsEnd: Int, val curveAt: Int, val curveEnd: Int, val luma: PiecewiseCurve)

    private fun readMapping(
        bits: BitReader,
        baseDepth: Int,
        enhancementDepth: Int,
        residual: Boolean,
        fraction: Int,
    ): Mapping {
        repeat(3) { bits.ue() } // rpu id, color space, chroma format
        val pivotsAt = bits.position
        var pivotsEnd = 0
        val pivots = List(3) { component ->
            var sum = 0
            List(bits.ue() + 2) {
                sum += bits.u(baseDepth) // each is stored as the distance from the one before
                sum
            }.also { if (component == 0) pivotsEnd = bits.position }
        }
        if (residual) {
            bits.skip(3) // nlq_method_idc
            bits.skip(2 * baseDepth) // nlq_pred_pivot_value
        }
        repeat(2) { bits.ue() } // partitions

        val curveAt = bits.position
        var curveEnd = 0
        val luma = ArrayList<DoubleArray>()
        pivots.forEachIndexed { component, values ->
            repeat(values.size - 1) {
                if (bits.ue() == 0) { // polynomial
                    val order = bits.ue() + 1
                    if (order > 2 || order == 1 && bits.flag()) unsupported("linear interpolation")
                    val coefficients = DoubleArray(order + 1) { bits.coefficient(fraction) }
                    if (component == 0) luma += coefficients
                } else { // MMR
                    if (component == 0) unsupported("MMR for luma")
                    val order = bits.u(2) + 1
                    repeat(1 + order * 7) { bits.coefficient(fraction) }
                }
            }
            if (component == 0) curveEnd = bits.position
        }
        if (residual) {
            repeat(3) {
                bits.skip(enhancementDepth) // nlq_offset
                bits.ue() // vdr_in_max_int
                bits.skip(fraction)
                repeat(2) { // slope, threshold
                    bits.ue()
                    bits.skip(fraction)
                }
            }
        }
        val scale = ((1 shl baseDepth) - 1).toDouble()
        return Mapping(pivotsAt, pivotsEnd, curveAt, curveEnd, PiecewiseCurve(pivots[0], luma, scale))
    }

    /** A curve of polynomial pieces between [pivots]; inputs are code values divided by [scale]. */
    internal class PiecewiseCurve(val pivots: List<Int>, val pieces: List<DoubleArray>, private val scale: Double) {
        private fun value(piece: Int, x: Double) = pieces[piece].foldRight(0.0) { c, sum -> sum * x + c }

        /** This curve followed by [next], approximated with as many pieces as the format allows. */
        fun then(next: (Double) -> Double): PiecewiseCurve {
            // Each new piece lies within one old piece.
            val parts = pieces.indices.filter { pivots[it + 1] > pivots[it] }
                .mapTo(ArrayList()) { Triple(it, pivots[it], pivots[it + 1]) }
            while (parts.size < MAX_PIECES) {
                val widest = parts.indices.maxBy { parts[it].third - parts[it].second }
                val (piece, from, to) = parts[widest]
                if (to - from < 2) break
                parts[widest] = Triple(piece, from, (from + to) / 2)
                parts.add(widest + 1, Triple(piece, (from + to) / 2, to))
            }
            val fitted = parts.map { (piece, from, to) ->
                // The parabola through both ends and the middle.
                val a = from / scale
                val c = to / scale
                val b = (a + c) / 2
                val ya = next(value(piece, a))
                val yb = next(value(piece, b))
                val yc = next(value(piece, c))
                val first = (yb - ya) / (b - a)
                val second = ((yc - yb) / (c - b) - first) / (c - a)
                doubleArrayOf(ya - first * a + second * a * b, first - second * (a + b), second)
            }
            return PiecewiseCurve(listOf(parts[0].second) + parts.map { it.third }, fitted, scale)
        }
    }

    private fun unsupported(what: String): Nothing = throw IndexOutOfBoundsException(what)

    /** Reads big-endian bit fields. */
    private class BitReader(private val data: ByteArray, var position: Int) {
        fun u(count: Int): Int {
            var value = 0
            repeat(count) { value = (value shl 1) or bit() }
            return value
        }

        fun flag() = bit() == 1

        /** Unsigned Exp-Golomb code. */
        fun ue(): Int {
            var zeros = 0
            while (bit() == 0) if (++zeros > 30) unsupported("Exp-Golomb code")
            return (1 shl zeros) - 1 + u(zeros)
        }

        /** A signed whole part (Exp-Golomb) plus [fraction] bits. */
        fun coefficient(fraction: Int): Double {
            val code = ue()
            val whole = if (code % 2 == 1) (code + 1) / 2 else -code / 2
            return whole + (u(fraction).toLong() and 0xFFFFFFFFL) / (1L shl fraction).toDouble()
        }

        fun skip(count: Int) {
            position += count
        }

        fun align() {
            position = (position + 7) / 8 * 8
        }

        private fun bit(): Int = (data[position / 8].toInt() shr (7 - position % 8) and 1).also { position++ }
    }

    private class BitWriter(capacity: Int) {
        val data = ByteArray(capacity)
        var position = 0
            private set

        fun put(count: Int, value: Long) {
            for (i in count - 1 downTo 0) bit((value shr i and 1L).toInt())
        }

        fun copy(source: ByteArray, from: Int, to: Int) {
            for (i in from until to) bit(source[i / 8].toInt() shr (7 - i % 8) and 1)
        }

        fun align() {
            position = (position + 7) / 8 * 8
        }

        /** A mapping that changes nothing (after its ids), with straight lines from 0 to the top code value. */
        fun noOpMapping(baseDepth: Int, fraction: Int) {
            repeat(3) {
                ue(0) // num_pivots_minus2
                put(baseDepth, 0)
                put(baseDepth, (1L shl baseDepth) - 1)
            }
            ue(0) // num_x_partitions_minus1
            ue(0) // num_y_partitions_minus1
            repeat(3) {
                ue(0) // mapping_idc: polynomial
                ue(0) // poly_order_minus1
                bit(0) // linear_interp_flag
                ue(0) // 0
                put(fraction, 0)
                ue(1) // 1
                put(fraction, 0)
            }
        }

        fun pivots(curve: PiecewiseCurve, depth: Int) {
            ue(curve.pivots.size - 2)
            var last = 0
            for (pivot in curve.pivots) {
                put(depth, (pivot - last).toLong())
                last = pivot
            }
        }

        fun curve(curve: PiecewiseCurve, fraction: Int) {
            for (piece in curve.pieces) {
                ue(0) // polynomial
                ue(piece.size - 2) // poly_order_minus1
                if (piece.size == 2) bit(0) // linear_interp_flag
                for (value in piece) {
                    val one = 1L shl fraction
                    val fixed = (value * one).roundToLong()
                    val whole = floor(fixed / one.toDouble()).toInt()
                    ue(if (whole > 0) whole * 2 - 1 else whole * -2)
                    put(fraction, fixed - whole * one)
                }
            }
        }

        private fun ue(value: Int) {
            val length = 32 - (value + 1).countLeadingZeroBits()
            put(length * 2 - 1, value + 1L)
        }

        private fun bit(value: Int) {
            if (value != 0) data[position / 8] = (data[position / 8].toInt() or (0x80 shr position % 8)).toByte()
            position++
        }
    }

    /**
     * Plain profile 8.1 metadata: straight curves, the HDR10 color matrix, a
     * scene peak of 1000 nits. Made with `dovi_tool generate`.
     */
    private const val PROFILE_8_RPU =
        "7c0119080908406136506f003ff801ffc00fffd00000080000068000004000003400000302000003" +
            "01c95980000d7a8959be7f3ac7095991328000004000000302000003000200000300070d8890c061" +
            "82978c23814500000300698f96bfffc000000300000300000300180803e038544030080060399980" +
            "80500000030000030000030120c07d00002000000300000302ded69180"

    private const val RPU_PREFIX = 25
    private const val MAX_PIECES = 8

    /** More than the new curve and the checksum can add. */
    private const val MAX_CURVE_BYTES = 256

    private val crcTable = IntArray(256) { i ->
        var crc = i shl 24
        repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
        crc
    }

    /** CRC-32/MPEG-2. */
    private fun crc32(data: ByteArray, from: Int, to: Int): Int {
        var crc = -1
        for (i in from until to) crc = (crc shl 8) xor crcTable[(crc ushr 24) xor (data[i].toInt() and 0xFF)]
        return crc
    }

    /** Removes the emulation prevention bytes (00 00 03). */
    private fun unescape(nal: ByteArray): ByteArray {
        val out = ByteArray(nal.size)
        var size = 0
        var zeros = 0
        for (b in nal) {
            if (zeros >= 2 && b.toInt() == 3) {
                zeros = 0
                continue
            }
            out[size++] = b
            zeros = if (b.toInt() == 0) zeros + 1 else 0
        }
        return out.copyOf(size)
    }

    private fun escape(nal: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length * 3 / 2 + 1)
        var size = 0
        var zeros = 0
        for (i in 0 until length) {
            val b = nal[i]
            if (zeros >= 2 && b in 0..3) {
                out[size++] = 3
                zeros = 0
            }
            out[size++] = b
            zeros = if (b.toInt() == 0) zeros + 1 else 0
        }
        return out.copyOf(size)
    }
}
