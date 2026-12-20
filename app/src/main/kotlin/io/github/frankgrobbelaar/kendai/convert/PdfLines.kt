package io.github.frankgrobbelaar.kendai.convert

import android.graphics.RectF
import io.github.frankgrobbelaar.kendai.books.PdfiumText
import io.legere.pdfiumandroid.PdfTextPage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A page's lines of text, as PDFium has them in its [text], measured from the top left corner of
 * the page, which is [width] points wide and [height] tall, in the order they're read ([laidOut]).
 * The converter reads a PDF's pages this way, and read-aloud the pages it reads, so both find the
 * same paragraphs ([PdfParagraphs]), but for the labels of a page's figures, which only the
 * converter finds and takes out, as only it makes pictures of figures. It's called while the page
 * is open, in PDFium's turn.
 */
internal fun pdfLinesOf(text: PdfTextPage, width: Float, height: Float): List<PdfLine> =
    laidOut(drawnLinesOf(text, height), width)

/** The lines PDFium has in a page's [text], the page [height] points tall, as they're drawn. */
internal fun drawnLinesOf(text: PdfTextPage, height: Float): List<DrawnLine> {
    val count = text.textPageCountChars()
    if (count <= 0) return emptyList()
    val chars = PdfiumText.of(text, count)
    return buildList {
        LINE.forEachIn(chars.text) { line -> lineOf(text, chars, line.range, height)?.let(::add) }
    }
}

/**
 * A page's [lines] as they're read, on a page [width] points wide: those across it; or, on a page
 * mostly written top to bottom, as Chinese and Japanese often are, its columns ([writtenDown]),
 * turned a quarter to run across ([turned]), so they're read as a page's lines are. Letters running
 * up or down a page written across, as a chart's labels or a margin's note do, aren't the text, nor
 * is what runs across a page written down, as its page numbers do.
 */
internal fun laidOut(lines: List<DrawnLine>, width: Float): List<PdfLine> =
    if (readDown(lines)) {
        turned(lines.filter { it.upright && writtenDown(it.line.text) }.map { it.line }, width)
    } else {
        lines.filterNot { it.upright }.map { it.line }
    }

/**
 * Whether a page of [lines] is mostly written top to bottom: more of its letters are in columns of
 * Chinese, Japanese or Korean than run across it.
 */
internal fun readDown(lines: List<DrawnLine>): Boolean {
    val (down, across) = lines.partition { it.upright }
    val written = { all: List<DrawnLine> ->
        all.sumOf { drawn -> drawn.line.text.count { !it.isWhitespace() } }
    }
    return written(down.filter { writtenDown(it.line.text) }) > written(across)
}

/**
 * A page's [columns], written top to bottom and read right to left, turned a quarter to run across
 * a page [width] points wide: a column's top is the line's left, and the further right the column
 * is, the higher the line. A page set in tiers, columns over columns, has each tier's read in turn,
 * the top one first, as if they were a page's columns side by side.
 */
private fun turned(columns: List<PdfLine>, width: Float): List<PdfLine> {
    val tiers = mutableListOf<ClosedFloatingPointRange<Float>>()
    for (column in columns.sortedBy { it.top }) {
        val last = tiers.lastOrNull()
        if (last != null && column.top < last.endInclusive) {
            tiers[tiers.lastIndex] = last.start..max(last.endInclusive, column.bottom)
        } else {
            tiers += column.top..column.bottom
        }
    }
    // Each column's tier is found once, not each time the sort compares it.
    val tiered = columns.map { column -> tiers.indexOfFirst { column.top in it } to column }
    return tiered
        .sortedWith(compareBy<Pair<Int, PdfLine>> { it.first }.thenByDescending { it.second.right })
        .map { (_, it) ->
            it.copy(
                left = it.top,
                top = width - it.right,
                right = it.bottom,
                bottom = width - it.left,
            )
        }
}

/**
 * Whether [text] is mostly in Chinese, Japanese or Korean letters and their marks, as a column of
 * them written top to bottom is, rather than words turned on their side.
 */
private fun writtenDown(text: String): Boolean {
    var down = 0
    var other = 0
    text.codePoints().forEach { letter ->
        when {
            Character.isWhitespace(letter) -> Unit
            isWrittenDown(letter) -> down++
            else -> other++
        }
    }
    return down > other
}

