package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlinx.serialization.Serializable

/** A box in shares of a picture's width and height, from its top left corner. */
@Serializable
data class Share(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** The pixels it covers on a picture [width] by [height], at least one each way. */
    fun of(width: Int, height: Int): PixelBox {
        val l = floor(left * width).toInt().coerceIn(0, width - 1)
        val t = floor(top * height).toInt().coerceIn(0, height - 1)
        return PixelBox(
            l,
            t,
            ceil(right * width).toInt().coerceIn(l + 1, width),
            ceil(bottom * height).toInt().coerceIn(t + 1, height),
        )
    }

    /** This box within [outer], as shares of what [outer] is a share of. */
    fun within(outer: Share): Share {
        val width = outer.right - outer.left
        val height = outer.bottom - outer.top
        return Share(
            outer.left + left * width,
            outer.top + top * height,
            outer.left + right * width,
            outer.top + bottom * height,
        )
    }

    companion object {
        val Whole = Share(0f, 0f, 1f, 1f)
    }
}

/**
 * A part of a page, as looking at it found: which [half] of a two-page scan it is, if any; the
 * [part] of the page it is; the [skew] that levels it, in degrees; the box to [keep] once it's
 * levelled; whether it's [blank]; where the scanner's dark [borders] are on the part levelled, to
 * paint over with paper, if they're cropped on a page drawn again; and its [aspect], how many times
 * as wide as it's tall it is.
 */
internal data class PiecePlan(
    val half: Half?,
    val part: Share,
    val skew: Float,
    val keep: Share,
    val blank: Boolean,
    val borders: Mask? = null,
    val aspect: Float = 1f,
) {
    /** Where it's cut from its page, turned [turns] quarter turns clockwise first. */
    fun cut(turns: Int) = Cut(turns, part, skew, aspect, keep)
}

/** A cleaned page's [picture], as it's saved. */
internal sealed interface Cleaned {
    val picture: Picture

    /** In colour or grey. */
    class Toned(override val picture: Picture) : Cleaned

    /** Only black and white, as a page in black and white is. */
    class Bilevel(override val picture: Picture) : Cleaned
}

/**
 * A page fixed for the preview: [after], the size of the page before, each part in its place, as
 * it's saved, with paper where the crop cuts it away; the boxes it [keeps], which the crop cuts to;
 * where its [gutter] is, if it's split; and whether it's left out as [blank].
 */
internal class PreviewedPage(
    val after: Picture,
    val keeps: List<Share>,
    val gutter: Float?,
    val blank: Boolean,
)

/** How much darker than its paper a mark is, at least, on paper darker than white. */
internal const val CONTRAST = 25

/** What the [fixes] make of a page's picture. */
internal class PageFixer(private val fixes: Fixes) {
    /**
     * The parts [page], drawn at [dpi], becomes, as looking at a small copy of it finds them: one,
     * or a two-page scan's halves, right to left if the book is read [rightToLeft].
     */
    fun look(page: Picture, dpi: Float, rightToLeft: Boolean): List<PiecePlan> {
        if (minOf(page.width, page.height) < SMALLEST) {
            return listOf(PiecePlan(null, Share.Whole, 0f, Share.Whole, blank = false))
        }
        val factor = ceil(maxOf(page.width, page.height) / LOOK_SIDE.toFloat()).toInt()
        // The copy as it looks, and one whitened in place, which takes out shadows and stains.
        val light = page.luminance().shrunk(factor)
        val white = light.copy().also { Paper.whiten(Picture(listOf(it))) }
        val colours = if (page.grey) null else page.planes.map { it.shrunk(factor) }
        val ink = inkOf(white)
        val parts =
            if (fixes.split && white.width > white.height * WIDE) {
                val gutter = Blobs.gutterOf(white, ink) / white.width.toFloat()
                val left = Half.Left to Share(0f, 0f, gutter, 1f)
                val right = Half.Right to Share(gutter, 0f, 1f, 1f)
                if (rightToLeft) listOf(right, left) else listOf(left, right)
            } else {
                listOf(null to Share.Whole)
            }
        val small = Small(light, white, colours, ink, dpi / factor)
        return parts.map { (half, part) -> small.lookAt(part, half) }
    }

