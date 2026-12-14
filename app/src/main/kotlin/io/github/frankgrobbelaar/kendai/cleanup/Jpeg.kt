package io.github.frankgrobbelaar.kendai.cleanup

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Baseline JPEGs of grey pages, which Android can't write, as Bitmap.compress always writes red,
 * green and blue. Written from the JPEG standard, ITU-T T.81, with the example tables of its Annex
 * K, scaled by quality as the IJG's encoder scales them, as most encoders do.
 */
internal object Jpeg {
    /** [plane] as a JPEG of one grey component, at [quality], from 1 to 100. */
    fun grey(plane: Plane, quality: Int): ByteArray {
        val table = tableFor(quality)
        val out = ByteArrayOutputStream()
        header(out, plane.width, plane.height, table)
        val bits = Bits(out)
        val block = FloatArray(AREA)
        var dc = 0
        for (top in 0 until plane.height step SIDE) {
            for (left in 0 until plane.width step SIDE) {
                transform(plane, left, top, block)
                dc = encode(block, table, dc, bits)
            }
        }
        bits.finish()
        out.write(MARKER)
        out.write(END)
        return out.toByteArray()
    }

    /**
     * The quality [jpeg] was written at, on the IJG's scale, as its first quantization table says
     * against the standard's: null if it isn't a JPEG with one.
     */
    fun qualityOf(jpeg: ByteArray): Int? = tableIn(jpeg)?.let { qualityOfTable(jpeg, it) }

    /** Where [jpeg]'s first quantization table is, before its first scan; null if it hasn't one. */
    private fun tableIn(jpeg: ByteArray): Int? {
        val isJpeg = jpeg.size > 2 && jpeg.byteAt(0) == MARKER && jpeg.byteAt(1) == START
        var at = if (isJpeg) 2 else jpeg.size
        var table: Int? = null
        while (table == null && at + SEGMENT_HEAD <= jpeg.size && jpeg.byteAt(at) == MARKER) {
            val marker = jpeg.byteAt(at + 1)
            val length =
                jpeg.byteAt(at + 2) shl Byte.SIZE_BITS or jpeg.byteAt(at + SEGMENT_HEAD - 1)
            when {
                // Fill before a marker.
                marker == MARKER -> at++
                marker == QUANTIZATION -> table = at + SEGMENT_HEAD
                marker == SCAN || length < 2 -> at = jpeg.size
                else -> at += 2 + length
            }
        }
        return table
    }

    /** The quality of the quantization table at [at] in [jpeg], if it's whole. */
    private fun qualityOfTable(jpeg: ByteArray, at: Int): Int? {
        // A table of 16-bit values says so in its first byte's high nibble.
        val wide = jpeg.byteAt(at) shr NIBBLE != 0
        val size = if (wide) 2 else 1
        if (at + 1 + AREA * size > jpeg.size) return null
        var percent = 0.0
        for (i in 0 until AREA) {
            val start = at + 1 + i * size
            val value =
                if (wide) jpeg.byteAt(start) shl Byte.SIZE_BITS or jpeg.byteAt(start + 1)
                else jpeg.byteAt(start)
            percent += value * PERCENT.toDouble() / LUMINANCE[ZIGZAG[i]]
        }
        // The scale tableFor uses, undone.
        val scale = percent / AREA
        val quality = if (scale <= PERCENT) (DOUBLE_SCALE - scale) / 2 else HALF_SCALE / scale
        return quality.roundToInt().coerceIn(1, MOST_QUALITY)
    }

    private fun ByteArray.byteAt(i: Int) = this[i].toInt() and BYTE

    /** The luminance table at [quality], each value the base table's, scaled. */
    private fun tableFor(quality: Int): IntArray {
        val q = quality.coerceIn(1, MOST_QUALITY)
        val scale = if (q < HALF_QUALITY) HALF_SCALE / q else DOUBLE_SCALE - 2 * q
        return IntArray(AREA) {
            ((LUMINANCE[it] * scale + PERCENT / 2) / PERCENT).coerceIn(1, BYTE)
        }
    }

