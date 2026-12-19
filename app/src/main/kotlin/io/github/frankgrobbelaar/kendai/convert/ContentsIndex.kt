package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.convert.IndexRecords.Row
import io.github.frankgrobbelaar.kendai.convert.IndexRecords.Tag

/**
 * The index of a Kindle book's contents, its NCX, which gives a Kindle its Go to menu's chapters:
 * each line's title, its depth, the byte of the text it starts at and how far it runs, and, when
 * the contents nest, its parent and its first and last child. Written as kendai's reader reads it
 * ([KindleIndex], [contentsOf]) and as real books have it: the lines a level at a time, so a line's
 * children come together, as its first and last child say; labels that count the lines in
 * hexadecimal, all as wide, so they sort as they're numbered; and a flat book's index with only the
 * first four tags, as an older MOBI's has.
 */
internal object ContentsIndex {
    /**
     * A line of the contents: its [title] and [depth], counting from 0, as the book's own contents
     * nest it, and the byte of the text it [starts] at. In a KF8 book, also the fragment it's in
     * and how far into it, as a `kindle:pos` link says.
     */
    class Line(
        val title: String,
        val depth: Int,
        val starts: Int,
        val fragment: Int? = null,
        val offset: Int = 0,
    )

    /** The index of [lines], which run on to [end], the byte after the last's text. */
    fun records(lines: List<Line>, end: Int, kf8: Boolean = false): List<ByteArray> {
        val tree = Tree(lines.map { it.depth })
        val nested = tree.depths.any { it > 0 }
        val tags =
            BASE + (if (nested || kf8) NESTING else emptyList()) + (if (kf8) KF8 else emptyList())
        val order = tree.depths.indices.sortedBy { tree.depths[it] }
        val number = IntArray(lines.size).also { n -> order.forEachIndexed { k, i -> n[i] = k } }
        val width = Integer.toHexString(maxOf(lines.size - 1, 0)).length.coerceAtLeast(2)
        val strings = IndexRecords.Strings()
        val rows = order.map { i ->
            val line = lines[i]
            val values =
                mutableMapOf(
                    START to listOf(line.starts),
                    LENGTH to listOf((tree.endOf(i, lines, end) - line.starts).coerceAtLeast(0)),
                    LABEL to listOf(strings.offsetOf(labelOf(line.title))),
                    DEPTH to listOf(tree.depths[i]),
                )
            tree.parents[i]?.let { values[PARENT] = listOf(number[it]) }
            tree.children[i]
                .takeIf { it.isNotEmpty() }
                ?.let {
                    values[FIRST_CHILD] = listOf(number[it.first()])
                    values[LAST_CHILD] = listOf(number[it.last()])
                }
            line.fragment?.let { values[POSITION] = listOf(it, line.offset) }
            Row(Integer.toHexString(number[i]).uppercase().padStart(width, '0'), values)
        }
        return IndexRecords(tags).records(rows, strings)
    }

    /**
     * Which line is under which, from lines in reading order with the depths the book gives: each
     * under the last line before it that's less deep, at one deeper than that line, whatever depth
     * the book gave it.
     */
    private class Tree(given: List<Int>) {
        val parents = arrayOfNulls<Int>(given.size)
        val depths = IntArray(given.size)
        val children = List(given.size) { mutableListOf<Int>() }

        init {
            val open = ArrayDeque<Int>()
            given.forEachIndexed { i, depth ->
                while (open.isNotEmpty() && given[open.last()] >= depth) open.removeLast()
                open.lastOrNull()?.let {
                    parents[i] = it
                    depths[i] = depths[it] + 1
                    children[it] += i
                }
                open.addLast(i)
            }
        }

        /** Where line [i]'s part ends: where the next line not under it starts, else [end]. */
        fun endOf(i: Int, lines: List<Line>, end: Int): Int =
            (i + 1 until lines.size)
                .firstOrNull { depths[it] <= depths[i] }
                ?.let { lines[it].starts } ?: end
    }

    private const val START = 1
    private const val LENGTH = 2
    private const val LABEL = 3
    private const val DEPTH = 4
    private const val PARENT = 21
    private const val FIRST_CHILD = 22
    private const val LAST_CHILD = 23
    private const val POSITION = 6

    /** Long enough for any heading, short enough that a label always fits in its record. */
    private const val MAX_TITLE = 1000

    /** [title], cut at [MAX_TITLE] characters if it's longer, but not between a pair's halves. */
    private fun labelOf(title: String): String {
        if (title.length <= MAX_TITLE) return title
        val end = if (title[MAX_TITLE - 1].isHighSurrogate()) MAX_TITLE - 1 else MAX_TITLE
        return title.substring(0, end)
    }

    private val BASE =
        listOf(
            Tag(START, perEntry = 1, mask = 0x01),
            Tag(LENGTH, perEntry = 1, mask = 0x02),
            Tag(LABEL, perEntry = 1, mask = 0x04),
            Tag(DEPTH, perEntry = 1, mask = 0x08),
        )
    private val NESTING =
        listOf(
            Tag(PARENT, perEntry = 1, mask = 0x10),
            Tag(FIRST_CHILD, perEntry = 1, mask = 0x20),
            Tag(LAST_CHILD, perEntry = 1, mask = 0x40),
        )
    private val KF8 = listOf(Tag(POSITION, perEntry = 2, mask = 0x80))
}
