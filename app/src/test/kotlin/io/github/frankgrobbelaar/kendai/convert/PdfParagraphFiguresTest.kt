package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Test

/** A PDF's figures and equations among its paragraphs ([PdfParagraphs]). */
class PdfParagraphFiguresTest {
    /** A line of [text] [row] lines down a page of 10-point text, [indent] points in. */
    private fun line(
        text: String,
        row: Int,
        indent: Float = 0f,
        right: Float = RIGHT,
        size: Float = BODY,
    ): PdfLine {
        val y = TOP + row * STEP
        return PdfLine(text, LEFT + indent, y, right, y + size * 0.7f, size)
    }

    private fun texts(vararg pages: List<PdfLine>, figures: List<List<PdfBox>> = emptyList()) =
        PdfParagraphs(pages.toList(), figures = figures) { false }
            .parts
            .map { part ->
                when (part) {
                    is PdfPart.Figure ->
                        "figure on page ${part.page}: ${part.said}".trimEnd(':', ' ')
                    is PdfPart.Text -> part.text
                    else -> part.toString()
                }
            }

    @Test
    fun `a figure goes before the paragraph below it, and floats past one carried on`() {
        val pages =
            listOf(
                listOf(
                    line("The heron stood in the shallows all morning, and as the sun rose it", 0)
                ),
                listOf(
                    line("lifted one foot, then the other, and walked away.", 12, right = 300f),
                    line("Then the swans came.", 14, indent = 12f, right = 200f),
                ),
            )
        val figures = listOf(emptyList(), listOf(PdfBox(LEFT, TOP, RIGHT, TOP + 120f)))

        assertEquals(
            listOf(
                "The heron stood in the shallows all morning, and as the sun rose it lifted one " +
                    "foot, then the other, and walked away.",
                "figure on page 1",
                "Then the swans came.",
            ),
            texts(*pages.toTypedArray(), figures = figures),
        )
    }

    @Test
    fun `an equation set apart is a picture of it, and not a heading, though its print is bigger`() {
        val page =
            listOf(
                line("Energy and mass are one, as the famous equation says, and so is the", 0),
                line("speed of light, squared, which is a big number:", 1, right = 400f),
                line("E = mc 2", 3, indent = 200f, right = 340f, size = 12f),
                line("And so on it goes.", 5, right = 200f),
            )

        assertEquals(
            listOf(
                "Energy and mass are one, as the famous equation says, and so is the speed of " +
                    "light, squared, which is a big number:",
                "figure on page 0: E = mc 2",
                "And so on it goes.",
            ),
            texts(page),
        )
    }

    @Test
    fun `a scene break, a game's points and a line of code set in stay text`() {
        val page =
            listOf(
                line("The battle was won, though at a cost the party felt for days, and", 0),
                line("the bard said so.", 1, right = 200f),
                line("+ + +", 3, indent = 200f, right = 260f),
                line("The party rested, and their wounds healed:", 5, right = 300f),
                line("HP +10 / MP +5", 6, indent = 180f, right = 300f),
                line("And the counter went up by one:", 8, right = 300f),
                line("x = x + 1;", 9, indent = 180f, right = 280f),
                line("And so on it goes.", 11, right = 200f),
            )

        assertEquals(
            listOf(
                "The battle was won, though at a cost the party felt for days, and the bard said " +
                    "so.",
                "+ + +",
                "The party rested, and their wounds healed:",
                "HP +10 / MP +5",
                "And the counter went up by one:",
                "x = x + 1;",
                "And so on it goes.",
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
