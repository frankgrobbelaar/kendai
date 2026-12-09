package io.github.frankgrobbelaar.kendai.books

import java.io.IOException
import java.io.InputStream

/**
 * What one read through a guide's bytes finds: how it's [encoding]d, where each of its lines
 * [starts], and then where the last one ends, and how many [columns] wide it's laid out.
 */
internal class LineScan(val encoding: GuideEncoding, val starts: IntArray, val columns: Int)

/** A text file kendai can't read as a guide, for the reason [why] says. */
internal class NotAGuide(val why: OpenFailure) : IOException("Not a guide: $why")

/**
 * Reads a guide's [input] through once, a block at a time, for where its lines start and how wide
 * they are, whatever it's encoded in: a line ends at a line feed, a carriage return, or both, as
 * Unix, the old Mac and Windows end them. A line too long to show in one piece, as a whole book on
 * one line, is split into [LONGEST_LINE] bytes or so, each a line of its own. A file with nul bytes
 * isn't text, unless it's UTF-16, which kendai doesn't read yet; either throws [NotAGuide], as does
 * one of more than [mostLines] lines. Each block read, [onRead] hears how many bytes have been.
 */
internal fun scanLines(
    input: InputStream,
    mostLines: Int = Int.MAX_VALUE,
    onRead: (read: Int) -> Unit = {},
): LineScan = LineScanner(mostLines).scan(input, onRead)

private class LineScanner(private val mostLines: Int) {
    private var starts = IntArray(FIRST_LINES)
    private var lines = 0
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
            if (bom > 0 || isMostlyUtf8(utf8.read, utf8.stray)) GuideEncoding.Utf8
            else GuideEncoding.Windows1252
        val widths = if (encoding == GuideEncoding.Utf8) utf8Widths else plainWidths
        return LineScan(encoding, starts.copyOf(lines), columnsOf(widths, nonBlank))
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
                // A long line is split between UTF-8's letters, which are four bytes at most.
                val long = at - lineStart
                if (
                    long >= LONGEST_LINE &&
                        (!isContinuation(byte) || long >= LONGEST_LINE + THREE_CONTINUATIONS)
                ) {
                    newLine(at)
                }
                letter(byte, beyondAscii)
            }
        }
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
 * Bytes read as UTF-8 as they come: each letter beyond ASCII a lead byte that says how many
 * continuation bytes follow, and then that many. A byte that doesn't fit, or a letter cut short, is
 * a stray byte, which shows as a mark.
 */
private class Utf8Count {
    /** How many letters beyond ASCII were read. */
    var read = 0
        private set

    /** How many stray bytes there were: a letter cut short counts once, as it shows one mark. */
    var stray = 0
        private set

    private var expected = 0

    /** Byte [byte] of the text: how many letters beyond ASCII, marks among them, it ends. */
    fun feed(byte: Int): Int {
        if (expected == 0) return start(byte)
        if (!isContinuation(byte)) {
            // The letter was cut short, and this byte starts afresh.
            expected = 0
            stray++
            return 1 + start(byte)
        }
        expected--
        val ended = expected == 0
        if (ended) read++
        return if (ended) 1 else 0
    }

    private fun start(byte: Int): Int {
        when (byte) {
            in 0 until CONTINUATION -> expected = 0
            // A continuation byte can't lead, and C0 and C1 would spell ASCII's letters the long
            // way, which UTF-8 doesn't allow.
            in TWO_BYTES + 2 until THREE_BYTES -> expected = 1
            in THREE_BYTES until FOUR_BYTES -> expected = 2
            in FOUR_BYTES..LAST_LEAD -> expected = THREE_CONTINUATIONS
            else -> {
                stray++
                return 1
            }
        }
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

/** The narrowest and widest a guide is laid out, in columns, and the width of one with no text. */
internal const val NARROWEST = 20
internal const val WIDEST = 100
internal const val PLAIN_COLUMNS = 80

/** A guide is as wide as at least this many of its lines, and one in [WIDE_SHARE] of them. */
private const val FEWEST_WIDE_LINES = 3
private const val WIDE_SHARE = 500

private const val BLOCK = 64 * 1024
private const val FIRST_LINES = 1024

/** How far into a file to look for the nul bytes that say it isn't text. */
private const val TEXT_CHECK = 8 * 1024

/** The byte-order marks, as ISO-8859-1 reads their bytes. */
private const val UTF8_BOM = "\u00EF\u00BB\u00BF"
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
private const val CONTINUATION_MASK = 0xC0
private const val CONTINUATION = 0x80
