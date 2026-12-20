package io.github.frankgrobbelaar.kendai.cleanup

/**
 * A black and white picture [width] by [height] pixels, its [bits] a row at a time, each row in
 * whole bytes, the first pixel in a byte's high bit and 0 for black, scaled down to [toWidth] by
 * [toHeight]. A line, a run of black along a row or a column twice as long as a pixel of the new
 * picture is wide or more, stays black wherever it goes, so a line a pixel wide in a fax scanned
 * finer is kept, which taking one pixel in every few, as PDFBox does, could lose. The rest keeps
 * its tone: each new pixel is as dark as the share of black among those it stands for, made black
 * or white by Floyd and Steinberg's error diffusion, so a halftone's or a dither's grey stays grey,
 * rather than every pixel with any black in it going black.
 */
internal fun shrunkFax(
    bits: ByteArray,
    width: Int,
    height: Int,
    toWidth: Int,
    toHeight: Int,
): Plane {
    require(toWidth in 1..width && toHeight in 1..height) { "Only scaled down" }
    return FaxShrinker(bits, width, height, toWidth, toHeight).shrunk()
}

/** Scales a black and white picture down, as [shrunkFax] says. */
private class FaxShrinker(
    private val bits: ByteArray,
    private val width: Int,
    private val height: Int,
    private val toWidth: Int,
    private val toHeight: Int,
) {
    private val rowBytes = (width + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS

    /** The new picture's column each of the picture's columns falls in. */
    private val across = IntArray(width) { (it.toLong() * toWidth / width).toInt() }

    /** How many of the picture's columns each new column stands for. */
    private val columns = IntArray(toWidth).also { counts -> across.forEach { counts[it]++ } }

    /** The shortest run of black along a row or a column that's a line. */
    private val line = LINE_PIXELS * maxOf(ceilDiv(width, toWidth), ceilDiv(height, toHeight))

    private val shrunk = Plane(toWidth, toHeight).apply { levels.fill(WHITE.toByte()) }

    /**
     * How far off black or white each new pixel of the row being made is from its darkness, and of
     * the row below it, carried to them by the diffusion; one more each side, for the edges.
     */
    private var errors = FloatArray(toWidth + 2)
    private var below = FloatArray(toWidth + 2)

    fun shrunk(): Plane {
        markColumnLines()
        var row = 0
        val dark = IntArray(toWidth)
        for (y in 0 until toHeight) {
            dark.fill(0)
            var rows = 0
            while (row < height && down(row) == y) {
                readRow(row, y, dark)
                row++
                rows++
            }
            diffuse(y, dark, rows)
        }
        return shrunk
    }

    /** The new picture's row the picture's [row] falls in. */
    private fun down(row: Int) = (row.toLong() * toHeight / height).toInt()

    private fun isBlack(x: Int, row: Int): Boolean =
        bits[row * rowBytes + x / Byte.SIZE_BITS].toInt() and
            (HIGH_BIT ushr (x % Byte.SIZE_BITS)) == 0

    /** Makes black, in the new picture, each line down a column. */
    private fun markColumnLines() {
        val start = IntArray(width) { NONE }
        for (row in 0..height) {
            for (x in 0 until width) {
                val black = row < height && isBlack(x, row)
                if (black && start[x] == NONE) start[x] = row
                if (!black && start[x] != NONE) {
                    columnRun(x, start[x], row)
                    start[x] = NONE
                }
            }
        }
    }

    /** A run of black down column [x], from [start] to before [end]: made black if it's a line. */
    private fun columnRun(x: Int, start: Int, end: Int) {
        if (end - start < line) return
        for (y in down(start)..down(end - 1)) shrunk[across[x], y] = 0
    }

    /**
     * Reads [row], which falls in the new picture's row [y]: makes black there each line along it,
     * and counts the rest of its black pixels in [dark], by the new column each falls in.
     */
    private fun readRow(row: Int, y: Int, dark: IntArray) {
        var start = NONE
        for (x in 0..width) {
            val black = x < width && isBlack(x, row)
            if (black && start == NONE) start = x
            if (!black && start != NONE) {
                rowRun(start, x, y, dark)
                start = NONE
            }
        }
    }

    /**
     * A run of black along a row, from [start] to before [end], in the new picture's row [y]: made
     * black there if it's a line, or else counted in [dark].
     */
    private fun rowRun(start: Int, end: Int, y: Int, dark: IntArray) {
        if (end - start >= line) {
            for (column in across[start]..across[end - 1]) shrunk[column, y] = 0
        } else {
            for (x in start until end) dark[across[x]]++
        }
    }

    /**
     * Makes the new picture's row [y] black and white, but for its lines' pixels, already black:
     * each pixel as dark as the share of [dark] pixels among the [rows] by its columns it stands
     * for, with what the pixels before it were off by, black if that's half or more, and what it's
     * off by in turn carried on to the pixels to its right and below it, as Floyd and Steinberg's
     * diffusion does.
     */
    private fun diffuse(y: Int, dark: IntArray, rows: Int) {
        for (x in 0 until toWidth) {
            // A line's pixel is black whatever's around it, and carries nothing on.
            if (shrunk[x, y] == 0) continue
            val darkness = dark[x].toFloat() / (columns[x] * rows.coerceAtLeast(1)) + errors[x + 1]
            val off =
                if (darkness >= HALF) {
                    shrunk[x, y] = 0
                    darkness - 1
                } else {
                    darkness
                }
            errors[x + 2] += off * RIGHT
            below[x] += off * BELOW_LEFT
            below[x + 1] += off * BELOW
            below[x + 2] += off * BELOW_RIGHT
        }
        val done = errors.apply { fill(0f) }
        errors = below
        below = done
    }

    private companion object {
        /** How many of the new picture's pixels long a run of black is, at least, to be a line. */
        const val LINE_PIXELS = 2
        const val NONE = -1
        const val HIGH_BIT = 0x80
        const val HALF = 0.5f

        /** Floyd and Steinberg's shares of what a pixel is off by, for each neighbour. */
        const val RIGHT = 7f / 16
        const val BELOW_LEFT = 3f / 16
        const val BELOW = 5f / 16
        const val BELOW_RIGHT = 1f / 16

        fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b
    }
}
