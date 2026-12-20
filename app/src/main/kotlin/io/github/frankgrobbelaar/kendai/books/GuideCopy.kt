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
 * else, if it has zero bytes, as each letter of ASCII has beside it in UTF-16, as [byteOrderOf]
 * says. Null if it isn't UTF-16.
 */
internal fun utf16Of(head: ByteArray): TextEncoding? {
    // Its first bytes as letters, one for each, to compare with the marks.
    val start = String(head, 0, minOf(head.size, 2), Charsets.ISO_8859_1)
    return when {
        start == UTF16_LE_MARK -> TextEncoding.Utf16Le
        start == UTF16_BE_MARK -> TextEncoding.Utf16Be
        head.none { it.toInt() == 0 } -> null
        else -> byteOrderOf(head)
    }
}

/**
 * The byte order of [head], UTF-16 without a byte-order mark: of those that read it without a
 * mistake or a nul, as a file that isn't text has, the one that reads a line break, which the other
 * reads as a letter no guide has; or else, as when its first line is longer than [head], the one
 * its zero bytes say ([byZeros]). Control characters are let be, as ANSI art's escapes. Null if
 * neither reads it.
 */
private fun byteOrderOf(head: ByteArray): TextEncoding? {
    val readings =
        TextEncoding.entries
            .filter { it.wide }
            .mapNotNull { order ->
                strictly(head, order.charset)?.takeIf { NUL !in it }?.let { order to it }
            }
    val lines = readings.firstOrNull { (_, text) -> text.any { it == '\n' || it == '\r' } }
    return lines?.first ?: byZeros(head)?.takeIf { order -> readings.any { it.first == order } }
}

/**
 * The byte order in which [head]'s zero bytes are its letters' high bytes, as ASCII's letters have:
 * if three in four of them at least are on that side, and a quarter of its letters have one, as a
 * guide's do, not a stray zero byte or two in a file that isn't UTF-16.
 */
private fun byZeros(head: ByteArray): TextEncoding? {
    val zeros = head.indices.filter { head[it].toInt() == 0 }
    // A letter's high byte is its second in little-endian, its first in big-endian.
    val second = zeros.count { it % 2 == 1 }
    val first = zeros.size - second
    val high = maxOf(first, second)
    return when {
        high * LETTERS_PER_ZERO < head.size / 2 || high * MOSTLY_OF < zeros.size * MOSTLY -> null
        second > first -> TextEncoding.Utf16Le
        else -> TextEncoding.Utf16Be
    }
}

/** How far into a file to look for UTF-16's zero bytes, as the scanner looks for nul bytes. */
private const val HEAD = 8 * 1024

/** UTF-16's byte-order marks, as ISO-8859-1 reads their bytes. */
private const val UTF16_LE_MARK = "\u00FF\u00FE"
private const val UTF16_BE_MARK = "\u00FE\u00FF"

/** The nul letter, which no text has. */
private const val NUL = '\u0000'

/** How many letters of UTF-16 there are at most for each whose high byte is zero, as ASCII's is. */
private const val LETTERS_PER_ZERO = 4

/** Three in four: how many of the zero bytes are on the side of the letters' high bytes. */
private const val MOSTLY = 3
private const val MOSTLY_OF = 4
