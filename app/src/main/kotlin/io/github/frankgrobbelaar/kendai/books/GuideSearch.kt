package io.github.frankgrobbelaar.kendai.books

import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Words found in a guide: from [column] of [line] until [endColumn] of [endLine], counting from 0,
 * in its [section], if it's in one. [snippet] shows them on their line and the next, as the guide
 * has them.
 */
data class GuideFound(
    val line: Int,
    val column: Int,
    val endLine: Int,
    val endColumn: Int,
    val section: GuideSection?,
    val snippet: Snippet,
)

/**
 * Finds words in a [guide], reading it through from its file a block of lines at a time, so it's
 * never all in memory at once, whatever their case or accents, as [locale]'s language compares
 * letters. Words are found across lines, as if the lines ran on ([searchTextOf]).
 */
class GuideSearch(
    private val guide: Guide,
    private val locale: Locale = Locale.getDefault(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Looks for [words], which mustn't be blank, from the guide's first line to its last, stopping
     * once it has found [most]. A guide that can't be read stops it with an IOException.
     */
    fun find(words: String, most: Int = BookSearch.MOST_FOUND): Flow<Searched<GuideFound>> = flow {
        val index = guide.index
        val lines = index.lines
        LineReader(guide.file, index::startOf, lines).use { reader ->
            val window = LineWindow(reader, lines, index.encoding)
            var left = most
            while (window.first < lines) {
                val end = window.next()
                // One more than are wanted says whether there are more.
                val found = findIn(window, end, words, left + 1)
                val full = found.size > left
                val listed = found.take(left)
                // Read as far as the first find it won't list, which may be all of them.
                val through = if (full) found[left].line else end
                emit(Searched(listed, through.toFloat() / lines, full))
                if (full) break
                left -= found.size
                window.moveTo(end)
            }
        }
    }
        .flowOn(io)

    /** [words] found in the [window]'s lines that start before line [end]. */
    private fun findIn(window: LineWindow, end: Int, words: String, most: Int): List<GuideFound> {
        val searched = searchTextOf(window.text)
        return rangesOf(words, searched.text, locale, most)
            .map(searched::pageRange)
            .filter { window.first + window.lineAt(it.first) < end }
            .map { foundAt(window, it) }
    }

    /** The words at [range] of the [window]'s text. */
    private fun foundAt(window: LineWindow, range: IntRange): GuideFound {
        val line = window.lineAt(range.first)
        val endLine = window.lineAt(range.last)
        val first = window.first + line
        return GuideFound(
            line = first,
            column = range.first - window.startOf(line),
            endLine = window.first + endLine,
            endColumn = range.last - window.startOf(endLine) + 1,
            section = guide.index.sectionAt(first),
            snippet = window.snippetOf(line, range),
        )
    }
}

/**
 * The lines of a guide being searched, read in order with [reader] and decoded as [encoding] says:
 * a block of them, some dozens of kilobytes however long they are, and a few after it, for words
 * that run on from the block's last line into the next block's first lines. They're one [text],
 * each line followed by a line break, so no text is made of each line.
 */
private class LineWindow(
    private val reader: LineReader,
    private val count: Int,
    private val encoding: GuideEncoding,
) {
    /** The lines, each followed by a line break. */
    val text = StringBuilder()

    // Where each line starts in the text, and then where the last one ends.
    private val starts = IntArray(BLOCK + RUN_ON + 1)
    private var held = 0

    /** The guide's line the first of the lines is. */
    var first = 0
        private set

    /** Where line [line] of the lines starts in [text], or where the last ends, if it's past it. */
    fun startOf(line: Int): Int = starts[line.coerceAtMost(held)]

    /** Which of the lines the letter [at] of [text] is on. */
    fun lineAt(at: Int): Int {
        val found = starts.binarySearch(at, toIndex = held)
        return if (found >= 0) found else -found - 2
    }

    /**
     * Reads up to the end of the next block, of [LETTERS] letters or so, and [BLOCK] lines at most,
     * and a few lines after it; where the block ends. The lines read after the block before are
     * this one's first.
     */
    fun next(): Int {
        while (first + held < count && hasRoom()) readLine()
        val end = first + held
        val ahead = minOf(count, end + RUN_ON)
        while (first + held < ahead) readLine()
        starts[held] = text.length
        return end
    }

    /** Whether the block takes another line: a first one, and then while it's short of both. */
    private fun hasRoom(): Boolean = held == 0 || held < BLOCK && text.length < LETTERS

    private fun readLine() {
        starts[held++] = text.length
        val length = reader.read()
        text.appendShown(reader.bytes, 0, length, encoding)
        text.appendLine()
    }

    /**
     * The words at [range] of the [text], which start on line [line] of the lines, as a find shows
     * them: on their line, and the next if there's one, each cut to [SHOWN] letters about them,
     * with "…" where it's cut, between letters, never between the halves of one beyond Unicode's
     * first plane, as an emoji is. Words that run on past the next line are shown as far as it
     * goes.
     */
    fun snippetOf(line: Int, range: IntRange): Snippet {
        val shown = StringBuilder()
        var wordsFrom = 0
        var wordsTo = -1
        for (at in line..minOf(line + 1, held - 1)) {
            if (at > line) shown.append('\n')
            val start = starts[at]
            val end = starts[at + 1] - 1
            // The words' line from half the letters shown before them, and the next from its start,
            // as far as the words go on it.
            val middle = if (at == line) range.first - SHOWN / 2 else start
            var from = middle.coerceIn(start, maxOf(start, end - SHOWN))
            if (from > start && text[from].isLowSurrogate()) from++
            var to = maxOf(minOf(end, from + SHOWN), minOf(end, range.last + 1))
            if (to < end && text[to - 1].isHighSurrogate()) to--
            if (from > start) shown.append(CUT)
            if (at == line) wordsFrom = shown.length + range.first - from
            shown.append(text, from, to)
            if (range.last + 1 in from..to) wordsTo = shown.length - (to - range.last - 1)
            if (to < end) shown.append(CUT)
        }
        if (wordsTo < 0) wordsTo = shown.length
        return Snippet(
            before = shown.substring(0, wordsFrom),
            words = shown.substring(wordsFrom, wordsTo),
            after = shown.substring(wordsTo),
        )
    }

    /** Forgets the lines before line [end], where the next block starts. */
    fun moveTo(end: Int) {
        val gone = end - first
        val cut = starts[gone]
        text.deleteRange(0, cut)
        for (line in gone..held) starts[line - gone] = starts[line] - cut
        held -= gone
        first = end
    }

    private companion object {
        /**
         * How many lines are searched at once, at most, and how many letters of them: a few dozen
         * kilobytes of a guide, a thousand lines of a usual one but fewer that are long.
         */
        const val BLOCK = 1_000
        const val LETTERS = 64 * 1024

        /** How many lines words can run on into. */
        const val RUN_ON = 4

        /** How many letters of each line a find shows, about the words, and where it's cut. */
        const val SHOWN = 500
        const val CUT = "…"
    }
}
