package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.PlainText
import java.io.IOException
import java.io.InputStream

/**
 * What one read through a guide's bytes finds: how it's [encoding]d, UTF-8 or else Windows-1252,
 * and whether any of them go [beyondAscii], where the encodings read them differently; where each
 * of its lines [starts], and then where the last one ends, how many [columns] wide it's laid out,
 * and which lines go on from the one before, the pieces after the first of a line split as too long
 * ([splits]).
 */
internal class LineScan(
    val encoding: GuideEncoding,
    val beyondAscii: Boolean,
    val starts: IntArray,
    val columns: Int,
    val splits: IntArray,
)

/** A text file kendai can't read as a guide, for the reason [why] says. */
internal class NotAGuide(val why: OpenFailure) : IOException("Not a guide: $why")

/**
 * Reads a guide's [input] through once, a block at a time, for where its lines start and how wide
 * they are, whatever it's encoded in: a line ends at a line feed, a carriage return, or both, as
 * Unix, the old Mac and Windows end them. A line too long to show in one piece, as a whole book on
 * one line, is split into lines of [LONGEST_LINE] bytes or so: after a space or a tab near the end,
 * so its words stay whole, or else between letters; each after the first goes on from the one
 * before ([LineScan.splits]). A file with nul bytes isn't text, unless it's UTF-16, which kendai
 * doesn't read yet; either throws [NotAGuide], as does one of more than [mostLines] lines. Each
 * block read, [onRead] hears how many bytes have been.
 */
internal fun scanLines(
    input: InputStream,
    mostLines: Int = Int.MAX_VALUE,
    onRead: (read: Int) -> Unit = {},
): LineScan = LineScanner(mostLines).scan(input, onRead)

private class LineScanner(private val mostLines: Int) {
    private var starts = IntArray(FIRST_LINES)
    private var lines = 0

    /** The lines that go on from the one before, split from it, and how many there are. */
    private var splits = IntArray(FIRST_SPLITS)
    private var splitLines = 0
    private val utf8 = Utf8Count()

    /** How many non-blank lines are each width, as UTF-8 and as Windows-1252 read them. */
    private val utf8Widths = IntArray(WIDEST + 2)
    private val plainWidths = IntArray(WIDEST + 2)
    private var nonBlank = 0

    // The line being read.
    private var lineStart = 0
    private var afterCarriageReturn = false
    private var utf8Columns = 0
    private var plainColumns = 0
    private var visible = false

    // Where the line could be split, after its last space or tab, and how it was up to there.
    private var gap = NO_GAP
    private var gapUtf8Columns = 0
    private var gapPlainColumns = 0
    private var gapVisible = false

    fun scan(input: InputStream, onRead: (Int) -> Unit): LineScan {
        val buffer = ByteArray(BLOCK)
        var count = fill(input, buffer)
        val bom = startOf(buffer, count)
        add(bom)
        lineStart = bom
        var at = 0
        var from = bom
        while (count > 0) {
            for (index in from until count) byte(buffer[index].toInt() and BYTE, at + index)
            at += count
            onRead(at)
            from = 0
            count = fill(input, buffer)
        }
        endLine()
        utf8.end()
        // A line break at the very end ends the last line, rather than starting an empty one.
        if (lines > 1 && starts[lines - 1] == at) lines--
        add(at)
        val encoding =
            if (bom > 0 || PlainText.isMostlyUtf8(utf8.read, utf8.stray)) GuideEncoding.Utf8
            else GuideEncoding.Windows1252
        val widths = if (encoding == GuideEncoding.Utf8) utf8Widths else plainWidths
        return LineScan(
            encoding,
            utf8.read + utf8.stray > 0,
            starts.copyOf(lines),
            columnsOf(widths, nonBlank),
            splits.copyOf(splitLines),
        )
    }

