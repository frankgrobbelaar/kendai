package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.convert.rankedEncodings
import io.github.frankgrobbelaar.kendai.convert.sampleOf
import io.github.frankgrobbelaar.kendai.convert.strictly
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File

/**
 * What the guide in [file] is written in, if the guide reader reads it from a copy in UTF-8 rather
 * than as it is: UTF-16 ([utf16Of]), or Shift-JIS, if it reads best in that, as Convert to UTF-8
 * ranks the encodings a guide could be written in ([rankedEncodings]). Null for the rest, which the
 * reader reads as UTF-8, Windows-1252 or DOS's code page 437, and for a file that isn't text.
 */
internal fun copiedFrom(file: File): TextEncoding? {
    val head = file.inputStream().use { it.readUpTo(HEAD) }
    val wide = utf16Of(head)
    // Nul bytes say a file that isn't UTF-16 isn't text, as the scanner finds.
    if (wide != null || head.any { it.toInt() == 0 }) return wide
    val sample = sampleOf(file)
    // ASCII alone reads the same in every encoding.
    val shiftJis = sample.any { it < 0 } && rankedEncodings(sample).first() == TextEncoding.ShiftJis
    return TextEncoding.ShiftJis.takeIf { shiftJis }
}

/** Whether the guide in [file] is written in UTF-16, as [utf16Of] tells from its first bytes. */
internal fun isUtf16(file: File): Boolean =
    utf16Of(file.inputStream().use { it.readUpTo(HEAD) }) != null

/**
 * The UTF-16 a file is written in, from its first bytes, [head]: as its byte-order mark says, or
 * else, if it has zero bytes, as each letter of ASCII has beside it in UTF-16, the byte order that
 * reads it as lines of text, with a line break and no other control character. Read in the other
 * order, its line breaks aren't, and a file that isn't text reads as control characters in either.
 * Null if it isn't UTF-16.
 */
internal fun utf16Of(head: ByteArray): TextEncoding? {
    // Its first bytes as letters, one for each, to compare with the marks.
    val start = String(head, 0, minOf(head.size, 2), Charsets.ISO_8859_1)
    return when {
        start == UTF16_LE_MARK -> TextEncoding.Utf16Le
        start == UTF16_BE_MARK -> TextEncoding.Utf16Be
        head.none { it.toInt() == 0 } -> null
        else -> TextEncoding.entries.filter { it.wide }.firstOrNull { readsAsLines(head, it) }
    }
}

/** Whether [bytes] read in [encoding] as lines of text: with a line break, and no other control. */
private fun readsAsLines(bytes: ByteArray, encoding: TextEncoding): Boolean {
    val text = strictly(bytes, encoding.charset) ?: return false
    return text.any { it == '\n' || it == '\r' } &&
        text.none { it.isISOControl() && it !in TEXT_CONTROLS }
}

/** How far into a file to look for UTF-16's zero bytes, as the scanner looks for nul bytes. */
private const val HEAD = 8 * 1024

/** UTF-16's byte-order marks, as ISO-8859-1 reads their bytes. */
private const val UTF16_LE_MARK = "\u00FF\u00FE"
private const val UTF16_BE_MARK = "\u00FE\u00FF"

/** The control characters in text: tabs, line breaks, and form feeds between its pages. */
private const val TEXT_CONTROLS = "\t\n\r\u000C"
