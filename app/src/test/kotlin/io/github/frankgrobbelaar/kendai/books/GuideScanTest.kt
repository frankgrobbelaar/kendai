package io.github.frankgrobbelaar.kendai.books

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideScanTest {
    private fun scan(bytes: ByteArray) = scanLines(ByteArrayInputStream(bytes))

    private fun scan(text: String) = scan(text.toByteArray())

    /** The lines [scan] found, as the reader shows them. */
    private fun LineScan.lines(bytes: ByteArray): List<String> =
        (0 until starts.size - 1).map { lineOf(bytes, starts[it], starts[it + 1], encoding) }

    private fun linesOf(text: String): List<String> {
        val bytes = text.toByteArray()
        return scan(bytes).lines(bytes)
    }

    @Test
    fun `lines end at a line feed, a carriage return, or both, as Unix, old Macs and Windows end them`() {
        assertEquals(listOf("one", "two", "three"), linesOf("one\ntwo\nthree"))
        assertEquals(listOf("one", "two", "three"), linesOf("one\r\ntwo\r\nthree"))
        assertEquals(listOf("one", "two", "three"), linesOf("one\rtwo\rthree"))
        assertEquals(listOf("one", "", "two"), linesOf("one\r\n\r\ntwo"))
        assertEquals(listOf("one", "", "", "two"), linesOf("one\n\r\rtwo"))
    }

    @Test
    fun `a line break at the end ends the last line, rather than starting another`() {
        assertEquals(listOf("one", "two"), linesOf("one\ntwo\n"))
        assertEquals(listOf("one", "two"), linesOf("one\r\ntwo\r\n"))
        assertEquals(listOf("one", ""), linesOf("one\n\n"))
    }

    @Test
    fun `an empty file is one empty line`() {
        val scan = scan(ByteArray(0))

        assertEquals(listOf(0, 0), scan.starts.toList())
        assertEquals(GuideEncoding.Utf8, scan.encoding)
        assertEquals(PLAIN_COLUMNS, scan.columns)
    }

    @Test
    fun `a byte-order mark is no part of the first line, and says the guide is UTF-8`() {
        val bytes =
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Café\nBar".toByteArray()
        val scan = scan(bytes)

        assertEquals(3, scan.starts.first())
        assertEquals(GuideEncoding.Utf8, scan.encoding)
        assertEquals(listOf("Café", "Bar"), scan.lines(bytes))
    }

    @Test
    fun `valid UTF-8 is read as UTF-8, and anything else as Windows-1252`() {
        val utf8 = "Pokémon — “quoted”".toByteArray(Charsets.UTF_8)
        val windows = "Pokémon — “quoted”".toByteArray(charset("windows-1252"))

        assertEquals(listOf("Pokémon — “quoted”"), scan(utf8).lines(utf8))
        assertEquals(GuideEncoding.Utf8, scan(utf8).encoding)
        assertEquals(listOf("Pokémon — “quoted”"), scan(windows).lines(windows))
        assertEquals(GuideEncoding.Windows1252, scan(windows).encoding)
    }

    @Test
    fun `a letter cut short, or a stray continuation byte, isn't UTF-8`() {
        assertEquals(GuideEncoding.Windows1252, scan(byteArrayOf(0x41, 0xC3.toByte())).encoding)
        assertEquals(
            GuideEncoding.Windows1252,
            scan(byteArrayOf(0x41, 0xA9.toByte(), 0x42)).encoding,
        )
        assertEquals(
            GuideEncoding.Windows1252,
            scan(byteArrayOf(0xC0.toByte(), 0x80.toByte())).encoding,
        )
    }

    @Test
    fun `UTF-16 isn't read yet, and a file with nul bytes isn't text`() {
        val utf16 = "Guide".toByteArray(Charsets.UTF_16LE)

        val notYet =
            assertThrows(NotAGuide::class.java) {
                scan(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + utf16)
            }
        val damaged = assertThrows(NotAGuide::class.java) { scan(byteArrayOf(0x50, 0x4B, 0, 3)) }

        assertEquals(OpenFailure.NotYet, notYet.why)
        assertEquals(OpenFailure.Damaged, damaged.why)
    }

    @Test
    fun `a line too long to show in one piece is split, between letters`() {
        val long = "é".repeat(LONGEST_LINE)
        val lines = linesOf("short\n$long\nend")

        assertEquals("short", lines.first())
        assertEquals("end", lines.last())
        assertEquals(long, lines.drop(1).dropLast(1).joinToString(""))
        assertTrue(lines.size > 3)
    }

    @Test
    fun `tabs are spaces to the next stop, and control characters aren't shown`() {
        val tab = "\t"
        assertEquals(
            listOf("Item" + " ".repeat(4) + "Price", "Key" + " ".repeat(13) + "10"),
            linesOf("Item${tab}Price\nKey$tab${tab}10"),
        )
        assertEquals(listOf("Bell"), linesOf("Be\u0007ll\u000C"))
    }

    @Test
    fun `a guide is as wide as its typical longest lines, not its one stray long line`() {
        val lines = List(1_000) { "x".repeat(40 + it % 20) } + "y".repeat(90)

        assertEquals(59, scan(lines.joinToString("\n")).columns)
    }

    @Test
    fun `a narrow guide is laid out at least twenty columns wide, and a wide one at most a hundred`() {
        assertEquals(NARROWEST, scan("a\nbb\nccc").columns)
        assertEquals(WIDEST, scan(List(10) { "z".repeat(150) }.joinToString("\n")).columns)
    }

    @Test
    fun `a guide's width counts its letters as its encoding reads them, with tabs to their stops`() {
        val accented = List(5) { "é".repeat(30) }.joinToString("\n").toByteArray()
        val tabbed = List(5) { "\tTide Key\tWLK03" }.joinToString("\n")

        // Each é is two bytes in UTF-8, but one letter.
        assertEquals(30, scan(accented).columns)
        assertEquals(29, scan(tabbed).columns)
    }
}
