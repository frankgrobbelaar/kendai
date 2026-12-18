package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.width
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class TapZonesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `each zone's name is where a tap does what it says`() {
        show(rightToLeft = false)

        assertEquals(listOf("Back", "Menu", "Next"), fromTheLeft())
        assertTrue(spanOf("Back").endInclusive < SIDE)
        assertTrue(spanOf("Menu").let { it.start > SIDE && it.endInclusive < 1 - SIDE })
        assertTrue(spanOf("Next").start > 1 - SIDE)
    }

    @Test
    fun `in a book read right to left, next is on the left`() {
        show(rightToLeft = true)

        assertEquals(listOf("Next", "Menu", "Back"), fromTheLeft())
    }

    @Test
    fun `in a right-to-left language, back is still on the left`() {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    TapZones(rightToLeft = false, onDone = {})
                }
            }
        }

        assertEquals(listOf("Back", "Menu", "Next"), fromTheLeft())
    }

    @Test
    fun `Got it puts them away`() {
        var done = false
        show(rightToLeft = false, onDone = { done = true })

        compose.onNodeWithText("Got it").performClick()

        assertTrue(done)
    }

    @Test
    fun `until then, a tap doesn't reach the page`() {
        var turned = false
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) {
                Box {
                    Box(Modifier.fillMaxSize().clickable { turned = true })
                    TapZones(rightToLeft = false, onDone = {})
                }
            }
        }

        compose.onNodeWithText("Next").performClick()

        assertFalse(turned)
    }

    private fun show(rightToLeft: Boolean, onDone: () -> Unit = {}) {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) { TapZones(rightToLeft, onDone) }
        }
    }

    private fun fromTheLeft(): List<String> =
        listOf("Back", "Menu", "Next").sortedBy {
            compose.onNodeWithText(it).getBoundsInRoot().left
        }

    /** Where [name] runs across the screen, as shares of its width. */
    private fun spanOf(name: String): ClosedFloatingPointRange<Float> {
        val width = compose.onRoot().getBoundsInRoot().width
        val bounds = compose.onNodeWithText(name).getBoundsInRoot()
        return bounds.left / width..bounds.right / width
    }

    private companion object {
        /** The share of the width a tap at either side turns the page in. */
        const val SIDE = 0.3f
    }
}
