package io.github.frankgrobbelaar.kendai.cleanup

import kotlin.math.cos
import kotlin.math.sin
import kotlinx.serialization.Serializable

/** The fixes chosen for a book's pages, as the design's Choose the fixes board lists them. */
@Serializable
data class Fixes(
    val straighten: Boolean = true,
    val crop: Boolean = true,
    /** Whiten the paper, taking out shadows. */
    val whiten: Boolean = true,
    /** Sharpen the text, taking out specks. */
    val sharpen: Boolean = true,
    val blackAndWhite: Boolean = false,
    /** Leave out blank pages. */
    val dropBlank: Boolean = true,
    /** Split two-page scans into their pages. */
    val split: Boolean = false,
    /**
     * Recompress oversized scans: pages and pictures with more pixels than the largest screens
     * show, saved smaller.
     */
    val shrink: Boolean = false,
    /**
     * Recognise the text on a scan's pages, in the [Cleanup.languages], and lay it over them,
     * invisible, so it can be searched, selected, highlighted and read aloud.
     */
    val recognise: Boolean = false,
) {
    /**
     * Whether a page's pixels are drawn again, rather than only cropped, split, turned or moved, as
     * a PDF's pages can be without touching what's on them.
     */
    val redraws: Boolean
        get() = straighten || whiten || sharpen || blackAndWhite

    /** How many are chosen. */
    val count: Int
        get() =
            listOf(
                    straighten,
                    crop,
                    whiten,
                    sharpen,
                    blackAndWhite,
                    dropBlank,
                    split,
                    shrink,
                    recognise,
                )
                .count { it }

    companion object {
        /** A scan's, as the board starts them, shrunk as scans are often far bigger than needed. */
        val forScans = Fixes(shrink = true)

        /**
         * A PDF with text's: only blank pages left out, as straightening, whitening and sharpening
         * would make its pages pictures, without their text.
         */
        val forText = Fixes(straighten = false, crop = false, whiten = false, sharpen = false)

        /**
         * A comic's: drawn pages, mostly made on a computer, which only need their margins cropped,
         * and blank pages left out, and those bigger than any screen shows shrunk.
         */
        val forComics = Fixes(straighten = false, whiten = false, sharpen = false, shrink = true)

        /** None at all, as for a book whose details are all Clean up changes. */
        val none =
            Fixes(
                straighten = false,
                crop = false,
                whiten = false,
                sharpen = false,
                dropBlank = false,
            )
    }
}

/**
 * A page of the book as it will be cleaned up: its [page] in the book, from 0, and [turns]; and
 * whether it's kept even if it's blank, as the user put it back.
 */
@Serializable
data class PlannedPage(
    val page: Int,
    /** Quarter turns clockwise. */
    val turns: Int = 0,
    val keepBlank: Boolean = false,
)

/** Which half of a two-page scan a page is. */
enum class Half {
    Left,
    Right,
}

/**
 * A page of a cleaned-up book: the original's [page], from 0, whole or one [half] of it, and how it
 * was [cut] from it.
 */
@Serializable data class Piece(val page: Int, val half: Half? = null, val cut: Cut = Cut())

/**
 * How a piece of a page was cut from it, so what's drawn on the page goes where it went: the page
 * turned [turns] quarter turns clockwise, then its [part], levelled [skew] degrees, the part being
 * [aspect] times as wide as it's tall, and cropped to what it [keeps] of it, levelled.
 */
@Serializable
data class Cut(
    val turns: Int = 0,
    val part: Share = Share.Whole,
    val skew: Float = 0f,
    val aspect: Float = 1f,
    val keeps: Share = Share.Whole,
) {
    /** Whether the piece is the page as it was, so everything on it stays where it was. */
    val whole: Boolean
        get() =
            Math.floorMod(turns, QUARTERS) == 0 &&
                part == Share.Whole &&
                skew == 0f &&
                keeps == Share.Whole

    /**
     * [box], in shares of the page from its top left corner, in shares of the piece; null if none
     * of it is on the piece. Levelled, it's the box round where its corners went.
     */
    fun place(box: Share): Share? {
        val corners =
            listOf(
                    box.left to box.top,
                    box.right to box.top,
                    box.left to box.bottom,
                    box.right to box.bottom,
                )
                .map { (x, y) -> kept(levelled(onPart(turned(x, y)))) }
        val left = corners.minOf { it.first }.coerceAtLeast(0f)
        val top = corners.minOf { it.second }.coerceAtLeast(0f)
        val right = corners.maxOf { it.first }.coerceAtMost(1f)
        val bottom = corners.maxOf { it.second }.coerceAtMost(1f)
        return if (left < right && top < bottom) Share(left, top, right, bottom) else null
    }

    private fun turned(x: Float, y: Float): Pair<Float, Float> =
        when (Math.floorMod(turns, QUARTERS)) {
            1 -> 1 - y to x
            2 -> 1 - x to 1 - y
            THREE_QUARTERS -> y to 1 - x
            else -> x to y
        }

    private fun onPart(at: Pair<Float, Float>): Pair<Float, Float> =
        (at.first - part.left) / (part.right - part.left) to
            (at.second - part.top) / (part.bottom - part.top)

    /**
     * Where [at] goes once the part's levelled, turned round its middle as [Plane.levelled] does.
     */
    private fun levelled(at: Pair<Float, Float>): Pair<Float, Float> {
        if (skew == 0f) return at
        val radians = Math.toRadians(skew.toDouble())
        // In the part's heights from its middle, as its pixels are square.
        val across = (at.first - HALF) * aspect
        val down = at.second - HALF
        val levelledAcross = across * cos(radians) + down * sin(radians)
        val levelledDown = down * cos(radians) - across * sin(radians)
        return (levelledAcross / aspect + HALF).toFloat() to (levelledDown + HALF).toFloat()
    }

    private fun kept(at: Pair<Float, Float>): Pair<Float, Float> =
        (at.first - keeps.left) / (keeps.right - keeps.left) to
            (at.second - keeps.top) / (keeps.bottom - keeps.top)
}

/**
 * A Clean up job's work: the [fixes], on the [pages] chosen, in their order, turned as each says,
 * for a book read [rightToLeft] or not, its text recognised in the [languages], by Tesseract's
 * codes for them, if it's to be, and the [details] changed written into it; and once it's done, the
 * pages it [made], each from one of the original's, or none for a book whose pages Clean up doesn't
 * change, an EPUB or an FB2. The book has [count] pages of its own, which its progress counts, or 0
 * if a job from before it was known doesn't say.
 */
@Serializable
data class Cleanup(
    val fixes: Fixes,
    val pages: List<PlannedPage>,
    val rightToLeft: Boolean = false,
    val made: List<Piece> = emptyList(),
    val languages: List<String> = emptyList(),
    val details: NewDetails? = null,
    val count: Int = 0,
) {
    /**
     * Whether all it does to a book of [pagesInBook] pages is write its details: each page stays,
     * as it's planned one by one, or as none is, when only the details were asked for, as Edit
     * details asks.
     */
    fun detailsAlone(pagesInBook: Int): Boolean =
        details != null &&
            fixes.count == 0 &&
            (pages.isEmpty() ||
                pages.size == pagesInBook &&
                    pages.withIndex().all { (index, page) ->
                        page.page == index && page.turns == 0
                    })
}

/** Half a share, a picture's middle. */
private const val HALF = 0.5f

/** Three quarter turns clockwise: a quarter turn back. */
private const val THREE_QUARTERS = 3

/** How many quarter turns make a whole turn. */
internal const val QUARTERS = 4
