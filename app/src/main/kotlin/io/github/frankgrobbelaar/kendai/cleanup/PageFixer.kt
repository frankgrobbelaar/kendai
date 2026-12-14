package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A box in shares of a picture's width and height, from its top left corner. */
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
 * levelled; and whether it's [blank].
 */
internal data class PiecePlan(
    val half: Half?,
    val part: Share,
    val skew: Float,
    val keep: Share,
    val blank: Boolean,
)

/** A cleaned page's [picture], as it's saved. */
internal sealed interface Cleaned {
    val picture: Picture

    /** In colour or grey. */
    class Toned(override val picture: Picture) : Cleaned

    /** Only black and white, as a page in black and white is. */
    class Bilevel(override val picture: Picture) : Cleaned
}

/**
 * A page fixed for the preview: [after], the size of the page before, each part in its place, the
 * boxes it [keeps], which the crop would cut to; where its [gutter] is, if it's split; and whether
 * it's left out as [blank].
 */
internal class PreviewedPage(
    val after: Picture,
    val keeps: List<Share>,
    val gutter: Float?,
    val blank: Boolean,
)

/** What the [fixes] make of a page's picture. */
internal class PageFixer(private val fixes: Fixes) {
    /**
     * The parts [page] becomes, as looking at a small copy of it finds them: one, or a two-page
     * scan's halves, right to left if the book is read [rightToLeft].
     */
    fun look(page: Picture, rightToLeft: Boolean): List<PiecePlan> {
        if (minOf(page.width, page.height) < SMALLEST) {
            return listOf(PiecePlan(null, Share.Whole, 0f, Share.Whole, blank = false))
        }
        val factor = ceil(maxOf(page.width, page.height) / LOOK_SIDE.toFloat()).toInt()
        val small = Paper.whitened(Picture(listOf(page.luminance().shrunk(factor)))).planes[0]
        val ink = inkOf(small)
        val parts =
            if (fixes.split && small.width > small.height * WIDE) {
                val gutter = Blobs.gutterOf(small, ink) / small.width.toFloat()
                val left = Half.Left to Share(0f, 0f, gutter, 1f)
                val right = Half.Right to Share(gutter, 0f, 1f, 1f)
                if (rightToLeft) listOf(right, left) else listOf(left, right)
            } else {
                listOf(null to Share.Whole)
            }
        return parts.map { (half, part) -> lookAt(small, part, half, ink) }
    }

    /** The [part] of [small], a whitened copy of a page, darker than [ink] where there's ink. */
    private fun lookAt(small: Plane, part: Share, half: Half?, ink: Int): PiecePlan {
        val box = part.of(small.width, small.height)
        var plane = small.cropped(box.left, box.top, box.right, box.bottom)
        val skew = if (fixes.straighten) Skew.of(plane, ink) else 0f
        if (skew != 0f) plane = plane.levelled(skew, WHITE)
        val blank = Blobs.blank(Blobs.of(plane, ink), plane.width, plane.height, SPECK)
        val keep = if (fixes.crop) keepOf(plane) else Share.Whole
        return PiecePlan(half, part, skew, keep, blank)
    }

    /**
     * The box of [plane], a whitened copy of a page, its content fills, with a margin round it: any
     * mark lighter than paper counts, so a pale drawing isn't cut, and a page with little on it
     * keeps half its width and height, so it isn't blown up.
     */
    private fun keepOf(plane: Plane): Share {
        val content =
            Blobs.contentOf(Blobs.of(plane, CONTENT), plane.width, plane.height, SPECK)
                ?: return Share.Whole
        val margin = (minOf(plane.width, plane.height) * MARGIN).roundToInt().coerceAtLeast(2)
        fun span(from: Int, to: Int, size: Int): Pair<Float, Float> {
            val least = (size * LEAST_KEPT).roundToInt()
            var start = from - margin
            var end = to + margin
            if (end - start < least) {
                val middle = (from + to) / 2
                start = middle - least / 2
                end = start + least
            }
            val shift = maxOf(0, -start) - maxOf(0, end - size)
            return (start + shift).coerceIn(0, size) / size.toFloat() to
                (end + shift).coerceIn(0, size) / size.toFloat()
        }
        val (left, right) = span(content.left, content.right, plane.width)
        val (top, bottom) = span(content.top, content.bottom, plane.height)
        return Share(left, top, right, bottom)
    }

    /** [plan]'s part of [page], drawn at [dpi], fixed and cut to what it keeps. */
    fun draw(page: Picture, plan: PiecePlan, dpi: Float): Cleaned {
        val levelled = levelledPart(page, plan)
        val box = plan.keep.of(levelled.width, levelled.height)
        return toned(levelled.map { it.cropped(box.left, box.top, box.right, box.bottom) }, dpi)
    }

    /**
     * [page], drawn at [dpi], fixed for the preview: each part fixed in its place, the crop shown
     * by the boxes kept rather than cut, so the page lines up with itself before.
     */
    fun preview(page: Picture, dpi: Float, rightToLeft: Boolean): PreviewedPage {
        val plans = look(page, rightToLeft).sortedBy { it.part.left }
        val drawn = plans.map { toned(levelledPart(page, it), dpi).picture }
        return PreviewedPage(
            after = if (drawn.size == 1) drawn[0] else sideBySide(drawn),
            keeps = plans.map { it.keep.within(it.part) },
            gutter = plans.getOrNull(1)?.part?.left,
            blank = fixes.dropBlank && plans.all { it.blank },
        )
    }

    /** [plan]'s part of [page], levelled. */
    private fun levelledPart(page: Picture, plan: PiecePlan): Picture {
        val box = plan.part.of(page.width, page.height)
        val part = page.map { it.cropped(box.left, box.top, box.right, box.bottom) }
        if (plan.skew == 0f) return part
        // The corners turned in are paper, which whitening makes white.
        return part.map { it.levelled(plan.skew, percentile(it.histogram(), PAPER)) }
    }

    /** [picture], drawn at [dpi], whitened, sharpened and made black and white, as chosen. */
    private fun toned(picture: Picture, dpi: Float): Cleaned {
        var toned = if (fixes.whiten || fixes.blackAndWhite) Paper.whitened(picture) else picture
        if (fixes.sharpen) {
            val sigma = (SHARP_SIGMA * dpi / BASE_DPI).coerceAtLeast(LEAST_SIGMA)
            toned = toned.map { it.sharpened(sigma, SHARPENING) }
        }
        val specks = (SPECK_SIZE * dpi / BASE_DPI).roundToInt().coerceAtLeast(1)
        if (fixes.blackAndWhite) {
            val light = toned.luminance()
            val threshold = otsu(light.histogram()).coerceIn(BILEVEL_LOW, BILEVEL_HIGH)
            var ink = Picture(listOf(light.bilevel(threshold)))
            if (fixes.sharpen) ink = despeckled(ink, LEVELS / 2, specks)
            return Cleaned.Bilevel(ink)
        }
        if (fixes.sharpen) toned = despeckled(toned, inkOf(toned.luminance()), specks)
        return Cleaned.Toned(toned)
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
        /** The longest side of the copy a page is looked at on, in pixels. */
        const val LOOK_SIDE = 1600

        /** The shortest side of a page worth looking at, in pixels. */
        const val SMALLEST = 32

        /** How much wider than tall a page is, at least, to be a two-page scan. */
        const val WIDE = 1.15f

        /** How many pixels of a small copy a blob has, at least, not to be a speck. */
        const val SPECK = 5

        /** On a whitened page, anything darker than this is a mark, if only a pale one. */
        const val CONTENT = 215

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