    /**
     * The 8 by 8 block of [plane] at [left] and [top], its edge repeated past the picture's, as the
     * cosines of its levels, by the standard's forward DCT, into [block].
     */
    private fun transform(plane: Plane, left: Int, top: Int, block: FloatArray) {
        val rows = FloatArray(AREA)
        for (y in 0 until SIDE) {
            val row = minOf(top + y, plane.height - 1) * plane.width
            for (u in 0 until SIDE) {
                var sum = 0f
                for (x in 0 until SIDE) {
                    val level =
                        plane.levels[row + minOf(left + x, plane.width - 1)].toInt() and BYTE
                    sum += COSINES[u * SIDE + x] * (level - LEVEL_SHIFT)
                }
                rows[y * SIDE + u] = sum
            }
        }
        for (v in 0 until SIDE) {
            for (u in 0 until SIDE) {
                var sum = 0f
                for (y in 0 until SIDE) sum += COSINES[v * SIDE + y] * rows[y * SIDE + u]
                block[v * SIDE + u] = sum
            }
        }
    }

    /**
     * [block], quantized by [table] and Huffman coded into [bits], its DC as the change from the
     * last block's, [dc]: the block's own DC.
     */
    private fun encode(block: FloatArray, table: IntArray, dc: Int, bits: Bits): Int {
        val first = (block[0] / table[0]).roundToInt()
        val change = first - dc
        val dcSize = sizeOf(change)
        bits.write(DC.codes[dcSize], DC.sizes[dcSize])
        bits.write(extraBits(change, dcSize), dcSize)
        var zeros = 0
        for (i in 1 until AREA) {
            val at = ZIGZAG[i]
            val value = (block[at] / table[at]).roundToInt()
            if (value == 0) {
                zeros++
                continue
            }
            while (zeros >= RUN) {
                bits.write(AC.codes[ZERO_RUN], AC.sizes[ZERO_RUN])
                zeros -= RUN
            }
            val size = sizeOf(value)
            val symbol = (zeros shl NIBBLE) or size
            bits.write(AC.codes[symbol], AC.sizes[symbol])
            bits.write(extraBits(value, size), size)
            zeros = 0
        }
        if (zeros > 0) bits.write(AC.codes[END_OF_BLOCK], AC.sizes[END_OF_BLOCK])
        return first
    }

    /** How many bits [value]'s size takes: its category in the standard. */
    private fun sizeOf(value: Int): Int = Int.SIZE_BITS - Integer.numberOfLeadingZeros(abs(value))

    /** The bits after a value's category: the value, or one less than it if it's negative. */
    private fun extraBits(value: Int, size: Int): Int =
        if (value >= 0) value else value + (1 shl size) - 1

    /** The markers before the coded blocks: a baseline frame of one component, and its tables. */
    private fun header(out: ByteArrayOutputStream, width: Int, height: Int, table: IntArray) {
        out.write(byteArrayOf(MARKER.toByte(), START.toByte()))
        val tables = ByteArray(AREA) { table[ZIGZAG[it]].toByte() }
        out.segment(QUANTIZATION, byteArrayOf(0) + tables)
        val frame = byteArrayOf(PRECISION.toByte()) + twoBytes(height) + twoBytes(width)
        out.segment(FRAME, frame + byteArrayOf(1, 1, SAMPLING.toByte(), 0))
        out.segment(
            HUFFMAN,
            byteArrayOf(0) + DC_BITS + DC_VALUES + byteArrayOf(AC_TABLE) + AC_BITS + AC_VALUES,
        )
        out.segment(SCAN, byteArrayOf(1, 1, 0, 0, (AREA - 1).toByte(), 0))
    }

    private fun ByteArrayOutputStream.segment(marker: Int, body: ByteArray) {
        write(byteArrayOf(MARKER.toByte(), marker.toByte()) + twoBytes(body.size + 2))
        write(body)
    }

    private fun twoBytes(value: Int) =
        byteArrayOf((value shr Byte.SIZE_BITS).toByte(), value.toByte())

    /** A Huffman table's [codes] and their [sizes] in bits, for each symbol. */
    private class Huffman(bits: ByteArray, values: ByteArray) {
        val codes = IntArray(SYMBOLS)
        val sizes = IntArray(SYMBOLS)

        init {
            // As the standard's Annex C makes them: each length's codes in turn, counting up.
            var code = 0
            var k = 0
            for (length in 1..bits.size) {
                repeat(bits[length - 1].toInt()) {
                    val symbol = values[k++].toInt() and BYTE
                    codes[symbol] = code++
                    sizes[symbol] = length
                }
                code = code shl 1
            }
        }
    }