    /**
     * Where the text starts: after UTF-8's byte-order mark, if it has one. Throws [NotAGuide] if
     * the file isn't text, as nul bytes at its start say, or is UTF-16.
     */
    private fun startOf(head: ByteArray, count: Int): Int {
        // The first bytes as letters, one for each, to compare with the marks.
        val start = String(head, 0, minOf(count, UTF8_BOM.length), Charsets.ISO_8859_1)
        if (start.startsWith(UTF16_LE_BOM) || start.startsWith(UTF16_BE_BOM)) {
            throw NotAGuide(OpenFailure.NotYet)
        }
        if ((0 until minOf(count, TEXT_CHECK)).any { head[it].toInt() == 0 }) {
            throw NotAGuide(OpenFailure.Damaged)
        }
        return if (start == UTF8_BOM) UTF8_BOM.length else 0
    }

    /** Byte [byte] of the file, [at] that many bytes into it. */
    private fun byte(byte: Int, at: Int) {
        val beyondAscii = utf8.feed(byte)
        when (byte) {
            LINE_FEED ->
                if (afterCarriageReturn && at == lineStart) {
                    // The second half of Windows' line break, after its carriage return.
                    lineStart = at + 1
                    starts[lines - 1] = lineStart
                    afterCarriageReturn = false
                } else {
                    newLine(at + 1)
                }
            CARRIAGE_RETURN -> {
                newLine(at + 1)
                afterCarriageReturn = true
            }
            else -> {
                afterCarriageReturn = false
                if (at - lineStart >= LONGEST_LINE) split(byte, at)
                letter(byte, beyondAscii)
                if (byte == SPACE || byte == TAB) gapAt(at + 1)
            }
        }
    }

    /**
     * The line being read is too long to show in one piece, and is split before byte [byte], [at]
     * that many bytes into the file: after its last space or tab, if that's in its last [WORD_ROOM]
     * bytes, so as not to split a word; or else between UTF-8's letters, which are four bytes at
     * most, as long as the bytes are letters.
     */
    private fun split(byte: Int, at: Int) {
        if (gap > lineStart && at - gap <= WORD_ROOM) {
            // The line is as it was up to the gap, and the next goes on from there, with no space
            // or tab, so all it takes a column for shows.
            val utf8Rest = utf8Columns - gapUtf8Columns
            val plainRest = plainColumns - gapPlainColumns
            utf8Columns = gapUtf8Columns
            plainColumns = gapPlainColumns
            visible = gapVisible
            newLine(gap)
            goesOn()
            utf8Columns = utf8Rest
            plainColumns = plainRest
            visible = plainRest > 0
        } else if (!isContinuation(byte) || at - lineStart >= LONGEST_LINE + THREE_CONTINUATIONS) {
            newLine(at)
            goesOn()
        }
    }

    /** The line just started goes on from the one before, split from it. */
    private fun goesOn() {
        if (splitLines == splits.size) splits = splits.copyOf(splits.size * 2)
        splits[splitLines++] = lines - 1
    }

    /** The line could be split [at] that many bytes into the file, after a space or a tab. */
    private fun gapAt(at: Int) {
        gap = at
        gapUtf8Columns = utf8Columns
        gapPlainColumns = plainColumns
        gapVisible = visible
    }

    /**
     * A letter's byte, or part of one, which takes up a column, or a tab's worth. It ends
     * [beyondAscii] letters beyond ASCII, as UTF-8 reads it, each mark for a stray byte among them.
     */
    private fun letter(byte: Int, beyondAscii: Int) {
        utf8Columns += beyondAscii
        when {
            byte == TAB -> {
                utf8Columns = nextStop(utf8Columns)
                plainColumns = nextStop(plainColumns)
            }
            // Control characters aren't shown.
            byte < SPACE || byte == DELETE -> Unit
            else -> {
                if (byte < CONTINUATION) utf8Columns++
                plainColumns++
                if (byte != SPACE) visible = true
            }
        }
    }

