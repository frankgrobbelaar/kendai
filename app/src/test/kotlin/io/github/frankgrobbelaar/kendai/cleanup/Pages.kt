package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.random.Random

/** Synthetic pages to clean up: paper, lines of words, borders and specks, drawn in levels. */
internal object Pages {
    /**
     * A page [width] by [height] of [paper] with lines of dark words between [margin] pixels of
     * margin, the lines sloping [skew] degrees.
     */
    fun text(
        width: Int = 600,
        height: Int = 800,
        paper: Int = 230,
        ink: Int = 40,
        margin: Int = 60,
        skew: Float = 0f,
        seed: Int = 1,
    ): Plane {
        val plane = Plane(width, height).apply { levels.fill(paper.toByte()) }
        val random = Random(seed)
        var y = margin
        while (y + LINE <= height - margin) {
            var x = margin
            while (x < width - margin) {
                val word = random.nextInt(20, 60).coerceAtMost(width - margin - x)
                fill(plane, x, y, x + word, y + LINE, ink)
                x += word + GAP
            }
            y += LINE + LEADING
        }
        return if (skew == 0f) plane else plane.levelled(-skew, paper)
    }

    /** A page of [paper] alone, with a little noise as paper has. */
    fun blank(width: Int = 600, height: Int = 800, paper: Int = 230, seed: Int = 1): Plane {
        val random = Random(seed)
        return Plane(width, height).apply {
            for (i in levels.indices) levels[i] = (paper + random.nextInt(-4, 5)).toByte()
        }
    }

    /** Fills [plane] from [left] and [top] up to, not including, [right] and [bottom]. */
    fun fill(plane: Plane, left: Int, top: Int, right: Int, bottom: Int, level: Int) {
        for (y in top until bottom) for (x in left until right) plane[x, y] = level
    }

    /** [planes] side by side. */
    fun sideBySide(vararg planes: Plane): Plane {
        val width = planes.sumOf { it.width }
        val joined = Plane(width, planes[0].height)
        var left = 0
        for (plane in planes) {
            for (y in 0 until plane.height) {
                for (x in 0 until plane.width) joined[left + x, y] = plane[x, y]
            }
            left += plane.width
        }
        return joined
    }

    /** How many of [plane]'s levels are darker than [level]. */
    fun darkerThan(plane: Plane, level: Int): Int =
        plane.levels.count { (it.toInt() and 0xFF) < level }

    private const val LINE = 12
    private const val LEADING = 10
    private const val GAP = 12
}
