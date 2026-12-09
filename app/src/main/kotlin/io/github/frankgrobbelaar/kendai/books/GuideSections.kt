package io.github.frankgrobbelaar.kendai.books

/**
 * A guide's sections, where they were [from], and the lines that are [headings] within them, in
 * order.
 */
internal class FoundSections(
    val sections: List<GuideSection>,
    val from: SectionsFrom,
    val headings: IntArray,
)

/**
 * Finds a guide's sections as its [lines] lines are read through, one at a time and in order, as
 * the guide itself marks them, best first:
 * - Codes, as in [WLK03]: listed together near the top, as its contents, and each found again later
 *   on a line of its own, as a section's heading, which is where the section starts.
 * - The titles its contents list, under a line such as "Table of contents", each found again later
 *   on a line of its own.
 * - Its headings: lines of capitals underlined with a rule, as "====" or "----". Where some are
 *   underlined with "=" and others with something else, those with "=" are the sections.
 *
 * Headings that don't start a section are set in bold within it.
 */
internal class SectionFinder(private val lines: Int) {
    private val codes = CodeFinder()
    private val contents = ContentsFinder(lines)
    private val headings = HeadingFinder()

    // The line before the one being looked at, that one, and its index.
    private var before = Shown.NONE
    private var current: Shown? = null
    private var index = -1

    /** The guide's next line, as the reader shows it. */
    fun add(line: String) {
        val next = Shown(line)
        current?.let { see(it, next) }
        before = current ?: Shown.NONE
        current = next
        index++
    }

    /** The sections found once every line has been added. */
    fun finish(): FoundSections {
        current?.let { see(it, Shown.NONE) }
        current = null
        val (sections, from) =
            listOf(
                    codes.sections(lines) to SectionsFrom.Codes,
                    contents.found to SectionsFrom.Contents,
                    headings.sections() to SectionsFrom.Headings,
                )
                .firstOrNull { (sections, _) -> sections.size >= FEWEST_SECTIONS }
                ?: (emptyList<GuideSection>() to SectionsFrom.None)
        val starts = sections.mapTo(HashSet()) { it.line }
        val within = headings.found.map { it.line }.filterNot { it in starts }
        return FoundSections(sections.take(MOST_SECTIONS), from, within.toIntArray())
    }

    private fun see(line: Shown, after: Shown) {
        val seen = Seen(index, line, before, after)
        codes.see(seen)
        contents.see(seen)
        headings.see(seen)
    }
}

/** A line of a guide, and whether it's a rule, as "-----", which takes long enough to keep. */
private class Shown(val text: String) {
    val rule = isRule(text)

    companion object {
        /** No line, before the first or after the last. */
        val NONE = Shown("")
    }
}

/** Line [index] of a guide, with those [before] and [after] it, which can say it's a heading. */
private class Seen(val index: Int, line: Shown, val before: Shown, val after: Shown) {
    val text = line.text
    val rule = line.rule
    val caps = !rule && isCaps(text)

    /** A rule above or below. */
    val ruled: Boolean
        get() = before.rule || after.rule

    /** A heading: capitals, underlined. */
    val heading: Boolean
        get() = caps && after.rule
}

/** Where a code is, and whether it's alone, at a line's start or end, and [strong]ly a heading. */
private class CodePlace(val line: Int, val alone: Boolean, val strong: Boolean)

/**
 * Finds the sections a guide's codes mark: the codes it lists together near its top, as its
 * contents, each of which starts a section where it's next alone on a line, preferably a heading's,
 * of capitals or by a rule.
 */
private class CodeFinder {
    /** Each code's places, in order. */
    private val places = HashMap<String, MutableList<CodePlace>>()

    /** The titles on lines with a code alone on them, by line. */
    private val titles = HashMap<Int, String>()

    fun see(line: Seen) {
        if ('[' !in line.text) return
        for (code in SECTION_CODE.findAll(line.text)) {
            val alone = isAlone(line.text, code.range)
            val strong = alone && (line.caps || line.ruled)
            places.getOrPut(code.groupValues[1]) { mutableListOf() } +=
                CodePlace(line.index, alone, strong)
            if (alone && line.index !in titles) titles[line.index] = titleOf(line)
        }
    }

    /** The sections the codes mark in a guide of [lines] lines; none if it doesn't list them. */
    fun sections(lines: Int): List<GuideSection> {
        // A code listed in the contents is found again at its section.
        val listed = places.filterValues { it.size >= 2 }
        val contents = contentsOf(listed.values.map { it.first().line }.sorted())
        if (contents == null || contents.first > lines / 2) return emptyList()
        return listed
            .mapNotNull { (code, places) -> sectionOf(code, places, contents) }
            .sortedBy { it.line }
            .distinctBy { it.line }
    }

