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

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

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
    fun `UTF-8 is read as UTF-8, and Windows-1252 as Windows-1252`() {
        val utf8 = "Pokémon — “quoted”".toByteArray(Charsets.UTF_8)
        val windows = "Pokémon — “quoted”".toByteArray(charset("windows-1252"))

        assertEquals(listOf("Pokémon — “quoted”"), scan(utf8).lines(utf8))
        assertEquals(GuideEncoding.Utf8, scan(utf8).encoding)
        assertEquals(listOf("Pokémon — “quoted”"), scan(windows).lines(windows))
        assertEquals(GuideEncoding.Windows1252, scan(windows).encoding)
    }

    @Test
    fun `UTF-8 with a stray byte in it is still UTF-8, the byte marked as one that can't be read`() {
        val text = "Pokémon — “quoted” ".repeat(5)
        // A Windows-1252 é that got into the guide.
        val bytes = text.toByteArray() + 0xE9.toByte() + " end".toByteArray()

        val scan = scan(bytes)

        assertEquals(GuideEncoding.Utf8, scan.encoding)
        assertEquals(listOf("$text\uFFFD end"), scan.lines(bytes))
    }

    @Test
    fun `it's UTF-8 if its letters read as UTF-8 outnumber its bad bytes four to one`() {
        val bad = 0xE9.toByte()

        assertEquals(GuideEncoding.Utf8, scan("éééé".toByteArray() + bad).encoding)
        assertEquals(GuideEncoding.Windows1252, scan("ééé".toByteArray() + bad).encoding)
        // A letter cut short, a stray continuation byte, and a letter spelled the long way.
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
    fun `bytes that don't spell a letter count as the marks they show, and against UTF-8`() {
        // Spelled the long way, half of a pair for UTF-16, and past the last of Unicode's letters:
        // Android shows each of their bytes as a mark, as their second bytes can't follow their
        // first.
        val notLetters =
            listOf(
                bytes(0xE0, 0x80, 0x80),
                bytes(0xED, 0xA0, 0x80),
                bytes(0xF0, 0x80, 0x80, 0x80),
                bytes(0xF4, 0x90, 0x80, 0x80),
            )
        for (notLetter in notLetters) {
            val line = List(MARKED) { notLetter }.reduce(ByteArray::plus)
            // Lines of them, said to be UTF-8, so the guide is as wide as UTF-8 shows them.
            val guide = UTF8_BOM + List(3) { line }.reduce { all, next -> all + 0x0A + next }

            assertEquals(MARKED * notLetter.size, scan(guide).columns)
        }
        val marked =
            "é".repeat(MARKED * 10).toByteArray() +
                List(MARKED) { notLetters[0] }.reduce(ByteArray::plus)
        assertEquals(GuideEncoding.Windows1252, scan(marked).encoding)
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
    fun `a long line of words is split between them, and a word too long for a line within it`() {
        val words = "bench hedge ".repeat(LONGEST_LINE / 4).trimEnd()
        val pieces = linesOf("short\n$words\nend").drop(1).dropLast(1)

        assertTrue(pieces.size > 1)
        assertEquals(words, pieces.joinToString(""))
        // Each piece but the last ends with a space, so each starts with a whole word.
        assertTrue(pieces.dropLast(1).all { it.endsWith(" ") })
        assertTrue(pieces.all { it.startsWith("bench") || it.startsWith("hedge") })
        // A space too far back to split after isn't.
        val long = "a " + "x".repeat(LONGEST_LINE * 2)
        assertEquals(LONGEST_LINE, linesOf(long).first().length)
    }

    @Test
    fun `each piece of a line split as too long but the first goes on from the one before`() {
        val words = "bench hedge ".repeat(LONGEST_LINE / 4).trimEnd()
        val letters = "é".repeat(LONGEST_LINE)
        val bytes = listOf("short", words, "end", letters).joinToString("\n").toByteArray()

        val scan = scan(bytes)

        // The short line, the pieces of the words, the line after them, and the letters' pieces.
        val lines = scan.lines(bytes)
        val end = lines.indexOf("end")
        assertTrue(end > 2)
        assertEquals((2 until end) + (end + 2 until lines.size), scan.splits.toList())
        assertTrue(scan(listOf("short", "lines", "only").joinToString("\n")).splits.isEmpty())
    }

    @Test
    fun `a long line of Windows-1252 is split too, whatever its bytes`() {
        // No-break spaces, each a byte that UTF-8 would take for part of a letter.
        val spaces = ByteArray(LONGEST_LINE * 3) { 0xA0.toByte() }

        val scan = scan(spaces)

        assertEquals(GuideEncoding.Windows1252, scan.encoding)
        val lengths = scan.starts.toList().zipWithNext { start, end -> end - start }
        assertTrue(lengths.size > 1)
        assertTrue(lengths.all { it <= LONGEST_LINE + 3 })
    }

    @Test
    fun `tabs are spaces to the next stop, and control characters aren't shown`() {
        val tab = "\t"
        assertEquals(
            listOf("Item" + " ".repeat(4) + "Price", "Key" + " ".repeat(13) + "10"),
            linesOf("Item${tab}Price\nKey$tab${tab}10"),
        )
        assertEquals(listOf("Bell"), linesOf("Be\u0007ll\u000C"))
        // To be read aloud, a tab stays, as the first of its columns, so it's seen as a gap.
        assertEquals(
            "Item$tab" + " ".repeat(3) + "Price",
            shownLine("Item${tab}Price", tabs = true),
        )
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
    fun `a wide letter, as Chinese, Japanese and Korean are written, takes two columns`() {
        // Thirty letters a line, three bytes each in UTF-8: Han, hiragana and Hangul.
        val wide = List(5) { "\u4E00\u3042\uAC00".repeat(10) }.joinToString("\n")
        // Past UTF-16's pairs, four bytes in UTF-8, and fullwidth.
        val beyond = List(5) { "\uD840\uDC00\uFF21".repeat(10) }.joinToString("\n")
        // Half-width katakana take one, as they did where they were written.
        val half = List(5) { "\uFF71".repeat(30) }.joinToString("\n")

        assertEquals(60, scan(wide).columns)
        assertEquals(40, scan(beyond).columns)
        assertEquals(30, scan(half).columns)
    }

    @Test
    fun `a guide's width counts its letters as its encoding reads them, with tabs to their stops`() {
        val accented = List(5) { "é".repeat(30) }.joinToString("\n").toByteArray()
        val tabbed = List(5) { "\tTide Key\tWLK03" }.joinToString("\n")

        // Each é is two bytes in UTF-8, but one letter, and a byte that can't be read shows as one.
        val stray = List(5) { "é".repeat(29).toByteArray() + 0xA9.toByte() }
        assertEquals(30, scan(accented).columns)
        assertEquals(30, scan(stray.reduce { all, line -> all + 0x0A + line }).columns)
        assertEquals(29, scan(tabbed).columns)
    }

    private companion object {
        /** How many letters, or what aren't, a line of a test has. */
        const val MARKED = 20

        val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}
