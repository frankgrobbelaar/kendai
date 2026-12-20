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

    /** The parts of [pages], a PDF's. */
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

    @Test
    fun `a list whose numbers go up is a table, its titles short or its first number 0`() {
        val prices =
            listOf(
                row(0, "Potion" to LEFT, "50" to 400f),
                row(1, "Ether" to LEFT, "150" to 400f),
                row(2, "Elixir" to LEFT, "500" to 400f),
            )
        val levels =
            listOf(
                row(0, "Apprentice of the guild" to LEFT, "0" to 400f),
                row(1, "Journeyman of the guild" to LEFT, "300" to 400f),
                row(2, "Master of the guild" to LEFT, "900" to 400f),
            )

        assertEquals(listOf("table Potion | 50 / Ether | 150 / Elixir | 500"), texts(prices))
        assertEquals(1, texts(levels).size)
    }

    @Test
    fun `a list of contents in Japanese, or numbered past the PDF's pages, is text, a line each`() {
        val japanese =
            listOf(
                row(0, "はじめに" to LEFT, "3" to 400f),
                row(1, "第1章 日本の歴史" to LEFT, "7" to 400f),
                row(2, "第2章 文化と社会" to LEFT, "25" to 400f),
                row(3, "おわりに" to LEFT, "50" to 400f),
            )
        // An article in a journal, its pages numbered as they are in the volume.
        val article =
            listOf(
                row(0, "Introduction" to LEFT, "245" to 400f),
                row(1, "Methods" to LEFT, "247" to 400f),
                row(2, "Results" to LEFT, "252" to 400f),
                row(3, "Discussion" to LEFT, "258" to 400f),
            )

        assertEquals(
            listOf("はじめに 3", "第1章 日本の歴史 7", "第2章 文化と社会 25", "おわりに 50"),
            texts(japanese),
        )
        assertEquals(
            listOf("Introduction 245", "Methods 247", "Results 252", "Discussion 258"),
            texts(article),
        )
    }

    @Test
    fun `a list of contents with a heading for its pages, or in parts, is text, a line each`() {
        val headed =
            listOf(
                row(0, "Chapter" to LEFT, "Page" to 400f),
                row(1, "Loomings" to LEFT, "1" to 400f),
                row(2, "The Carpet-Bag" to LEFT, "9" to 400f),
                row(3, "The Spouter-Inn" to LEFT, "15" to 400f),
            )
        val parts =
            listOf(
                line("Part One", 0, right = 130f),
                row(1, "Loomings" to LEFT, "1" to 400f),
                row(2, "The Carpet-Bag" to LEFT, "9" to 400f),
                line("Part Two", 4, right = 130f),
                row(5, "The Spouter-Inn" to LEFT, "15" to 400f),
                row(6, "The Counterpane" to LEFT, "23" to 400f),
            )

        assertEquals(
            listOf("Chapter Page", "Loomings 1", "The Carpet-Bag 9", "The Spouter-Inn 15"),
            texts(headed),
        )
        assertEquals(
            listOf(
                "Part One",
                "Loomings 1",
                "The Carpet-Bag 9",
                "Part Two",
                "The Spouter-Inn 15",
                "The Counterpane 23",
            ),
            texts(parts),
        )
    }

    @Test
    fun `a table with a heading, or in parts, is a table`() {
        val headed =
            listOf(
                row(0, "Item" to LEFT, "Price" to 400f),
                row(1, "Potion" to LEFT, "50" to 400f),
                row(2, "Ether" to LEFT, "150" to 400f),
                row(3, "Elixir" to LEFT, "500" to 400f),
            )
        val parts =
            listOf(
                line("Weapons", 0, right = 130f),
                row(1, "Sword" to LEFT, "120" to 400f),
                row(2, "Axe" to LEFT, "150" to 400f),
                line("Armour", 4, right = 130f),
                row(5, "Shield" to LEFT, "180" to 400f),
                row(6, "Helm" to LEFT, "195" to 400f),
            )

        assertEquals(
            listOf("table Item | Price / Potion | 50 / Ether | 150 / Elixir | 500"),
            texts(headed),
        )
        assertEquals(
            listOf(
                "Weapons",
                "table Sword | 120 / Axe | 150",
                "Armour",
                "table Shield | 180 / Helm | 195",
            ),
            texts(parts),
        )
    }

    @Test
    fun `a list numbered as an outline is text, though a column of prices is a table`() {
        val outline =
            listOf(
                row(0, "1.1" to LEFT, "Scope" to 120f),
                row(1, "1.2" to LEFT, "Terms" to 120f),
                row(2, "1.2.1" to LEFT, "Books" to 120f),
                row(3, "2." to LEFT, "Use" to 120f),
            )
        val prices =
            listOf(
                row(0, "1.50" to LEFT, "Tea" to 120f),
                row(1, "2.75" to LEFT, "Cake" to 120f),
                row(2, "3.00" to LEFT, "Toast" to 120f),
            )

        assertEquals(
            listOf("1.1 Scope", "1.2 Terms", "1.2.1 Books", "2. Use"),
            texts(outline),
        )
        assertEquals(listOf("table 1.50 | Tea / 2.75 | Cake / 3.00 | Toast"), texts(prices))
    }

    private companion object {
        const val LEFT = 72f
        const val RIGHT = 540f
        const val TOP = 72f
        const val BODY = 10f
        const val STEP = 12f
    }
}
