package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class FurtherDialogTest {
    @get:Rule val compose = createComposeRule()

    private val answers = mutableListOf<String>()

    /** Shows [further], going to its page's number. */
    private fun show(further: Further<Int>, lines: Boolean = false) {
        compose.setContent {
            KendaiTheme {
                FurtherDialog(
                    further = further,
                    onGo = { answers += "go to $it" },
                    onAnswer = { answers += "answered" },
                    lines = lines,
                )
            }
        }
    }

    @Test
    fun `the tablet's place is offered by its name, as on the board, to go to or stay`() {
        show(Further(UserDevice("Galaxy Tab", DeviceKind.Tablet), false, 214, 180, 214))

        compose.onNodeWithText("Your tablet got further").assertIsDisplayed()
        compose
            .onNodeWithText("On the Galaxy Tab you're on page 214. Here you're on page 180.")
            .assertIsDisplayed()
        compose.onNodeWithText("Go to page 214").performClick()
        compose.onNodeWithText("Stay here").performClick()

        assertEquals(listOf("go to 214", "answered", "answered"), answers)
    }

    @Test
    fun `a device of this one's kind is the other, and a guide's place is a line`() {
        show(
            Further(UserDevice("Pixel 8", DeviceKind.Phone), true, 1_482, 1_200, 1_482),
            lines = true,
        )

        compose.onNodeWithText("Your other phone got further").assertIsDisplayed()
        compose
            .onNodeWithText("On the Pixel 8 you're on line 1,482. Here you're on line 1,200.")
            .assertIsDisplayed()
        compose.onNodeWithText("Go to line 1,482").assertIsDisplayed()
    }

    @Test
    fun `a device that hasn't said what it is is another device`() {
        show(Further(null, false, 214, 180, 214))

        compose.onNodeWithText("Another device got further").assertIsDisplayed()
        compose
            .onNodeWithText("On another device you're on page 214. Here you're on page 180.")
            .assertIsDisplayed()
    }
}
