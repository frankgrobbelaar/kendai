package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.abs

/**
 * What a whitened copy of a page can't see, which the crop keeps all the same: pale colours, which
 * whitening takes for paper, and on a page that isn't whitened, anything lighter or darker than its
 * paper, as a soft gradient, a pale wash or a screen tone is. A page's paper is the colour of its
 * lightest pixels; one whose lightest colour is more tinted than paper is shows no paper, and it's
 * all art, as a comic's page drawn edge to edge in pale colours is.
 */
internal object Art {
    /**
     * The box round the art on a page, level, as it looks, [light], and in [colours] if it's in
     * colour, its paper as light as [paper]: leaving out its [marks], which are its content or what
     * the crop cuts, and specks no more than [speck] pixels across. Pixels lighter or darker than
     * the paper count only if the page [keepsShades], as one that isn't whitened does. Null if
     * there's none.
     */
    fun boxOf(
        light: Plane,
        colours: List<Plane>?,
        paper: Int,
        marks: Mask,
        speck: Int,
        keepsShades: Boolean,
    ): PixelBox? {
        val paperColour = colours?.let { paperOf(light, it, paper, marks) }
        if (paperColour != null && paperColour.spread > PAPER_TINT) {
            return PixelBox(0, 0, light.width, light.height)
        }
        val art = Plane(light.width, light.height).apply { levels.fill(WHITE.toByte()) }
        for (y in 0 until light.height) {
            for (x in 0 until light.width) {
                if (marks[x, y]) continue
                val level = light[x, y]
                val shaded = keepsShades && abs(level - paper) > CONTRAST
                if (shaded || (paperColour?.tintAt(x, y, level) ?: 0f) > TINT) art[x, y] = 0
            }
        }
        val blobs = Blobs.of(art, HALF_WHITE).filter { it.extent > speck }
        return blobs
            .map { PixelBox(it.left, it.top, it.right + 1, it.bottom + 1) }
            .reduceOrNull(PixelBox::union)
    }

    /** The colour of the paper in [colours], as light as [paper]: its unmarked pixels' that are. */
    private fun paperOf(light: Plane, colours: List<Plane>, paper: Int, marks: Mask): PaperColour {
        val sums = LongArray(colours.size)
        var count = 0L
        for (y in 0 until light.height) {
            for (x in 0 until light.width) {
                if (marks[x, y] || light[x, y] < paper) continue
                colours.forEachIndexed { i, plane -> sums[i] += plane[x, y].toLong() }
                count++
            }
        }
        val (red, green, blue) =
            if (count == 0L) List(colours.size) { paper.toFloat() }
            else sums.map { it / count.toFloat() }
        return PaperColour(colours, paper, red, green, blue)
    }

    /** The colour of the paper in [colours], as light as [paper]: its [red], [green] and [blue]. */
    private class PaperColour(
        val colours: List<Plane>,
        val paper: Int,
        val red: Float,
        val green: Float,
        val blue: Float,
    ) {
        /** How far apart its red, green and blue are. */
        val spread: Float
            get() = maxOf(red, green, blue) - minOf(red, green, blue)

        /**
         * How far the pixel at [x], [y], as light as [level], is tinted away from this paper: its
         * own red, green and blue apart, less the paper's, darkened as the pixel is, so a shadow on
         * yellowed paper isn't tinted.
         */
        fun tintAt(x: Int, y: Int, level: Int): Float {
            val r = colours[0][x, y]
            val g = colours[1][x, y]
            val b = colours[2][x, y]
            val dark = level / paper.coerceAtLeast(1).toFloat()
            return maxOf(
                abs(r - g - (red - green) * dark),
                abs(g - b - (green - blue) * dark),
                abs(r - b - (red - blue) * dark),
            )
        }
    }

    /**
     * How far apart a paper's red, green and blue are at most: cream, yellowed with age, has them
     * up to about 60 apart, as 240, 225 and 180 are, where a pale yellow drawn is 100 or more.
     */
    private const val PAPER_TINT = 64

    /** Half way from black to white, which art is darker than on the plane that marks it. */
    private const val HALF_WHITE = 128
}