    /**
     * A small copy of a page, as it looks, [light], and in [colours] if it's in colour, and
     * [white], whitened, darker than [ink] where there's ink, as if drawn at [dpi].
     */
    private inner class Small(
        val light: Plane,
        val white: Plane,
        val colours: List<Plane>?,
        val ink: Int,
        val dpi: Float,
    ) {
        /** How many pixels across a speck of dust is at most, at most a millimetre or so. */
        private val speck = pixels(SPECK_MM).coerceAtLeast(LEAST_SPECK)

        /** How many pixels across dust is at most, as scanning blurs it, for a page to be blank. */
        private val dust = pixels(DUST_MM).coerceAtLeast(LEAST_SPECK)

        /** How many pixels apart letters in a word, or words in small print, are at most. */
        private val near = pixels(NEAR_MM).coerceAtLeast(1)

        private fun pixels(mm: Float): Int = (mm * dpi / MM_PER_INCH).roundToInt()

        /** The [part] of the page, which is its [half] or the whole of it, as it will be kept. */
        fun lookAt(part: Share, half: Half?): PiecePlan {
            val box = part.of(white.width, white.height)
            val skew =
                if (fixes.straighten) {
                    Skew.of(white.cropped(box.left, box.top, box.right, box.bottom), ink)
                } else {
                    0f
                }
            // The part level, as it will be, so its borders are found as they'll be cropped.
            val whitened = white.levelled(skew, WHITE, box)
            val slope = abs(tan(Math.toRadians(skew.toDouble())))
            // A border along a side runs into the page as far again as levelling slopes it.
            val bandX = Blobs.edgeBand(whitened.width) + (whitened.height * slope).roundToInt()
            val bandY = Blobs.edgeBand(whitened.height) + (whitened.width * slope).roundToInt()
            val marks = Blobs.labelled(whitened, CONTENT, bandX, bandY)
            val borders = marks.maskOf { it.border }
            val paper = percentile(light.histogram(box), PAPER)
            val plain = light.levelled(skew, paper, box)
            // What whitening hides: pale colours, and if the page isn't whitened, its shades.
            val art =
                Art.boxOf(
                    plain,
                    colours?.map { it.levelled(skew, percentile(it.histogram(box), PAPER), box) },
                    paper,
                    marks.maskOf { true }.grown(),
                    speck,
                    keepsShades = !fixes.whiten,
                )
            val keep = keepOf(marks, borders, art)
            return PiecePlan(
                half = half,
                part = part,
                skew = skew,
                keep = if (fixes.crop) keep else Share.Whole,
                blank = blank(plain, keep, bandX, bandY),
                aspect = whitened.width.toFloat() / whitened.height,
                // A page only cropped is only cut, so a drawing running off its edge stays.
                borders =
                    if (fixes.crop && fixes.redraws && !borders.empty) borders.grown() else null,
            )
        }

        /**
         * The box the page's content fills, from its [marks] on a whitened copy and the [art] that
         * copy can't see, with a margin round it that stops short of its [borders]: any mark
         * lighter than paper counts, so a pale drawing isn't cut, but not specks; and a page with
         * little on it keeps half its width and height, so it isn't blown up.
         */
        private fun keepOf(marks: Labelling, borders: Mask, art: PixelBox?): Share {
            val width = marks.width
            val height = marks.height
            val content =
                listOfNotNull(Blobs.contentOf(marks.blobs, width, height, speck), art)
                    .reduceOrNull(PixelBox::union) ?: return Share.Whole
            val margin = (minOf(width, height) * MARGIN).roundToInt().coerceAtLeast(2)
            val box = marginRound(content, margin, borders)
            val (left, right) = span(box.left, box.right, width)
            val (top, bottom) = span(box.top, box.bottom, height)
            return Share(left, top, right, bottom)
        }

        /**
         * [content] with [margin] pixels round it, each side's stopping short of [borders], so no
         * sliver of a scanner's dark edge is kept.
         */
        private fun marginRound(content: PixelBox, margin: Int, borders: Mask): PixelBox {
            fun clearRow(y: Int) = !borders.anyInRow(y, content.left, content.right)
            val top = reach(content.top, -1, margin, borders.height, ::clearRow)
            val bottom = reach(content.bottom - 1, 1, margin, borders.height, ::clearRow) + 1
            fun clearColumn(x: Int) = !borders.anyInColumn(x, top, bottom)
            val left = reach(content.left, -1, margin, borders.width, ::clearColumn)
            val right = reach(content.right - 1, 1, margin, borders.width, ::clearColumn) + 1
            return PixelBox(left, top, right, bottom)
        }

        /**
         * From the line at [edge], the furthest of up to [margin] steps of [step] that stay within
         * the [size] lines and land each time on a line [clear] says is clear.
         */
        private fun reach(
            edge: Int,
            step: Int,
            margin: Int,
            size: Int,
            clear: (Int) -> Boolean,
        ): Int {
            var at = edge
            repeat(margin) {
                val next = at + step
                if (next !in 0 until size || !clear(next)) return at
                at = next
            }
            return at
        }

        /**
         * Whether [plain], the part as it looks, level, is blank: it's light, as paper is, and it's
         * darker than its paper, even a little, as pencil is, only in dust, borders, or outside the
         * box it [keeps], which the crop would cut away. It's judged as it looks, not whitened, as
         * whitening a dark page or a pale wash makes it white.
         */
        private fun blank(plain: Plane, keeps: Share, bandX: Int, bandY: Int): Boolean {
            val paper = percentile(plain.histogram(), HALF)
            if (paper < DARK_PAPER) return false
            val box = keeps.of(plain.width, plain.height)
            val marks =
                Blobs.of(plain, minOf(CONTENT, paper - CONTRAST), bandX, bandY).filter {
                    it.right >= box.left &&
                        it.left < box.right &&
                        it.bottom >= box.top &&
                        it.top < box.bottom
                }
            return Blobs.blank(marks, plain.width, plain.height, dust, near)
        }
    }

