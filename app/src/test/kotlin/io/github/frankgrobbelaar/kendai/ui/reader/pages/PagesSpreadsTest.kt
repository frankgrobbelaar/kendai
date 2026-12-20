package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PageSpot
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pages that turn a spread at a time: laid out anew, turned by taps at their sides, and a double
 * page's halves in turn.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PagesSpreadsTest : PagesScreenHarness() {
    @Test
    fun `a double page alone on the screen stays zoomed in as two pages is turned off`() {
        // The cover alone, then a double page, which has a spread of its own, then the last page.
        var reading by
            mutableStateOf(
                pdf()
                    .copy(
                        aspects = persistentListOf(UPRIGHT, DOUBLE, UPRIGHT),
                        start = PagePlace(page = 1),
                        shown = 1..1,
                        layout = PageLayout(twoPages = true),
                    )
            )
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { doubleClick(center) }
        compose.waitForIdle()

        reading = reading.copy(layout = PageLayout(twoPages = false))
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)

        compose.onNodeWithText("250%", substring = true).assertExists()
    }

    @Test
    fun `two pages turned off says the page left alone, and its zoom starts afresh`() {
        var reading by
            mutableStateOf(
                pdf()
                    .copy(
                        aspects = persistentListOf(UPRIGHT, UPRIGHT, UPRIGHT),
                        start = PagePlace(page = 1),
                        shown = 1..1,
                        layout = PageLayout(twoPages = true),
                    )
            )
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        assertEquals(1..2, showings.last())

        reading = reading.copy(layout = PageLayout(twoPages = false))
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)

        // The page it was on, alone, rather than the two the bookmark button went by.
        assertEquals(1..1, showings.last())
        compose.onNodeWithText("250%", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a tap at either side turns on, as Settings can have it, or at neither`() {
        var reading by mutableStateOf(comic().copy(tapSides = TapSides.BothOn))
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onRoot().performTouchInput { click(Offset(width * (1 - RIGHT_SIDE), centerY)) }
        compose.waitForIdle()
        assertEquals(1, moves.last().page)

        reading = reading.copy(tapSides = TapSides.Neither)
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.waitForIdle()
        assertEquals(1, moves.last().page)
    }

    @Test
    fun `split, a double page shows its halves in turn, as the same page, and whole again`() {
        var reading by
            mutableStateOf(
                comic()
                    .copy(
                        aspects = persistentListOf(UPRIGHT, DOUBLE, UPRIGHT),
                        layout = PageLayout(twoPages = false),
                        splitWide = true,
                    )
            )
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 2, first half").assertExists()
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 2, second half").assertExists()
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 3").assertExists()
        // Its halves are one page, where the reader is.
        assertEquals(listOf(0, 1, 1, 2), moves.map { it.page })

        reading = reading.copy(splitWide = false)
        compose.onRoot().performTouchInput { click(Offset(width * (1 - RIGHT_SIDE), centerY)) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 2").assertExists()
    }

    @Test
    fun `the bar splits double pages while pages turn one by one, and not two by two`() {
        var reading by mutableStateOf(comic().copy(layout = PageLayout(twoPages = false)))
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)

        compose.onNodeWithContentDescription("Split double pages").assertIsOff().performClick()
        reading = reading.copy(layout = PageLayout(twoPages = true))
        compose.onNodeWithContentDescription("Split double pages").assertDoesNotExist()
        assertEquals(listOf(true), splits)
    }

    /**
     * Follows the link on the first page of a book read right to left, or left to right if it's not
     * [rightToLeft], its double pages split, to a place on the double page after it, [across] as
     * far across as it says.
     */
    private fun followToDoublePage(across: Float?, rightToLeft: Boolean = true) {
        val pdf =
            FakePdf(
                List(3) { emptyList() },
                links = mapOf(0 to listOf(PageLink.ToPage(LINK, page = 1, index = 0))),
                spots = mapOf((0 to 0) to PageSpot(across, down = 0.5f)),
            )
        val reading =
            pdf()
                .copy(
                    aspects = persistentListOf(UPRIGHT, DOUBLE, UPRIGHT),
                    layout = PageLayout(twoPages = false, rightToLeft = rightToLeft),
                    splitWide = true,
                    links = PageLinks(pdf),
                )
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Link to page 2").performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.waitForIdle()
    }

    @Test
    fun `split, a link lands on the half of a double page where it goes, not the one read first`() {
        followToDoublePage(across = 0.75f, rightToLeft = false)

        // Its right half, which is read second in a book read left to right.
        compose.onNodeWithContentDescription("Page 2, second half").assertExists()
    }

    @Test
    fun `split, a link lands on the half of a double page where it goes, in a book read right to left`() {
        followToDoublePage(across = 0.25f)

        // Its left half, which is read second in a book read right to left.
        compose.onNodeWithContentDescription("Page 2, second half").assertExists()
    }

    @Test
    fun `split, a link that doesn't say how far across lands on the half of a double page read first`() {
        followToDoublePage(across = null)

        // Its right half, in a book read right to left.
        compose.onNodeWithContentDescription("Page 2, first half").assertExists()
    }

    private companion object {
        /** Where a link to a page is drawn on the first page. */
        val LINK = PageBox(0.3f, 0.4f, 0.7f, 0.45f)

        const val UPRIGHT = 0.7f
        const val DOUBLE = 1.4f
    }
}
