package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import io.github.frankgrobbelaar.kendai.FullRefresh
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** An e-ink screen cleared every so many pages turned. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FullRefreshesTest {
    @get:Rule val compose = createComposeRule()

    private var page by mutableIntStateOf(1)

    private fun show(refresh: FullRefresh, eink: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent { FullRefreshes(eink = eink, refresh = refresh, page = page) }
    }

    /**
     * Turns to the next page, and watches the screen, frame by frame, for long enough to be
     * cleared: what it showed, each in turn, from the page.
     */
    private fun turn(): List<Color> {
        page++
        return buildList {
            add(PAGE)
            repeat(TURN_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                val now = shown()
                if (now != last()) add(now)
            }
        }
    }

    /** The colour of the frame clearing the screen, or [PAGE] while it isn't being cleared. */
    private fun shown(): Color =
        if (compose.onAllNodesWithTag(FULL_REFRESH).fetchSemanticsNodes().isEmpty()) PAGE
        else compose.onNodeWithTag(FULL_REFRESH).captureToImage().toPixelMap()[0, 0]

    @Test
    fun `every third page turned, the screen shows black, then white, then the page again`() {
        show(FullRefresh.Every3)

        repeat(2) {
            repeat(2) { assertEquals(listOf(PAGE), turn()) }
            assertEquals(listOf(PAGE, Color.Black, Color.White, PAGE), turn())
        }
    }

    @Test
    fun `with full refresh off, the screen is never cleared`() {
        show(FullRefresh.Off)

        repeat(20) { assertEquals(listOf(PAGE), turn()) }
    }

    @Test
    fun `a screen that isn't e-ink is never cleared, whatever's chosen`() {
        show(FullRefresh.Every3, eink = false)

        repeat(20) { assertEquals(listOf(PAGE), turn()) }
    }

    private companion object {
        /** Stands for the page, shown while the screen isn't being cleared. */
        val PAGE = Color.Unspecified

        /** Frames enough after a turn for a full refresh to come and go: over 600 ms. */
        const val TURN_FRAMES = 40
    }
}
