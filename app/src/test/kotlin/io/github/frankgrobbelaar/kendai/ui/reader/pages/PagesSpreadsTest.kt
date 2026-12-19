package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pages that turn a spread at a time, laid out anew. */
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

    private companion object {
        const val UPRIGHT = 0.7f
        const val DOUBLE = 1.4f
    }
}
