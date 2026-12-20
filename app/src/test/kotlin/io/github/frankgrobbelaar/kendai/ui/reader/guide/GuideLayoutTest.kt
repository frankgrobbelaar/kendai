package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideLayoutTest {
    @Test
    fun `a row holds as many of the guide's letters as fit in it, however its width divides`() {
        // Divided as decimals, a column's width rounds up a hair, and a row seems to hold one less.
        assertEquals(21, lettersPerRow(room = 171, columns = 21, line = 171))
        assertEquals(80, lettersPerRow(room = 960, columns = 80, line = 960))
        // The guide's columns and one more, as it fits the screen.
        assertEquals(81, lettersPerRow(room = 972, columns = 80, line = 960))
        assertEquals(1, lettersPerRow(room = 5, columns = 80, line = 960))
    }

    @Test
    fun `a find's words are panned to no further than the guide pans`() {
        // A guide that fits the screen doesn't pan at all.
        assertEquals(0f, layoutOf(width = SCREEN).acrossTo(column = 5, fromLeft = FROM_LEFT))
        val zoomed = layoutOf(width = BLOCK)
        assertEquals(10f, zoomed.acrossTo(column = 20, fromLeft = FROM_LEFT), 0.01f)
        assertEquals(
            (BLOCK - SCREEN) / COLUMN,
            zoomed.acrossTo(column = 95, fromLeft = FROM_LEFT),
            0.01f,
        )
    }

    /** A guide set [width] pixels wide, on a screen [SCREEN] pixels wide. */
    private fun layoutOf(width: Int) =
        GuideLayout(
            style = TextStyle.Default,
            rowHeight = 31,
            margin = 16.dp,
            start = 16f,
            column = COLUMN,
            line = width - 32,
            wideScale = 1f,
            width = width,
            perRow = (width - 32) / COLUMN.toInt(),
            screen = SCREEN,
            size = 20f,
            fitted = 20f,
            largest = 20f,
        )

    private companion object {
        const val SCREEN = 360
        const val BLOCK = 1_000
        const val COLUMN = 10f

        /** How far across the screen a find's words come, in pixels. */
        const val FROM_LEFT = 116f
    }
}
