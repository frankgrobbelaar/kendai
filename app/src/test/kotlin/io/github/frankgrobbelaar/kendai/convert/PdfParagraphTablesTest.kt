package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Test

/** A PDF's tables among its paragraphs, and lists set out as tables are ([PdfParagraphs]). */
class PdfParagraphTablesTest {
    /**
     * A line of [text] [row] lines down a page of 10-point text, ending at [right], the text's
     * right edge unless it's a paragraph's last.
     */
    private fun line(text: String, row: Int, right: Float = RIGHT): PdfLine {
        val y = TOP + row * STEP
        return PdfLine(text, LEFT, y, right, y + BODY * 0.7f, BODY)
    }

    private fun texts(vararg pages: List<PdfLine>) =
        PdfParagraphs(pages.toList()) { false }
            .parts
            .map { part ->
                when (part) {
                    is PdfPart.Text -> part.text
                    is PdfPart.Table ->
                        "table " + part.rows.joinToString(" / ") { it.joinToString(" | ") }
                    else -> part.toString()
                }
            }

    /** A line [row] lines down that's a table's row, its [cells] each starting where it says. */
    private fun row(row: Int, vararg cells: Pair<String, Float>): PdfLine {
        val y = TOP + row * STEP
        val drawn = cells.map { (text, left) -> PdfCell(text, left, left + text.length * 5f) }
        return PdfLine(
            cells.joinToString(" ") { it.first },
            drawn.first().left,
            y,
            drawn.last().right,
            y + BODY * 0.7f,
            BODY,
            cells = drawn,
        )
    }

    @Test
    fun `lines whose cells line up in columns are a table, a column left empty in a row too`() {
        val page =
            listOf(
                line(
                    "The birds of the garden weigh little, the wren least of all.",
                    0,
                    right = 400f,
                ),
                row(2, "Bird" to LEFT, "Weight" to 200f, "Wingspan" to 320f),
                row(3, "Robin" to LEFT, "18 g" to 200f, "21 cm" to 320f),
                row(4, "Blue tit" to LEFT, "11 g" to 200f),
                row(5, "Wren" to LEFT, "10 g" to 200f, "15 cm" to 320f),
                line("The wren is the smallest of them.", 7, right = 300f),
            )

        assertEquals(
            listOf(
                "The birds of the garden weigh little, the wren least of all.",
                "table Bird | Weight | Wingspan / Robin | 18 g | 21 cm / Blue tit | 11 g |  / " +
                    "Wren | 10 g | 15 cm",
                "The wren is the smallest of them.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a paragraph's lines with wide spaces in different places aren't a table`() {
        val page =
            listOf(
                row(0, "The narrow column" to LEFT, "stretches its spaces" to 250f),
                row(1, "wide, so that one of its lines can look" to LEFT, "like cells." to 290f),
            )

        assertEquals(
            listOf(
                "The narrow column stretches its spaces wide, so that one of its lines can look " +
                    "like cells."
            ),
            texts(page),
        )
    }

    @Test
    fun `a list, its markers set apart as a word processor sets them, is text, an item a line`() {
        val page =
            listOf(
                row(0, "•" to LEFT, "Apples, which grow on trees in the orchards up the" to 90f),
                row(1, "•" to LEFT, "Pears." to 90f),
                row(3, "\uF0B7" to LEFT, "Plums." to 90f),
                row(4, "\uF0B7" to LEFT, "Cherries." to 90f),
                row(6, "1." to LEFT, "Wash them." to 90f),
                row(7, "2." to LEFT, "Eat them." to 90f),
            )

        assertEquals(
            listOf(
                "• Apples, which grow on trees in the orchards up the",
                "• Pears.",
                "Plums.",
                "Cherries.",
                "1. Wash them.",
                "2. Eat them.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a list of contents without leaders is text, a line each, though a price list is a table`() {
        val page =
            listOf(
                row(0, "Loomings" to LEFT, "1" to 400f),
                row(1, "The Carpet-Bag" to LEFT, "9" to 400f),
                row(2, "The Spouter-Inn" to LEFT, "15" to 400f),
                row(4, "Tea" to LEFT, "3" to 400f),
                row(5, "Cake" to LEFT, "5" to 400f),
                row(6, "Toast" to LEFT, "2" to 400f),
            )

        assertEquals(
            listOf(
                "Loomings 1",
                "The Carpet-Bag 9",
                "The Spouter-Inn 15",
                "table Tea | 3 / Cake | 5 / Toast | 2",
            ),
            texts(page),
        )
    }

    private companion object {
        const val LEFT = 72f
        const val RIGHT = 540f
        const val TOP = 72f
        const val BODY = 10f
        const val STEP = 12f
    }
}
