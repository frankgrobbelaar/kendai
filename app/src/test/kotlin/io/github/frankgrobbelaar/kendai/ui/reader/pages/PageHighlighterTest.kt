package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.content.ClipboardManager
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.core.content.getSystemService
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.places.HighlightColour.Sage
import io.github.frankgrobbelaar.kendai.places.boxes
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightRow
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Selecting a PDF's words on its pages, and highlighting them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PageHighlighterTest : PagesScreenHarness() {
    @Test
    fun `a long press selects the word there, which the menu highlights, and puts away`() {
        showText()

        longPress(letter(10))
        passTime(MENU_MILLIS)
        compose.onNodeWithContentDescription("Highlight in sage").performClick()
        passTime(MENU_MILLIS)

        assertEquals(listOf("Ishmael in Sage, noted "), highlighted)
        compose.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test
    fun `a handle drags its end of the words along the text, onto the next line`() {
        showText()
        longPress(letter(10))
        passTime(MENU_MILLIS)

        dragEndHandle(from = 14, to = 27)
        compose.onNodeWithText("Copy").performClick()
        passTime(MENU_MILLIS)

        assertEquals("Ishmael. Some years", clipboard())
        assertEquals(listOf(0), moves.map { it.page }.distinct())
    }

    @Test
    fun `scrolling pages hold still while words are selected and their handle dragged`() {
        showText(state = textState().copy(scroll = true))
        val page = compose.onNodeWithContentDescription("Page 1")
        val before = page.getBoundsInRoot()

        longPress(letter(10))
        passTime(MENU_MILLIS)
        dragEndHandle(from = 14, to = 27)
        compose.onNodeWithText("Copy").performClick()
        passTime(MENU_MILLIS)

        assertEquals("Ishmael. Some years", clipboard())
        assertEquals(before, page.getBoundsInRoot())
    }

    @Test
    fun `while words are selected, a tap or Back only puts them away`() {
        var left = 0
        lateinit var back: OnBackPressedDispatcher
        showText {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            // Back leaves the book, as the app's navigation has it.
            BackHandler { left++ }
        }
        longPress(letter(10))
        passTime(MENU_MILLIS)

        // A tap at the side of the page, which would turn it.
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Copy").assertDoesNotExist()
        assertEquals(listOf(0), moves.map { it.page }.distinct())
        longPress(letter(10))
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Copy").assertExists()
        compose.runOnIdle { back.onBackPressed() }
        passTime(MENU_MILLIS)

        compose.onNodeWithText("Copy").assertDoesNotExist()
        assertEquals(0, left)
        compose.onNodeWithContentDescription("Contents").assertDoesNotExist()
        compose.runOnIdle { back.onBackPressed() }
        assertEquals(1, left)
    }

    @Test
    fun `words selected are put away as the page turns, so a tap turns it on and Back leaves`() {
        var left = 0
        lateinit var back: OnBackPressedDispatcher
        showText {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            BackHandler { left++ }
        }
        longPress(letter(10))
        passTime(MENU_MILLIS)

        compose.onRoot().performTouchInput { swipeLeft() }
        passTime(MENU_MILLIS)
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        passTime(MENU_MILLIS)
        compose.runOnIdle { back.onBackPressed() }

        assertEquals(listOf(0, 1, 2), moves.map { it.page }.distinct())
        assertEquals(1, left)
    }

    @Test
    fun `words selected are put away as the voice reading aloud turns the page`() {
        var reading by mutableStateOf(textState())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        passTime(MENU_MILLIS)
        longPress(letter(10))
        passTime(MENU_MILLIS)

        reading = reading.copy(voice = VoiceAt(PdfSentence(1, 0, emptyList()), move = 1))
        passTime(MENU_MILLIS)
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        passTime(MENU_MILLIS)

        assertEquals(listOf(0, 1, 2), moves.map { it.page }.distinct())
    }

    @Test
    fun `a tap on a highlight opens its note, and TalkBack selects a page's first sentence`() {
        showText(state = highlightedPdf(page = 0))

        compose.onRoot().performTouchInput { click(letter(10)) }
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Ishmael").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        passTime(MENU_MILLIS)
        compose
            .onNodeWithContentDescription("Page 1")
            .performSemanticsAction(SemanticsActions.OnLongClick)
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Copy").performClick()
        passTime(MENU_MILLIS)

        assertEquals("Call me Ishmael.", clipboard())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `TalkBack chooses a PDF's words a sentence or a line at a time, and hears them`() {
        showText()
        val page = compose.onNodeWithContentDescription("Page 1")

        page.performSemanticsAction(SemanticsActions.OnLongClick)
        passTime(MENU_MILLIS)
        page.assert(said("Selected: Call me Ishmael."))
        // Nothing's before the first sentence, and the page's text isn't all selected yet.
        assertEquals(
            listOf(
                "Select the next sentence",
                "Add the next sentence",
                "Select the next line",
                "Add the next line",
                "Select all",
            ),
            page.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label },
        )
        page.performCustomAccessibilityActionWithLabel("Select the next line")
        passTime(MENU_MILLIS)
        page.assert(said("Selected: years ago."))
        page.performCustomAccessibilityActionWithLabel("Select the previous sentence")
        passTime(MENU_MILLIS)
        page.assert(said("Selected: Call me Ishmael."))
        page.performCustomAccessibilityActionWithLabel("Add the next sentence")
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Copy").performClick()
        passTime(MENU_MILLIS)

        assertEquals("Call me Ishmael. Some years ago.", clipboard())
    }

    @Test
    fun `a PDF's highlights are listed in its contents, and one goes to its page`() {
        showText(state = highlightedPdf(page = 2))
        compose.onRoot().performTouchInput { click(center) }
        passTime(DOUBLE_TAP_MILLIS)

        compose.onNodeWithContentDescription("Contents").performClick()
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Highlights").performClick()
        passTime(MENU_MILLIS)
        compose.onNodeWithText("Ishmael").performClick()
        passTime(MENU_MILLIS)

        assertEquals(listOf(2), jumps)
    }

    /** A PDF of three pages whose first has two lines of text, a third of the way down. */
    private val textPdf =
        FakePdf(
            listOf(
                listOf(line("Call me Ishmael. Some", row = 20), line("years ago.", row = 21)),
                emptyList(),
                emptyList(),
            )
        )

    /** The PDF of text, open on its first page. */
    private fun textState() =
        pdf()
            .copy(
                texts = PageTexts(textPdf),
                aspects = List(3) { PAGE_WIDTH / PAGE_HEIGHT.toFloat() }.toImmutableList(),
            )

    /** The first page's text, with where each of its letters is drawn. */
    private val drawn by lazy { checkNotNull(runBlocking { textPdf.readText(0) { it.drawnText } }) }

    /**
     * A PDF of text, "Ishmael" on its first page highlighted in sage, as if it were on [page],
     * counting from 0.
     */
    private fun highlightedPdf(page: Int): PagesUiState.Reading {
        val ishmael = selectedOn(page = page, pages = 3, text = drawn, range = 8..14).locator
        return textState()
            .copy(
                highlights =
                    persistentListOf(HighlightRow("mark-1", ishmael, Sage, "", page + 1, null)),
                pageHighlights =
                    persistentMapOf(
                        0 to persistentListOf(PageHighlight("mark-1", ishmael.boxes(), Sage, false))
                    ),
            )
    }

    /**
     * Shows the PDF of text as [state] has it, after what's [around] the screen, its clock moved on
     * by hand, as the selection's menu's is.
     */
    private fun showText(
        state: PagesUiState.Reading = textState(),
        around: @Composable () -> Unit = {},
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            around()
            KendaiTheme {
                PagesScreen(state = state, actions = actions, leaving = false, onBack = {})
            }
        }
        passTime(MENU_MILLIS)
    }

    /** Where letter [letter] of the first page's text is drawn, in the root's pixels. */
    private fun letterBox(letter: Int): Rect {
        val box = drawn.boxesOf(letter..letter).single()
        val page = compose.onNodeWithContentDescription("Page 1").fetchSemanticsNode()
        val corner = page.positionInRoot
        return Rect(
            corner.x + box.left * page.size.width,
            corner.y + box.top * page.size.height,
            corner.x + box.right * page.size.width,
            corner.y + box.bottom * page.size.height,
        )
    }

    /** The middle of letter [letter] of the first page's text, in the root's pixels. */
    private fun letter(letter: Int): Offset = letterBox(letter).center

    /**
     * Drags the handle of words selected that ends at letter [from] of the first page's text to
     * letter [to]. The handle hangs to the right of the words' last letter, under it.
     */
    private fun dragEndHandle(from: Int, to: Int) {
        val corner = letterBox(from).let { Offset(it.right, it.bottom) }
        val middle = with(compose.density) { HANDLE.toPx() / 2 }
        val handle = corner + Offset(middle, middle)
        compose.onRoot().performTouchInput {
            down(handle)
            moveTo(handle + (letter(to) - letter(from)) / 2f)
            moveTo(handle + (letter(to) - letter(from)))
            up()
        }
        passTime(MENU_MILLIS)
    }

    /** Holds a finger [at] a spot long enough to be a long press, and lifts it. */
    private fun longPress(at: Offset) {
        compose.onRoot().performTouchInput { down(at) }
        passTime(LONG_PRESS_MILLIS)
        compose.onRoot().performTouchInput { up() }
        passTime(FRAME_MILLIS)
    }

    /** Moves the screen's clock on [millis], a frame at a time. */
    private fun passTime(millis: Long) {
        val until = compose.mainClock.currentTime + millis
        while (compose.mainClock.currentTime < until) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    /** What TalkBack says of the words selected on a page, after its name. */
    private fun said(words: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, words)

    private fun clipboard(): String? =
        RuntimeEnvironment.getApplication()
            .getSystemService<ClipboardManager>()
            ?.primaryClip
            ?.getItemAt(0)
            ?.text
            ?.toString()

    private companion object {
        /** Longer than the menu takes to look at words selected and show, or to put them away. */
        const val MENU_MILLIS = 600L

        /** Longer than a long press takes, and a frame. */
        const val LONG_PRESS_MILLIS = 700L
        const val FRAME_MILLIS = 16L
    }
}