    /** The line being read ends, and the next starts [at] that many bytes into the file. */
    private fun newLine(at: Int) {
        endLine()
        add(at)
        lineStart = at
        afterCarriageReturn = false
        gap = NO_GAP
    }

    private fun endLine() {
        if (visible) {
            nonBlank++
            utf8Widths[utf8Columns.coerceAtMost(WIDEST + 1)]++
            plainWidths[plainColumns.coerceAtMost(WIDEST + 1)]++
        }
        utf8Columns = 0
        plainColumns = 0
        visible = false
    }

    private fun add(start: Int) {
        // The starts, and where the last line ends: one more than there are lines.
        if (lines > mostLines) throw NotAGuide(OpenFailure.TooBig)
        if (lines == starts.size) starts = starts.copyOf(minOf(lines * 2L, mostLines + 1L).toInt())
        starts[lines++] = start
    }
}

/**
 * Bytes read as UTF-8 as they come, as Android's decoder reads them: each letter beyond ASCII a
 * lead byte that says how many continuation bytes follow, and then that many, the first of them in
 * the range its lead allows. A byte that doesn't fit is a stray byte, which shows as a mark, as
 * does each byte of a letter spelled the long way, as half of a pair for UTF-16, or past the last
 * of Unicode's; a letter cut short shows as one.
 */
private class Utf8Count {
    /** How many letters beyond ASCII were read. */
    var read = 0
        private set

    /** How many stray bytes there were: a letter cut short counts once, as it shows one mark. */
    var stray = 0
        private set

    private var expected = 0

    // The letter being read, as far as its bytes have said.
    private var codePoint = 0

    // The range the letter's next byte is in.
    private var lowest = CONTINUATION
    private var highest = LAST_CONTINUATION

    /**
     * Byte [byte] of the text: how many columns the letters beyond ASCII it ends take, marks among
     * them, a wide letter, as Chinese, Japanese and Korean are written, taking two ([columnsOf]).
     */
    fun feed(byte: Int): Int {
        if (expected == 0) return start(byte)
        if (byte !in lowest..highest) {
            // The letter was cut short, or can't be one, and this byte starts afresh.
            expected = 0
            stray++
            return 1 + start(byte)
        }
        lowest = CONTINUATION
        highest = LAST_CONTINUATION
        codePoint = (codePoint shl CONTINUATION_BITS) or (byte - CONTINUATION)
        expected--
        if (expected > 0) return 0
        read++
        return columnsOf(codePoint)
    }

    private fun start(byte: Int): Int {
        lowest = CONTINUATION
        highest = LAST_CONTINUATION
        when (byte) {
            in 0 until CONTINUATION -> expected = 0
            // A continuation byte can't lead, and C0 and C1 would spell ASCII's letters the long
            // way, which UTF-8 doesn't allow.
            in TWO_BYTES + 2 until THREE_BYTES -> expected = 1
            in THREE_BYTES until FOUR_BYTES -> {
                expected = 2
                // Nor does it allow E0 to spell the long way the letters two bytes can, nor ED
                // halves of UTF-16's pairs.
                if (byte == THREE_BYTES) lowest = AFTER_E0
                if (byte == SURROGATES) highest = AFTER_ED
            }
            in FOUR_BYTES..LAST_LEAD -> {
                expected = THREE_CONTINUATIONS
                // Nor F0 to spell the letters three bytes can, nor F4 to go past Unicode's last.
                if (byte == FOUR_BYTES) lowest = AFTER_F0
                if (byte == LAST_LEAD) highest = AFTER_F4
            }
            else -> {
                stray++
                return 1
            }
        }
        // A lead byte's own bits, after a one for each byte of its letter and a zero.
        codePoint = byte and (BYTE ushr (expected + 2))
        return 0
    }

    /** The text ended: a letter cut short there is a stray byte. */
    fun end() {
        if (expected > 0) stray++
        expected = 0
    }
}

