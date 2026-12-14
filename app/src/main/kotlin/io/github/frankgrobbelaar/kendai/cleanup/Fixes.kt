package io.github.frankgrobbelaar.kendai.cleanup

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
            listOf(straighten, crop, whiten, sharpen, blackAndWhite, dropBlank, split).count { it }

    companion object {
        /** A scan's, as the board starts them. */
        val forScans = Fixes()

        /**
         * A PDF with text's: only blank pages left out, as straightening, whitening and sharpening
         * would make its pages pictures, without their text.
         */
        val forText = Fixes(straighten = false, crop = false, whiten = false, sharpen = false)

        /**
         * A comic's: drawn pages, mostly made on a computer, which only need their margins cropped,
         * and blank pages left out.
         */
        val forComics = Fixes(straighten = false, whiten = false, sharpen = false)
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

/** A page of a cleaned-up book: the original's [page], from 0, whole or one [half] of it. */
@Serializable data class Piece(val page: Int, val half: Half? = null)

/**
 * A Clean up job's work: the [fixes], on the [pages] chosen, in their order, turned as each says,
 * for a book read [rightToLeft] or not; and once it's done, the pages it [made], each from one of
 * the original's.
 */
@Serializable
data class Cleanup(
    val fixes: Fixes,
    val pages: List<PlannedPage>,
    val rightToLeft: Boolean = false,
    val made: List<Piece> = emptyList(),
)

/** How many quarter turns make a whole turn. */
internal const val QUARTERS = 4
