package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.books.OutlineEntry

/**
 * A PDF's [parts] laid out as a book's chapters and contents. Chapters start where the PDF's
 * outline says, or else at the biggest headings that come more than once, and a chapter too long to
 * page through quickly is split. The contents are the outline, or else those headings with the ones
 * under them. A line of the outline points at the part on its page that it names, as a heading
 * does, or else at the page's first. [title] names a chapter with nothing else to name it. Where
 * each page's text starts is marked as EPUB marks a printed book's pages ([pageMark]), in the
 * middle of a paragraph carried on to it from the page before.
 */
internal class PdfLayout(
    private val parts: List<PdfPart>,
    pageCount: Int,
    private val outline: List<OutlineEntry>,
    private val title: String,
) {
    /** For each page, the first part on it or after it. */
    private val firstFrom =
        IntArray(pageCount + 1) { parts.size }
            .also { first ->
                for (i in parts.indices.reversed()) first[parts[i].page.coerceIn(0, pageCount)] = i
                for (page in pageCount - 1 downTo 0) {
                    first[page] = minOf(first[page], first[page + 1])
                }
            }
    private val outlined = outline.mapNotNull { entry -> partFor(entry)?.let { entry to it } }

    /** Whether the outline lays the book out: not if it points at one part or none. */
    private val byOutline = outlined.map { it.second }.distinct().size > 1
    private val headingLevel =
        (1..DEEPEST_HEADING).firstOrNull { level -> parts.count { levelOf(it) == level } > 1 }
    private val starts = chapterStarts()
    private val ranges =
        (starts + parts.size).zipWithNext().flatMap { (from, to) -> split(from until to) }
    private val pointedAt =
        if (byOutline) {
            outlined.map { it.second }.toSet()
        } else {
            parts.indices.filter { levelOf(parts[it]) in contentsLevels() }.toSet()
        }

    /**
     * The pictures the book shows, by their names: pages without text, named as [pictureName] says,
     * and figures from pages, as [figureName] does.
     */
    val pictures: List<Pair<String, PdfPart>> = parts.mapIndexedNotNull { i, part ->
        pictureNameOf(i, part)?.let { it to part }
    }

    val chapters: List<Chapter> = ranges.mapIndexed { i, range ->
        Chapter(chapterName(i), titleOf(range), bodyOf(range))
    }

    val contents: List<ContentsLine> = if (byOutline) outlineContents() else headingContents()

    /**
     * Where chapters start, as indexes into [parts], in order, always at the first: at the
     * outline's top lines, and the ones under them too when there are few, as when a book's parts
     * or its title are at the top; else at the biggest headings that come more than once, a heading
     * right after another going with it.
     */
    private fun chapterStarts(): List<Int> {
        val depth = if (outline.count { it.depth == 0 } >= FEW_TOP_LINES) 0 else 1
        val starts =
            if (byOutline) {
                outlined.filter { (entry, _) -> entry.depth <= depth }.map { it.second }
            } else {
                parts.indices.filter { i ->
                    levelOf(parts[i]) == headingLevel &&
                        (i == 0 || levelOf(parts[i - 1]) != headingLevel)
                }
            }
        return (listOf(0) + starts).distinct().sorted()
    }

    /** [range] in pieces no longer than a chapter should be, each at least one part. */
    private fun split(range: IntRange): List<IntRange> {
        val pieces = mutableListOf<IntRange>()
        var from = range.first
        var length = 0
        for (i in range) {
            val size = lengthOf(parts[i])
            if (length > 0 && length + size > SPLIT_LENGTH) {
                pieces += from until i
                from = i
                length = 0
            }
            length += size
        }
        if (from <= range.last) pieces += from..range.last
        return pieces
    }

    /** The part [entry] points at: the one on its page that it names, else the page's first. */
    private fun partFor(entry: OutlineEntry): Int? {
        val name = searchable(entry.title)
        val first = firstFrom[entry.page.coerceIn(0, firstFrom.lastIndex)]
        val onPage = (first until parts.size).takeWhile { parts[it].page == entry.page }
        val named = onPage.firstOrNull { i ->
            val text = (parts[i] as? PdfPart.Text)?.text?.let(::searchable).orEmpty()
            minOf(name.length, text.length) >= MIN_MATCH &&
                (text.startsWith(name) || name.startsWith(text))
        }
        return named ?: first.takeIf { it < parts.size }
    }

    /**
     * A chapter's title: the outline's line it starts at, else its biggest heading or first words.
     */
    private fun titleOf(range: IntRange): String {
        val texts = range.mapNotNull { parts[it] as? PdfPart.Text }
        val named = outlined.firstOrNull { it.second == range.first }?.first?.title
        return named?.takeIf { byOutline }
            ?: texts.filter { it.level > 0 }.minByOrNull { it.level }?.text
            ?: texts.firstOrNull()?.text?.let(::firstWords)
            ?: title
    }

    private fun bodyOf(range: IntRange): String = buildString {
        for (i in range) {
            val id = if (i in pointedAt && i != range.first) " id=\"${anchorOf(i)}\"" else ""
            if (i == 0 || lastPageOf(parts[i - 1]) != parts[i].page) {
                append(pageMark(parts[i].page))
            }
            when (val part = parts[i]) {
                is PdfPart.Picture ->
                    append(
                        """<div class="image"$id><img src="${pictureName(part.page)}" alt=""/></div>"""
                    )
                is PdfPart.Figure -> {
                    val alt = escape(part.said)
                    append(
                        """<div class="image"$id><img src="${figureName(i)}" alt="$alt"/></div>"""
                    )
                }
                is PdfPart.Text -> {
                    val tag = if (part.level == 0) "p" else "h${part.level}"
                    append("<$tag$id>").append(markedText(part)).append("</$tag>")
                }
                is PdfPart.Table -> {
                    append("<table$id>")
                    for (row in part.rows) {
                        append("<tr>")
                        row.forEach { append("<td>").append(escape(it)).append("</td>") }
                        append("</tr>")
                    }
                    append("</table>")
                }
            }
            append('\n')
        }
    }

    /** Where [part] is in the book: its chapter's file, and its anchor unless it starts it. */
    private fun hrefOf(part: Int): String {
        val chapter = ranges.indexOfFirst { part in it }
        val name = chapterName(chapter)
        return if (ranges[chapter].first == part) name else "$name#${anchorOf(part)}"
    }

    /** The outline as contents, each line with the deeper ones after it under it. */
    private fun outlineContents(): List<ContentsLine> {
        fun under(from: Int, depth: Int): Pair<List<ContentsLine>, Int> {
            val lines = mutableListOf<ContentsLine>()
            var i = from
            while (i < outlined.size && outlined[i].first.depth >= depth) {
                val (entry, part) = outlined[i]
                val (children, next) = under(i + 1, entry.depth + 1)
                lines += ContentsLine(entry.title, hrefOf(part), children)
                i = next
            }
            return lines to i
        }
        return under(0, 0).first
    }

    /** The headings chapters start at as contents, with the headings one level down under them. */
    private fun headingContents(): List<ContentsLine> {
        val lines = mutableListOf<ContentsLine>()
        var under = mutableListOf<ContentsLine>()
        for (i in pointedAt.sorted()) {
            val part = parts[i] as PdfPart.Text
            if (part.level == headingLevel || lines.isEmpty()) {
                under = mutableListOf()
                lines += ContentsLine(part.text, hrefOf(i), under)
            } else {
                under += ContentsLine(part.text, hrefOf(i))
            }
        }
        return lines
    }

    /** The heading levels the contents show, when there's no outline. */
    private fun contentsLevels(): IntRange = headingLevel?.let { it..it + 1 } ?: IntRange.EMPTY

    companion object {
        /** The name of the picture of [page], counted from 0, in the book. */
        fun pictureName(page: Int): String =
            "images/page-${(page + 1).toString().padStart(PAGE_DIGITS, '0')}.jpg"

        /**
         * Where [page], counted from 0, starts, marked as EPUB 3 and ARIA mark a printed book's
         * page breaks, with its number, counted from 1, so the book's highlights can be moved to
         * their pages' words ([io.github.frankgrobbelaar.kendai.books.WordMoves]).
         */
        fun pageMark(page: Int): String =
            """<span id="page-${page + 1}" epub:type="pagebreak" role="doc-pagebreak" """ +
                """aria-label="${page + 1}"></span>"""

        /** The name of the figure that's the book's part [part], counted from 0. */
        fun figureName(part: Int): String =
            "images/figure-${(part + 1).toString().padStart(PAGE_DIGITS, '0')}.jpg"

        private fun pictureNameOf(i: Int, part: PdfPart): String? =
            when (part) {
                is PdfPart.Picture -> pictureName(part.page)
                is PdfPart.Figure -> figureName(i)
                else -> null
            }

        private fun levelOf(part: PdfPart): Int = (part as? PdfPart.Text)?.level ?: 0

        /** The page [part] ends on: a paragraph's carried on to a later one, else its own. */
        private fun lastPageOf(part: PdfPart): Int =
            (part as? PdfPart.Text)?.later?.lastOrNull()?.page ?: part.page

        /** [part]'s text made safe, with where each page it carries on to starts marked. */
        private fun markedText(part: PdfPart.Text): String = buildString {
            var from = 0
            for ((page, at) in part.later) {
                append(escape(part.text.substring(from, at))).append(pageMark(page))
                from = at
            }
            append(escape(part.text.substring(from)))
        }

        /** How much [part] counts towards a chapter's length. */
        private fun lengthOf(part: PdfPart): Int =
            when (part) {
                is PdfPart.Text -> part.text.length
                is PdfPart.Table -> part.rows.sumOf { row -> row.sumOf { it.length } }
                is PdfPart.Picture,
                is PdfPart.Figure -> PICTURE_LENGTH
            }

        private fun anchorOf(part: Int): String = "part-${part + 1}"

        /** [text] with only its letters and digits, in lower case, to find a heading by. */
        private fun searchable(text: String): String =
            text.filter { it.isLetterOrDigit() }.lowercase()

        private fun firstWords(text: String): String =
            if (text.length <= TITLE_LENGTH) text
            else text.take(TITLE_LENGTH).substringBeforeLast(' ').trimEnd() + "…"

        private const val DEEPEST_HEADING = 3

        /** How many lines at the top of an outline are too few to be its chapters alone. */
        private const val FEW_TOP_LINES = 4

        /** How many letters a heading and an outline's line share to be the same. */
        private const val MIN_MATCH = 3

        /** A chapter is split before it's longer than this, as FB2's are. */
        private const val SPLIT_LENGTH = 100_000

        /** How much a picture counts towards a chapter's length. */
        private const val PICTURE_LENGTH = 2_000
        private const val TITLE_LENGTH = 40
        private const val PAGE_DIGITS = 4
    }
}
