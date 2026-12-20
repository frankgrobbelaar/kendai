package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.columnsOf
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
 * columns the full rows make. A list of contents isn't one.
 */
internal fun tablesIn(lines: List<PdfLine>, rowGap: Float): List<PdfTable> {
    val runs = mutableListOf<IntRange>()
    var first = 0
    while (first < lines.size) {
        var last = first
        while (last + 1 < lines.size && rowsOf(lines[last], lines[last + 1], rowGap)) last++
        if (last > first) runs += first..last
        first = last + 1
    }
    val contents = contentsAmong(lines, runs)
    return runs.filter { it !in contents }.mapNotNull { tableOf(lines, it.first, it.last) }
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
 * sets them, is text, not a table.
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
    val markers = columns.first().map { it.text }
    val list = count == 2 && markers.all(::isListMarker) && inOutline(markers)
    val table = full.size >= 2 && apart && inTurn && !list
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
 * Which of the [runs] of [lines], each lines in cells one under the other, are a list of contents
 * without leaders, its page numbers in a column of their own: [CONTENTS_LINES] entries or more, as
 * [entriesOf] says, with titles [TITLE_COLUMNS] columns wide on average, as chapters' are and a
 * price list's or a timetable's aren't ([columnsIn]). A list in parts is in runs a line or two
 * apart, each part's heading between them.
 */
private fun contentsAmong(lines: List<PdfLine>, runs: List<IntRange>): Set<IntRange> {
    val groups = mutableListOf<List<IntRange>>()
    for (run in runs) {
        val near = groups.lastOrNull()?.takeIf { run.first - it.last().last <= PART_LINES + 1 }
        val joined = near?.plus(listOf(run))
        if (joined != null && entriesOf(lines, joined) != null) {
            groups[groups.lastIndex] = joined
        } else {
            groups.add(listOf(run))
        }
    }
    return groups
        .filter { group ->
            val entries = entriesOf(lines, group).orEmpty()
            val columns = entries.sumOf { row -> row.dropLast(1).sumOf { columnsIn(it.text) } }
            entries.size >= CONTENTS_LINES && columns >= entries.size * TITLE_COLUMNS
        }
        .flatten()
        .toSet()
}

/**
 * The entries of the list of contents the [runs] of [lines] are, if they're one: each run's rows,
 * but for a first that heads the page numbers, as "Page" does, its title in words, then its page
 * number, from 1 up, the numbers going up: past the PDF's own pages too, as an article's in a
 * journal, a volume's that carries on from the one before or a scan's of two pages to a sheet go.
 */
private fun entriesOf(lines: List<PdfLine>, runs: List<IntRange>): List<List<PdfCell>>? {
    val entries = runs.flatMap { run ->
        val rows = lines.slice(run).map { it.cells }
        if (isContentsHeader(rows.first())) rows.drop(1) else rows
    }
    val numbers = entries.mapNotNull { it.last().text.toIntOrNull() }
    val listed =
        entries.all(::isContentsLine) &&
            numbers.all { it >= 1 } &&
            numbers.zipWithNext().all { (page, next) -> page <= next }
    return entries.takeIf { listed }
}

/**
 * How many columns [text]'s letters take: a wide one, as Chinese, Japanese and Korean are written
 * in, takes two, as in a fixed-width font, as a title in those says as much in fewer letters.
 */
private fun columnsIn(text: String): Int =
    text.codePoints().filter(Character::isLetter).map(::columnsOf).sum()

/**
 * Whether [cells], a line's, head a list of contents' page numbers: words, then a word for page, as
 * "Chapter Page" is.
 */
internal fun isContentsHeader(cells: List<PdfCell>): Boolean =
    cells.size > 1 &&
        cells.last().text.lowercase() in PAGE_WORDS &&
        cells.dropLast(1).none { cell -> cell.text.any { it.isDigit() } }

/** Whether [cells], a line's, are a line of a list of contents: words, then a page number. */
internal fun isContentsLine(cells: List<PdfCell>): Boolean =
    cells.size > 1 &&
        PAGE.matches(cells.last().text) &&
        cells.dropLast(1).any { cell -> cell.text.any { it.isLetter() } }

/**
 * Whether [text], the first of a line's cells, is a list's marker: a bullet, a number or letter
 * with a stop or a bracket after it, or an outline's number, as "1.2" is. A symbol font's bullet,
 * which says nothing, has no text.
 */
internal fun isListMarker(text: String): Boolean = text.isEmpty() || LIST_MARKER.matches(text)

/**
 * Whether [markers], a list's, are numbered as an outline's are, each the next at its level or the
 * first under the one before it, as "1.1", "1.2", "1.2.1" and "2." are, and a column of prices
 * isn't; or have no outline's numbers at all.
 */
private fun inOutline(markers: List<String>): Boolean {
    if (markers.none(OUTLINE::matches)) return true
    val numbers = markers.map { marker ->
        marker.trimEnd('.').split('.').map { it.toIntOrNull() ?: return false }
    }
    return numbers.zipWithNext().all { (one, next) ->
        val level = next.size - 1
        val sibling =
            level < one.size && next.take(level) == one.take(level) && next[level] == one[level] + 1
        sibling || next == one + 1
    }
}

/** A list's marker: a bullet, a dash, a star, or a number or a letter with its stop or bracket. */
private val LIST_MARKER =
    Regex(
        """[•◦▪▫‣⁃∙·○●■□◆◇►▸▹➢➤✓✔→*o\-–—]|\(?(?:\d{1,3}|[A-Za-z]|[ivxlcdm]{1,6})[.)]|""" +
            """\d{1,3}(?:\.\d{1,3})+\.?"""
    )

/** An outline's number, as "1.2" or "1.2.3." is. */
private val OUTLINE = Regex("""\d{1,3}(?:\.\d{1,3})+\.?""")

/** A page number in a list of contents: in figures, or small Roman numerals. */
private val PAGE = Regex("""\d{1,4}|[ivxlcdm]{1,7}""")

/** How many lines a list of contents has, at least, to tell it from a small table. */
private const val CONTENTS_LINES = 3

/** How many columns a list of contents' titles take on average, at least ([columnsIn]). */
private const val TITLE_COLUMNS = 8

/** How many lines, as a part's heading, may come between the runs of a list of contents. */
private const val PART_LINES = 2

/** The words that head a list of contents' page numbers, in lower case. */
private val PAGE_WORDS =
    setOf(
        "page",
        "pages",
        "p",
        "p.",
        "pp",
        "pp.",
        "pg",
        "pg.",
        "seite",
        "página",
        "pág",
        "pág.",
        "pagina",
        "pag",
        "pag.",
        "blz",
        "blz.",
        "bladzijde",
    )

/** How much wider than its letters' size a gap is between a table's cells, at least. */
private const val CELL_GAP = 1.2f

/** How much a table's rows' letters may differ in size. */
private const val SAME_SIZE = 0.15f
