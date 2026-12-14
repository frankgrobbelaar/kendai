package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/** Synthetic pages to clean up: paper, lines of words, borders and specks, drawn in levels. */
internal object Pages {
    private const val MM_PER_INCH = 25.4f
    private const val POINTS_PER_INCH = 72f

    /** The resolution an A4 page is drawn at to be looked at, 1,600 pixels long. */
    const val A4_LOOK_DPI = LOOK_SIDE * MM_PER_INCH / 297f

    /** The resolution a two-page A4 spread is drawn at to be looked at, 1,600 pixels wide. */
    const val SPREAD_LOOK_DPI = LOOK_SIDE * MM_PER_INCH / 420f

    /** An A4 page of paper drawn at [dpi], with a little noise. */
    fun a4(dpi: Float = A4_LOOK_DPI): Plane = sized(210f, 297f, dpi)

    /** A two-page A4 spread of paper drawn at [dpi], with a little noise. */
    fun spread(dpi: Float = SPREAD_LOOK_DPI): Plane = sized(420f, 297f, dpi)

    private fun sized(widthMm: Float, heightMm: Float, dpi: Float): Plane =
        blank(pixels(widthMm, dpi), pixels(heightMm, dpi), PAPER)

    private fun pixels(mm: Float, dpi: Float): Int = (mm * dpi / MM_PER_INCH).roundToInt()

    /**
     * [page], drawn at [dpi], as a scanner leaves it: its dark lid along the top and the right, a
     * book's shadow [shadowMm] into its left and [specks] of dust 0.5 to 1.2 mm across drawn on it,
     * then blurred a little, as scanning it and drawing it smaller do.
     */
    fun scanned(page: Plane, dpi: Float, specks: Int, shadowMm: Float = 0f, seed: Int = 1): Plane {
        val shadow = pixels(shadowMm, dpi)
        for (y in 0 until page.height) {
            for (x in 0 until shadow) page[x, y] = page[x, y] - SHADOW * (shadow - x) / shadow
        }
        fill(page, 0, 0, page.width, pixels(LID_TOP_MM, dpi), LID)
        fill(page, page.width - pixels(LID_SIDE_MM, dpi), 0, page.width, page.height, LID)
        val random = Random(seed)
        val margin = pixels(DUST_MARGIN_MM, dpi)
        repeat(specks) {
            val x = random.nextInt(margin, page.width - margin)
            val y = random.nextInt(margin, page.height - margin)
            val across = SPECKS_MM[random.nextInt(SPECKS_MM.size)]
            disc(page, x, y, across * dpi / MM_PER_INCH / 2, DUST)
        }
        return page.blurred(BLUR)
    }

    /** Fills the disc [radius] pixels round [x], [y] on [plane] with [level]. */
    private fun disc(plane: Plane, x: Int, y: Int, radius: Float, level: Int) {
        val reach = ceil(radius).toInt()
        for (dy in -reach..reach) {
            for (dx in -reach..reach) {
                if (dx * dx + dy * dy <= radius * radius) plane[x + dx, y + dy] = level
            }
        }
    }

    /**
     * Small print [points] high at [dpi]: each letter a ring as big as an x, every third with a
     * stem rising as a d's does if [rising], set [apart] pixels apart, with spaces between words.
     */
    class Print(
        points: Float,
        dpi: Float,
        private val apart: Int = 1,
        private val rising: Boolean = true,
    ) {
        private val em = points / POINTS_PER_INCH * dpi
        private val tall = (em * ASCENDER).roundToInt()
        private val small = (em * X_HEIGHT).roundToInt()
        private val wide = (em * LETTER).roundToInt()
        private val space = (em * SPACE).roundToInt()

        /** How far apart its lines are, in pixels. */
        val leading = (em * LEADING_EMS).roundToInt()

        /** Prints [words], each that many letters long, from [left] along [top] of [plane]. */
        fun line(plane: Plane, left: Int, top: Int, words: List<Int>) {
            val baseline = top + tall
            var x = left
            var letters = 0
            for (word in words) {
                repeat(word) {
                    fill(plane, x, baseline - small, x + wide, baseline, INK)
                    fill(plane, x + 1, baseline - small + 1, x + wide - 1, baseline - 1, PAPER)
                    if (rising && letters % 3 == 0) {
                        fill(plane, x + wide - 1, top, x + wide, baseline, INK)
                    }
                    letters++
                    x += wide + apart
                }
                x += space
            }
        }
    }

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

    /** A scanner's dark lid, and how far it lies over a page's top and its right side. */
    private const val LID = 18
    private const val LID_TOP_MM = 6.4f
    private const val LID_SIDE_MM = 5f

    /** How much darker a book's shadow makes the paper at the spine. */
    private const val SHADOW = 40

    /** Dust: specks 3, 5 and 7 pixels across at 150 dpi, kept a centimetre in from the edges. */
    private const val DUST = 30
    private val SPECKS_MM = listOf(0.5f, 0.85f, 1.2f)
    private const val DUST_MARGIN_MM = 10f

    /** How much scanning a page and drawing it smaller blur it, in pixels. */
    private const val BLUR = 0.7f

    /** Type's ink, on paper as a scan's is. */
    private const val INK = 40
    private const val PAPER = 214

    /** Type's measures, in ems: an x's height, an ascender's, a letter's width, a space, a line. */
    private const val X_HEIGHT = 0.47f
    private const val ASCENDER = 0.72f
    private const val LETTER = 0.45f
    private const val SPACE = 0.3f
    private const val LEADING_EMS = 1.3f
}
