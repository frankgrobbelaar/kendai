@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.common.NullHyperlinkListener
import org.readium.navigator.common.Overflow
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.Selection
import org.readium.navigator.common.SelectionController
import org.readium.navigator.common.SelectionLocation
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HighlighterTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    @Test
    fun `Back while text is selected puts the selection away, rather than leaving the book`() {
        var left = 0
        lateinit var highlighter: Highlighter
        lateinit var back: OnBackPressedDispatcher
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            // Back leaves the book, as the reader's screen has it.
            BackHandler { left++ }
            highlighter =
                rememberHighlighter(page, taps = BarsToggle {}, links = links, TapSides.Sides)
        }

        compose.runOnIdle { highlighter.selection.onCreateActionMode(null, null) }
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle {
            assertEquals(false, highlighter.selection.selecting)
            assertEquals(1, page.cleared)
            assertEquals(0, left)
        }
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle { assertEquals(1, left) }
    }

    @Test
    fun `text selected on a page that's gone from the screen is cleared from it`() {
        lateinit var highlighter: Highlighter
        var look: SelectionLook<String>? = SelectionLook(Rect(100f, 400f, 300f, 440f), "Ishmael")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            highlighter =
                rememberHighlighter(page, taps = BarsToggle {}, links = links, TapSides.Sides)
            SelectionMenu(
                selecting = highlighter.selection.selecting,
                lookAt = { look },
                find = { Selected(ishmael, letters = 6..12) },
                onHighlight = { _, _ -> },
                onNote = {},
                onDone = highlighter.putAway,
            )
        }
        compose.runOnIdle { highlighter.selection.onCreateActionMode(null, null) }
        passTime(500)

        // Another chapter takes the page's place on the screen.
        look = null
        passTime(1_000)

        compose.runOnIdle {
            assertEquals(false, highlighter.selection.selecting)
            assertEquals(1, page.cleared)
        }
    }

    @Test
    fun `new words are highlighted in the colour chosen`() {
        actions().highlight(Selected(ishmael, letters = 6..12), HighlightColour.Ochre)

        assertEquals(listOf("add Ishmael in Ochre, at 6..12"), asked)
    }

    @Test
    fun `words in a highlight give it the colour chosen, and keep its note`() {
        val inIt = Selected(ishmael, letters = 6..12, highlight = highlighted)

        actions().highlight(inIt, HighlightColour.Sage)
        actions().highlight(inIt, HighlightColour.Seal)

        assertEquals(listOf("edit mark-1 to Sage, Me"), asked)
    }

    @Test
    fun `a note on words in a highlight is that highlight's note`() {
        val words = Selected(ishmael, letters = 6..12)

        assertEquals(Noting.Words(words), notingOf(words))
        assertEquals(
            Noting.Highlighted("mark-1"),
            notingOf(words.copy(highlight = highlighted)),
        )
    }

    /** A page, as Readium's reader shows it, which counts the times its selection is cleared. */
    private val page =
        object : OverflowController, SelectionController<SelectionLocation> {
            var cleared = 0

            override val overflow =
                object : Overflow {
                    override val readingProgression = ReadingProgression.LTR
                    override val scroll = false
                    override val axis = Axis.HORIZONTAL
                }
            override val canMoveForward = true
            override val canMoveBackward = true

            override suspend fun moveForward() = Unit

            override suspend fun moveBackward() = Unit

            override suspend fun currentSelection(): Selection<SelectionLocation>? = null

            override fun clearSelection() {
                cleared++
            }
        }

    private val links = NullHyperlinkListener()

    /** Moves the clock on [millis], a frame at a time, letting what each frame starts run. */
    private fun passTime(millis: Long) {
        val until = compose.mainClock.currentTime + millis
        while (compose.mainClock.currentTime < until) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    private val ishmael =
        Locator(
            href = chapter(1),
            mediaType = MediaType.XHTML,
            text = Locator.Text(before = "Call me ", highlight = "Ishmael", after = "."),
        )

    /** "Call me Ishmael.", highlighted in seal, with a note. */
    private val highlighted =
        Highlight(
            "mark-1",
            ishmael.copy(text = Locator.Text(highlight = "Call me Ishmael.")),
            HighlightColour.Seal,
            note = "Me",
            letters = 0..13,
        )

    private fun chapter(number: Int) = checkNotNull(Url("OEBPS/ch$number.xhtml"))

    private fun actions() =
        HighlightActions(
            add = { selected, colour, _ ->
                asked += "add ${selected.words} in $colour, at ${selected.letters}"
            },
            edit = { id, colour, note -> asked += "edit $id to $colour, $note" },
            remove = { asked += "remove $it" },
            draft = { null },
            around = { null },
            lettersOf = { null },
            export = { "" },
            save = { false },
        )
}
