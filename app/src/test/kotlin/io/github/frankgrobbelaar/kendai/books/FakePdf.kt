package io.github.frankgrobbelaar.kendai.books

import android.graphics.Bitmap
import android.graphics.Rect
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import java.io.IOException
import java.util.Collections

/**
 * A PDF of text, as PDFium would read it, for tests that can't run PDFium: each page's [pages]
 * lines, measured in points from its top left corner, with a carriage return and a new line after
 * each in the page's text. Where a range of the text is drawn says which letters it was: a box from
 * its first to its last. A page in [broken] can't be opened. Its pages have no pictures. Each page
 * whose text is read is kept in [reads], and waits for [beforeRead] first; each whose text as
 * PDFium reads it is asked for, in [texts]. Each line's letters are drawn evenly along it, on an A4
 * page. A page's [links] are read with its text.
 */
internal class FakePdf(
    private val pages: List<List<PdfLine>>,
    override val title: String? = null,
    private val broken: Set<Int> = emptySet(),
    private val links: Map<Int, List<PageLink>> = emptyMap(),
    /** Where on its page each link goes, by the page it's on and its index there. */
    private val spots: Map<Pair<Int, Int>, PageSpot> = emptyMap(),
) : PagedBook, PdfText {
    var closed = false
        private set

    /** The pages whose text was read, in the order they were, from whichever thread read them. */
    val reads: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    /** The pages whose text as PDFium reads it was asked for, each time it was. */
    val texts: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    /** What reading a page's text waits for, as PDFium can keep a page waiting. */
    var beforeRead: suspend (index: Int) -> Unit = {}

    /** What reading where a link goes waits for, as PDFBox can keep it waiting. */
    var beforeSpot: suspend () -> Unit = {}

    /** How many times where a link goes was asked for. */
    var spotsAsked = 0
        private set

    /** How many times the PDF was made ready to say where links go. */
    var readied = 0
        private set

    override val pageCount = pages.size
    override val aspects: List<Float> = List(pages.size) { A4 }
    override val outline = emptyList<OutlineEntry>()
    override val rightToLeft: Boolean? = null

    /** Page [index]'s text, as PDFium reads it. */
    fun textOf(index: Int): String = pages[index].joinToString("\r\n") { it.text }

    override suspend fun spotOf(from: Int, index: Int, to: Int): PageSpot? {
        spotsAsked++
        beforeSpot()
        return spots[from to index]
    }

    override fun readyLinks() {
        readied++
    }

    override suspend fun <T> readText(index: Int, read: (PdfPageText) -> T): T? {
        if (closed) return null
        reads += index
        beforeRead(index)
        if (index in broken) throw IOException("PDFium couldn't open page ${index + 1}")
        val page = pages[index]
        return read(
            object : PdfPageText {
                override val text: String
                    get() = textOf(index).also { texts += index }

                override val lines = page

                override val drawnText: DrawnText?
                    get() = drawnTextOf(index)?.also { texts += index }

                override val links = this@FakePdf.links[index].orEmpty()

                override fun boxesOf(ranges: List<IntRange>) = ranges.map {
                    listOf(PageBox(it.first.toFloat(), 0f, it.last.toFloat(), 1f))
                }
            }
        )
    }

    override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap? = null

    override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap? = null

    override suspend fun close() {
        closed = true
    }

    /**
     * Where each letter of page [index]'s text is drawn, as shares of an A4 page: spread evenly
     * along its line, and the line breaks between them nowhere. Null for a page without text.
     */
    private fun drawnTextOf(index: Int): DrawnText? {
        if (pages[index].isEmpty()) return null
        val boxes = mutableListOf<PageBox?>()
        pages[index].forEachIndexed { row, line ->
            if (row > 0) boxes += listOf(null, null)
            val width = (line.right - line.left) / line.text.length
            for (letter in line.text.indices) {
                boxes +=
                    PageBox(
                        left = (line.left + letter * width) / A4_WIDTH,
                        top = line.top / A4_HEIGHT,
                        right = (line.left + (letter + 1) * width) / A4_WIDTH,
                        bottom = line.bottom / A4_HEIGHT,
                    )
            }
        }
        return DrawnText(PdfiumText(textOf(index), null), boxes)
    }

    companion object {
        /**
         * A line of [text] [row] lines down a page of 10-point text, [indent] points in, ending at
         * [right], the text's right edge unless it's a paragraph's last.
         */
        fun line(
            text: String,
            row: Int,
            indent: Float = 0f,
            right: Float = RIGHT,
            size: Float = BODY,
        ): PdfLine {
            val y = TOP + row * STEP
            return PdfLine(text, LEFT + indent, y, right, y + size * 0.7f, size)
        }

        /** Where a paragraph's last line ends, short of the text's right edge. */
        const val SHORT = 200f
        private const val LEFT = 72f
        private const val RIGHT = 540f
        private const val TOP = 72f
        private const val BODY = 10f
        private const val STEP = 12f
        private const val A4 = 210f / 297f

        /** An A4 page's size, in points. */
        const val A4_WIDTH = 595f
        const val A4_HEIGHT = 842f
    }
}