    /** Bits written to [out] a byte at a time, a 0 stuffed after each 0xFF, as the standard has. */
    private class Bits(private val out: ByteArrayOutputStream) {
        private var buffer = 0
        private var count = 0

        fun write(value: Int, size: Int) {
            for (i in size - 1 downTo 0) {
                buffer = (buffer shl 1) or ((value shr i) and 1)
                if (++count == Byte.SIZE_BITS) flush()
            }
        }

        /** The last byte filled with 1s. */
        fun finish() {
            if (count > 0) write((1 shl (Byte.SIZE_BITS - count)) - 1, Byte.SIZE_BITS - count)
        }

        private fun flush() {
            out.write(buffer)
            if (buffer == BYTE) out.write(0)
            buffer = 0
            count = 0
        }
    }

    private const val SIDE = 8
    private const val AREA = SIDE * SIDE
    private const val BYTE = 0xFF
    private const val LEVEL_SHIFT = 128
    private const val MOST_QUALITY = 100
    private const val HALF_QUALITY = 50
    private const val HALF_SCALE = 5000
    private const val DOUBLE_SCALE = 200
    private const val PERCENT = 100
    private const val PRECISION = 8
    private const val SAMPLING = 0x11
    private const val AC_TABLE: Byte = 0x10
    private const val SYMBOLS = 256
    private const val RUN = 16
    private const val NIBBLE = 4
    private const val ZERO_RUN = 0xF0
    private const val END_OF_BLOCK = 0
    private const val MARKER = 0xFF
    private const val START = 0xD8
    private const val END = 0xD9
    private const val QUANTIZATION = 0xDB
    private const val FRAME = 0xC0
    private const val HUFFMAN = 0xC4
    private const val SCAN = 0xDA

    /** The luminance quantization table of T.81's Table K.1, row by row. */
    private val LUMINANCE =
        numbersOf(
            "16 11 10 16 24 40 51 61 " +
                "12 12 14 19 26 58 60 55 " +
                "14 13 16 24 40 57 69 56 " +
                "14 17 22 29 51 87 80 62 " +
                "18 22 37 56 68 109 103 77 " +
                "24 35 55 64 81 104 113 92 " +
                "49 64 78 87 103 121 120 101 " +
                "72 92 95 98 112 100 103 99"
        )

    /** Where each coefficient in turn is in a block, row by row: the standard's zigzag. */
    private val ZIGZAG =
        IntArray(AREA).also { order ->
            var i = 0
            for (sum in 0..2 * (SIDE - 1)) {
                val rows = maxOf(0, sum - SIDE + 1)..minOf(sum, SIDE - 1)
                for (row in if (sum % 2 == 0) rows.reversed() else rows) {
                    order[i++] = row * SIDE + sum - row
                }
            }
        }

    /** The forward DCT's cosines: C(u) / 2 × cos((2x + 1)uπ / 16), for u, then x. */
    private val COSINES =
        FloatArray(AREA) {
            val u = it / SIDE
            val x = it % SIDE
            val c = if (u == 0) 1 / sqrt(2.0) else 1.0
            (c / 2 * cos((2 * x + 1) * u * PI / (2 * SIDE))).toFloat()
        }

    /** The DC and AC luminance Huffman tables of T.81's Tables K.3 and K.5. */
    private val DC_BITS = bytesOf("00010501010101010100000000000000")
    private val DC_VALUES = ByteArray(DC_SYMBOLS) { it.toByte() }
    private val AC_BITS = bytesOf("0002010303020403050504040000017d")
    private val AC_VALUES =
        bytesOf(
            "01020300041105122131410613516107227114328191a1082342b1c11552d1f02433627282090a16" +
                "1718191a25262728292a3435363738393a434445464748494a535455565758595a636465666768" +
                "696a737475767778797a838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4" +
                "b5b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae1e2e3e4e5e6e7e8e9eaf1f2f3f4f5" +
                "f6f7f8f9fa"
        )
    private val DC = Huffman(DC_BITS, DC_VALUES)
    private val AC = Huffman(AC_BITS, AC_VALUES)

    private fun numbersOf(numbers: String) = numbers.split(' ').map(String::toInt).toIntArray()

    private fun bytesOf(hex: String) =
        ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(HEX).toByte() }

    private const val HEX = 16

    /** A segment's marker and length, before what's in it. */
    private const val SEGMENT_HEAD = 4
    private const val DC_SYMBOLS = 12
}