    /** [plan]'s part of [page], drawn at [dpi], cut to what it keeps, level, and fixed. */
    fun draw(page: Picture, plan: PiecePlan, dpi: Float): Cleaned = toned(cut(page, plan), dpi)

    /**
     * [page], drawn at [dpi], fixed for the preview: each part fixed in its place, with paper where
     * the crop cuts it away rather than cut, so the page lines up with itself before.
     */
    fun preview(page: Picture, dpi: Float, rightToLeft: Boolean): PreviewedPage {
        val plans = look(page, dpi, rightToLeft).sortedBy { it.part.left }
        val drawn = plans.map { plan ->
            val part = cut(page, plan.copy(keep = Share.Whole))
            paintOutside(part, plan.keep)
            toned(part, dpi).picture
        }
        return PreviewedPage(
            after = if (drawn.size == 1) drawn[0] else sideBySide(drawn),
            keeps = plans.map { it.keep.within(it.part) },
            gutter = plans.getOrNull(1)?.part?.left,
            blank = fixes.dropBlank && plans.all { it.blank },
        )
    }

    /**
     * [plan]'s part of [page], levelled and cut to the box it keeps, as a picture of its own, which
     * the fixes after it change in place: a page can be most of the memory Android gives kendai.
     */
    private fun cut(page: Picture, plan: PiecePlan): Picture {
        val part = plan.part.of(page.width, page.height)
        val keep = plan.keep.of(part.width, part.height)
        val piece = page.map { plane ->
            if (plan.skew == 0f) {
                plane.cropped(
                    part.left + keep.left,
                    part.top + keep.top,
                    part.left + keep.right,
                    part.top + keep.bottom,
                )
            } else {
                // The corners turned in are paper, which whitening makes white.
                plane.levelled(plan.skew, percentile(plane.histogram(part), PAPER), part, keep)
            }
        }
        plan.borders?.let { paintOver(piece, it, part, keep) }
        return piece
    }

    /** Paints [piece] with paper outside the box it [keeps], as the crop cuts it away. */
    private fun paintOutside(piece: Picture, keeps: Share) {
        if (keeps == Share.Whole) return
        val box = keeps.of(piece.width, piece.height)
        for (plane in piece.planes) {
            val paper = percentile(plane.histogram(), PAPER).toByte()
            for (y in 0 until piece.height) {
                val row = y * piece.width
                if (y !in box.top until box.bottom) {
                    plane.levels.fill(paper, row, row + piece.width)
                } else {
                    plane.levels.fill(paper, row, row + box.left)
                    plane.levels.fill(paper, row + box.right, row + piece.width)
                }
            }
        }
    }

    /**
     * Paints [borders], found on a small copy of a part [part] big, with paper on [piece], cut from
     * the part at [keep]: what the crop leaves of a scanner's dark edges, as where one runs into a
     * corner once the page is levelled.
     */
    private fun paintOver(piece: Picture, borders: Mask, part: PixelBox, keep: PixelBox) {
        val across = borders.width.toFloat() / part.width
        val down = borders.height.toFloat() / part.height
        val columns =
            IntArray(piece.width) { x ->
                ((keep.left + x + HALF) * across).toInt().coerceIn(0, borders.width - 1)
            }
        for (plane in piece.planes) {
            val paper = percentile(plane.histogram(), PAPER).toByte()
            for (y in 0 until piece.height) {
                val row = ((keep.top + y + HALF) * down).toInt().coerceIn(0, borders.height - 1)
                if (!borders.anyInRow(row, 0, borders.width)) continue
                for (x in 0 until piece.width) {
                    if (borders[columns[x], row]) plane.levels[y * piece.width + x] = paper
                }
            }
        }
    }

