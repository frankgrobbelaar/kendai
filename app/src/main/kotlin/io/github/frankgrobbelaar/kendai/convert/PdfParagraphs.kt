package io.github.frankgrobbelaar.kendai.convert

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A line of a PDF page's text, as PDFium finds it: where it starts and ends, how far down the page
 * its letters reach, in points from the page's top left corner, and how big they are, [measured]
 * from how tall they're drawn if the PDF doesn't say. PDFium makes one line of lines joined by a
 * word broken across them, so a line can be several rows tall; it then starts where its first row
 * does and ends where its last does. A line whose words are far apart in places, as a table's row
 * is, has them in [cells].
 */
internal data class PdfLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val size: Float,
    val measured: Boolean = false,
    val cells: List<PdfCell> = emptyList(),
)

/** Where [page], counted from 0, starts in a paragraph carried on to it: at its letter [at]. */
internal data class PdfPageStart(val page: Int, val at: Int)

/** A part of a PDF made into a book, and the page it starts on, counted from 0. */
internal sealed interface PdfPart {
    val page: Int

    /**
     * A paragraph, or a heading at [level] 1, 2 or 3, and where in its [text] each page it carries
     * on to starts ([later]).
     */
    data class Text(
        override val page: Int,
        val text: String,
        val level: Int = 0,
        val later: List<PdfPageStart> = emptyList(),
    ) : PdfPart

    /** A page without text that shows something, which the book shows as a picture. */
    data class Picture(override val page: Int) : PdfPart

    /** A table's [rows] of cells, a cell empty where its row has nothing in its column. */
    data class Table(override val page: Int, val rows: List<List<String>>) : PdfPart

    /**
     * What's in [box] on the page, which the book shows as a picture: a figure, or an equation,
     * which [said] in words, for read-aloud and to say what the picture is.
     */
    data class Figure(override val page: Int, val box: PdfBox, val said: String = "") : PdfPart
}

/**
 * A PDF's text in paragraphs and headings, roughly, as a PDF only says where its letters go. Lines
 * are joined into a paragraph while they're the same size, as close together as its lines usually
 * are, and the one before ran on to the end; a paragraph carries on over a page or into the next
 * column unless the next starts a new one. Words broken at the end of a line are made whole, and
 * running heads, feet, page numbers and tiny print such as a chart's labels are left out. Headings
 * are told by their size, lines whose cells line up in columns are a table ([tablesIn]), and lines
 * of mathematics set apart are an equation, shown as a picture of it. [pages] are each page's
 * lines, in the order PDFium reads them, and [figures] where each page's figures are, each shown
 * before the paragraph below it; a page with no lines is a picture if it [shows] anything, as a
 * scanned page or a drawing does. Read aloud, the paragraphs don't carry on [acrossPages]: one is
 * split where its page ends, so each part of it is on the page it's read from. A list of contents'
 * page numbers go up to [pageCount], the PDF's, which [pages] may be only some of.
 */
