package io.github.frankgrobbelaar.kendai.books

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DrawnTextTest {
    /**
     * A page of two lines, as PDFium reads them: "Call me Ishmael." on the first, "Some years ago"
     * on the second, each letter a hundredth of the page wide, and a line break between them that's
     * drawn nowhere.
     */
    private val page = drawnTextOf("Call me Ishmael.", "Some years ago")

    @Test
    fun `the letter at a point, or else the nearest on its line`() {
        assertEquals(8, page.at(x = 0.185f, y = 0.105f))
        // Past the end of the first line, and a little under it.
        assertEquals(15, page.at(x = 0.5f, y = 0.125f))
        // Nearer the second line.
        assertEquals(18, page.at(x = 0.105f, y = 0.19f))
    }

    @Test
    fun `nothing is near a point on the margin, nor on a page without letters`() {
        assertNull(page.at(x = 0.9f, y = 0.9f, reach = 0.05f))
        assertNull(drawnTextOf().at(x = 0.5f, y = 0.5f))
    }

    @Test
    fun `a word is found whole, and a space or a stop is in no word`() {
        assertEquals(8..14, page.wordAt(9, Locale.ENGLISH))
        assertEquals(18..21, page.wordAt(18, Locale.ENGLISH))
        assertNull(page.wordAt(4, Locale.ENGLISH))
        assertNull(page.wordAt(15, Locale.ENGLISH))
    }

    @Test
    fun `letters are drawn in a box for each line they're on`() {
        val boxes = page.boxesOf(8..21)

        val expected = listOf(listOf(0.18f, 0.1f, 0.26f, 0.11f), listOf(0.1f, 0.2f, 0.14f, 0.21f))
        assertEquals(expected.size, boxes.size)
        for ((box, sides) in boxes.zip(expected)) {
            val drawn = listOf(box.left, box.top, box.right, box.bottom)
            for ((side, expectedSide) in drawn.zip(sides)) assertEquals(expectedSide, side, 1e-5f)
        }
    }

    @Test
    fun `words read as search reads them, and a letter past Unicode's first plane is one of PDFium's`() {
        assertEquals("Ishmael. Some", page.wordsOf(8..21))
        val split = drawnTextOf("The gar-", "den path")
        assertEquals("The garden path", split.wordsOf(0..17))

        val emoji = "a😀b"
        val drawn = DrawnText(PdfiumText(emoji, intArrayOf(0, 1, 1, 2)), List(4) { null })
        assertEquals(0..2, drawn.indicesOf(0..3))
        assertEquals(2..2, drawn.indicesOf(3..3))
    }

    private companion object {
        /**
         * A page of [lines], as PDFium reads them, one under the other: each a tenth of the page
         * down from the one before, from a tenth of the way across, its letters each a hundredth of
         * the page wide and tall.
         */
        fun drawnTextOf(vararg lines: String): DrawnText {
            val boxes = mutableListOf<PageBox?>()
            lines.forEachIndexed { row, line ->
                if (row > 0) boxes += listOf(null, null)
                val top = (row + 1) / 10f
                line.indices.forEach {
                    boxes += PageBox(0.1f + it / 100f, top, 0.1f + (it + 1) / 100f, top + 0.01f)
                }
            }
            return DrawnText(PdfiumText(lines.joinToString("\r\n"), null), boxes)
        }
    }
}