    /**
     * The section [code] starts, from where it is in the [contents] and, after them, where it's
     * next alone on a line, a heading's if it can.
     */
    private fun sectionOf(
        code: String,
        places: List<CodePlace>,
        contents: IntRange,
    ): GuideSection? {
        // Its line of the contents, rather than one about it, as "Find [WLK03] with Ctrl+F".
        val listed =
            places.firstOrNull { it.line in contents && it.alone }
                ?: places.firstOrNull { it.line in contents }
                ?: return null
        val later = places.filter { it.line > contents.last && it.alone }
        val start = later.firstOrNull { it.strong } ?: later.firstOrNull() ?: return null
        val title =
            titles[listed.line].orEmpty().ifEmpty { titles[start.line].orEmpty() }.ifEmpty { code }
        return GuideSection(start.line, code, title)
    }

    /**
     * Where the contents are, from the [firsts] lines on which the codes first come, in order: the
     * longest run of them close together, if it lists enough codes.
     */
    private fun contentsOf(firsts: List<Int>): IntRange? {
        var best: IntRange? = null
        var bestCount = 0
        var start = 0
        for (end in firsts.indices) {
            if (end > 0 && firsts[end] - firsts[end - 1] > CONTENTS_GAP) start = end
            if (end - start + 1 > bestCount) {
                bestCount = end - start + 1
                best = firsts[start]..firsts[end]
            }
        }
        return best.takeIf { bestCount >= FEWEST_CODES }
    }
}

/**
 * Finds the sections the titles in a guide's contents mark: the lines after a line such as "Table
 * of contents", near the top, up to a rule or a gap, each found again in order on a line of its
 * own.
 */
private class ContentsFinder(private val lines: Int) {
    private enum class Stage {
        Looking,
        Listing,
        Matching,
        Done,
    }

    private class Entry(val key: String, val title: String)

    private var stage = Stage.Looking
    private val entries = mutableListOf<Entry>()
    private var blanks = 0
    private var next = 0

    val found = mutableListOf<GuideSection>()

    fun see(line: Seen) {
        when (stage) {
            Stage.Looking ->
                if (line.index < lines / CONTENTS_SHARE && isContents(line.text)) {
                    stage = Stage.Listing
                }
            Stage.Listing -> list(line)
            Stage.Matching -> match(line)
            Stage.Done -> Unit
        }
    }

    private fun list(line: Seen) {
        when {
            line.text.isBlank() -> {
                blanks++
                if (blanks >= 2 && entries.isNotEmpty()) stage = Stage.Matching
            }
            // The contents' own heading can be ruled; a rule after them ends them.
            line.rule -> if (entries.isNotEmpty()) stage = Stage.Matching
            else -> {
                blanks = 0
                val key = keyOf(line.text)
                if (key.count(Char::isLetter) >= 2) {
                    entries += Entry(key, titleOf(line))
                }
                if (entries.size == MOST_SECTIONS) stage = Stage.Matching
            }
        }
    }

    private fun match(line: Seen) {
        // A section's heading stands out: capitals, a rule, or a short line of its own.
        if (!line.caps && !line.ruled && line.text.length > SHORT_LINE) return
        val key = keyOf(line.text)
        if (key.isEmpty()) return
        val end = minOf(entries.size, next + LOOK_AHEAD)
        val at = (next until end).firstOrNull { entries[it].key == key } ?: return
        found += GuideSection(line.index, null, entries[at].title)
        next = at + 1
        if (next == entries.size) stage = Stage.Done
    }
}

/** A heading: capitals on [line], underlined with a rule of [mark]s, as "====". */
private class Heading(val line: Int, val mark: Char, val title: String)

/** Finds a guide's headings: lines of capitals, underlined. */
private class HeadingFinder {
    val found = mutableListOf<Heading>()

    fun see(line: Seen) {
        if (line.heading) {
            found += Heading(line.index, line.after.text.trim().first(), titleOf(line))
        }
    }

    /** The headings that make sections: those underlined with "=", if there are some. */
    fun sections(): List<GuideSection> {
        val top = found.filter { it.mark == '=' }
        val sections = if (top.size >= FEWEST_SECTIONS) top else found
        return sections.map { GuideSection(it.line, null, it.title) }
    }
}

/**
 * A section's title from its [line]: without its codes, numbering, dot leaders, page number and the
 * rules around it. A line with nothing but a code on it takes its title from the next line, unless
 * that's a rule.
 */
private fun titleOf(line: Seen): String =
    cleaned(line.text).ifEmpty { if (line.after.rule) "" else cleaned(line.after.text) }

