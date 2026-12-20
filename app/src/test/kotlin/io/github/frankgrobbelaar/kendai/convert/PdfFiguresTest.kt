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
    fun `a figure's parts are one figure, however they overlap, a part grown checked again`() {
        // A legend first, then an axis and a band, whose boxes overlap though their ink doesn't,
        // and which, made one, take in the legend.
        val legend = PdfBox(402f, 30f, 456f, 84f)
        val axis = listOf(PdfBox(60f, 60f, 66f, 402f), PdfBox(60f, 396f, 201f, 402f))
        val band = listOf(PdfBox(180f, 351f, 561f, 357f), PdfBox(555f, 351f, 561f, 450f))

        val figure = figuresOn(ink(listOf(legend) + axis + band), emptyList(), 10f).single()

        assertEquals(PdfBox(60f, 30f, 561f, 450f), figure.box)
    }

    @Test
    fun `a figure's small parts, as a legend's swatches are, are in its picture`() {
        val chart = listOf(PdfBox(60f, 60f, 66f, 300f), PdfBox(60f, 294f, 300f, 300f))
        val swatch = PdfBox(294f, 150f, 306f, 162f)

        val figure = figuresOn(ink(chart + swatch), emptyList(), 10f).single()

        assertEquals(PdfBox(60f, 60f, 306f, 300f), figure.box)
    }

    @Test
    fun `an equation is mathematics, and a sentence with a sign in it isn't`() {
        assertTrue(isMathematics("E = mc 2"))
        assertTrue(isMathematics("f(x) = sin x + cos x"))
        assertTrue(isMathematics("∑ xi"))
        assertFalse(isMathematics("Let the total be more than x + 2 for now."))
        assertFalse(isMathematics("The heron weighs 1.5 kg."))
    }

    @Test
    fun `a scene break's signs, a game's points and a line of code aren't mathematics`() {
        assertTrue(isMathematics("a2 + b2 = c2"))
        assertTrue(isMathematics("x ≤ 1"))
        assertTrue(isMathematics("∫ f dx"))
        assertFalse(isMathematics("+ + +"))
        assertFalse(isMathematics("HP +10 / MP +5"))
        assertFalse(isMathematics("x = x + 1;"))
        assertFalse(isMathematics("if (a == b) {"))
        assertFalse(isMathematics("i += 1"))
    }

    @Test
    fun `a figure is drawn sharp, and one as big as a page as long as a scroll is drawn smaller`() {
        // A chart on an ordinary page: two and a half pixels to a point.
        assertEquals(2.5f, figureScale(PdfBox(60f, 60f, 306f, 300f)), 0f)
        // As wide as a poster: 1,600 pixels wide.
        assertEquals(1600f, 2000f * figureScale(PdfBox(0f, 0f, 2000f, 500f)), 0.5f)
        // A chart filling a page 612 by 7,920 points: no more than three times 1,600 tall, as a
        // page is drawn, so about 2 megapixels rather than 30.
        val scale = figureScale(PdfBox(0f, 0f, 612f, 7920f))
        assertEquals(4800f, 7920f * scale, 0.5f)
        assertTrue(612f * scale * 7920f * scale < 2_000_000f)
    }

    private companion object {
        const val WIDTH = 200
        const val HEIGHT = 260
        const val CELL = 3f
    }
}
