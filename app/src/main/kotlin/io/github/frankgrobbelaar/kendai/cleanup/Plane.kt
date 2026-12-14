package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One channel of a page's picture: [width] by [height] levels, row by row, each from 0 for black to
 * 255 for white. A grey page has one; a colour page has three, red, green and blue.
 */
class Plane(val width: Int, val height: Int, val levels: ByteArray = ByteArray(width * height)) {
    init {
        require(width > 0 && height > 0 && levels.size == width * height) {
            "A plane of $width × $height with ${levels.size} levels"
        }
    }

    operator fun get(x: Int, y: Int): Int = levels[y * width + x].toInt() and BYTE

    operator fun set(x: Int, y: Int, level: Int) {
        levels[y * width + x] = level.toByte()
    }

    /** How many of its levels are each of the 256. */
    fun histogram(): IntArray {
        val counts = IntArray(LEVELS)
        for (level in levels) counts[level.toInt() and BYTE]++
        return counts
    }

    /** A copy [factor] times smaller each way, each level the average of those it covers. */
    fun shrunk(factor: Int): Plane {
        val f = factor.coerceAtMost(minOf(width, height))
        if (f <= 1) return this
        val small = Plane(width / f, height / f)
        val sums = IntArray(small.width)
        val area = f * f
        for (y in 0 until small.height) {
            sums.fill(0)
            for (row in y * f until (y + 1) * f) {
                val start = row * width
                for (x in 0 until small.width * f) {
                    sums[x / f] += levels[start + x].toInt() and BYTE
                }
            }
            val out = y * small.width
            for (x in 0 until small.width) small.levels[out + x] = (sums[x] / area).toByte()
        }
        return small
    }

    /** Turned [quarters] quarter turns clockwise. */
    fun turned(quarters: Int): Plane {
        val q = Math.floorMod(quarters, TURN)
        if (q == 0) return this
        val turned = if (q == 2) Plane(width, height) else Plane(height, width)
        for (y in 0 until turned.height) {
            for (x in 0 until turned.width) {
                turned[x, y] =
                    when (q) {
                        1 -> this[y, height - 1 - x]
                        2 -> this[width - 1 - x, height - 1 - y]
                        else -> this[width - 1 - y, x]
                    }
            }
        }
        return turned
    }

    /** The part from [left] and [top] up to, but not including, [right] and [bottom]. */
    fun cropped(left: Int, top: Int, right: Int, bottom: Int): Plane {
        require(
            left in 0 until right && right <= width && top in 0 until bottom && bottom <= height
        )
        if (PixelBox(left, top, right, bottom) == PixelBox(0, 0, width, height)) return this
        val part = Plane(right - left, bottom - top)
        for (y in top until bottom) {
            System.arraycopy(
                levels,
                y * width + left,
                part.levels,
                (y - top) * part.width,
                part.width,
            )
        }
        return part
    }

