package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * How far a page's lines slope, found by projection profiles (Postl's method): the ink is counted
 * along lines at each slope tried, and the slope whose counts change most sharply from one line to
 * the next is the one the text runs along.
 */
internal object Skew {
    /**
     * The slope of [page]'s lines, in degrees, down to the right as they go across; 0 when there's
     * too little ink darker than [darkerThan], or no clear lines, to tell by.
     */
    fun of(page: Plane, darkerThan: Int): Float {
        val ink = inkOf(page, darkerThan) ?: return 0f
        val coarse = steps(-MOST, MOST, COARSE)
        val scores = coarse.map { ink.score(it) }
        val best = scores.indices.maxBy { scores[it] }
        // A picture's counts hardly change with the slope; lines of text stand out.
        if (scores[best] < scores.average() * CLEAR) return 0f
        val fine = steps(coarse[best] - COARSE, coarse[best] + COARSE, FINE)
        val slope = fine.maxBy { ink.score(it) }
        return if (abs(slope) < LEAST) 0f else slope
    }

    /** The dark pixels away from [page]'s edges, where a scanner's borders are; null if few. */
    private fun inkOf(page: Plane, darkerThan: Int): Ink? {
        val marginX = (page.width * MARGIN).toInt()
        val marginY = (page.height * MARGIN).toInt()
        val xs = IntArrayList()
        val ys = IntArrayList()
        for (y in marginY until page.height - marginY) {
            for (x in marginX until page.width - marginX) {
                if (page[x, y] < darkerThan) {
                    xs.add(x)
                    ys.add(y)
                }
            }
        }
        if (xs.size < LEAST_INK) return null
        return Ink(xs.toArray(), ys.toArray(), page.width, page.height)
    }

    /** The slopes from [from] to [to] degrees, [step] apart. */
    private fun steps(from: Float, to: Float, step: Float): List<Float> =
        (0..((to - from) / step).roundToInt()).map { from + it * step }

    /** Dark pixels at [xs] and [ys], on a page [width] by [height]. */
    private class Ink(val xs: IntArray, val ys: IntArray, width: Int, height: Int) {
        private val offset = (width * tan(Math.toRadians(MOST.toDouble() + COARSE))).toInt() + 1
        private val counts = IntArray(height + 2 * offset + 1)

        /**
         * How sharply the ink's counts change from one line to the next, along lines sloping
         * [degrees]: the sum of the squares of the changes.
         */
        fun score(degrees: Float): Double {
            val slope = tan(Math.toRadians(degrees.toDouble()))
            counts.fill(0)
            for (i in xs.indices) {
                counts[(ys[i] - xs[i] * slope).roundToInt() + offset]++
            }
            var sum = 0.0
            for (line in 1 until counts.size) {
                val change = (counts[line] - counts[line - 1]).toDouble()
                sum += change * change
            }
            return sum
        }
    }

    /**
     * The steepest slope looked for, in degrees: past a scanner's, as far as a careless photo's.
     */
    private const val MOST = 6f
    private const val COARSE = 0.5f
    private const val FINE = 0.05f

    /** A slope too small to be worth turning the page for, in degrees. */
    private const val LEAST = 0.08f

    /** How much more the best slope's score must be than the average, for lines to be clear. */
    private const val CLEAR = 1.5

    /** How much of each side is left out, where a scanner's dark borders are. */
    private const val MARGIN = 0.05f
    private const val LEAST_INK = 400
}

/** A list of ints that grows as they're added, without boxing them. */
internal class IntArrayList {
    private var items = IntArray(INITIAL)
    var size = 0
        private set

    fun add(item: Int) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = item
    }

    operator fun get(index: Int): Int = items[index]

    fun toArray(): IntArray = items.copyOf(size)

    private companion object {
        const val INITIAL = 1024
    }
}
