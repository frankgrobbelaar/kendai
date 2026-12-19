package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfFiguresTest {
    /** A page 600 points wide and 780 tall, drawn a cell to 3 points, inked where [boxes] are. */
    private fun ink(boxes: List<PdfBox>): PdfInk {
        val inked = BooleanArray(WIDTH * HEIGHT)
        for (box in boxes) {
            for (y in (box.top / CELL).toInt() until (box.bottom / CELL).toInt()) {
                for (x in (box.left / CELL).toInt() until (box.right / CELL).toInt()) {
                    inked[y * WIDTH + x] = true
                }
            }
        }
        return PdfInk(WIDTH, HEIGHT, CELL, inked)
    }

    private fun line(text: String, left: Float, top: Float, right: Float, size: Float = 10f) =
        PdfLine(text, left, top, right, top + size, size)

    /** A chart's frame: its four sides, a line wide each. */
    private fun frame(box: PdfBox) =
        listOf(
            box.copy(bottom = box.top + CELL),
            box.copy(top = box.bottom - CELL),
            box.copy(right = box.left + CELL),
            box.copy(left = box.right - CELL),
        )

    @Test
    fun `ink beside the text's letters is a figure, with the labels on and around it`() {
        val lines =
            listOf(
                line(
                    "The birds grew all year, as the chart shows, the heron most.",
                    72f,
                    100f,
                    540f,
                ),
                line("Growth", 220f, 186f, 250f, size = 7f),
                line("0", 96f, 404f, 100f, size = 8f),
                line("100", 390f, 404f, 402f, size = 8f),
                line("Figure 1: how the birds grew over the year, by the month.", 72f, 430f, 470f),
            )
        val chart = frame(PdfBox(100f, 200f, 400f, 400f)) + PdfBox(150f, 300f, 180f, 397f)

        val figure = figuresOn(ink(chart + lines.map { it.box }), lines, 10f).single()

        assertEquals(listOf("Growth", "0", "100"), figure.labels.map { it.text })
        assertEquals(PdfBox(96f, 186f, 402f, 412f), figure.box)
    }

    @Test
    fun `a frame round a paragraph isn't a figure, nor is a rule or an ornament`() {
        val lines =
            listOf(
                line(
                    "A note set apart in a box, round a paragraph of its own, runs",
                    110f,
                    210f,
                    490f,
                ),
                line("on for more than a line, as a paragraph does.", 110f, 224f, 400f),
            )
        val marks =
            frame(PdfBox(100f, 200f, 500f, 250f)) +
                PdfBox(72f, 300f, 540f, 303f) +
                PdfBox(290f, 400f, 320f, 430f)

        assertEquals(
            emptyList<PdfFigure>(),
            figuresOn(ink(marks + lines.map { it.box }), lines, 10f),
        )
    }

    @Test
    fun `a ruled table in smaller print isn't a figure, as its rows are its text`() {
        val rows =
            listOf(
                row(0, "Bird", "Weight", "Wingspan"),
                row(1, "Heron", "1.5 kg", "1.9 m"),
                row(2, "Swan", "11 kg", "2.4 m"),
            )
        val rules =
            (0..3).map { PdfBox(100f + it * 120f, 200f, 103f + it * 120f, 263f) } +
                (0..3).map { PdfBox(100f, 200f + it * 20f, 463f, 203f + it * 20f) }

        assertEquals(emptyList<PdfFigure>(), figuresOn(ink(rules + rows.map { it.box }), rows, 10f))
    }

    /**
     * A ruled table's [row], from 0, in print a little smaller than the text, its [cells] apart.
     */
    private fun row(row: Int, vararg cells: String): PdfLine {
        val drawn = cells.mapIndexed { i, cell -> PdfCell(cell, 106f + i * 120f, 140f + i * 120f) }
        val top = 206f + row * 20f
        return PdfLine(cells.joinToString(" "), 106f, top, drawn.last().right, top + 9f, 9f)
            .copy(cells = drawn)
    }

    @Test
    fun `an equation is mathematics, and a sentence with a sign in it isn't`() {
        assertTrue(isMathematics("E = mc 2"))
        assertTrue(isMathematics("f(x) = sin x + cos x"))
        assertTrue(isMathematics("∑ xi"))
        assertFalse(isMathematics("Let the total be more than x + 2 for now."))
        assertFalse(isMathematics("The heron weighs 1.5 kg."))
    }

    private companion object {
        const val WIDTH = 200
        const val HEIGHT = 260
        const val CELL = 3f
    }
}
