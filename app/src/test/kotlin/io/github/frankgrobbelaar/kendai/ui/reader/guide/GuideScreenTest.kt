package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    /** How wide the window is: the screen's width, unless a test narrows it. */
    private var window by mutableStateOf(Dp.Unspecified)

    @After
    fun leave() {
        readers.clear()
    }

    /**
     * [guide], the Starfall walkthrough unless it's another, open in the guide reader, on an e-ink
     * screen if [eink], with the app laid out in the language's [direction]. Each place the screen
     * says it's at goes to [onMove]; [restoration] can turn the phone.
     */
    private fun open(
        guide: String = SampleGuides.starfall(),
        eink: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
        onMove: (GuidePlace) -> Unit = {},
        restoration: StateRestorationTester? = null,
    ) {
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
        val content: @Composable () -> Unit = {
            KendaiTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    val state by reader.state.collectAsState()
                    val actions = remember(reader) { actionsOf(reader, onMove) }
                    GuideScreen(
                        state = state,
                        actions = actions,
                        leaving = false,
                        onBack = {},
                        modifier = Modifier.width(window),
                    )
                }
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
        compose.waitForText("Line 1 of ${guide.lines().size}")
    }

    /** Searches the guide for [words], and goes to the find on line [line], counting from 0. */
    private fun goToFind(words: String, line: Int) {
        search(words, line)
        compose.onNodeWithText("line ${line + 1}").performClick()
        compose.waitForText("Back to line 1")
    }

    /**
     * Searches the guide for [words], until the find on line [line], counting from 0, is listed.
     */
    private fun search(words: String, line: Int) {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").performTextInput(words)
        compose.onNodeWithContentDescription("Search the guide").performImeAction()
        compose.waitForText("line ${line + 1}")
    }

    /** Which way the first paragraph of [text] is set, or of the text it's [part] of. */
    private fun directionOf(text: String, part: Boolean = false): ResolvedTextDirection =
        laidOut(text, part).getParagraphDirection(0)

    /** The style [text] is set in, or the text it's [part] of. */
    private fun styleOf(text: String, part: Boolean = false): TextStyle =
        laidOut(text, part).layoutInput.style

    /** How [text] is laid out, or the text it's [part] of, the first if there's more than one. */
    private fun laidOut(text: String, part: Boolean): TextLayoutResult =
        layoutOf(
            compose
                .onAllNodesWithText(text, substring = part, useUnmergedTree = true)[0]
                .fetchSemanticsNode()
        )

    /** Where [words] are on the screen, in the line of the guide that's [text]. */
    private fun boxOf(text: String, words: String): Rect {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        return layoutOf(node).getBoundingBox(text.indexOf(words)).translate(node.positionInRoot)
    }

    /** How the text of [node], a line of the guide, is laid out. */
    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val laidOut = mutableListOf<TextLayoutResult>()
        assertTrue(
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(laidOut) == true
        )
        return laidOut.single()
    }

    /** The line at the top of the screen, counting from 1, as the bar says, of [total] lines. */
    private fun topLine(total: Int): Int {
        val bar =
            compose
                .onNodeWithText(" of $total", substring = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
                .text
        return bar.substringAfter("Line ").substringBefore(" of").toInt()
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

        goToFind("tide key", line)

        compose.waitForText(lines[line])
        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a find among long lines that wrap comes onto the screen`() {
        open(WRAPPED_GUIDE)

        goToFind("needle", NEEDLE)

        compose.onNodeWithText(longLine(NEEDLE)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp")
    fun `a find at the end of a line that wraps onto many rows comes a third of the way down`() {
        open(LONG_LINE_GUIDE)

        goToFind("needle", LONG_AT)

        val needle = boxOf(LONG_LINE_TEXT, "needle")
        val window = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue(needle.top > 0f && needle.bottom < window * 2 / 3f)
    }

    @Test
    fun `zoomed in, a find pans to its words, a section back to the left, and Back back again`() {
        open(PANNED_GUIDE)
        // Zoomed in towards the left, so the words are off the screen to the right.
        compose.onNodeWithText(panned(TOP_ROW)).performTouchInput {
            spread(Offset(width * NEAR_LEFT, centerY))
        }
        val left = compose.onNodeWithText(panned(TOP_ROW)).fetchSemanticsNode().positionInRoot.x
        val screen = compose.onRoot().fetchSemanticsNode().size.width

        goToFind("needle", PANNED_AT)

        val needle = boxOf(panned(PANNED_AT), "needle")
        // About a third of the way across.
        assertTrue(needle.left > screen / 6f && needle.right < screen * 2 / 3f)
        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of ${PANNED_GUIDE.lines().size}")
        assertEquals(
            left,
            compose.onNodeWithText(panned(TOP_ROW)).fetchSemanticsNode().positionInRoot.x,
            1f,
        )
        compose.onNodeWithContentDescription("Sections").performClick()
        compose.onNodeWithText("THE TOWER").performClick()
        compose.waitForText("Back to line 1")
        val tower = compose.onAllNodesWithText("THE TOWER")
        assertTrue(tower.fetchSemanticsNodes().all { it.positionInRoot.x >= 0f })
    }

    @Test
    fun `zoomed in, a find deep in a line that wraps between words comes onto the screen`() {
        open(WRAPPING_GUIDE)
        compose.onNodeWithText(wideRow(0)).performTouchInput {
            spread(Offset(width * NEAR_LEFT, centerY))
        }
        val screen = compose.onRoot().fetchSemanticsNode().size

        goToFind("needle", WRAPPING_AT)

        // Its rows end at the last word that fits, short of the screen's edge, so the needle is
        // further down the line, and further left in its row, than the letters before it say.
        val needle = boxOf(WRAPPING_LINE, "needle")
        assertTrue(needle.left > screen.width / 6f && needle.right < screen.width * 2 / 3f)
        assertTrue(needle.top > 0f && needle.bottom < screen.height * 2 / 3f)
    }

    @Test
    fun `a slow pinch zooms in as far as a quick one`() {
        // The size it's zoomed to, as the screen says where it is; widths are whole pixels.
        val moves = mutableListOf<GuidePlace>()
        open(WIDE_GUIDE, onMove = moves::add)
        val wide = compose.onNodeWithText(WIDE_LINE)
        wide.performTouchInput { spread(center, by = 2) }
        compose.waitForIdle()
        val quick = checkNotNull(moves.last().size)
        wide.performTouchInput { squeeze() }

        // Each step of the pinch is too small to zoom on its own.
        wide.performTouchInput { spread(center, by = 2, millis = SLOW_PINCH_MILLIS) }

        compose.waitForIdle()
        assertEquals(quick, checkNotNull(moves.last().size), quick * PINCH_TOLERANCE)
    }

    @Test
    fun `a pinch the phone cancels is over all the same, and fits the screen again if it barely zoomed`() {
        val moves = mutableListOf<GuidePlace>()
        open(WIDE_GUIDE, onMove = moves::add)
        val wide = compose.onNodeWithText(WIDE_LINE)
        val from = Offset(SPREAD_FROM, 0f)
        val hair = Offset(SPREAD_FROM + HAIR, 0f)
        wide.performTouchInput {
            down(0, center - from)
            down(1, center + from)
            updatePointerTo(0, center - hair)
            updatePointerTo(1, center + hair)
            move()
        }
        compose.waitForIdle()
        assertNotNull(moves.last().size)

        wide.performTouchInput { cancel() }

        compose.waitForIdle()
        assertNull(moves.last().size)
    }

    @Test
    fun `fingers lifted one at a time leave the guide zoomed as the two of them pinched it`() {
        open(WIDE_GUIDE)
        val wide = compose.onNodeWithText(WIDE_LINE)
        val from = Offset(SPREAD_FROM, 0f)
        wide.performTouchInput {
            down(0, center - from)
            down(1, center + from)
            updatePointerTo(0, center - from * 2f)
            updatePointerTo(1, center + from * 2f)
            move()
        }
        val zoomed = wide.fetchSemanticsNode().size.width

        // The finger left on the screen goes on moving, alone.
        wide.performTouchInput {
            up(1)
            moveTo(0, center - from * 3f)
            up(0)
        }

        assertEquals(zoomed, wide.fetchSemanticsNode().size.width)
    }

    @Test
    fun `zoomed in and panned, the guide stays as it was as the phone turns`() {
        val restoration = StateRestorationTester(compose)
        open(WIDE_GUIDE, restoration = restoration)
        compose.onNodeWithText(WIDE_LINE).performTouchInput {
            spread(Offset(width * NEAR_LEFT, centerY))
        }
        compose.onRoot().performTouchInput {
            swipeLeft(startX = centerX + SHORT_SWIPE, endX = centerX - SHORT_SWIPE)
        }
        compose.waitForIdle()
        val panned = compose.onNodeWithText(WIDE_LINE).fetchSemanticsNode()
        val width = panned.size.width
        val left = panned.positionInRoot.x
        assertTrue(left < 0f)

        restoration.emulateSavedInstanceStateRestore()

        val turned = compose.onNodeWithText(WIDE_LINE).fetchSemanticsNode()
        assertEquals(width, turned.size.width)
        assertEquals(left, turned.positionInRoot.x, 1f)
    }

    @Test
    fun `a guide left zoomed in and panned opens again as it was left`() {
        val total = WIDE_GUIDE.lines().size
        runBlocking {
            app.container.places.keep(
                "guide",
                GuidePlace(line = 0, size = ZOOMED_SIZE, across = PANNED_COLUMNS).toLocator(total),
            )
        }

        open(WIDE_GUIDE)

        val wide = compose.onNodeWithText(WIDE_LINE).fetchSemanticsNode()
        val column = wide.size.width / WIDE_LINE.length.toFloat()
        assertEquals(GUTTER - PANNED_COLUMNS * column, wide.positionInRoot.x, 1f)
    }

    @Test
    fun `panned as far as it goes, the guide says how far across it is as the window widens`() {
        val moves = mutableListOf<GuidePlace>()
        window = NARROWER
        open(WIDE_GUIDE, onMove = moves::add)
        compose.onNodeWithText(WIDE_LINE).performTouchInput {
            spread(Offset(width * NEAR_LEFT, centerY))
        }
        repeat(TURNS) { compose.onRoot().performTouchInput { swipeLeft() } }
        compose.waitForIdle()

        window = Dp.Unspecified
        compose.waitForIdle()

        // The guide pans no further than it reaches past the wider screen, and says so.
        val wide = compose.onNodeWithText(WIDE_LINE).fetchSemanticsNode()
        val column = wide.size.width / WIDE_LINE.length.toFloat()
        assertEquals(GUTTER - wide.positionInRoot.x, moves.last().across * column, 1f)
    }

    @Test
    fun `a pinch that doesn't zoom leaves the place to the screen, as the window narrows after`() {
        open(WRAPPED_GUIDE)
        // Pinched in, the guide fits already, and doesn't zoom out any further.
        compose.onNodeWithText(longLine(2)).performTouchInput { squeeze() }
        // Read on a few screens.
        repeat(TURNS) { compose.onRoot().performTouchInput { click(Offset(width - 1f, centerY)) } }
        compose.waitForIdle()
        val line = topLine(NEEDLE * 2)

        window = NARROWER
        compose.waitForIdle()

        assertTrue(line > TURNS)
        assertEquals(line, topLine(NEEDLE * 2))
    }

    @Test
    fun `in a right-to-left language, the guide is still set left to right, columns and all`() {
        open(WIDE_GUIDE, direction = LayoutDirection.Rtl)
        val screen = compose.onRoot().fetchSemanticsNode().size.width

        // Lines start at the margin on the left.
        val short = compose.onNodeWithText(SHORT_LINE).fetchSemanticsNode()
        assertTrue(short.positionInRoot.x < screen / 4f)
        // A table's line of numbers, with no letters to say which way it runs, keeps its columns
        // from left to right.
        val numbers = compose.onNodeWithText(NUMBERS_LINE).fetchSemanticsNode()
        assertEquals(ResolvedTextDirection.Ltr, layoutOf(numbers).getParagraphDirection(0))
        assertTrue(numbers.positionInRoot.x < screen / 4f)
    }

    @Test
    fun `in a right-to-left language, a zoomed guide still pans as it does left to right`() {
        open(WIDE_GUIDE, direction = LayoutDirection.Rtl)
        val wide = compose.onNodeWithText(WIDE_LINE)
        wide.performTouchInput { spread(Offset(width * NEAR_LEFT, centerY)) }
        val left = wide.fetchSemanticsNode().positionInRoot.x

        compose.onRoot().performTouchInput { swipeLeft() }

        // Its right goes on onto the screen.
        assertTrue(wide.fetchSemanticsNode().positionInRoot.x < left - SHORT_SWIPE)
    }

    // The phone's language is right to left, so the sheets' windows are too.
    @Test
    @Config(qualifiers = "+ldrtl")
    fun `in a right-to-left language, a find's lines and section are set as the guide has them`() {
        open(direction = LayoutDirection.Rtl)
        val line = lines.indexOf(" last. Inside, take the Tide Key from the")

        search("tide key", line)

        assertEquals(
            ResolvedTextDirection.Ltr,
            directionOf(" last. Inside, take the ", part = true),
        )
        assertEquals(ResolvedTextDirection.Ltr, directionOf("[WLK03] The Sunken Archive"))
    }

    @Test
    @Config(qualifiers = "+ldrtl")
    fun `in a right-to-left language, sections and bookmarks are named as the guide has them`() {
        open(direction = LayoutDirection.Rtl)
        compose.onNodeWithContentDescription("Bookmark this line").performClick()

        compose.onNodeWithContentDescription("Sections").performClick()

        // They're plain text, whose layout as TalkBack has it doesn't say which way it runs, so
        // their style does: as their words do, whichever way the app runs.
        assertEquals(TextDirection.Content, styleOf("The Sunken Archive").textDirection)
        compose.onNodeWithText("Bookmarks").performClick()
        compose.waitUntil {
            compose
                .onAllNodesWithText(BOOKMARKED, substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertEquals(TextDirection.Content, styleOf(BOOKMARKED, part = true).textDirection)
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
    fun `a guide opening has its bar, and soon says it's opening, or how far it's read through`() {
        var backs = 0
        var opening by mutableStateOf(GuideUiState.Opening(title = "Long walkthrough"))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                GuideScreen(
                    state = opening,
                    actions = NO_ACTIONS,
                    leaving = false,
                    onBack = { backs++ },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()

        compose.onNodeWithText("Long walkthrough").assertExists()
        compose.onNodeWithText("Opening the guide…").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(SOON)
        // Its index may be kept, so it isn't said to be read through until it is.
        compose.onNodeWithText("Opening the guide…").assertExists()
        compose.onNodeWithText("Only this once", substring = true).assertDoesNotExist()
        opening = opening.copy(done = 0.42f)
        // Compose hears of the change once the test is idle, and shows it on the next frame.
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Reading the guide through… 42%").assertExists()
        compose.onNodeWithText("Only this once", substring = true).assertExists()
        // Unless its index can't be kept, as when there's no room for it.
        opening = opening.copy(keeping = false)
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Reading the guide through… 42%").assertExists()
        compose.onNodeWithText("Only this once", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun `a guide that can't be opened says why, as a guide, under its title`() {
        var why by mutableStateOf(OpenFailure.TooBig)
        compose.setContent {
            KendaiTheme {
                GuideScreen(
                    state = GuideUiState.Failed(why, "Too Many Lines"),
                    actions = NO_ACTIONS,
                    leaving = false,
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Too Many Lines").assertExists()
        compose.onNodeWithText("This guide is too big to open").assertExists()
        compose
            .onNodeWithText(
                "Too Many Lines is too big for kendai to keep track of on this device: a guide " +
                    "has to be under 2 GB, with no more lines than this device's memory allows."
            )
            .assertExists()
        for ((failure, title) in GUIDE_FAILURES) {
            why = failure
            compose.onNodeWithText(title).assertExists()
            // The bar, and what it says.
            compose.onAllNodesWithText("Too Many Lines", substring = true).assertCountEquals(2)
            compose.onNodeWithText("EPUB", substring = true).assertDoesNotExist()
        }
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

    /**
     * Two fingers spread apart across [focus], the middle of the node unless it's elsewhere,
     * zooming in on it [by] that much, threefold unless it's another, over [millis].
     */
    private fun TouchInjectionScope.spread(
        focus: Offset = center,
        by: Int = SPREAD,
        millis: Long = PINCH_MILLIS,
    ) {
        val from = Offset(SPREAD_FROM, 0f)
        val to = from * by.toFloat()
        pinch(
            start0 = focus - from,
            end0 = focus - to,
            start1 = focus + from,
            end1 = focus + to,
            durationMillis = millis,
        )
    }

    /** Two fingers drawn together across the middle of the node, as if to zoom out threefold. */
    private fun TouchInjectionScope.squeeze() {
        val from = Offset(SPREAD_FROM * SPREAD, 0f)
        val to = Offset(SPREAD_FROM, 0f)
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

        /** How long a pinch takes, and a slow one, of over a hundred steps. */
        const val PINCH_MILLIS = 400L
        const val SLOW_PINCH_MILLIS = 2_000L

        /** How far across a line a pinch zooms in on it, towards the left. */
        const val NEAR_LEFT = 0.15f

        /** How near a slow pinch zooms to a quick one, as a share of how wide that makes a line. */
        const val PINCH_TOLERANCE = 0.01f

        /** A hair, in pixels, that each finger moves, zooming in by less than counts. */
        const val HAIR = 0.12f

        /** The size of type in sp a guide was left zoomed to, and how many columns across. */
        const val ZOOMED_SIZE = 18f
        const val PANNED_COLUMNS = 30f

        /** The room at the guide's left, zoomed in: 16 dp, in pixels on this screen. */
        const val GUTTER = 16f

        /** The words of the bookmark at the Starfall walkthrough's first line, as it lists them. */
        const val BOOKMARKED = "COMPLETE WALKTHROUGH Version 1.4"

        /** How many screens are read on, and how narrow the window is made after. */
        const val TURNS = 5
        val NARROWER = 280.dp

        /** What a guide that can't be opened says, other than that it's too big. */
        val GUIDE_FAILURES =
            listOf(
                OpenFailure.Missing to "This guide isn't where it was",
                OpenFailure.NotYet to "Kendai can't open this guide yet",
                OpenFailure.Damaged to "Kendai can't read this guide",
            )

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
        val WIDE_LINE = wideRow(1)

        /** Row [row] of a guide of lines 80 letters wide. */
        fun wideRow(row: Int): String = "Row ${row.toString().padStart(2, '0')} " + ".".repeat(73)

        /**
         * The line of [WRAPPING_GUIDE] of 13-letter words, which wraps every five of them zoomed
         * in, with a needle 308 letters in.
         */
        const val WRAPPING_AT = 30
        val WRAPPING_LINE = "abcdefghijklm ".repeat(22) + "needle " + "abcdefghijklm ".repeat(10)

        /** A guide of lines 80 letters wide, but for one that wraps. */
        val WRAPPING_GUIDE =
            (0 until WRAPPING_AT * 2).joinToString("\n") { line ->
                if (line == WRAPPING_AT) WRAPPING_LINE else wideRow(line)
            }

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

        /** A line of a table of numbers, with no letters in it to say which way it runs. */
        const val NUMBERS_LINE = "1  |  20  |  300"

        /** A guide whose lines are 80 letters wide. */
        val WIDE_GUIDE =
            (1..20).joinToString(
                "\n",
                prefix = "$SHORT_LINE\n$NUMBERS_LINE\n",
                transform = ::wideRow,
            )

        /** The line of [LONG_LINE_GUIDE] that's long, with a needle at its very end. */
        const val LONG_AT = 50
        val LONG_LINE_TEXT = "hay ".repeat(698) + "needle"

        /** A guide of lines 40 letters wide, but for one that wraps onto seventy rows. */
        val LONG_LINE_GUIDE =
            (0 until LONG_AT * 2).joinToString("\n") { line ->
                if (line == LONG_AT) LONG_LINE_TEXT
                else "Line $line is short, and plain.".padEnd(40)
            }

        /**
         * [PANNED_GUIDE]'s first line, of dots, where its two sections start, and its line with a
         * needle in it.
         */
        const val TOP_ROW = 0
        const val CELLAR = 2
        const val TOWER = 40
        const val PANNED_AT = 60

        /** Line [line] of [PANNED_GUIDE], 100 letters wide, with a needle sixty letters in. */
        fun panned(line: Int): String {
            val words = if (line == PANNED_AT) "needle" else "......"
            return ("Row ${line.toString().padStart(2, '0')} " + ".".repeat(53) + words).padEnd(
                100,
                '.',
            )
        }

        /** A guide of two sections, whose lines are 100 letters wide. */
        val PANNED_GUIDE =
            (0 until PANNED_AT + 10).joinToString("\n") { line ->
                when (line) {
                    CELLAR -> "THE CELLAR"
                    TOWER -> "THE TOWER"
                    CELLAR + 1,
                    TOWER + 1 -> "========="
                    else -> panned(line)
                }
            }
    }
}

/**
 * What the guide reader's screen asks [reader] for, as the route connects them, and each place it
 * says it's at to [onMove] as well.
 */
private fun actionsOf(reader: GuideViewModel, onMove: (GuidePlace) -> Unit = {}) =
    GuideActions(
        onMove = { place, shown ->
            onMove(place)
            reader.onMove(place, shown)
        },
        bookmark = reader::bookmark,
        bookmarks =
            BookmarkActions(rename = reader.bookmarks::rename, remove = reader.bookmarks::remove),
        jumped = reader::jumped,
        back = reader::back,
        search = SearchActions(find = reader.search::start, stop = reader.search::stop),
        toggleNight = reader::toggleNight,
    )
