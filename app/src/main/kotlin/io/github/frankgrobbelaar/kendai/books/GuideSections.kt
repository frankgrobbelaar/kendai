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
 *   on a line of its own, as a section's heading, which is where the section starts. The contents
 *   and the headings give most sections the same title, which a log's tags, or a list's, don't.
 * - The titles its contents list, under a line such as "Table of contents", each found again later
 *   on a line of its own: a heading of capitals or by a rule, or failing one, a short line.
 * - Its headings: lines of capitals underlined with a rule, as "====" or "----", but for those that
 *   say what another says, as a table's headings over each part of it do. Where some are underlined
 *   with "=" and others with something else, those with "=" are the sections.
 *
 * Headings that don't start a section are set in bold within it. However long the guide, it keeps
 * no more than it needs: its first [MOST_SECTIONS] sections, [MOST_HEADINGS] headings and
 * [MOST_CODES] codes, each at [MOST_PLACES] places at most. Its lines come as bytes in [encoding],
 * and only those whose text is wanted are decoded.
 */
internal class SectionFinder(private val lines: Int, encoding: GuideEncoding) {
    private val codes = CodeFinder()
    private val contents = ContentsFinder(lines)
    private val headings = HeadingFinder()

    // The line before the one being looked at, that one, and the one after it, each read into
    // the place of the one before it once that's no longer wanted.
    private var before = Shown(encoding)
    private var current = Shown(encoding)
    private var after = Shown(encoding)
    private val seen = Seen(current, before, after)
    private var index = -1

    /** The guide's next line: the first [length] of [bytes], its line break and all. */
    fun add(bytes: ByteArray, length: Int) {
        after.read(bytes, length)
        if (index >= 0) see()
        val free = before
        before = current
        current = after
        after = free
        index++
    }

    /** The sections found once every line has been added. */
    fun finish(): FoundSections {
        if (index >= 0) {
            // The last line, with none after it.
            after.clear()
            see()
        }
        val (sections, from) =
            listOf(
                    codes.sections(lines) to SectionsFrom.Codes,
                    contents.sections() to SectionsFrom.Contents,
                    headings.sections() to SectionsFrom.Headings,
                )
                .firstOrNull { (sections, _) -> sections.size >= FEWEST_SECTIONS }
                ?: (emptyList<GuideSection>() to SectionsFrom.None)
        // Headings past the last section listed are set in bold, as those within sections are.
        val listed = sections.take(MOST_SECTIONS)
        val starts = listed.mapTo(HashSet()) { it.line }
        val within = headings.found.map { it.line }.filterNot { it in starts }
        return FoundSections(listed, from, within.toIntArray())
    }

    private fun see() {
        seen.index = index
        seen.line = current
        seen.before = before
        seen.after = after
        codes.see(seen)
        contents.see(seen)
        headings.see(seen)
    }
}

/**
 * A line of a guide, read from its bytes, and decoded as [encoding] says only once its text is
 * wanted, which for most lines it isn't. A line of plain ASCII, as most of a guide's are, reads the
 * same as bytes as it does as text, so what it is is found from its bytes; any other's from its
 * text.
 */
private class Shown(private val encoding: GuideEncoding) {
    private var bytes = ByteArray(LONGEST_LINE)

    // How many of the bytes are the line's, without its line break, and whether they're plain.
    private var end = 0
    private var plain = true
    private var decoded: String? = ""

    /** Its text, as the reader shows it. */
    val text: String
        get() = decoded ?: lineOf(bytes, 0, end, encoding).also { decoded = it }

    /** How many letters long it is. */
    val size: Int
        get() = if (plain) end else text.length

    /** Whether it's a rule across the page, as "-----". */
    var rule = false
        private set

    /** Whether it's a line of capitals: no more than a few small letters, and few other marks. */
    var caps = false
        private set

    /** How many letters it has, of any alphabet. */
    var letters = 0
        private set

