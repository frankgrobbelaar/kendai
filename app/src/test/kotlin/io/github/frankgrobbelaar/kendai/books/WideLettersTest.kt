package io.github.frankgrobbelaar.kendai.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WideLettersTest {
    @Test
    fun `Chinese, Japanese and Korean letters are wide, as Unicode's table says, and the rest aren't`() {
        // Han, hiragana, katakana, Hangul, fullwidth, the ideographic space, a range's first and
        // last, a letter past UTF-16's pairs, and an emoji.
        val wide =
            listOf(0x4E00, 0x3042, 0x30A2, 0xAC00, 0xFF21, 0x3000, 0x1100, 0x115F, 0x20000, 0x1F600)
        // Latin, half-width katakana, box drawing, which is ambiguous, Hebrew, and between ranges.
        val narrow = listOf(0x41, 0xE9, 0xFF71, 0x2500, 0x05D0, 0x1160, 0x3248, 0x10FFFF)

        for (letter in wide) assertTrue(Integer.toHexString(letter), isWide(letter))
        for (letter in narrow) assertFalse(Integer.toHexString(letter), isWide(letter))
        assertEquals(2, columnsOf(0x4E00))
        assertEquals(1, columnsOf(0x41))
        // A combining acute accent, a combining enclosing circle, kana's combining voiced sound
        // marks and an ideographic tone mark, which Unicode's table calls wide, and a zero-width
        // joiner take none, as wcwidth counts them; and a soft hyphen, a format character too,
        // which wcwidth counts as one. So a tab after "é" spelled with one stops where it would
        // after "é" itself.
        for (letter in listOf(0x0301, 0x20DD, 0x3099, 0x309A, 0x302A, 0x200D, 0x00AD)) {
            assertEquals(Integer.toHexString(letter), 0, columnsOf(letter))
        }
        assertEquals("e\u0301" + " ".repeat(7) + "x", shownLine("e\u0301\tx"))
    }
}
