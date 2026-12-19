package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.github.frankgrobbelaar.kendai.TapSides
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
    fun `each zone is where a tap does what it says, and says so to TalkBack`() {
        show(rightToLeft = false)

        assertEquals(listOf("Back", "Menu", "Next"), fromTheLeft())
        assertTrue(spanOf("Back").endInclusive <= SIDE_SHARE + ROUNDING)
        assertTrue(
            spanOf("Menu").let {
                it.start >= SIDE_SHARE - ROUNDING && it.endInclusive <= 1 - SIDE_SHARE + ROUNDING
            }
        )
        assertTrue(spanOf("Next").start >= 1 - SIDE_SHARE - ROUNDING)
    }

    @Test
    fun `in a book read right to left, next is on the left`() {
        show(rightToLeft = true)

        assertEquals(listOf("Next", "Menu", "Back"), fromTheLeft())
    }

    @Test
    fun `the zones are as Settings has the sides, both going on, or the menu's alone`() {
        var sides by mutableStateOf(TapSides.BothOn)
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) {
                TapZones(rightToLeft = false, onDone = {}, sides = sides)
            }
        }

        compose.onAllNodesWithContentDescription(SAID.getValue("Next")).assertCountEquals(2)
        zone("Back").assertDoesNotExist()

        sides = TapSides.Neither
        compose.onNodeWithContentDescription("Menu: a tap anywhere brings the menu").assertExists()
        zone("Menu").assertDoesNotExist()
        zone("Next").assertDoesNotExist()
        compose.onNodeWithText("Tap anywhere for the menu", substring = true).assertExists()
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
    fun `the zones keep clear of the reader's bars`() {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) {
                TapZones(
                    rightToLeft = false,
                    onDone = {},
                    room = PaddingValues(top = BAR, bottom = STRIP),
                )
            }
        }
        val screen = compose.onRoot().getBoundsInRoot()
        val zone = zone("Back").getBoundsInRoot()

        assertTrue(zone.top >= BAR)
        assertTrue(zone.bottom <= screen.bottom - STRIP)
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

        zone("Next").performClick()

        assertFalse(turned)
    }

    private fun show(rightToLeft: Boolean, onDone: () -> Unit = {}) {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) { TapZones(rightToLeft, onDone) }
        }
    }

    /** The zone [name]d, found by what TalkBack says of it. */
    private fun zone(name: String) = compose.onNodeWithContentDescription(SAID.getValue(name))

    private fun fromTheLeft(): List<String> = SAID.keys.sortedBy { zone(it).getBoundsInRoot().left }

    /** Where the zone [name]d runs across the screen, as shares of its width. */
    private fun spanOf(name: String): ClosedFloatingPointRange<Float> {
        val width = compose.onRoot().getBoundsInRoot().width
        val bounds = zone(name).getBoundsInRoot()
        return bounds.left / width..bounds.right / width
    }

    private companion object {
        /** What TalkBack says of each zone, by its name. */
        val SAID =
            mapOf(
                "Back" to "Back: a tap on this side goes back a page",
                "Menu" to "Menu: a tap in the middle brings the menu",
                "Next" to "Next: a tap on this side turns to the next page",
            )

        /** How far a zone's edge may be from a side's, as its pixels are rounded. */
        const val ROUNDING = 0.001f

        /** A reader's bar above the page and strip below it, as a guide has. */
        val BAR = 60.dp
        val STRIP = 50.dp
    }
}