    /** Reads it from the first [length] of [from]. */
    fun read(from: ByteArray, length: Int) {
        if (length > bytes.size) bytes = ByteArray(length)
        from.copyInto(bytes, endIndex = length)
        end = length
        while (end > 0 && (bytes[end - 1] == LF || bytes[end - 1] == CR)) end--
        plain = true
        for (at in 0 until end) if (bytes[at] < FIRST_PRINTABLE || bytes[at] == DELETE)
            plain = false
        decoded = null
        if (plain) {
            measure(end) { bytes[it].toInt().toChar() }
        } else {
            val text = text
            measure(text.length) { text[it] }
        }
    }

    /** Makes it an empty line, as after a guide's last. */
    fun clear() {
        end = 0
        plain = true
        decoded = ""
        rule = false
        caps = false
        letters = 0
    }

    /** Whether it has [letter] in it, one of ASCII's, which every encoding writes alike. */
    fun has(letter: Char): Boolean {
        val byte = letter.code.toByte()
        for (at in 0 until end) if (bytes[at] == byte) return true
        return false
    }

    /** Whether [word], of ASCII's small letters, is in it, whatever its case. */
    fun mentions(word: String): Boolean {
        for (start in 0..end - word.length) {
            var at = 0
            while (
                at < word.length && (bytes[start + at].toInt() or SMALL).toChar() == word[at]
            ) at++
            if (at == word.length) return true
        }
        return false
    }

    /** Finds what the line is from its [length] letters, each of which [letterAt] says. */
    private inline fun measure(length: Int, letterAt: (Int) -> Char) {
        rule = isRule(length, letterAt)
        var capitals = 0
        var small = 0
        var marks = 0
        var any = 0
        for (at in 0 until length) {
            val letter = letterAt(at)
            when {
                letter.isUpperCase() -> capitals++
                letter.isLowerCase() -> small++
                !letter.isWhitespace() -> marks++
            }
            if (letter.isLetter()) any++
        }
        letters = any
        caps =
            !rule &&
                capitals >= 2 &&
                small * CAPS_SHARE <= capitals &&
                2 * (capitals + small) >= marks
    }
}

/**
 * Line [index] of a guide, with those [before] and [after] it, which can say it's a heading. It's
 * the next line each time, as the lines are read through.
 */
private class Seen(var line: Shown, var before: Shown, var after: Shown) {
    var index = 0

    val text: String
        get() = line.text

    val size: Int
        get() = line.size

    val letters: Int
        get() = line.letters

    val rule: Boolean
        get() = line.rule

    val caps: Boolean
        get() = line.caps

    /** A rule above or below. */
    val ruled: Boolean
        get() = before.rule || after.rule

    /** A heading: capitals, underlined. */
    val heading: Boolean
        get() = caps && after.rule
}

/**
 * Where a code is: on [line], whether it's [alone] there, and [strong]ly a heading, of capitals or
 * by a rule, with the line's [title] if it's alone.
 */
private class CodePlace(val line: Int, val alone: Boolean, val strong: Boolean, val title: String)

/** A code's places: the first, and then those where it's alone, as many as are kept. */
private class CodePlaces {
    val kept = mutableListOf<CodePlace>()

    /** How many places it has in all. */
    var count = 0

    /** Whether its next place is kept, if the code's [alone] there or not. */
    fun keeps(alone: Boolean): Boolean = (count == 0 || alone) && kept.size < MOST_PLACES
}

/** A section a code marks, and whether its titles in the contents and at its heading [agree]. */
private class CodeSection(val section: GuideSection, val agree: Boolean)

/**
 * Finds the sections a guide's codes mark: the codes it lists together near its top, as its
 * contents, each of which starts a section where it's next alone on a line, preferably a heading's,
 * of capitals or by a rule.
 */
private class CodeFinder {
    private val codes = HashMap<String, CodePlaces>()

    // One matcher for every line, as a line can be full of codes.
    private val matcher = SECTION_CODE.toPattern().matcher("")