/** Whether [letter] is one of Chinese, Japanese or Korean, or one of their marks. */
private fun isWrittenDown(letter: Int): Boolean =
    Character.UnicodeScript.of(letter) in DOWN_SCRIPTS ||
        Character.UnicodeBlock.of(letter) in DOWN_BLOCKS

/** A line PDFium has, and whether its letters run up or down the page rather than across it. */
internal class DrawnLine(val line: PdfLine, val upright: Boolean)

/**
 * The line PDFium has in [range] of [chars]: where its first row starts and its last ends, as its
 * rectangles go in reading order, and how far down they reach, and whether it runs up or down the
 * page, as a column of Japanese does, and a chart's labels or a paper's margin note can.
 */
private fun lineOf(
    text: PdfTextPage,
    chars: PdfiumText,
    range: IntRange,
    height: Float,
): DrawnLine? {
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
    val said =
        listOf(first, (first + last) / 2, last).map { text.getFontSize(it).toFloat() }.sorted()[1]
    // A PDF that sizes its letters by stretching them says they're a point high; how tall they're
    // drawn is the next best thing.
    val stretched = said < SMALLEST_SIZE
    val size = if (stretched) measuredSize(text, chars, range) ?: (bottom - top) else said
    val line =
        PdfLine(
            text = chars.text.substring(range),
            // A column's rectangles go down the page, and a line's across it.
            left = if (upright) rects.minOf { min(it.left, it.right) } else rects.first().leftEdge,
            top = top,
            right = if (upright) rects.maxOf { max(it.left, it.right) } else rects.last().rightEdge,
            bottom = bottom,
            size = size,
            measured = stretched,
            // A line drawn in pieces may be a table's row, its cells drawn one by one.
            cells =
                if (upright || rects.size < 2) emptyList()
                else cellsOf(wordsOf(text, chars, range), size),
        )
    // A letter PDFium can't place, as a damaged PDF's can be, isn't anywhere on the page.
    return DrawnLine(line, upright).takeIf {
        listOf(top, bottom, line.left, line.right, line.size).all(Float::isFinite)
    }
}

/**
 * [range]'s words, as [chars] has them, and where PDFium draws each, for a table's cells to be
 * found by ([cellsOf]).
 */
private fun wordsOf(text: PdfTextPage, chars: PdfiumText, range: IntRange): List<PdfCell> {
    val words = WORD.findAll(chars.text.substring(range)).toList()
    val asked = IntArray(words.size * 2)
    words.forEachIndexed { i, word ->
        val first = chars.indexAt(range.first + word.range.first)
        asked[i * 2] = first
        asked[i * 2 + 1] = chars.indexAt(range.first + word.range.last) - first + 1
    }
    // PDFium says which word each rectangle is of by where the word starts.
    val spans = HashMap<Int, ClosedFloatingPointRange<Float>>()
    for (drawn in text.textPageGetRectsForRanges(asked).orEmpty()) {
        val span = drawn.rect.leftEdge..drawn.rect.rightEdge
        spans.merge(drawn.rangeStart, span) { a, b ->
            min(a.start, b.start)..max(a.endInclusive, b.endInclusive)
        }
    }
    return words.mapIndexedNotNull { i, word ->
        spans[asked[i * 2]]?.let { PdfCell(word.value, it.start, it.endInclusive) }
    }
}

/** A word, as a run of a line's text between spaces. */
private val WORD = Regex("""[^\s\u3000]+""")

private val RectF.leftEdge: Float
    get() = min(left, right)

private val RectF.rightEdge: Float
    get() = max(left, right)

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

/**
 * A run of a page's text between PDFium's line breaks, without spaces at its ends, the ideographic
 * space a Chinese or Japanese paragraph starts with too, so where its first letter is shows it's
 * indented.
 */
private val LINE = Regex("""[^\s\u3000](?:[^\r\n]*[^\s\u3000])?""")

/** The scripts written top to bottom, and the blocks of their marks. */
private val DOWN_SCRIPTS =
    setOf(
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
        Character.UnicodeScript.BOPOMOFO,
    )
private val DOWN_BLOCKS =
    setOf(
        Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION,
        Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS,
        Character.UnicodeBlock.VERTICAL_FORMS,
        Character.UnicodeBlock.CJK_COMPATIBILITY_FORMS,
        Character.UnicodeBlock.KATAKANA,
    )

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
