package io.github.frankgrobbelaar.kendai.cleanup

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * A grey page as a PNG of grey levels, or of one bit a pixel if it's only black and white, which is
 * what such a page needs: Android writes every PNG as colour, a page of them a good deal bigger.
 */
internal object GreyPng {
    /** [plane] as a PNG, [bilevel] if its levels are only black and white. */
    fun of(plane: Plane, bilevel: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(SIGNATURE)
        val header = ByteArrayOutputStream()
        DataOutputStream(header).apply {
            writeInt(plane.width)
            writeInt(plane.height)
            writeByte(if (bilevel) 1 else BYTE_BITS)
            writeByte(GREY)
            writeByte(0) // deflate
            writeByte(0) // adaptive filtering
            writeByte(0) // no interlace
        }
        chunk(out, "IHDR", header.toByteArray())
        chunk(out, "IDAT", compressed(plane, bilevel))
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    /**
     * The rows of [plane], each after a byte saying how it's filtered, deflated: grey levels by
     * their difference from the row above, which smooth greys deflate well, bits as they are.
     */
    private fun compressed(plane: Plane, bilevel: Boolean): ByteArray {
        val bytes = ByteArrayOutputStream()
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            DeflaterOutputStream(bytes, deflater).use { deflated ->
                val row =
                    ByteArray(1 + if (bilevel) (plane.width + BIT_MASK) / BITS else plane.width)
                for (y in 0 until plane.height) {
                    row.fill(0)
                    if (bilevel) bitsOf(plane, y, row) else differencesOf(plane, y, row)
                    row[0] = if (bilevel) FILTER_NONE else FILTER_UP
                    deflated.write(row)
                }
            }
        } finally {
            deflater.end()
        }
        return bytes.toByteArray()
    }

    /** Row [y] of [plane] as bits into [row], after its filter byte, white ones set. */
    private fun bitsOf(plane: Plane, y: Int, row: ByteArray) {
        for (x in 0 until plane.width) {
            if (plane[x, y] < HALF) continue
            row[1 + x / BITS] = (row[1 + x / BITS].toInt() or (HIGH_BIT shr x % BITS)).toByte()
        }
    }

    /** Row [y] of [plane] into [row], after its filter byte, as differences from the row above. */
    private fun differencesOf(plane: Plane, y: Int, row: ByteArray) {
        for (x in 0 until plane.width) {
            val above = if (y > 0) plane[x, y - 1] else 0
            row[1 + x] = (plane[x, y] - above).toByte()
        }
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val named = type.toByteArray(Charsets.US_ASCII) + data
        DataOutputStream(out).apply {
            writeInt(data.size)
            write(named)
            writeInt(CRC32().apply { update(named) }.value.toInt())
        }
    }

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val GREY = 0
    private const val FILTER_NONE: Byte = 0
    private const val FILTER_UP: Byte = 2
    private const val BYTE_BITS = 8
    private const val BITS = 8
    private const val BIT_MASK = 7
    private const val HALF = 128
    private const val HIGH_BIT = 0x80
}
