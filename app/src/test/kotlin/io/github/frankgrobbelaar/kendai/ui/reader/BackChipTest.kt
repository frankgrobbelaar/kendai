package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.View
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class BackChipTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `Back after a jump comes first, then starting again a book that opened at its end`() {
        assertEquals(
            BackOffer.ToPage(12),
            backOfferOf(back = 12, startAgain = true, further = null),
        )
        assertEquals(BackOffer.ToStart, backOfferOf(back = null, startAgain = true, further = null))
        assertNull(backOfferOf(back = null, startAgain = false, further = null))
    }

    @Test
    fun `starting again waits while where another device got further is offered`() {
        val further = Further(device = null, alike = false, there = 214, here = 180, to = 214)

        assertNull(backOfferOf(back = null, startAgain = true, further = further))
        assertNull(startAgainOffer(startAgain = true, further = further))
        // Once it's answered, Stay here, it's offered.
        assertEquals(BackOffer.ToStart, startAgainOffer(startAgain = true, further = null))
    }

    @Test
    fun `a book that opened at its end offers to start again`() {
        val asked = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                BackChip(
                    offer = BackOffer.ToStart,
                    eink = false,
                    onBack = { asked += "back" },
                    onStartAgain = { asked += "start again" },
                )
            }
        }

        compose.onNodeWithText("Start again").performClick()

        assertEquals(listOf("start again"), asked)
    }

    @Test
    fun `a page key leaving touch mode leaves the chip unfocused, so it turns the page`() {
        lateinit var view: View
        lateinit var inputMode: InputModeManager
        compose.setContent {
            view = LocalView.current
            inputMode = LocalInputModeManager.current
            KendaiTheme {
                BackChip(offer = BackOffer.ToStart, eink = false, onBack = {}, onStartAgain = {})
            }
        }

        // As Android does with a page key, as from an e-ink reader's buttons, pressed in touch
        // mode: it leaves touch mode and gives focus to the first thing that takes it, and if one
        // does, that's all the key does.
        compose.runOnIdle {
            inputMode.requestInputMode(InputMode.Keyboard)
            view.rootView.restoreDefaultFocus()
        }

        compose.onNodeWithText("Start again").assertIsNotFocused()
    }
}
