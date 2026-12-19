package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a page answers about its selection, which a book's own script could change. */
@RunWith(RobolectricTestRunner::class)
class PageOnScreenTest {
    @Test
    fun `a selection's look is read from the numbers a page answers, its box and its ends`() {
        val look = lookOf("[1, 2, 30, 40.5, 6, 3, 120]")

        assertEquals(Rect(1f, 2f, 30f, 40.5f), look?.box)
        assertEquals(listOf(6.0, 3.0, 120.0), look?.what)
        assertEquals(look, lookOf("[1, 2, 30, 40.5, 6, 3, 120]"))
        assertNotEquals(look, lookOf("[1, 2, 30, 40.5, 6, 9, 126]"))
    }

    @Test
    fun `anything else a page answers for a selection's look is none, rather than a crash`() {
        val odd =
            listOf(
                null,
                "",
                "null",
                "{",
                "\"words\"",
                "{\"left\": 1}",
                "[1, 2, 30, 40]",
                "[1, 2, 30, 40, 6, 3]",
                "[1, 2, 30, 40, 6, 3, 120, 7]",
                "[1, 2, \"thirty\", 40, 6, 3, 120]",
                "[1, 2, null, 40, 6, 3, 120]",
                "[1e999, 2, 30, 40, 6, 3, 120]",
                "[1, 2, 30, 40, 6, 3, 1e999]",
                "[30, 2, 1, 40, 6, 3, 120]",
            )

        for (answer in odd) assertEquals(answer, null, lookOf(answer))
    }

    @Test
    fun `where a selection is in its chapter is read from the letters around it`() {
        val inChapter = checkNotNull(inChapterOf("[6, 13, 26]"))

        assertEquals(6..12, inChapter.letters)
        assertEquals(6 / 26.0, inChapter.progression, 0.0)
    }

    @Test
    fun `where the screen is in its chapter is read from the letters before it and each place`() {
        val text =
            textOnScreenOf("[120, 480, 900, 0, -1, 450]", resource = 3, listOf("a", "b", "c"))

        assertEquals(
            TextOnScreen(3, first = 120, letters = 900, mapOf("a" to 0, "c" to 450), end = 480),
            text,
        )
    }

    @Test
    fun `anything else a page answers for where the screen is, is nowhere`() {
        val ids = listOf("a", "b")
        val odd =
            listOf(
                null,
                "null",
                "[120, 480, 900, 0]",
                "[-1, -1, 900, 0, 5]",
                "[900, 900, 900, 0, 5]",
                "[120, 120, 900, 0, 5]",
                "[120, 901, 900, 0, 5]",
            )

        for (answer in odd) assertNull(answer, textOnScreenOf(answer, 0, ids))
        // A place past the chapter's end isn't one.
        assertEquals(mapOf("a" to 0), textOnScreenOf("[1, 2, 900, 0, 901]", 0, ids)?.places)
    }

    @Test
    fun `a page left between two screens settles on the nearer`() {
        with(PageSettling) {
            assertEquals(0, nearestScreen(scrollX = 400, width = 1080))
            assertEquals(1080, nearestScreen(scrollX = 700, width = 1080))
            assertEquals(4320, nearestScreen(scrollX = 4320, width = 1080))
            // A book read right to left scrolls the other way.
            assertEquals(-2160, nearestScreen(scrollX = -1700, width = 1080))
            // A page not laid out yet stays where it is.
            assertEquals(300, nearestScreen(scrollX = 300, width = 0))
        }
    }

    @Test
    fun `anything else a page answers for where a selection is, is nowhere`() {
        val odd =
            listOf(
                null,
                "null",
                "[6, 13]",
                "[13, 6, 26]",
                "[6, 6, 26]",
                "[6, 13, 10]",
                "[-1, 13, 26]",
                "[6, \"x\", 26]",
                "[[6], 13, 26]",
            )

        for (answer in odd) assertEquals(answer, null, inChapterOf(answer))
    }
}