private fun cleaned(text: String): String {
    val words = SECTION_CODE.replace(text, " ")
    val beforeLeaders = LEADERS.find(words)?.let { words.substring(0, it.range.first) } ?: words
    return beforeLeaders
        .replace(PAGE_NUMBER, "")
        .trim { it.isWhitespace() || it in DECORATION }
        .replace(NUMBERING, "")
        .replace(SPACES, " ")
        .trim()
        .take(LONGEST_TITLE)
}

/** Whether [text] is the heading over a guide's contents, as "Table of contents". */
private fun isContents(text: String): Boolean = text.length <= SHORT_LINE && keyOf(text) in CONTENTS

/** A title as contents and headings are matched by: in small letters, without punctuation. */
private fun keyOf(text: String): String = cleaned(text).lowercase().replace(NOT_WORDS, " ").trim()

/**
 * Whether the code at [range] is alone on its line: at its start, but for rules or numbers, and
 * followed by a title rather than the rest of a sentence, as "[WLK03], with Find" is; or at its
 * end, but for rules.
 */
private fun isAlone(text: String, range: IntRange): Boolean {
    val next = text.getOrNull(range.last + 1)
    val starts =
        ALONE_BEFORE.matches(text.substring(0, range.first)) &&
            (next == null || next.isWhitespace() || next in DECORATION || next == '.')
    return starts || ALONE_AFTER.matches(text.substring(range.last + 1))
}

/** A rule across the page: a line of "=", "-", "~", "*", "#" or "_", or of them spaced out. */
private fun isRule(text: String): Boolean {
    val rule = text.trim()
    return rule.length >= SHORTEST_RULE &&
        rule.all { it in RULES || it == ' ' } &&
        "  " !in rule &&
        rule.count { it != ' ' } >= SHORTEST_RULE
}

/** A line of capitals: no more than a few small letters, and more letters than other marks. */
private fun isCaps(text: String): Boolean {
    var capitals = 0
    var small = 0
    var marks = 0
    for (letter in text) {
        when {
            letter.isUpperCase() -> capitals++
            letter.isLowerCase() -> small++
            !letter.isWhitespace() -> marks++
        }
    }
    return capitals >= 2 && small * CAPS_SHARE <= capitals && 2 * (capitals + small) >= marks
}

/** The fewest sections that make a guide's sections, and the most it lists. */
private const val FEWEST_SECTIONS = 2
private const val MOST_SECTIONS = 1_000

/** The fewest codes that make contents, and the most lines between two of them. */
private const val FEWEST_CODES = 3
private const val CONTENTS_GAP = 50

/** Contents are in the first third of a guide. */
private const val CONTENTS_SHARE = 3

/** How many of the contents' titles on a heading can be looked for at once, missing some out. */
private const val LOOK_AHEAD = 4

/** A line this short can be a heading without capitals or a rule. */
private const val SHORT_LINE = 40
private const val LONGEST_TITLE = 80
private const val SHORTEST_RULE = 3

/** A line of capitals has at most one small letter for every ten capitals. */
private const val CAPS_SHARE = 10
private const val RULES = "=-~*#_"
private const val DECORATION = "=-~*#_|:<>+"

/** What a guide's contents are called, as [keyOf] has it. */
private val CONTENTS = setOf("contents", "table of contents", "toc", "index")

/** A section's code, as [WLK03], [INT00] or [1.2]: letters and numbers, in brackets. */
internal val SECTION_CODE = Regex("""\[([A-Za-z0-9][A-Za-z0-9._-]{1,11})]""")

/** What can come before a code alone on a line: rules, and the section's number. */
private val ALONE_BEFORE = Regex("""[\s=~*#_|:>+-]*(?:\d+(?:\.\d+)*[.)]?\s+)?""")

/** What can come after a code alone on a line: rules. */
private val ALONE_AFTER = Regex("""[\s=~*#_|:<+-]*""")

/** Dot leaders, as "....." or ". . . .", and everything after them. */
private val LEADERS = Regex("""\.{2,}|(?:\s\.){2,}|…""")

/** A page number at the end of a line of contents, after a gap. */
private val PAGE_NUMBER = Regex("""\s{2,}\d+\s*$""")

/** A section's number, as "1.", "3.1", "IV." or "A)". */
private val NUMBERING = Regex("""^(?:(?:\d+(?:\.\d+)*|[IVXLC]+|[A-Za-z])[.):]|\d+(?:\.\d+)*)\s+""")
private val SPACES = Regex("""\s+""")
private val NOT_WORDS = Regex("""[^\p{L}\p{N}]+""")