    fun see(line: Seen) {
        if (!line.line.has('[')) return
        val text = line.text
        val found = matcher.reset(text)
        var first = true
        var more = found.find()
        while (more) {
            val code = text.substring(found.start(1), found.end(1))
            val range = found.start() until found.end()
            more = found.find()
            placesOf(code)?.let { add(line, it, isAlone(text, range, first, last = !more)) }
            first = false
        }
    }

    /** The next of a code's [places], on [line], where it's [alone], or not. */
    private fun add(line: Seen, places: CodePlaces, alone: Boolean) {
        if (places.keeps(alone)) {
            val title = if (alone) titleOf(line) else ""
            places.kept += CodePlace(line.index, alone, alone && (line.caps || line.ruled), title)
        }
        places.count++
    }

    /** The places of [code], unless it's one more than are kept. */
    private fun placesOf(code: String): CodePlaces? =
        codes[code] ?: if (codes.size < MOST_CODES) CodePlaces().also { codes[code] = it } else null

    /** The sections the codes mark in a guide of [lines] lines; none if it doesn't list them. */
    fun sections(lines: Int): List<GuideSection> {
        // A code listed in the contents is found again at its section.
        val listed = codes.filterValues { it.count >= 2 }
        val contents = contentsOf(listed.values.map { it.kept.first().line }.sorted())
        if (contents == null || contents.first > lines / 2) return emptyList()
        val found = listed.mapNotNull { (code, places) -> sectionOf(code, places.kept, contents) }
        // A log's tags, or a list's, are on lines that say different things each time.
        if (found.count { it.agree } * 2 < found.size) return emptyList()
        return found.map { it.section }.sortedBy { it.line }.distinctBy { it.line }
    }

