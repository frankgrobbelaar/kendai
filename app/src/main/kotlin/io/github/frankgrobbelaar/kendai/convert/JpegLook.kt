package io.github.frankgrobbelaar.kendai.convert

/**
 * What a JPEG's markers say about whether a Kindle shows it as it should. Kindles ignore the EXIF
 * orientation that turns a camera's picture upright, and older ones don't show progressive or CMYK
 * JPEGs, so those are drawn again as plain baseline ones. Written from the JPEG standard (ITU-T
 * T.81) and the EXIF specification.
 */
internal object JpegLook {
    /** Whether [jpeg] is progressive, CMYK, or turned by its EXIF orientation. */
    fun needsRedrawing(jpeg: ByteArray): Boolean {
        var at = 2
        var verdict: Boolean? = null
        while (verdict == null && at + SEGMENT_HEAD <= jpeg.size && jpeg.byteAt(at) == MARKER) {
            val marker = jpeg.byteAt(at + 1)
            when {
                marker == MARKER -> at++
                marker == SCAN -> verdict = false
                marker in SEQUENTIAL -> verdict = isCmyk(jpeg, at)
                marker in FRAMES && marker !in NOT_FRAMES -> verdict = true
                marker == APP1 && orientationIn(jpeg, at) > 1 -> verdict = true
                else -> at += LENGTH_AT + jpeg.u16(at + LENGTH_AT)
            }
        }
        return verdict ?: false
    }

    /** Whether the frame header at [at] says four components: cyan, magenta, yellow and black. */
    private fun isCmyk(jpeg: ByteArray, at: Int): Boolean =
        at + COMPONENTS_AT < jpeg.size && jpeg.byteAt(at + COMPONENTS_AT) == CMYK_COMPONENTS

    /** The orientation the APP1 segment at [at] gives, from 1 to 8, or 1 if it gives none. */
    private fun orientationIn(jpeg: ByteArray, at: Int): Int {
        val start = at + SEGMENT_HEAD
        val end = minOf(at + LENGTH_AT + jpeg.u16(at + LENGTH_AT), jpeg.size)
        val tiff = start + EXIF.size
        val isExif = tiff + TIFF_HEADER <= end && EXIF.indices.all { jpeg[start + it] == EXIF[it] }
        return (if (isExif) orientationInTiff(jpeg, tiff, end) else null) ?: 1
    }

    /** The orientation in the TIFF data at [tiff], which ends at [end], or null if it has none. */
    private fun orientationInTiff(jpeg: ByteArray, tiff: Int, end: Int): Int? {
        val big = jpeg.byteAt(tiff) == 'M'.code
        fun u16(i: Int) =
            if (big) jpeg.u16(i) else jpeg.byteAt(i) or (jpeg.byteAt(i + 1) shl Byte.SIZE_BITS)
        val offset =
            if (big) (u16(tiff + IFD_AT) shl Short.SIZE_BITS) or u16(tiff + IFD_AT + 2)
            else u16(tiff + IFD_AT)
        val directory = tiff + offset
        if (directory < tiff || directory + 2 > end) return null
        val entries = (0 until u16(directory)).map { directory + 2 + it * ENTRY }
        return entries
            .firstOrNull { it + ENTRY <= end && u16(it) == ORIENTATION }
            ?.let { u16(it + VALUE_AT) }
            ?.takeIf { it in 1..MOST_ORIENTATION }
    }

    private fun ByteArray.byteAt(at: Int) = this[at].toInt() and BYTE_MASK

    private fun ByteArray.u16(at: Int) = (byteAt(at) shl Byte.SIZE_BITS) or byteAt(at + 1)

    private const val BYTE_MASK = 0xFF
    private const val MARKER = 0xFF
    private const val APP1 = 0xE1
    private const val SCAN = 0xDA
    private const val SEGMENT_HEAD = 4
    private const val LENGTH_AT = 2
    private const val IFD_AT = 4
    private const val MOST_ORIENTATION = 8
    private const val COMPONENTS_AT = 9
    private const val CMYK_COMPONENTS = 4
    private const val TIFF_HEADER = 8
    private const val ENTRY = 12
    private const val VALUE_AT = 8
    private const val ORIENTATION = 0x0112
    private val SEQUENTIAL = 0xC0..0xC1
    private val FRAMES = 0xC2..0xCF

    /** The markers among the frames' that are tables, not frames. */
    private val NOT_FRAMES = setOf(0xC4, 0xC8, 0xCC)
    private val EXIF = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
}
