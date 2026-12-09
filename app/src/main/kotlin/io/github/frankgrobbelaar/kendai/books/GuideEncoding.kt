package io.github.frankgrobbelaar.kendai.books

import java.nio.charset.Charset

/**
 * How a guide's text file is encoded: UTF-8, as a byte-order mark says or as [isMostlyUtf8] finds,
 * or else Windows-1252, as older guides are. A byte-order mark itself is no part of any line.
 */
enum class GuideEncoding(val charset: Charset) {
    Utf8(Charsets.UTF_8),
    Windows1252(Charset.forName("windows-1252")),
}

/**
 * Whether text is UTF-8, from how many of its letters beyond ASCII UTF-8 [read], and how many
 * [stray] bytes it couldn't: it is while the letters outnumber the stray bytes four to one, as in a
 * guide written in UTF-8 that a few bytes of something else got into, each of which shows as a
 * mark. Windows-1252's letters seldom read as UTF-8, so text in it has more stray bytes than that.
 * Text with nothing beyond ASCII is either.
 */
internal fun isMostlyUtf8(read: Int, stray: Int): Boolean = read >= stray * NEARLY_ALL

/** How many letters read well there are, at the least, for each stray byte in UTF-8. */
private const val NEARLY_ALL = 4

/**
 * Line [bytes] from [from] until [to], line break and all, as the reader shows it: decoded with
 * [encoding], without its line break, and with tabs and control characters as [shownLine] has them.
 */
internal fun lineOf(bytes: ByteArray, from: Int, to: Int, encoding: GuideEncoding): String {
    var end = to
    while (end > from && bytes[end - 1].isLineBreak()) end--
    return shownLine(String(bytes, from, end - from, encoding.charset))
}

/**
 * Appends line [bytes] from [from] until [to] to this as the reader shows it ([lineOf]), straight
 * from its bytes if they're all ASCII, as most of a guide's lines are, so no text is made of it on
 * the way.
 */
internal fun StringBuilder.appendShown(
    bytes: ByteArray,
    from: Int,
    to: Int,
    encoding: GuideEncoding,
) {
    for (at in from until to) {
        if (bytes[at] < 0) {
            append(lineOf(bytes, from, to, encoding))
            return
        }
    }
    val start = length
    for (at in from until to) {
        val letter = bytes[at].toInt().toChar()
        when {
            letter == '\t' -> do append(' ') while ((length - start) % TAB_STOP != 0)
            letter.isControlCharacter() -> Unit
            else -> append(letter)
        }
    }
}

/**
 * A line as the reader shows it, so its columns line up as the guide's author laid them out: a tab
 * as spaces to the next stop, every eight columns, and control characters, which would show as
 * boxes or as nothing at all, left out.
 */
internal fun shownLine(line: String): String {
    if (line.none(Char::isControlCharacter)) return line
    val shown = StringBuilder(line.length + TAB_STOP)
    for (letter in line) {
        when {
            letter == '\t' -> do shown.append(' ') while (shown.length % TAB_STOP != 0)
            letter.isControlCharacter() -> Unit
            else -> shown.append(letter)
        }
    }
    return shown.toString()
}

/** Tabs stop every eight columns, as they did on the terminals guides were written for. */
internal const val TAB_STOP = 8

private fun Char.isControlCharacter(): Boolean = this < ' ' || this in '\u007f'..'\u009f'

private fun Byte.isLineBreak(): Boolean = this == LF || this == CR

internal const val LF: Byte = 0x0A
internal const val CR: Byte = 0x0D
