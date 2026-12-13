package io.github.frankgrobbelaar.kendai.books

import android.icu.text.BreakIterator
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max

/**
 * A PDF page's [letters], as PDFium reads them, and where each is drawn on the page, in [boxes], as
 * shares of the page: read once as words are selected on the page, so the selection follows a
 * finger along the text without asking PDFium again. A letter drawn nowhere, as a line break PDFium
 * adds, has no box.
 */
internal class DrawnText(private val letters: PdfiumText, private val boxes: List<PageBox?>) {
    val text: String
        get() = letters.text

    /**
     * The letter drawn at [x], [y] on the page, as shares of it, or else the one nearest the point,
     * which is one beside it on its line before one above or below it; null if there's none within
     * [reach] of it, as on the page's margin, or the page has no letters.
     */
    fun at(x: Float, y: Float, reach: Float = Float.POSITIVE_INFINITY): Int? {
        var nearest: Int? = null
        var nearestDistance = Float.POSITIVE_INFINITY
        var nearestReach = Float.POSITIVE_INFINITY
        boxes.forEachIndexed { letter, box ->
            if (box == null) return@forEachIndexed
            val across = max(max(box.left - x, x - box.right), 0f)
            val down = max(max(box.top - y, y - box.bottom), 0f)
            val distance = down * LINE_WEIGHT + across
            if (distance < nearestDistance) {
                nearest = letter
                nearestDistance = distance
                nearestReach = hypot(across, down)
            }
        }
        return nearest?.takeIf { nearestReach <= reach }
    }

    /**
     * The word the letter at [offset] is in, as [locale]'s language breaks words; null if it's in
     * none, as a space or a full stop isn't.
     */
    fun wordAt(offset: Int, locale: Locale = Locale.getDefault()): IntRange? {
        if (offset !in text.indices) return null
        val words = BreakIterator.getWordInstance(locale)
        words.setText(text)
        val end = words.following(offset)
        val start = words.previous()
        if (start == BreakIterator.DONE || end == BreakIterator.DONE) return null
        return (start until end).takeIf { word -> word.any { text[it].isLetterOrDigit() } }
    }

    /** Where [range] of the text is drawn: a box for each line it's on. */
    fun boxesOf(range: IntRange): List<PageBox> = linesOf(range.mapNotNull { boxes.getOrNull(it) })

    /** Which of PDFium's characters [range] of the text takes. */
    fun indicesOf(range: IntRange): IntRange =
        letters.indexAt(range.first)..letters.indexAt(range.last)

    /**
     * [range] of the text as search reads it ([searchTextOf]): its lines run on, and a word split
     * across two of them is whole again.
     */
    fun wordsOf(range: IntRange): String =
        searchTextOf(text.substring(range.first, range.last + 1)).text.trim()

    private companion object {
        /**
         * How much nearer a letter beside a point is than one as far above or below it: a finger
         * just under a line, as one dragging a handle is, means that line rather than the next.
         */
        const val LINE_WEIGHT = 10f
    }
}
