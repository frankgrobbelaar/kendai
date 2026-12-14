package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Sharpened by unsharp masking, the textbook way: the difference from a blurred copy, of [sigma]
 * pixels, is added back [amount] times over, where it's more than paper's grain.
 */
internal fun Plane.sharpened(sigma: Float, amount: Float): Plane {
    val blurred = blurred(sigma)
    val sharp = Plane(width, height)
    for (i in levels.indices) {
        val level = levels[i].toInt() and BYTE
        val difference = level - (blurred.levels[i].toInt() and BYTE)
        sharp.levels[i] =
            if (abs(difference) < GRAIN) levels[i]
            else (level + amount * difference).roundToInt().coerceIn(0, WHITE).toByte()
    }
    return sharp
}

/** Black where it's darker than [darkerThan], white elsewhere. */
internal fun Plane.bilevel(darkerThan: Int): Plane {
    val ink = Plane(width, height)
    for (i in levels.indices) {
        ink.levels[i] = (if ((levels[i].toInt() and BYTE) < darkerThan) 0 else WHITE).toByte()
    }
    return ink
}

/**
 * [picture] without its specks: dark blobs on its luminance, darker than [darkerThan], no more than
 * [size] pixels across either way, that nothing else dark touches. Each is painted over with the
 * paper around it, plane by plane.
 */
internal fun despeckled(picture: Picture, darkerThan: Int, size: Int): Picture {
    val light = picture.luminance().copy()
    val planes = picture.planes.map { it.copy() }
    val speck = IntArray(size * size)
    for (y in 0 until light.height) {
        for (x in 0 until light.width) {
            if (!dark(light, x, y, darkerThan) || !first(light, x, y, darkerThan)) continue
            val count = speckAt(light, x, y, darkerThan, size, speck)
            if (count > 0) paintOver(planes, light, speck, count)
        }
    }
    return Picture(planes)
}

private fun dark(plane: Plane, x: Int, y: Int, darkerThan: Int): Boolean =
    x in 0 until plane.width && y in 0 until plane.height && plane[x, y] < darkerThan

/** Whether the dark pixel at [x], [y] is the first of its blob, reading row by row. */
private fun first(plane: Plane, x: Int, y: Int, darkerThan: Int): Boolean =
    !dark(plane, x - 1, y, darkerThan) && (-1..1).none { dark(plane, x + it, y - 1, darkerThan) }

/**
 * The blob starting at [x], [y], into [speck] by index, and how many pixels it has; 0 if it's more
 * than [size] pixels across either way, so not a speck.
 */
private fun speckAt(
    plane: Plane,
    x: Int,
    y: Int,
    darkerThan: Int,
    size: Int,
    speck: IntArray,
): Int {
    var count = 0
    var next = 0
    var left = x
    var right = x
    var top = y
    var bottom = y
    speck[count++] = y * plane.width + x
    while (next < count) {
        val at = speck[next++]
        val atX = at % plane.width
        val atY = at / plane.width
        for (dy in -1..1) {
            for (dx in -1..1) {
                val nx = atX + dx
                val ny = atY + dy
                val i = ny * plane.width + nx
                if (!dark(plane, nx, ny, darkerThan) || (0 until count).any { speck[it] == i }) {
                    continue
                }
                left = minOf(left, nx)
                right = maxOf(right, nx)
                top = minOf(top, ny)
                bottom = maxOf(bottom, ny)
                if (right - left >= size || bottom - top >= size || count == speck.size) return 0
                speck[count++] = i
            }
        }
    }
    return count
}

/** Paints the [count] pixels of [speck] in each of [planes] with the average of those around. */
private fun paintOver(planes: List<Plane>, light: Plane, speck: IntArray, count: Int) {
    val around = aroundOf(light, speck, count)
    for (plane in planes) {
        val paper =
            if (around.size == 0) WHITE
            else
                (0 until around.size).sumOf { plane.levels[around[it]].toInt() and BYTE } /
                    around.size
        for (s in 0 until count) plane.levels[speck[s]] = paper.toByte()
    }
    for (s in 0 until count) light.levels[speck[s]] = WHITE.toByte()
}

/** The pixels of [plane] touching the [count] pixels of [speck], as often as they touch them. */
private fun aroundOf(plane: Plane, speck: IntArray, count: Int): IntArrayList {
    val around = IntArrayList()
    for (s in 0 until count) {
        val x = speck[s] % plane.width
        val y = speck[s] / plane.width
        for (k in 0 until SIDE * SIDE) {
            val nx = x + k % SIDE - 1
            val ny = y + k / SIDE - 1
            val i = ny * plane.width + nx
            val inside = nx in 0 until plane.width && ny in 0 until plane.height
            if (inside && (0 until count).none { speck[it] == i }) around.add(i)
        }
    }
    return around
}

/** A pixel and those touching it make a square this many pixels across. */
private const val SIDE = 3

/** How small a difference from the blurred copy is left alone as paper's grain, in levels. */
private const val GRAIN = 3
