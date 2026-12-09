package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.PdfiumText
import io.legere.pdfiumandroid.PdfTextPage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A page's lines of text, as PDFium has them in its [text], measured from the top left corner of
 * the page, which is [height] points tall. The converter reads a PDF's pages this way, and
 * read-aloud the pages it reads, so both find the same paragraphs ([PdfParagraphs]). It's called
 * while the page is open, in PDFium's turn.
 */
internal fun pdfLinesOf(text: PdfTextPage, height: Float): List<PdfLine> {
    val count = text.textPageCountChars()
    if (count <= 0) return emptyList()
    val chars = PdfiumText.of(text, count)
    return buildList {
        LINE.forEachIn(chars.text) { line -> lineOf(text, chars, line.range, height)?.let(::add) }
    }
}

/**
 * The line PDFium has in [range] of [chars]: where its first row starts and its last ends, as its
 * rectangles go in reading order, and how far down they reach. Letters running up or down the page,
 * as a chart's labels or a paper's margin note do, aren't the text.
 */
private fun lineOf(text: PdfTextPage, chars: PdfiumText, range: IntRange, height: Float): PdfLine? {
    val first = chars.indexAt(range.first)
    val last = chars.indexAt(range.last)
    val rects =
        text.textPageGetRectsForRanges(intArrayOf(first, last - first + 1)).orEmpty().map {
            it.rect
        }
    if (rects.isEmpty()) return null
    val top = height - rects.maxOf { max(it.top, it.bottom) }
    val bottom = height - rects.minOf { min(it.top, it.bottom) }
    val wide = rects.maxOf { max(it.left, it.right) } - rects.minOf { min(it.left, it.right) }
    val upright = bottom - top > wide * UPRIGHT && last - first >= SHORTEST_UPRIGHT
    if (upright) return null
    val said =
        listOf(first, (first + last) / 2, last).map { text.getFontSize(it).toFloat() }.sorted()[1]
    // A PDF that sizes its letters by stretching them says they're a point high; how tall they're
    // drawn is the next best thing.
    val stretched = said < SMALLEST_SIZE
    val line =
        PdfLine(
            text = chars.text.substring(range),
            left = rects.first().let { min(it.left, it.right) },
            top = top,
            right = rects.last().let { max(it.left, it.right) },
            bottom = bottom,
            size = if (stretched) measuredSize(text, chars, range) ?: (bottom - top) else said,
            measured = stretched,
        )
    // A letter PDFium can't place, as a damaged PDF's can be, isn't anywhere on the page.
    return line.takeIf {
        listOf(top, bottom, line.left, line.right, line.size).all(Float::isFinite)
    }
}

/**
 * How big [range]'s letters are, by how tall one of them is drawn: an "h" or a capital is about
 * seven tenths of the size, and an "x" a little under half. Null if there's none of them.
 */
private fun measuredSize(text: PdfTextPage, chars: PdfiumText, range: IntRange): Float? =
    MEASURES.firstNotNullOfOrNull { (letters, share) ->
        range
            .firstOrNull { chars.text[it] in letters }
            ?.let { text.textPageGetCharBox(chars.indexAt(it)) }
            ?.let { abs(it.top - it.bottom) / share }
            ?.takeIf { it >= SMALLEST_SIZE }
    }

/** A run of a page's text between PDFium's line breaks, without spaces at its ends. */
private val LINE = Regex("""\S(?:[^\r\n]*\S)?""")

/** The smallest letters a PDF has, in points; anything smaller says nothing. */
private const val SMALLEST_SIZE = 2f

/**
 * Letters that are drawn about as tall as each other, and how tall, as a share of their size: those
 * as tall as an "h", capitals, and those as tall as an "x".
 */
private val MEASURES =
    listOf("bdhkl" to 0.72f, "ABCDEFGHIKLMNOPRSTUVWXYZ" to 0.68f, "acemnorsuvwxz" to 0.46f)

/** How much taller than wide a line is when its letters run up or down the page. */
private const val UPRIGHT = 1.5f
private const val SHORTEST_UPRIGHT = 3
