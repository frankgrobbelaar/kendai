package io.github.frankgrobbelaar.kendai.convert

import kotlin.math.abs
import kotlin.math.max

/** A cell of a table's row, or a word of it: what it says, and where it starts and ends. */
internal data class PdfCell(val text: String, val left: Float, val right: Float)

/**
 * A table among a page's lines, from its line [first] to its line [last]: its [rows] of cells, a
 * cell left empty where a row has nothing in a column.
 */
internal class PdfTable(val first: Int, val last: Int, val rows: List<List<String>>)

/**
 * A line's [words] in cells: words further apart than [size] letters' [CELL_GAP] are in cells of
 * their own, as a table's row has them; none if they're all in one, as a line of a paragraph is.
 */
internal fun cellsOf(words: List<PdfCell>, size: Float): List<PdfCell> {
    val cells = mutableListOf<PdfCell>()
    for (word in words) {
        val last = cells.lastOrNull()
        if (last != null && word.left - last.right <= size * CELL_GAP) {
            cells[cells.lastIndex] =
                last.copy(text = "${last.text} ${word.text}", right = word.right)
        } else {
            cells += word
        }
    }
    return cells.takeIf { it.size > 1 }.orEmpty()
}

/**
 * The tables among a page's [lines]: two or more lines in cells one under the other, no more than
 * [rowGap] apart, the gaps between whose columns run down all of them, as a table's do and a
 * paragraph's wide spaces don't. A row may leave a column empty, as long as its cells keep to the
 * columns the full rows make.
 */
internal fun tablesIn(lines: List<PdfLine>, rowGap: Float): List<PdfTable> {
    val tables = mutableListOf<PdfTable>()
    var first = 0
    while (first < lines.size) {
        var last = first
        while (last + 1 < lines.size && rowsOf(lines[last], lines[last + 1], rowGap)) last++
        if (last > first) tableOf(lines, first, last)?.let(tables::add)
        first = last + 1
    }
    return tables
}

/** Whether [above] and [below] can be rows of a table, one after the other. */
private fun rowsOf(above: PdfLine, below: PdfLine, rowGap: Float): Boolean =
    above.cells.isNotEmpty() &&
        below.cells.isNotEmpty() &&
        below.top > above.top &&
        below.top - above.bottom <= rowGap &&
        abs(above.size - below.size) <= max(above.size, below.size) * SAME_SIZE

/**
 * The table lines [first] to [last] of [lines] make, if their cells keep to columns: each in the
 * column of the full rows' it's centred in, at most one a column, and every column's cells ending
 * before the next column's start. A list, its markers in a column of their own, as a word processor
 * sets them, and a list of contents without leaders, its page numbers in one, are text, not tables.
 */
private fun tableOf(lines: List<PdfLine>, first: Int, last: Int): PdfTable? {
    val rows = lines.subList(first, last + 1).map { it.cells }
    val count = rows.maxOf { it.size }
    val full = rows.filter { it.size == count }
    // Halfway between where the full rows' cells in a column end, at the furthest, and the next
    // column's start, at the nearest.
    val parts =
        (0 until count - 1).map { i ->
            (full.maxOf { it[i].right } + full.minOf { it[i + 1].left }) / 2
        }
    val placed = rows.map { cells ->
        cells.map { cell -> parts.count { it < (cell.left + cell.right) / 2 } to cell }
    }
    val columns =
        (0 until count).map { i ->
            placed.flatten().filter { it.first == i }.map { it.second }
        }
    val apart =
        columns.zipWithNext().all { (one, next) ->
            val end = one.maxOfOrNull { it.right }
            val start = next.minOfOrNull { it.left }
            end != null && start != null && end < start
        }
    val inTurn = placed.all { row -> row.zipWithNext().all { (a, b) -> a.first < b.first } }
    val list = count == 2 && columns.first().all { isListMarker(it.text) }
    val table = full.size >= 2 && apart && inTurn && !list && !isContents(rows)
    if (!table) return null
    return PdfTable(
        first,
        last,
        placed.map { row ->
            List(count) { i -> row.find { it.first == i }?.second?.text.orEmpty() }
        },
    )
}

/**
 * Whether [rows] of cells are a list of contents', each its title in words, then its page number,
 * the numbers going up.
 */
private fun isContents(rows: List<List<PdfCell>>): Boolean {
    val numbers = rows.map { it.last().text }
    val pages = numbers.mapNotNull { it.toIntOrNull() }
    return rows.size >= CONTENTS_LINES &&
        rows.all { row -> isContentsLine(row) } &&
        pages.zipWithNext().all { (page, next) -> page <= next }
}

/** Whether [cells], a line's, are a line of a list of contents: words, then a page number. */
internal fun isContentsLine(cells: List<PdfCell>): Boolean =
    cells.size > 1 &&
        PAGE.matches(cells.last().text) &&
        cells.dropLast(1).any { cell -> cell.text.any { it.isLetter() } }

/**
 * Whether [text], the first of a line's cells, is a list's marker: a bullet, or a number or letter
 * with a stop or a bracket after it. A symbol font's bullet, which says nothing, has no text.
 */
internal fun isListMarker(text: String): Boolean = text.isEmpty() || LIST_MARKER.matches(text)

/** A list's marker: a bullet, a dash, a star, or a number or a letter with its stop or bracket. */
private val LIST_MARKER =
    Regex("""[•◦▪▫‣⁃∙·○●■□◆◇►▸▹➢➤✓✔→*o\-–—]|\(?(?:\d{1,3}|[A-Za-z]|[ivxlcdm]{1,6})[.)]""")

/** A page number in a list of contents: in figures, or small Roman numerals. */
private val PAGE = Regex("""\d{1,4}|[ivxlcdm]{1,7}""")

/** How many lines a list of contents has, at least, to tell it from a small table. */
private const val CONTENTS_LINES = 3

/** How much wider than its letters' size a gap is between a table's cells, at least. */
private const val CELL_GAP = 1.2f

/** How much a table's rows' letters may differ in size. */
private const val SAME_SIZE = 0.15f
