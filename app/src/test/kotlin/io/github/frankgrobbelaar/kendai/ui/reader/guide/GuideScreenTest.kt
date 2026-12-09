package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Text is measured as a phone measures it, so the guide is laid out in rows.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GuideScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
    private val readers = ViewModelStore()
    private val lines = SampleGuides.starfall().lines()
    private val total = lines.size

    @After
    fun leave() {
        readers.clear()
    }

    /**
     * [guide], the Starfall walkthrough unless it's another, open in the guide reader, on an e-ink
     * screen if [eink].
     */
    private fun open(guide: String = SampleGuides.starfall(), eink: Boolean = false) {
        val file = SampleGuides.write(File(app.root, "Guide.txt"), guide)
        val container = app.container
        val factory = viewModelFactory {
            initializer {
                GuideViewModel(
                    book = ReadBook(fingerprint = "guide", path = file.path),
                    guides = container.guides,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = eink,
                    appScope = container.scope,
                    savedState = SavedStateHandle(),
                )
            }
        }
        val reader = ViewModelProvider.create(readers, factory)[GuideViewModel::class]
        compose.setContent {
            KendaiTheme {
                val state by reader.state.collectAsState()
                val actions = remember(reader) { actionsOf(reader) }
                GuideScreen(state = state, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForText("Line 1 of ${guide.lines().size}")
    }

    @Test
    @Config(fontScale = 1.3f)
    fun `with the phone's font size larger, a line as wide as the guide still takes one row`() {
        open(WIDE_GUIDE)

        val row = compose.onNodeWithText(SHORT_LINE).fetchSemanticsNode().size.height
        assertEquals(row, compose.onNodeWithText(WIDE_LINE).fetchSemanticsNode().size.height)
    }

    @Test
    fun `pinched, the guide zooms in, its lines don't wrap, and it pans sideways as one block`() {
        open(WIDE_GUIDE)
        val wide = compose.onNodeWithText(WIDE_LINE)
        val fitted = wide.fetchSemanticsNode().size.width

        wide.performTouchInput { spread() }

        val zoomed = wide.fetchSemanticsNode()
        assertTrue(zoomed.size.width > fitted * 2)
        val row = compose.onNodeWithText(SHORT_LINE).fetchSemanticsNode().size.height
        assertEquals(row, zoomed.size.height)
        // Where the line starts, wherever that is off the screen.
        val left = zoomed.positionInRoot.x
        compose.onRoot().performTouchInput { swipeLeft() }
        assertTrue(wide.fetchSemanticsNode().positionInRoot.x < left - row)
    }

    @Test
    fun `zoomed in, a tap in the middle still shows the bar, and a code is still a link`() {
        open()
        val docks = lines.indexOf("[WLK02] CHAPTER 2: THE DOCKS")
        val listed = "  [WLK02] The Docks"
        compose.onNodeWithText(listed).performTouchInput { spread() }

        compose.onRoot().performTouchInput { click(center) }
        compose.onNodeWithContentDescription("Night theme").assertExists()
        compose.onNodeWithText(listed).performTouchInput {
            click(Offset(width * CODE_MIDDLE / listed.length, centerY))
        }

        compose.waitForText("WLK02 · line ${docks + 1} of $total")
    }

    @Test
    fun `in e-ink, a zoomed guide pans most of a screen at once, however short the swipe`() {
        open(WIDE_GUIDE, eink = true)
        val wide = compose.onNodeWithText(WIDE_LINE)
        wide.performTouchInput { spread() }
        val left = wide.fetchSemanticsNode().positionInRoot.x
        val screen = compose.onRoot().fetchSemanticsNode().size.width

        compose.onRoot().performTouchInput {
            swipeLeft(startX = centerX + SHORT_SWIPE, endX = centerX - SHORT_SWIPE)
        }

        assertTrue(left - wide.fetchSemanticsNode().positionInRoot.x > screen / 2)
    }

    @Test
    fun `a section opens from the sheet, and Back returns to where the reader was`() {
        open()
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")

        compose.onNodeWithContentDescription("Sections").performClick()
        compose.onNodeWithText("The Sunken Archive").performClick()

        compose.waitForText("WLK03 · line ${archive + 1} of $total")
        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a find goes to its line, and Back returns to where the search began`() {
        open()
        val line = lines.indexOf(" last. Inside, take the Tide Key from the")

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").performTextInput("tide key")
        compose.onNodeWithContentDescription("Search the guide").performImeAction()
        compose.waitForText("line ${line + 1}")
        compose.onNodeWithText("line ${line + 1}").performClick()

        compose.waitForText(lines[line])
        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a find among long lines that wrap comes onto the screen`() {
        open(WRAPPED_GUIDE)

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").performTextInput("needle")
        compose.onNodeWithContentDescription("Search the guide").performImeAction()
        compose.waitForText("line ${NEEDLE + 1}")
        compose.onNodeWithText("line ${NEEDLE + 1}").performClick()

        compose.waitForText("Back to line 1")
        compose.onNodeWithText(longLine(NEEDLE)).assertIsDisplayed()
    }

    @Test
    fun `a find's line is shown whole in the list, wrapping as it does on the page`() {
        open(WRAPPED_GUIDE)

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").performTextInput("needle")
        compose.onNodeWithContentDescription("Search the guide").performImeAction()
        compose.waitForText("line ${NEEDLE + 1}")

        // The row is one node to TalkBack; its parts are measured one by one.
        fun height(text: String) =
            compose
                .onNodeWithText(text, substring = true, useUnmergedTree = true)
                .fetchSemanticsNode()
                .size
                .height
        assertTrue(height("holds a needle") > height("line ${NEEDLE + 1}") * SNIPPET_ROWS)
    }

    @Test
    fun `the bookmark marks the line at the top of the screen, and says so`() {
        open()

        compose.onNodeWithContentDescription("Bookmark this line").performClick()

        compose.waitUntil {
            compose
                .onAllNodesWithContentDescription("Remove this line's bookmark")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    // TalkBack's actions are tried as TalkBack does them.
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `TalkBack reads the lines with words, passes over rules, and can show the page bar`() {
        open()
        val rule = lines.first { it.startsWith("=====") }
        val listed = "  [WLK02] The Docks"

        compose.onAllNodesWithText(rule).assertCountEquals(0)
        compose
            .onNodeWithText(listed)
            .performCustomAccessibilityActionWithLabel("Show the page bar")

        compose.onNodeWithContentDescription("Night theme").assertExists()
        compose
            .onNodeWithText(listed)
            .performCustomAccessibilityActionWithLabel("Hide the page bar")
        compose.onNodeWithContentDescription("Night theme").assertDoesNotExist()
    }

    @Test
    fun `a guide read through for the first time has its bar, and soon says how far it's got`() {
        var backs = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                GuideScreen(
                    state = GuideUiState.Opening(title = "Long walkthrough", done = 0.42f),
                    actions = NO_ACTIONS,
                    leaving = false,
                    onBack = { backs++ },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()

        compose.onNodeWithText("Long walkthrough").assertExists()
        compose.onNodeWithText("42%", substring = true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(SOON)
        compose.onNodeWithText("42%", substring = true).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun `a code in the text is a link to its section`() {
        open()
        val docks = lines.indexOf("[WLK02] CHAPTER 2: THE DOCKS")
        val listed = "  [WLK02] The Docks"

        // A tap on the code, in the third to ninth of the line's letters, all as wide as each
        // other.
        compose.onNodeWithText(listed).performTouchInput {
            click(Offset(width * CODE_MIDDLE / listed.length, centerY))
        }

        compose.waitForText("WLK02 · line ${docks + 1} of $total")
        compose.onNodeWithText("Back to line 1").assertExists()
    }

    /** Two fingers spread apart across the middle of the node, zooming in on it threefold. */
    private fun TouchInjectionScope.spread() {
        val from = Offset(SPREAD_FROM, 0f)
        val to = Offset(SPREAD_FROM * SPREAD, 0f)
        pinch(
            start0 = center - from,
            end0 = center - to,
            start1 = center + from,
            end1 = center + to,
        )
    }

    private companion object {
        /** A moment, after which a guide being read through says how far it's got. */
        const val SOON = 400L

        /** More rows than a find's line and the next take unless they wrap. */
        const val SNIPPET_ROWS = 4

        /** What a screen that's only shown asks for: nothing. */
        val NO_ACTIONS =
            GuideActions(
                onMove = { _, _ -> },
                bookmark = {},
                bookmarks = BookmarkActions(rename = { _, _ -> }, remove = {}),
                jumped = {},
                back = { null },
                search = SearchActions(find = {}, stop = {}),
                toggleNight = {},
            )

        const val CODE_MIDDLE = 5.5f
        const val SPREAD_FROM = 15f
        const val SPREAD = 3
        const val SHORT_SWIPE = 40f
        const val SHORT_LINE = "A short line."

        /** A line 80 letters wide, as wide as the lines of [WIDE_GUIDE]. */
        val WIDE_LINE = "Row 01 " + ".".repeat(73)

        /** The line of [WRAPPED_GUIDE] with a needle in it. */
        const val NEEDLE = 150

        /** Line [line] of [WRAPPED_GUIDE], 400 letters long, which wraps onto four rows. */
        fun longLine(line: Int): String {
            val words = if (line == NEEDLE) "a needle" else "hay"
            return "Line $line holds $words. ".padEnd(LONG_LINE, '.')
        }

        /** A guide whose lines are longer than the widest a guide is set, so they wrap. */
        val WRAPPED_GUIDE = (0 until NEEDLE * 2).joinToString("\n", transform = ::longLine)

        const val LONG_LINE = 400

        /** A guide whose lines are 80 letters wide. */
        val WIDE_GUIDE =
            (1..20).joinToString("\n", prefix = "$SHORT_LINE\n") { row ->
                "Row ${row.toString().padStart(2, '0')} " + ".".repeat(73)
            }
    }
}

/** What the guide reader's screen asks [reader] for, as the route connects them. */
private fun actionsOf(reader: GuideViewModel) =
    GuideActions(
        onMove = reader::onMove,
        bookmark = reader::bookmark,
        bookmarks =
            BookmarkActions(rename = reader.bookmarks::rename, remove = reader.bookmarks::remove),
        jumped = reader::jumped,
        back = reader::back,
        search = SearchActions(find = reader.search::start, stop = reader.search::stop),
        toggleNight = reader::toggleNight,
    )
