package io.github.frankgrobbelaar.kendai.books

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideEncodingTest {
    private fun shown(bytes: ByteArray, encoding: GuideEncoding) = buildString {
        append("> ")
        appendShown(bytes, 0, bytes.size, encoding)
    }

    @Test
    fun `a line is shown from its bytes as it is from its text, whatever's in it`() {
        val bell = Char(7)
        val lines =
            listOf(
                "  Turn 1:\tmove north\r\n" to GuideEncoding.Utf8,
                "\tA\tBB${bell}C" to GuideEncoding.Utf8,
                "" to GuideEncoding.Utf8,
                "Café\tau lait\r\n" to GuideEncoding.Windows1252,
                "Café — naïve\n" to GuideEncoding.Utf8,
            )

        for ((line, encoding) in lines) {
            val bytes = line.toByteArray(encoding.charset)
            assertEquals("> " + lineOf(bytes, 0, bytes.size, encoding), shown(bytes, encoding))
        }
    }

    @Test
    fun `DOS's lines and boxes are three of its drawing bytes in a row, but not leaders of dots`() {
        val dos = charset("IBM437")

        assertTrue(drawsBoxes("╔═══╗".toByteArray(dos)))
        assertTrue(drawsBoxes("Items ────────".toByteArray(dos)))
        assertTrue(drawsBoxes("░▒▓".toByteArray(dos)))
        // Two in a row are accented capitals as often, as "ÉÈ" is.
        assertFalse(drawsBoxes("╔╗ ╚╝".toByteArray(dos)))
        assertFalse(drawsBoxes("Potion ········ 50".toByteArray(charset("windows-1252"))))
        assertFalse(drawsBoxes("Copyright © 2004, £29.99".toByteArray(charset("windows-1252"))))
    }

    @Test
    fun `a tab after wide letters goes to the next stop, each of them taking two columns`() {
        // Two wide letters take four columns, so the tab is four spaces.
        assertEquals("\u4E00\u3042    x", shownLine("\u4E00\u3042\tx"))
        // A letter past UTF-16's pairs is two chars, but one letter, two columns wide.
        assertEquals("\uD840\uDC00      x", shownLine("\uD840\uDC00\tx"))
    }

    @Test
    fun `a line of ASCII is shown straight from its bytes, without making text of it`() {
        val bytes = "  Turn 1:\tmove north\r\n".toByteArray()
        val shown = StringBuilder(LINES * bytes.size * 2)
        repeat(LINES) { shown.appendShown(bytes, 0, bytes.size, GuideEncoding.Utf8) }
        shown.setLength(0)
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean

        val before = threads.currentThreadAllocatedBytes
        repeat(LINES) { shown.appendShown(bytes, 0, bytes.size, GuideEncoding.Utf8) }
        val made = threads.currentThreadAllocatedBytes - before

        assertTrue("$made bytes made", made < LINES)
    }

    private companion object {
        const val LINES = 10_000
    }
}