/**
 * How many columns wide a guide with these [widths] of its [nonBlank] lines is laid out: as wide as
 * its typical longest lines, the width a few of its lines reach, so a stray long line doesn't make
 * the rest small. A guide with lines wider than [WIDEST] columns is shown that wide, and its longer
 * lines wrap.
 */
private fun columnsOf(widths: IntArray, nonBlank: Int): Int {
    if (nonBlank == 0) return PLAIN_COLUMNS
    val enough = minOf(nonBlank, maxOf(FEWEST_WIDE_LINES, nonBlank / WIDE_SHARE))
    var lines = 0
    var width = widths.lastIndex
    while (lines + widths[width] < enough) lines += widths[width--]
    return width.coerceIn(NARROWEST, WIDEST)
}

/** Fills [buffer] from [input] as far as it goes; how much it filled, 0 at the end. */
private fun fill(input: InputStream, buffer: ByteArray): Int {
    var count = 0
    while (count < buffer.size) {
        val read = input.read(buffer, count, buffer.size - count)
        if (read < 0) break
        count += read
    }
    return count
}

private fun nextStop(columns: Int): Int = (columns / TAB_STOP + 1) * TAB_STOP

private fun isContinuation(byte: Int): Boolean = byte and CONTINUATION_MASK == CONTINUATION

/** How long a line can be, in bytes, before it's split. */
internal const val LONGEST_LINE = 4 * 1024

/** How near the end of a line too long its last space or tab is to split after it. */
private const val WORD_ROOM = 256

/** Where a line with no space or tab yet could be split: nowhere. */
private const val NO_GAP = -1

/** The narrowest and widest a guide is laid out, in columns, and the width of one with no text. */
internal const val NARROWEST = 20
internal const val WIDEST = 100
internal const val PLAIN_COLUMNS = 80

/** A guide is as wide as at least this many of its lines, and one in [WIDE_SHARE] of them. */
private const val FEWEST_WIDE_LINES = 3
private const val WIDE_SHARE = 500

private const val BLOCK = 64 * 1024
private const val FIRST_LINES = 1024
private const val FIRST_SPLITS = 16

/** How far into a file to look for the nul bytes that say it isn't text. */
private const val TEXT_CHECK = 8 * 1024

/** The byte-order marks, as ISO-8859-1 reads their bytes. */
internal const val UTF8_BOM = "\u00EF\u00BB\u00BF"
private const val UTF16_LE_BOM = "\u00FF\u00FE"
private const val UTF16_BE_BOM = "\u00FE\u00FF"
private const val BYTE = 0xFF
private const val LINE_FEED = 0x0A
private const val CARRIAGE_RETURN = 0x0D
private const val TAB = 0x09
private const val SPACE = 0x20
private const val DELETE = 0x7F

// UTF-8's lead bytes: where those of letters in two, three and four bytes start, and the last.
private const val TWO_BYTES = 0xC0
private const val THREE_BYTES = 0xE0
private const val FOUR_BYTES = 0xF0
private const val LAST_LEAD = 0xF4
private const val THREE_CONTINUATIONS = 3

/**
 * The most bytes a line takes in its file: those of a line split between letters, as long as
 * [LONGEST_LINE] and the rest of a letter, and a line break of two.
 */
internal const val LONGEST_LINE_BYTES = LONGEST_LINE + THREE_CONTINUATIONS + 2
private const val CONTINUATION_MASK = 0xC0
private const val CONTINUATION = 0x80

/** How many of a letter's bits each byte after its first holds. */
private const val CONTINUATION_BITS = 6
private const val LAST_CONTINUATION = 0xBF

// The lead byte of halves of UTF-16's pairs, and the ranges of the bytes after some leads.
private const val SURROGATES = 0xED
private const val AFTER_E0 = 0xA0
private const val AFTER_ED = 0x9F
private const val AFTER_F0 = 0x90
private const val AFTER_F4 = 0x8F
