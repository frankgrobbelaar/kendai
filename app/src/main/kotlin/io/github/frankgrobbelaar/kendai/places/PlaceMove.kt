package io.github.frankgrobbelaar.kendai.places

import org.readium.r2.shared.publication.Locator

/**
 * Where places in a book are in the book it became, when that moved its pages, as Clean up can, or
 * its words, as converting a PDF does: the book's place, its bookmarks and its highlights.
 */
interface PlaceMove {
    /** Where [locator], the book's place or a bookmark's, is in the new book; null if nowhere. */
    fun place(locator: Locator): Locator?

    /** Where [locator], a highlight's, is in the new book; null if its words aren't in it. */
    fun highlight(locator: Locator): Locator?

    /**
     * The letters of its chapter's text a highlight takes where [highlight] moved it, to [locator],
     * if they're known: by default, the letters it took, [were], as a page's are its own.
     */
    fun letters(locator: Locator, were: IntRange?): IntRange? = were
}
