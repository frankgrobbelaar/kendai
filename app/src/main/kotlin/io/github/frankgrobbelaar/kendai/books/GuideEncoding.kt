package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.convert.readsBetter
import io.github.frankgrobbelaar.kendai.convert.sampleOf
import io.github.frankgrobbelaar.kendai.library.PlainText
import java.io.File
import java.nio.charset.Charset

/**
 * How a guide's text file is encoded: UTF-8, as a byte-order mark says or as
 * [PlainText.isMostlyUtf8] finds, or else Windows-1252, as older guides are, or DOS's code page
 * 437, as the oldest are, drawn in its boxes ([plainEncodingOf]). A byte-order mark itself is no
 * part of any line.
 */
enum class GuideEncoding(val charset: Charset) {
    Utf8(Charsets.UTF_8),
    Windows1252(Charset.forName("windows-1252")),
    Dos(TextEncoding.Dos.charset),
}

/**
 * How the guide in [file], which isn't UTF-8, is encoded: in DOS's code page 437 if where its bytes
 * go beyond ASCII reads better that way than in Windows-1252, as Convert to UTF-8 judges it, as a
 * guide drawn in DOS's boxes does; or else Windows-1252.
 */
internal fun plainEncodingOf(file: File): GuideEncoding =
    if (readsBetter(sampleOf(file), TextEncoding.Dos, TextEncoding.Windows1252)) GuideEncoding.Dos
    else GuideEncoding.Windows1252

/**
 * Line [bytes] from [from] until [to], line break and all, as the reader shows it: decoded with
 * [encoding], without its line break, and with tabs and control characters as [shownLine] has them,
 * its [tabs] kept if it's to be read aloud.
 */
internal fun lineOf(
    bytes: ByteArray,
    from: Int,
    to: Int,
    encoding: GuideEncoding,
    tabs: Boolean = false,
): String {
    var end = to
    while (end > from && bytes[end - 1].isLineBreak()) end--
    return shownLine(String(bytes, from, end - from, encoding.charset), tabs)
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
 * as spaces to the next stop, every eight columns, a wide letter taking two, and control
 * characters, which would show as boxes or as nothing at all, left out. To be read aloud, with
 * [tabs], a tab stays as the first of its columns, the rest spaces, so it's seen as a gap between
 * columns, as two spaces wouldn't be.
 */
internal fun shownLine(line: String, tabs: Boolean = false): String {
    if (line.none(Char::isControlCharacter)) return line
    val shown = StringBuilder(line.length + TAB_STOP)
    // The column the next letter goes in, a wide one taking two ([columnsOf]).
    var column = 0
    for ((at, letter) in line.withIndex()) {
        when {
            letter == '\t' -> {
                shown.append(if (tabs) '\t' else ' ')
                column++
                while (column % TAB_STOP != 0) {
                    shown.append(' ')
                    column++
                }
            }
            letter.isControlCharacter() -> Unit
            else -> {
                shown.append(letter)
                if (!letter.isLowSurrogate()) column += columnsOf(line.codePointAt(at))
            }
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
