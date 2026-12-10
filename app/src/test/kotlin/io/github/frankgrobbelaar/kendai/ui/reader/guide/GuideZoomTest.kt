package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideZoomTest {
    @Test
    fun `a guide opening panned goes as far across once it's set for good, not just at first`() {
        val zoom = GuideZoom(size = ZOOMED, across = ACROSS)

        // Set at first before the window's edges are known, it's too wide to pan that far.
        zoom.layout = layoutOf(screen = UNSETTLED_SCREEN)
        zoom.layout = layoutOf(screen = SCREEN)

        assertEquals(ACROSS * COLUMN, zoom.pan)
        assertEquals(ACROSS, zoom.across)
    }

    @Test
    fun `once the reader pans, the guide stays where they panned it as it's set again`() {
        val zoom = GuideZoom(size = ZOOMED, across = ACROSS)
        zoom.layout = layoutOf(screen = SCREEN)

        zoom.panBy(-PANNED)
        zoom.layout = layoutOf(screen = UNSETTLED_SCREEN)
        zoom.layout = layoutOf(screen = SCREEN)

        assertEquals(ACROSS * COLUMN - PANNED, zoom.pan)
    }

    @Test
    fun `how far across the guide is follows it as it's set again, as on a wider screen`() {
        val zoom = GuideZoom(size = ZOOMED)
        zoom.layout = layoutOf(screen = SCREEN)
        zoom.panBy(Float.MAX_VALUE)
        // As the screen reads it, so it hears of a change.
        val across = derivedStateOf { zoom.across }
        assertEquals((BLOCK - SCREEN) / COLUMN, across.value)

        zoom.layout = layoutOf(screen = UNSETTLED_SCREEN)

        assertEquals((BLOCK - UNSETTLED_SCREEN) / COLUMN, across.value)
    }

    /** A guide zoomed in, set [BLOCK] pixels wide on a screen [screen] pixels wide. */
    private fun layoutOf(screen: Int) =
        GuideLayout(
            style = TextStyle.Default,
            rowHeight = ROW,
            margin = 16.dp,
            start = 16f,
            column = COLUMN,
            width = BLOCK,
            perRow = (BLOCK - 32) / COLUMN.toInt(),
            screen = screen,
            size = ZOOMED,
            fitted = ZOOMED / 3,
            largest = ZOOMED,
        )

    private companion object {
        const val ZOOMED = 20f
        const val ROW = 31
        const val COLUMN = 10f
        const val BLOCK = 1_000

        /** A phone's screen, and the window before the edges it keeps clear are known. */
        const val SCREEN = 360
        const val UNSETTLED_SCREEN = 700

        /** How far across the guide it opens, in its columns, and how far the reader pans back. */
        const val ACROSS = 60f
        const val PANNED = 100f
    }
}