    /**
     * The section [code] starts, from where it is in the [contents] and, after them, where it's
     * next alone on a line, a heading's if it can.
     */
    private fun sectionOf(code: String, places: List<CodePlace>, contents: IntRange): CodeSection? {
        // Its line of the contents, rather than one about it, as "Find [WLK03] with Ctrl+F".
        val listed =
            places.firstOrNull { it.line in contents && it.alone }
                ?: places.firstOrNull { it.line in contents }
                ?: return null
        val later = places.filter { it.line > contents.last && it.alone }
        val start = later.firstOrNull { it.strong } ?: later.firstOrNull() ?: return null
        val title = listed.title.ifEmpty { start.title }.ifEmpty { code }
        return CodeSection(GuideSection(start.line, code, title), agree(listed.title, start.title))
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
 * Whether a section's title as its contents [listed] it and as its [heading] has it say the same,
 * the one perhaps more than the other, as "The Docks" and "Chapter 2: The Docks", or either says
 * nothing.
 */
private fun agree(listed: String, heading: String): Boolean {
    val one = keyOf(listed)
    val other = keyOf(heading)
    return one.isEmpty() || other.isEmpty() || one in other || other in one
}

/**
 * Finds the sections the titles in a guide's contents mark: the lines after a line such as "Table
 * of contents", near the top, up to a rule or a gap, each found again in order on a line of its
 * own, a heading if there's one for it.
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
    private val found = mutableListOf<GuideSection>()

    // A short line that matched entry [maybeAt], which a heading that matches it takes the place
    // of, until a later entry is matched.
    private var maybe: GuideSection? = null
    private var maybeAt = 0

    fun see(line: Seen) {
        when (stage) {
            Stage.Looking ->
                if (line.index < lines / CONTENTS_SHARE && isContents(line)) stage = Stage.Listing
            Stage.Listing -> list(line)
            Stage.Matching -> match(line)
            Stage.Done -> Unit
        }
    }

    /** The sections found. */
    fun sections(): List<GuideSection> {
        keepMaybe()
        return found
    }

    private fun list(line: Seen) {
        when {
            line.letters == 0 && !line.rule && line.text.isBlank() -> {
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
        // A section's heading stands out: capitals or a rule, or failing those, a short line.
        val heading = line.caps || line.ruled
        if (!heading && line.size > SHORT_LINE || line.letters < 2) return
        val key = keyOf(line.text)
        val end = minOf(entries.size, next + LOOK_AHEAD)
        val at = (next until end).firstOrNull { entries[it].key == key } ?: return
        val section = GuideSection(line.index, null, entries[at].title)
        when {
            heading -> {
                // A short line for an earlier entry stands; one for this entry is passed over.
                if (maybe != null && maybeAt < at) keepMaybe() else maybe = null
                keep(section, at)
            }
            maybe == null || maybeAt > at -> hold(section, at)
            maybeAt < at -> {
                keepMaybe()
                hold(section, at)
            }
        }
    }

    private fun hold(section: GuideSection, at: Int) {
        maybe = section
        maybeAt = at
    }

    private fun keepMaybe() {
        maybe?.let { keep(it, maybeAt) }
        maybe = null
    }

    private fun keep(section: GuideSection, at: Int) {
        found += section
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
        if (line.heading && found.size < MOST_HEADINGS) {
            val mark = line.after.text.first { !it.isWhitespace() }
            found += Heading(line.index, mark, titleOf(line))
        }
    }

    /**
     * The headings that make sections: those underlined with "=", if there are some, but for those
     * that say what another says, as a table's headings over each part of it do.
     */
    fun sections(): List<GuideSection> {
        val said = found.groupingBy { it.title }.eachCount()
        val once = found.filter { said[it.title] == 1 }
        val top = once.filter { it.mark == '=' }
        val sections = if (top.size >= FEWEST_SECTIONS) top else once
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

/**
 * [text] without its codes, numbering, dot leaders, page number and the rules around it. Each is
 * looked for only where it can be, as most lines have none of them.
 */
private fun cleaned(text: String): String {
    var words = if ('[' in text) SECTION_CODE.replace(text, " ") else text
    if ('.' in words || '…' in words) {
        LEADERS.find(words)?.let { words = words.substring(0, it.range.first) }
    }
    if (words.lastOrNull { !it.isWhitespace() }?.isDigit() == true) {
        words = PAGE_NUMBER.replace(words, "")
    }
    words = words.trim { it.isWhitespace() || it in DECORATION }
    if (mayBeNumbered(words)) words = NUMBERING.replace(words, "")
    if (hasSpaces(words)) words = SPACES.replace(words, " ")
    return words.trim().take(LONGEST_TITLE)
}

/** Whether [words] can start with a section's number, as "1.", "IV." or "A)". */
private fun mayBeNumbered(words: String): Boolean {
    val first = words.firstOrNull() ?: return false
    val second = words.getOrNull(1) ?: return false
    return first.isDigit() || first in ROMAN || second in NUMBERED
}

/** Whether [words] have spaces in them other than one at a time, or other whitespace. */
private fun hasSpaces(words: String): Boolean {
    for (at in words.indices) {
        val letter = words[at]
        if (letter.isWhitespace() && (letter != ' ' || words.getOrNull(at + 1) == ' ')) return true
    }
    return false
}

/** Whether [line] is the heading over a guide's contents, as "Table of contents". */
private fun isContents(line: Seen): Boolean =
    line.size <= SHORT_LINE &&
        CONTENTS_WORDS.any(line.line::mentions) &&
        keyOf(line.text) in CONTENTS

/**
 * A title as contents and headings are matched by: its words in small letters, without punctuation,
 * a space between each.
 */
private fun keyOf(text: String): String {
    val cleaned = cleaned(text)
    val key = StringBuilder(cleaned.length)
    var gap = false
    for (letter in cleaned) {
        if (letter.isLetterOrDigit()) {
            if (gap && key.isNotEmpty()) key.append(' ')
            key.append(letter.lowercaseChar())
            gap = false
        } else {
            gap = true
        }
    }
    return key.toString()
}

/**
 * Whether the code at [range] of [text] is alone on its line: at its start, but for rules or
 * numbers, and followed by a title rather than the rest of a sentence, as "[WLK03], with Find" is;
 * or at its end, but for rules. Only the [first] code on a line can be at its start, and only the
 * [last] at its end, so the rest of the line is looked through only for those, and a line full of
 * codes takes no longer than any other.
 */
private fun isAlone(text: String, range: IntRange, first: Boolean, last: Boolean): Boolean {
    val next = text.getOrNull(range.last + 1)
    val starts =
        first &&
            (next == null || next.isWhitespace() || next in DECORATION || next == '.') &&
            ALONE_BEFORE.matches(text.substring(0, range.first))
    return starts || last && ALONE_AFTER.matches(text.substring(range.last + 1))
}

/**
 * Whether a line of [length] letters, each of which [letterAt] says, is a rule across the page: a
 * line of "=", "-", "~", "*", "#" or "_", or of them spaced out.
 */
private inline fun isRule(length: Int, letterAt: (Int) -> Char): Boolean {
    var start = 0
    var end = length
    while (start < end && letterAt(start).isWhitespace()) start++
    while (end > start && letterAt(end - 1).isWhitespace()) end--
    var marks = 0
    for (at in start until end) {
        val letter = letterAt(at)
        when {
            letter in RULES -> marks++
            // Spaced out, but only one space at a time.
            letter != ' ' || letterAt(at - 1) == ' ' -> return false
        }
    }
    return marks >= SHORTEST_RULE
}

/** The fewest sections that make a guide's sections, and the most it lists. */
private const val FEWEST_SECTIONS = 2
private const val MOST_SECTIONS = 1_000

/**
 * The most headings kept, and codes, each at the most places: enough for any guide, and few enough
 * that a long log, which has a tag on every line, takes next to nothing to read through.
 */
private const val MOST_HEADINGS = 5_000
private const val MOST_CODES = 2_000
private const val MOST_PLACES = 8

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

/** What a guide's contents are called, as [keyOf] has it, and the words one of those has. */
private val CONTENTS = setOf("contents", "table of contents", "toc", "index")
private val CONTENTS_WORDS = listOf("content", "toc", "index")

/** What a section's number can start with, as "IV.", or have after its first letter, as "A)". */
private const val ROMAN = "IVXLC"
private const val NUMBERED = ".):"

// Plain ASCII, from the space to the tilde, and the bit that makes its capitals small.
private const val FIRST_PRINTABLE: Byte = 0x20
private const val DELETE: Byte = 0x7F
private const val SMALL = 0x20

/** A section's code, as [WLK03], [INT00] or [1.2]: letters and numbers, in brackets. */
internal val SECTION_CODE = Regex("""\[([A-Za-z0-9][A-Za-z0-9._-]{1,11})]""")

/** What can come before a code alone on a line: rules, and the section's number. */
private val ALONE_BEFORE = Regex("""[\s=~*#_|:>+-]*(?:\d+(?:\.\d+)*[.)]?\s+)?""")

/** What can come after a code alone on a line: rules. */
private val ALONE_AFTER = Regex("""[\s=~*#_|:<+-]*""")

/** Dot leaders, as "....." or ". . . .", and everything after them. */
private val LEADERS = Regex("""\.{2,}|(?:\s\.){2,}|…""")

/**
 * A page number at the end of a line of contents, after a gap, which is looked for only from where
 * a gap starts, so a long one doesn't take long.
 */
private val PAGE_NUMBER = Regex("""(?<!\s)\s{2,}\d+\s*$""")

/** A section's number, as "1.", "3.1", "IV." or "A)". */
private val NUMBERING = Regex("""^(?:(?:\d+(?:\.\d+)*|[IVXLC]+|[A-Za-z])[.):]|\d+(?:\.\d+)*)\s+""")
private val SPACES = Regex("""\s+""")
