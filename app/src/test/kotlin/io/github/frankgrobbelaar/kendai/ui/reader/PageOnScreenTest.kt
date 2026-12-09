package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a page answers about its selection, which a book's own script could change. */
@RunWith(RobolectricTestRunner::class)
class PageOnScreenTest {
    @Test
    fun `a selection's box is read from the four numbers a page answers`() {
        assertEquals(Rect(1f, 2f, 30f, 40.5f), boxOf("[1, 2, 30, 40.5]"))
    }

    @Test
    fun `anything else a page answers for a selection's box is none, rather than a crash`() {
        val odd =
            listOf(
                null,
                "",
                "null",
                "{",
                "\"words\"",
                "{\"left\": 1}",
                "[1, 2, 30]",
                "[1, 2, 30, 40, 50]",
                "[1, 2, \"thirty\", 40]",
                "[1, 2, null, 40]",
                "[1e999, 2, 30, 40]",
                "[30, 2, 1, 40]",
            )

        for (answer in odd) assertEquals(answer, null, boxOf(answer))
    }

    @Test
    fun `where a selection is in its chapter is read from the letters around it`() {
        val inChapter = checkNotNull(inChapterOf("[6, 13, 26]"))

        assertEquals(6..12, inChapter.letters)
        assertEquals(6 / 26.0, inChapter.progression, 0.0)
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