    /**
     * Turned about its middle so that lines sloping [skew] degrees, down to the right as they go
     * across, come out level. The corners turned in are [fill].
     */
    fun levelled(skew: Float, fill: Int): Plane {
        val radians = Math.toRadians(skew.toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        val middleX = (width - 1) / 2.0
        val middleY = (height - 1) / 2.0
        val level = Plane(width, height)
        for (y in 0 until height) {
            val down = y - middleY
            // Where the row's first pixel comes from, moving along the sloping line for each pixel.
            var fromX = middleX - middleX * cos - down * sin
            var fromY = middleY - middleX * sin + down * cos
            val row = y * width
            for (x in 0 until width) {
                level.levels[row + x] = sample(fromX, fromY, fill).toByte()
                fromX += cos
                fromY += sin
            }
        }
        return level
    }

    /** The level at [x], [y], between pixels, blended from the four around it; [fill] outside. */
    private fun sample(x: Double, y: Double, fill: Int): Int {
        if (x !in 0.0..(width - 1.0) || y !in 0.0..(height - 1.0)) return fill
        val left = floor(x).toInt().coerceAtMost(width - 2).coerceAtLeast(0)
        val top = floor(y).toInt().coerceAtMost(height - 2).coerceAtLeast(0)
        val right = (left + 1).coerceAtMost(width - 1)
        val bottom = (top + 1).coerceAtMost(height - 1)
        val across = x - left
        val down = y - top
        val upper = this[left, top] + (this[right, top] - this[left, top]) * across
        val lower = this[left, bottom] + (this[right, bottom] - this[left, bottom]) * across
        return (upper + (lower - upper) * down).roundToInt()
    }

    /** Blurred as a Gaussian of [sigma] pixels blurs, across and then down. */
    fun blurred(sigma: Float): Plane {
        val kernel = gaussian(sigma)
        val across = Plane(width, height)
        val radius = kernel.size / 2
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var sum = 0
                for (k in kernel.indices) {
                    val from = (x + k - radius).coerceIn(0, width - 1)
                    sum += (levels[row + from].toInt() and BYTE) * kernel[k]
                }
                across.levels[row + x] = ((sum + HALF_WEIGHT) shr WEIGHT_BITS).toByte()
            }
        }
        val blurred = Plane(width, height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var sum = 0
                for (k in kernel.indices) {
                    val from = (y + k - radius).coerceIn(0, height - 1)
                    sum += (across.levels[from * width + x].toInt() and BYTE) * kernel[k]
                }
                blurred.levels[y * width + x] = ((sum + HALF_WEIGHT) shr WEIGHT_BITS).toByte()
            }
        }
        return blurred
    }

    fun copy(): Plane = Plane(width, height, levels.copyOf())
}

/**
 * Otsu's threshold for [histogram]: the level that best splits it into a dark class and a light
 * one, those below it and those at it or above, by the variance between the two.
 */
internal fun otsu(histogram: IntArray): Int {
    val total = histogram.sum().toDouble()
    if (total == 0.0) return LEVELS / 2
    var sumAll = 0.0
    for (level in histogram.indices) sumAll += level.toDouble() * histogram[level]
    var darkCount = 0.0
    var darkSum = 0.0
    var best = 0.0
    var threshold = LEVELS / 2
    for (level in 0 until LEVELS - 1) {
        darkCount += histogram[level]
        darkSum += level.toDouble() * histogram[level]
        val lightCount = total - darkCount
        if (darkCount == 0.0 || lightCount == 0.0) continue
        val darkMean = darkSum / darkCount
        val lightMean = (sumAll - darkSum) / lightCount
        val between = darkCount * lightCount * (darkMean - lightMean) * (darkMean - lightMean)
        if (between > best) {
            best = between
            threshold = level + 1
        }
    }
    return threshold
}

/** The level that [fraction] of [histogram]'s levels are at or below. */
internal fun percentile(histogram: IntArray, fraction: Float): Int {
    val wanted = histogram.sum() * fraction
    var count = 0
    for (level in histogram.indices) {
        count += histogram[level]
        if (count >= wanted) return level
    }
    return LEVELS - 1
}

/** A Gaussian of [sigma] pixels, out to three sigmas, its weights adding up to 1 [WEIGHT_BITS]. */
private fun gaussian(sigma: Float): IntArray {
    val radius = ceil(SIGMAS * sigma).toInt().coerceAtLeast(1)
    val weights =
        DoubleArray(2 * radius + 1) { i ->
            val distance = (i - radius).toDouble()
            exp(-distance * distance / (2.0 * sigma * sigma))
        }
    val sum = weights.sum()
    val kernel = IntArray(weights.size) { (weights[it] / sum * (1 shl WEIGHT_BITS)).roundToInt() }
    // What rounding lost or gained goes to the middle, so a flat plane stays as it is.
    kernel[radius] += (1 shl WEIGHT_BITS) - kernel.sum()
    return kernel
}

internal const val BYTE = 0xFF
internal const val LEVELS = 256
internal const val WHITE = 255
private const val TURN = 4
private const val SIGMAS = 3
private const val WEIGHT_BITS = 12
private const val HALF_WEIGHT = 1 shl (WEIGHT_BITS - 1)