internal class PdfParagraphs(
    pages: List<List<PdfLine>>,
    private val acrossPages: Boolean = true,
    private val figures: List<List<PdfBox>> = emptyList(),
    private val pageCount: Int = pages.size,
    private val shows: (page: Int) -> Boolean,
) {
    private val tidied = pages.map { lines -> lines.mapNotNull(::tidied) }
    private val bodySize =
        mostCommon(tidied.asSequence().flatten().map { rounded(it.size) to it.text.length })
            ?: USUAL_SIZE
    /**
     * The lines with a measured size near the text's taken as the text's size, as how tall a line's
     * letters are drawn differs with which letters it has.
     */
    private val sized = tidied.map { lines ->
        lines.map { line ->
            val near = abs(line.size - bodySize) <= bodySize * MEASURED_SLACK
            if (line.measured && near) line.copy(size = bodySize) else line
        }
    }
    private val kept =
        withoutRunningLines(sized.map { lines -> lines.filter { it.size >= bodySize * TINY } })
    private val bodyLines = kept.flatten().filter { sameSize(it.size, bodySize) }

    /**
     * How often each word comes in the text's own lines, in lower case, to tell a drop cap that's a
     * word of its own by ([standsAlone]), as a PDF doesn't say there's a space after it.
     */
    private val words: Map<String, Int> by lazy {
        bodyLines
            .asSequence()
            .flatMap { line -> WORD.findAll(line.text.lowercase()).map { it.value } }
            .groupingBy { it }
            .eachCount()
    }

    /**
     * How tall a line of the text usually is, and how far down a paragraph's next line is, as lines
     * that don't end a sentence, and so run on, are from the next: in a book of short paragraphs,
     * as dialogue is, the steps between paragraphs are as common as those within them.
     */
    private val height =
        mostCommon(bodyLines.asSequence().map { rounded(it.bottom - it.top) to 1 }) ?: bodySize
    private val pitch =
        mostCommon(
            kept.asSequence().flatMap { lines ->
                lines.zipWithNext().mapNotNull { (above, below) ->
                    val step = stepBetween(above, below)
                    val body = sameSize(above.size, bodySize) && sameSize(below.size, bodySize)
                    val runsOn = body && !endsSentence(above.text)
                    if (runsOn && step in height / 2..height * MOST_PITCH) rounded(step) to 1
                    else null
                }
            }
        ) ?: (height * USUAL_PITCH)
    // A PDF without text, as a scan is, has nothing to convert, so its pages aren't looked at.
    private val blocks =
        if (kept.all { it.isEmpty() }) emptyList()
        else withEquations(joined(kept.flatMapIndexed(::blocksOf)))
    /**
     * The sizes headings start at, biggest first, a heading level each: a heading about the size of
     * a bigger one is at its level, as a size measured from how tall letters are drawn differs a
     * little with which letters they are.
     */
    private val headingSizes =
        blocks
            .filterIsInstance<Lines>()
            .filter(::isHeading)
            .map { it.size }
            .sortedDescending()
            .fold(mutableListOf<Float>()) { levels, size ->
                if (levels.lastOrNull()?.let { sameSize(it, size) } != true) levels += size
                levels
            }

    /** The paragraphs, headings and pictures, in the order they're read. */
    val parts: List<PdfPart> = blocks.map(::partOf)

    /**
     * [line] tidied, and its cells if it's a table's row: ligatures spelled out and spaces single;
     * null if nothing's left to see.
     */
    private fun tidied(line: PdfLine): PdfLine? {
        val text = tidy(line.text)
        val cells = line.cells.map { it.copy(text = tidy(it.text).replace("$SOFT_HYPHEN", "")) }
        return if (text.any { !it.isWhitespace() && it != SOFT_HYPHEN }) {
            line.copy(text = text, cells = cells)
        } else {
            null
        }
    }

    private fun tidy(text: String): String = buildString {
        for (c in text) {
            when {
                c in HYPHEN_MARKS -> append(SOFT_HYPHEN)
                c.isWhitespace() -> if (isNotEmpty() && last() != ' ') append(' ')
                c in LIGATURES -> append(LIGATURES.getValue(c))
                // A letter a PDF's font has without saying what it is shows as nothing.
                c.category == CharCategory.PRIVATE_USE -> Unit
                !c.isISOControl() -> append(c)
            }
        }
    }
        .trim()

    /** [pages]' lines without their running heads and feet. */
    private fun withoutRunningLines(pages: List<List<PdfLine>>): List<List<PdfLine>> {
        val heads = pages.flatMap { it.take(EDGE_LINES) }.groupingBy(::runningKey).eachCount()
        val feet = pages.flatMap { it.takeLast(EDGE_LINES) }.groupingBy(::runningKey).eachCount()
        return pages.map { lines ->
            lines.filterIndexed { i, line ->
                val seen =
                    when {
                        i < EDGE_LINES -> heads
                        i >= lines.size - EDGE_LINES -> feet
                        else -> null
                    }
                !isRunning(line, lines, seen)
            }
        }
    }

    /**
     * Whether [line], one of [lines], a page's, is a running head or foot: a page number in smaller
     * print, wherever it is, as one in a margin is; or a line at the page's top or bottom, no
     * bigger than the text and smaller or set apart from it, that's a page number or says what
     * starts or ends page after page, as a book's title or chapter does. [seen] counts how many
     * pages start or end with each line's key, or is null if [line] is at neither.
     */
    private fun isRunning(line: PdfLine, lines: List<PdfLine>, seen: Map<String, Int>?): Boolean {
        val numbered = PAGE_NUMBER.matches(line.text)
        val smaller = line.size < bodySize * SMALLER
        if (numbered && smaller) return true
        if (seen == null || line.size > bodySize * SAME_SIZE) return false
        val repeated = seen.getValue(runningKey(line)) >= RUNNING && says(line)
        return (numbered || repeated) && (smaller || setApart(line, lines))
    }

    /** Whether [line] says something in words or numbers, as a scene break's stars don't. */
    private fun says(line: PdfLine): Boolean = line.text.any { it.isLetterOrDigit() }

    /**
     * Whether [line] is farther than its own height from every other line of [lines], its page's,
     * that isn't beside it, as a running head or foot is, and a line of the text isn't.
     */
    private fun setApart(line: PdfLine, lines: List<PdfLine>): Boolean = lines.none { other ->
        val beside = other.top < line.bottom && other.bottom > line.top
        val gap = max(other.top - line.bottom, line.top - other.bottom)
        !beside && gap <= line.bottom - line.top
    }

    /** What a running line says, its numbers aside, as they change from page to page. */
    private fun runningKey(line: PdfLine): String =
        line.text.lowercase().replace(NUMBERS, "#").replace(ROMAN_ENDS, "#")

    /**
     * [page]'s [lines] in blocks of a paragraph, heading or table each, a drop cap joined to its
     * paragraph; a page with none, a picture.
     */
    private fun blocksOf(page: Int, lines: List<PdfLine>): List<Block> {
        if (lines.isEmpty()) return if (shows(page)) listOf(Picture(page)) else emptyList()
        val columns = columnsOf(lines)
        val blocks = mutableListOf<Block>()
        var from = 0
        for (table in tablesIn(lines, height * ROW_GAP, pageCount)) {
            blocks += paragraphsOf(page, lines, columns, from until table.first)
            blocks += Table(page, table.rows)
            from = table.last + 1
        }
        blocks += paragraphsOf(page, lines, columns, from until lines.size)
        return withFigures(page, withDropCaps(blocks))
    }

    /**
     * A page's [blocks] with its figures among them, each before the first paragraph that starts
     * below its top and beside it, or else at the page's end.
     */
    private fun withFigures(page: Int, blocks: List<Block>): List<Block> {
        val out = blocks.toMutableList()
        for (box in figures.getOrNull(page).orEmpty().sortedBy { it.top }) {
            val below = out.indexOfFirst { block ->
                val first = (block as? Lines)?.lines?.first()
                first != null &&
                    first.top >= box.top &&
                    first.left < box.right &&
                    first.right > box.left
            }
            out.add(if (below < 0) out.size else below, Figure(page, box))
        }
        return out
    }

    /**
     * The paragraphs and headings of [range] of [lines], a page's, in their [columns]. The first
     * starts the page, unless a table is before it, and a line above the one before starts a
     * column; either may carry on its paragraph from before.
     */
    private fun paragraphsOf(
        page: Int,
        lines: List<PdfLine>,
        columns: List<ClosedFloatingPointRange<Float>>,
        range: IntRange,
    ): List<Lines> {
        if (range.isEmpty()) return emptyList()
        val blocks = mutableListOf(Lines(page, mutableListOf(lines[range.first]), range.first == 0))
        for (i in range.drop(1)) {
            val above = lines[i - 1]
            val below = lines[i]
            val column = below.bottom < above.top
            if (column || breaks(above, below, columns[i - 1])) {
                blocks += Lines(page, mutableListOf(below), carries = column)
            } else {
                blocks.last().lines += below
            }
        }
        return blocks
    }

    /**
     * Where the column each of [lines], a page's, is in starts and ends: from where the lines in
     * its size that start about where it does start, a paragraph's first line's indent aside, to
     * the furthest two of them end, about, so one line across the page, as PDFium makes of a line
     * and a table's row beside it, doesn't move it. A line that starts well in, as a centred one
     * does, is in the column of most lines it's within.
     */
    private fun columnsOf(lines: List<PdfLine>): List<ClosedFloatingPointRange<Float>> {
        // A page of very many lines, as a map's or an index's can be, would take too long to work
        // out, so it's taken as one column.
        if (lines.size > MOST_LINES) {
            val page = lines.minOf { it.left }..lines.maxOf { it.right }
            return List(lines.size) { page }
        }
        val groups = lines.map { line ->
            lines.filter {
                sameSize(it.size, line.size) && abs(it.left - line.left) <= height * COLUMN_SLACK
            }
        }
        val spans = groups.map { group -> group.minOf { it.left }..group.maxOf { it.right } }
        return lines.map { line ->
            val group =
                groups.indices
                    .filter { i ->
                        sameSize(lines[i].size, line.size) &&
                            line.left >= spans[i].start &&
                            line.right <= spans[i].endInclusive
                    }
                    .maxBy { groups[it].size }
                    .let(groups::get)
            val rights = group.map { it.right }.sortedDescending()
            val edge = rights.zipWithNext().firstOrNull { (a, b) -> a - b <= height }?.first
            group.minOf { it.left }..(edge ?: rights.first())
        }
    }

    /**
     * Whether [below] starts a paragraph or heading of its own after [above], in [column]: if it's
     * another size, or starts a row farther down than a paragraph's next would, or further in, as a
     * paragraph's first line often is, or if [above] ended well before the column's right edge, as
     * a paragraph's last line does, or a line of a list or a poem, unless its sentence runs on in
     * lower case. A line on [above]'s row, as a footnote's mark makes one, carries on, and so does
     * a sentence that runs to the right edge and on into a line in lower case, past a picture or a
     * hanging indent. A heading's lines, short or centred, and often farther apart than the text's,
     * go together unless they're more than a line and a half apart. A list's item, its marker set
     * apart from its words, and a list of contents' line after another, its page number set apart,
     * start their own.
     */
    private fun breaks(
        above: PdfLine,
        below: PdfLine,
        column: ClosedFloatingPointRange<Float>,
    ): Boolean {
        if (below.top < above.top + height / 2) return !sameSize(above.size, below.size)
        if (!sameSize(above.size, below.size)) return true
        if (isHeadingSize(above.size)) {
            return below.top - above.bottom > (above.bottom - above.top) * HEADING_GAP
        }
        if (startsItem(above, below)) return true
        val width = column.endInclusive - column.start
        val full = above.right >= column.endInclusive - width * SHORT
        val runsOn = !endsSentence(above.text) && startsMidSentence(below.text)
        if (full && runsOn) return false
        val indented = below.left - above.left > height * INDENT
        val apart = stepBetween(above, below) > pitch + height * PARAGRAPH_STEP
        return apart || indented || !full && !runsOn
    }

    /**
     * Whether [below] starts a list's item, or a line of a list of contents after another, or after
     * the line heading its page numbers, as each is a line of its own.
     */
    private fun startsItem(above: PdfLine, below: PdfLine): Boolean {
        val listed = below.cells.size > 1 && isListMarker(below.cells.first().text)
        val contents =
            isContentsLine(below.cells) &&
                (isContentsLine(above.cells) || isContentsHeader(above.cells))
        return listed || contents
    }

    /**
     * How far down the page [below] is from [above]: from top to top, or bottom to bottom if that's
     * less, as a line without tall letters starts lower, one without letters that hang down ends
     * higher, and one PDFium has joined over a broken word is two rows tall.
     */
    private fun stepBetween(above: PdfLine, below: PdfLine): Float =
        min(below.top - above.top, below.bottom - above.bottom)

    /**
     * [blocks] with each block that starts a page or a column joined to the paragraph it carries
     * on, unless that's on the page before and paragraphs don't carry on [acrossPages].
     */
    private fun joined(blocks: List<Block>): List<Block> {
        val out = mutableListOf<Block>()
        for (block in blocks) {
            // A figure waits for the paragraph it's in the middle of, as a book's does.
            val last = out.lastOrNull { it !is Figure }
            when {
                block !is Lines || last !is Lines -> out += block
                !acrossPages && block.page != last.page -> out += block
                block.carries && carriesOn(last.lines.last(), block) -> last.carryOn(block)
                else -> out += block
            }
        }
        return out
    }

    /**
     * A page's [blocks] with each drop cap, a paragraph's first letter on its own in big print, put
     * at the start of its paragraph: the one whose first line starts beside it, wherever PDFium
     * reads the letter, which may be before the page's first line. A big letter with nothing beside
     * it, as a chapter numbered "I" is, stays as it is.
     */
    private fun withDropCaps(blocks: List<Block>): List<Block> {
        val out = blocks.toMutableList()
        var i = 0
        while (i < out.size) {
            val cap = out[i]
            val paragraph = (cap as? Lines)?.takeIf(::isDropCap)?.let { paragraphBeside(it, out) }
            if (cap is Lines && paragraph != null) {
                val letter = dropCapOf(cap)
                val after = out[paragraph] as Lines
                val alone = standsAlone(letter, after.lines.first().text)
                out[paragraph] = after.after(if (alone) "$letter " else letter)
                out.removeAt(i)
            } else {
                i++
            }
        }
        return out
    }

    /**
     * Where in [blocks], a page's, the paragraph is whose first line starts beside the drop cap
     * [cap]: to its right and level with it, the nearest if there's one in each column.
     */
    private fun paragraphBeside(cap: Lines, blocks: List<Block>): Int? {
        val letter = cap.lines.single()
        return blocks
            .mapIndexedNotNull { i, block -> (block as? Lines)?.let { i to it.lines.first() } }
            .filter { (_, first) ->
                sameSize(first.size, bodySize) &&
                    first.left > letter.left &&
                    first.top < letter.bottom &&
                    first.bottom > letter.top
            }
            .minByOrNull { (_, first) -> first.left }
            ?.first
    }

    /**
     * Whether [block], starting a page or column, carries on the paragraph that ended at [above]:
     * not if its first line is further in than its others, as a new paragraph's is, if [above]
     * ended a sentence and [block] doesn't carry it on in lower case, which a script without
     * capitals can't say, or if [above] says nothing in words, as a scene break's stars don't.
     */
    private fun carriesOn(above: PdfLine, block: Lines): Boolean {
        val below = block.lines.first()
        val lower = below.text.firstOrNull { it.isLetter() }?.isLowerCase() == true
        return sameSize(above.size, below.size) &&
            below.left - block.left <= height * INDENT &&
            says(above) &&
            (!endsSentence(above.text) || lower)
    }

    /**
     * Whether [block] is a paragraph's first letter, big and on its own, as a drop cap is, with the
     * quote that opens the paragraph if there is one.
     */
    private fun isDropCap(block: Lines): Boolean {
        val text = dropCapOf(block)
        return block.lines.size == 1 &&
            text.last().isLetter() &&
            (text.length == 1 || text.length == 2 && text[0] in OPENERS) &&
            block.size >= bodySize * DROP_CAP
    }

    /** What [block]'s first line says without spaces, as a drop cap's quote and letter. */
    private fun dropCapOf(block: Lines): String = block.lines.first().text.replace(" ", "")

    /**
     * Whether the drop cap [letter] is a word of its own before [rest], its paragraph's first line,
     * as "I" is before "was born": the text has it as a word, and the word [rest]'s first would
     * make with it it hasn't, though it has that first word elsewhere, as it hasn't "nother" for
     * "A".
     */
    private fun standsAlone(letter: String, rest: String): Boolean {
        val next = WORD.find(rest)?.takeIf { it.range.first == 0 }?.value?.lowercase()
        val cap = letter.last().lowercase()
        return next != null &&
            words.getOrDefault(cap, 0) > 0 &&
            words.getOrDefault(cap + next, 0) == 0 &&
            words.getOrDefault(next, 0) > 1
    }

    private fun isHeadingSize(size: Float): Boolean = size >= bodySize * HEADING_SIZE

    private fun isHeading(block: Lines): Boolean =
        isHeadingSize(block.size) &&
            block.lines.size <= HEADING_LINES &&
            block.lines.sumOf { it.text.length } <= HEADING_LENGTH

    private fun partOf(block: Block): PdfPart =
        when (block) {
            is Picture -> PdfPart.Picture(block.page)
            is Table -> PdfPart.Table(block.page, block.rows)
            is Figure -> PdfPart.Figure(block.page, block.box)
            is Equation -> {
                val lines = block.lines
                val left = lines.minOf { it.left }
                val right = lines.maxOf { it.right }
                val box = PdfBox(left, lines.minOf { it.top }, right, lines.maxOf { it.bottom })
                PdfPart.Figure(
                    block.page,
                    box.grown(lines.first().size * EQUATION_MARGIN),
                    textOf(lines).first,
                )
            }
            is Lines -> {
                val level =
                    if (isHeading(block)) {
                        val at = headingSizes.indexOfLast { it >= block.size }
                        minOf(at + 1, DEEPEST_HEADING)
                    } else {
                        0
                    }
                val (text, starts) = textOf(block.lines)
                val later = block.turns.map { (line, page) -> PdfPageStart(page, starts[line]) }
                PdfPart.Text(block.page, text, level, later)
            }
        }

    /**
     * [blocks] with each displayed equation an [Equation]: lines of mathematics ([isMathematics])
     * set in from the edges of the paragraph beside them, as an equation is in the middle of its
     * column, rather than at an edge, as code or a list is, though its number may be at the right
     * edge. An equation's lines go together, as a fraction's above and below its line do.
     */
    private fun withEquations(blocks: List<Block>): List<Block> {
        val out = mutableListOf<Block>()
        for ((i, block) in blocks.withIndex()) {
            val last = out.lastOrNull()
            when {
                block !is Lines || !isEquation(block, textBeside(blocks, i)) -> out += block
                last is Equation && last.page == block.page && below(last.lines, block) ->
                    last.lines += block.lines
                else -> out += Equation(block.page, block.lines)
            }
        }
        return out
    }

    /** Whether [block] starts less than a line below [lines] end. */
    private fun below(lines: List<PdfLine>, block: Lines): Boolean =
        block.lines.first().top - lines.last().bottom < height

    private fun isEquation(block: Lines, text: Lines?): Boolean {
        if (text == null || !block.lines.all { isMathematics(it.text) }) return false
        val numbered = NUMBERED.containsMatchIn(block.lines.last().text)
        return block.left > text.left + height && (block.right < text.right - height || numbered)
    }

    /** The paragraph nearest [blocks]' [i]th on its page, before it or else after it. */
    private fun textBeside(blocks: List<Block>, i: Int): Lines? {
        val page = (blocks[i] as? Lines)?.page
        val text = { block: Block ->
            (block as? Lines)?.takeIf { lines ->
                lines.page == page && !lines.lines.all { isMathematics(it.text) }
            }
        }
        return (i - 1 downTo 0).firstNotNullOfOrNull { text(blocks[it]) }
            ?: (i + 1 until blocks.size).firstNotNullOfOrNull { text(blocks[it]) }
    }

    /**
     * [lines] as one paragraph's text, the words broken at the end of a line made whole, and where
     * each line starts in it: a line that ends a broken word at the start of that word.
     */
    private fun textOf(lines: List<PdfLine>): Pair<String, List<Int>> {
        val text = StringBuilder(lines.first().text)
        val starts = mutableListOf(0)
        for (line in lines.drop(1)) {
            val whole = endBefore(text, line.text.first())
            starts += if (whole) text.indexOfLast { it.isWhitespace() } + 1 else text.length
            text.append(line.text)
        }
        // Soft hyphens are left out, and the lines start that much sooner.
        val soft = text.indices.filter { text[it] == SOFT_HYPHEN }
        val unhyphened = text.toString().replace(SOFT_HYPHEN.toString(), "")
        return unhyphened to starts.map { at -> at - soft.count { it < at } }
    }

    /**
     * Ends a paragraph's [text] so far for a line starting with [start] to follow it: with a word
     * broken at its end made whole, or a space, or nothing between a script's letters without
     * spaces between its words. Whether a broken word was made whole.
     */
    private fun endBefore(text: StringBuilder, start: Char): Boolean {
        val end = text.last()
        val broken = end in HYPHENS && text.length > 1 && text[text.length - 2].isLetter()
        when {
            end == SOFT_HYPHEN -> text.setLength(text.length - 1)
            // A word broken across lines is made whole; one with a hyphen of its own, such as a
            // name, keeps it.
            broken -> if (start.isLowerCase()) text.setLength(text.length - 1)
            end == DASH || start in CLOSERS || start in PAUSES -> Unit
            // Chinese and Japanese, as Thai, have no spaces between their words.
            unspaced(end) || unspaced(start) -> Unit
            else -> text.append(' ')
        }
        return end == SOFT_HYPHEN || broken && start.isLowerCase()
    }

    /** A paragraph's or heading's lines, a table, or a page shown as a picture. */
    private sealed interface Block

    private class Picture(val page: Int) : Block

    private class Table(val page: Int, val rows: List<List<String>>) : Block

    /** A figure, where it is on its page. */
    private class Figure(val page: Int, val box: PdfBox) : Block

    /** A displayed equation's lines, which the book shows as a picture of them. */
    private class Equation(val page: Int, val lines: MutableList<PdfLine>) : Block

    /**
     * Lines of a paragraph or heading; one that [carries] starts a page or a column. Carried on
     * over pages, it says which of its lines start the later ones ([turns]).
     */
    private class Lines(val page: Int, val lines: MutableList<PdfLine>, val carries: Boolean) :
        Block {
        /** Each line that starts a later page, and the page, counted from 0. */
        val turns = mutableListOf<Pair<Int, Int>>()

        /** This paragraph carried on with [block]'s lines, which may be on a later page. */
        fun carryOn(block: Lines) {
            val on = turns.lastOrNull()?.second ?: page
            if (block.page != on) turns += lines.size to block.page
            lines += block.lines
        }

        val size: Float
            get() = lines.first().size

        /** Where the block's lines start, the furthest left. */
        val left: Float
            get() = lines.minOf { it.left }

        /** Where the block's lines end, the furthest right. */
        val right: Float
            get() = lines.maxOf { it.right }

        /** This block with [letter], a drop cap, at its start, which starts a paragraph. */
        fun after(letter: String): Lines {
            val first = lines.first()
            return Lines(
                page,
                (listOf(first.copy(text = letter + first.text)) + lines.drop(1)).toMutableList(),
                carries = false,
            )
        }
    }

    private companion object {
        fun rounded(size: Float): Float = (size * 2).roundToInt() / 2f

        fun sameSize(a: Float, b: Float): Boolean = abs(a - b) <= max(a, b) * SIZE_SLACK

        fun endsSentence(text: String): Boolean =
            text.trimEnd { it in CLOSERS }.lastOrNull()?.let { it in STOPS } == true

        /**
         * Whether [text]'s first letter, past any bracket or quote, is a small one, as a sentence
         * running on has, or one of a script without capitals, such as Chinese or Japanese, which
         * says nothing either way.
         */
        fun startsMidSentence(text: String): Boolean =
            text.firstOrNull { it.isLetter() }?.let { it.isLowerCase() || !hasCase(it) } == true

        /** Whether [letter] is a capital or a small letter, as Latin, Greek and Cyrillic have. */
        fun hasCase(letter: Char): Boolean =
            letter.isUpperCase() || letter.isLowerCase() || letter.isTitleCase()

        /**
         * Whether [letter] is written without spaces between words, as Chinese and Japanese are.
         */
        fun unspaced(letter: Char): Boolean =
            Character.UnicodeScript.of(letter.code) in UNSPACED ||
                Character.UnicodeBlock.of(letter) in UNSPACED_MARKS

        /** The value with the most [weighted] weight, the first of them if some tie. */
        fun <T> mostCommon(weighted: Sequence<Pair<T, Int>>): T? =
            weighted
                .groupingBy { it.first }
                .fold(0) { sum, (_, weight) -> sum + weight }
                .maxByOrNull { it.value }
                ?.key

        /** What PDFium puts in place of a hyphen that breaks a word at the end of a line. */
        const val HYPHEN_MARKS = "\u0002\uFFFE"
        const val SOFT_HYPHEN = '\u00AD'
        const val HYPHENS = "-\u2010"
        const val DASH = '\u2014'
        val LIGATURES =
            mapOf(
                '\uFB00' to "ff",
                '\uFB01' to "fi",
                '\uFB02' to "fl",
                '\uFB03' to "ffi",
                '\uFB04' to "ffl",
                '\uFB05' to "st",
                '\uFB06' to "st",
            )

        /**
         * What can close a sentence after its stop, such as quotes and brackets, Chinese and
         * Japanese ones too.
         */
        const val CLOSERS = "\"')]}\u2019\u201D\u00BB\u203A*」』）】〉》〕"

        /** What can open a paragraph before its first letter, such as quotes. */
        const val OPENERS = "\"'(\u2018\u201C\u00AB\u2039「『（【〈《〔"
        /**
         * What ends a sentence, Chinese and Japanese stops too, and those of scripts without
         * capitals that have their own: Devanagari's dandas, Urdu's full stop, Arabic's question
         * mark, Armenian's, Ethiopic's, Myanmar's, Khmer's and Tibetan's full stops.
         */
        const val STOPS = ".!?:\u2026。！？।॥۔؟։።။។།"

        /** The scripts written without spaces between words, and the blocks of their marks. */
        val UNSPACED =
            setOf(
                Character.UnicodeScript.HAN,
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA,
                Character.UnicodeScript.BOPOMOFO,
                Character.UnicodeScript.THAI,
                Character.UnicodeScript.LAO,
                Character.UnicodeScript.KHMER,
                Character.UnicodeScript.MYANMAR,
            )
        val UNSPACED_MARKS =
            setOf(
                Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION,
                Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS,
                Character.UnicodeBlock.KATAKANA,
            )
        const val PAUSES = ",;"
        /**
         * A number in small Roman numerals, written as they're meant to be, so words made of their
         * letters, such as "did" or "civil", aren't numbers.
         */
        const val ROMAN =
            """(?:(?=[ivxlcdm])m{0,3}(?:cm|cd|d?c{0,3})(?:xc|xl|l?x{0,3})(?:ix|iv|v?i{0,3}))"""

        /**
         * A page number, such as "12", "- 12 -", "Page 12 of 300" or "xii": front matter's pages
         * are numbered in small Roman numerals, and a section numbered in big ones, as "II" is,
         * isn't a page number.
         */
        val PAGE_NUMBER =
            Regex(
                """[\[({<\-\u2013\u2014\s]*((?i:page)\s+)?(\d{1,4}|$ROMAN)""" +
                    """(\s*((?i:of)|/)\s*\d{1,4})?[\])}>\-\u2013\u2014\s]*"""
            )
        val NUMBERS = Regex("""\d+""")
        val WORD = Regex("""\p{L}+""")

        /** How far apart a table's rows are, at most, in lines' heights. */
        const val ROW_GAP = 2f

        /** An equation's number, at the end of its line. */
        val NUMBERED = Regex("""\(\d+(\.\d+)?\)$""")

        /** How far round an equation's lines its picture goes, by their size, for its signs. */
        const val EQUATION_MARGIN = 0.4f
        val ROMAN_ENDS = Regex("""^$ROMAN\b|\b$ROMAN$""")

        /** How many lines at a page's top or bottom may be running heads or feet. */
        const val EDGE_LINES = 2

        /** On how many pages a line comes back to be a running head or foot. */
        const val RUNNING = 3

        /** The usual size of a PDF's text, for one with nothing to go by. */
        const val USUAL_SIZE = 12f

        /** How far down a paragraph's next line usually is, and is at most, in lines' heights. */
        const val USUAL_PITCH = 1.25f
        const val MOST_PITCH = 3f

        /** How much sizes can differ and be the same size, as PDFium measures letters. */
        const val SIZE_SLACK = 0.06f
        const val SAME_SIZE = 1 + SIZE_SLACK

        /** How much a size measured from how tall letters are drawn can differ from the text's. */
        const val MEASURED_SLACK = 0.2f

        /** Print smaller than this, a share of the text's, says too little to keep. */
        const val TINY = 0.5f

        /** Print smaller than the text's, by this much, as a margin's often is. */
        const val SMALLER = 0.9f

        /** How much farther down than usual, in lines' heights, a paragraph's next line is. */
        const val PARAGRAPH_STEP = 0.15f

        /** How far in, in lines' heights, an indented line starts. */
        const val INDENT = 0.8f

        /** How far from a column's start, in lines' heights, its lines start, indented or not. */
        const val COLUMN_SLACK = 4f

        /** The most lines a page's columns are worked out for. */
        const val MOST_LINES = 500

        /** How much of the width a paragraph's last line leaves empty, at least. */
        const val SHORT = 0.15f

        const val HEADING_SIZE = 1.08f

        /** How far apart, in their own heights, a heading's lines are at most. */
        const val HEADING_GAP = 1.5f
        const val HEADING_LINES = 4
        const val HEADING_LENGTH = 200
        const val DEEPEST_HEADING = 3
        const val DROP_CAP = 1.5f
    }
}