    /**
     * [picture], drawn at [dpi], whitened, sharpened and made black and white, as chosen, each in
     * place.
     */
    private fun toned(picture: Picture, dpi: Float): Cleaned {
        val toned = if (fixes.whiten || fixes.blackAndWhite) whitened(picture) else picture
        if (fixes.sharpen) {
            val sigma = (SHARP_SIGMA * dpi / BASE_DPI).coerceAtLeast(LEAST_SIGMA)
            toned.planes.forEach { it.sharpen(sigma, SHARPENING) }
        }
        val specks = (SPECK_SIZE * dpi / BASE_DPI).roundToInt().coerceAtLeast(1)
        if (fixes.blackAndWhite) {
            val ink = toned.luminance()
            ink.makeBilevel(otsu(ink.histogram()).coerceIn(BILEVEL_LOW, BILEVEL_HIGH))
            val bilevel = Picture(listOf(ink))
            if (fixes.sharpen) despeckle(bilevel, ink, LEVELS / 2, specks)
            return Cleaned.Bilevel(bilevel)
        }
        if (fixes.sharpen) {
            val light = toned.luminance()
            despeckle(toned, light, inkOf(light), specks)
        }
        return Cleaned.Toned(toned)
    }

    /**
     * [picture] on white paper, in place; grey once it is, if only its paper was coloured, as
     * yellowed paper is, so it takes a third of the memory.
     */
    private fun whitened(picture: Picture): Picture {
        Paper.whiten(picture)
        return picture.plain()
    }

    /**
     * [start] to [end] of a side [size] pixels long, as shares of it: at least [LEAST_KEPT] of it,
     * round their middle, and within it.
     */
    private fun span(start: Int, end: Int, size: Int): Pair<Float, Float> {
        val least = (size * LEAST_KEPT).roundToInt()
        var from = start
        var to = end
        if (to - from < least) {
            from = (start + end) / 2 - least / 2
            to = from + least
        }
        val shift = maxOf(0, -from) - maxOf(0, to - size)
        return (from + shift).coerceIn(0, size) / size.toFloat() to
            (to + shift).coerceIn(0, size) / size.toFloat()
    }

    /** The level below which [plane] has ink: Otsu's, kept to where ink can be on paper. */
    private fun inkOf(plane: Plane): Int = otsu(plane.histogram()).coerceIn(INK_LOW, INK_HIGH)

    /** [pictures], all as tall, side by side. */
    private fun sideBySide(pictures: List<Picture>): Picture {
        val height = pictures[0].height
        val width = pictures.sumOf { it.width }
        val planes = List(pictures[0].planes.size) { Plane(width, height) }
        var left = 0
        for (picture in pictures) {
            planes.forEachIndexed { i, plane ->
                val from = picture.planes[i]
                for (y in 0 until height) {
                    System.arraycopy(
                        from.levels,
                        y * from.width,
                        plane.levels,
                        y * width + left,
                        from.width,
                    )
                }
            }
            left += picture.width
        }
        return Picture(planes)
    }

    private companion object {
        /** The shortest side of a page worth looking at, in pixels. */
        const val SMALLEST = 32

        /** How much wider than tall a page is, at least, to be a two-page scan. */
        const val WIDE = 1.15f

        /**
         * How many millimetres across a speck of dust is at most: a full stop is less, and a letter
         * more, even in small print.
         */
        const val SPECK_MM = 1.2f
        const val MM_PER_INCH = 25.4f
        const val LEAST_SPECK = 2

        /**
         * How many millimetres across dust is at most, for a page to be blank: two specks touching,
         * blurred as scanning blurs them. A letter can be smaller, but lies in a word.
         */
        const val DUST_MM = 3f

        /** How far apart letters in a word, or words in a line of small print, are at most. */
        const val NEAR_MM = 1f

        /** On white paper, anything darker than this is a mark, if only a pale one. */
        const val CONTENT = 215

        const val HALF = 0.5f

        /** The margin left round the content, as a share of the page's shorter side. */
        const val MARGIN = 0.02f

        /** How much of a page's width and height a crop keeps, at least. */
        const val LEAST_KEPT = 0.5f

        /** How much of a page is as dark as its paper or darker. */
        const val PAPER = 0.95f

        /** The resolution the sizes below are for, in dots per inch. */
        const val BASE_DPI = 300f
        const val SHARP_SIGMA = 1f
        const val LEAST_SIGMA = 0.6f
        const val SHARPENING = 0.8f

        /** The most pixels across a speck is, at [BASE_DPI]: a full stop is more. */
        const val SPECK_SIZE = 2f
        const val INK_LOW = 64
        const val INK_HIGH = 170
        const val BILEVEL_LOW = 100
        const val BILEVEL_HIGH = 200
    }
}
