package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Text is measured as a phone measures it, so the guide is laid out in rows.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GuideScreenTest : GuideScreenTesting() {
    /** Which way the first paragraph of [text] is set, or of the text it's [part] of. */
    private fun directionOf(text: String, part: Boolean = false): ResolvedTextDirection =
        laidOut(text, part).getParagraphDirection(0)

    /**
     * Which way [text], or the text it's [part] of, runs as the screen sets it: laid out again from
     * what the screen laid it out from, as TalkBack's layout of plain text, unlike the screen's,
     * doesn't follow the app's direction.
     */
    private fun runOf(text: String, part: Boolean = false): ResolvedTextDirection {
        val input = laidOut(text, part).layoutInput
        val measurer =
            TextMeasurer(
                input.fontFamilyResolver,
                LocaleList(Locale.getDefault().toLanguageTag()),
                input.density,
                input.layoutDirection,
            )
        return measurer.measure(input.text, input.style).getParagraphDirection(0)
    }

    /** How [text] is laid out, or the text it's [part] of, the first if there's more than one. */
    private fun laidOut(text: String, part: Boolean): TextLayoutResult =
        layoutOf(
            compose
                .onAllNodesWithText(text, substring = part, useUnmergedTree = true)[0]
                .fetchSemanticsNode()
        )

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
    fun `a guide marked finished offers to start again, as a jump Back returns from`() {
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")
        runBlocking {
            app.container.places.keep("guide", GuidePlace(line = archive).toLocator(total))
            app.container.states.mark(listOf("guide"), ReadingStatus.Finished)
        }
        open()

        compose.waitForText("Start again")
        compose.onNodeWithText("Start again").performClick()

        compose.waitForText("Line 1 of $total")
        compose.onNodeWithText("Back to WLK03 · line ${archive + 1}").performClick()
        compose.waitForText("WLK03 · line ${archive + 1} of $total")
    }

    @Test
    fun `a sliver of the line at the top isn't the line the bar says the screen is on`() {
        runBlocking {
            app.container.places.keep(
                "guide",
                GuidePlace(line = SLIVER_LINE, down = SLIVER).toLocator(total),
            )
        }

        open()
        compose.waitForIdle()

        // The line is a row tall, a tenth of which is on the screen.
        assertEquals(SLIVER_LINE + 2, topLine(total))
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

    @Test
    fun `a line whose first strong letter runs right to left is set against the guide's right edge`() {
        open(RIGHT_TO_LEFT_GUIDE)
        val full = across(FULL_LINE)
        val column = (full.endInclusive - full.start) / FULL_LINE.length

        // Hebrew, and Hebrew after a number, end where the guide's widest lines end.
        assertEquals(full.endInclusive, across(HEBREW_LINE).endInclusive, column)
        assertEquals(full.endInclusive, across(NUMBERED_HEBREW).endInclusive, column)
        // English, and English before Hebrew, start where those lines start.
        assertEquals(full.start, across(ENGLISH_LINE).start, column)
        assertEquals(full.start, across(ENGLISH_THEN_HEBREW).start, column)
        // A table's rows, Hebrew and all, run left to right from there, as its borders do, and a
        // rule with a title in it; but not a heading between short rules, nor words with a bar.
        assertEquals(full.start, firstAt(TABLE_ROW), column)
        assertEquals(full.start, firstAt(RULED_ROW), column)
        assertEquals(full.start, firstAt(TITLED_RULE), column)
        assertEquals(full.endInclusive, across(HEADING).endInclusive, column)
        assertEquals(full.endInclusive, across(BARRED_HEBREW).endInclusive, column)
    }

    /** Where the first letter of [text], a line of the guide, starts across the screen. */
    private fun firstAt(text: String): Float {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        return node.positionInRoot.x + layoutOf(node).getBoundingBox(0).left
    }

    @Test
    fun `a wide letter takes two columns, so a guide's tables line up`() {
        open(WIDE_LETTERS_GUIDE)

        // Four wide letters, and eight of the font's own, before a bar each: the bars line up.
        assertEquals(barOf(NARROW_ROW), barOf(WIDE_ROW), 1.5f)
    }

    /** Where the bar in [text], a line of the guide, is drawn across the screen. */
    private fun barOf(text: String): Float {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        return node.positionInRoot.x + layoutOf(node).getBoundingBox(text.indexOf('|')).left
    }

    /** Where the letters of [text], a line of the guide, start and end across the screen. */
    private fun across(text: String): ClosedFloatingPointRange<Float> {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        val layout = layoutOf(node)
        val boxes = text.indices.map(layout::getBoundingBox)
        val x = node.positionInRoot.x
        return x + boxes.minOf { it.left }..x + boxes.maxOf { it.right }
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

        // As their words do, whichever way the app runs.
        assertEquals(ResolvedTextDirection.Ltr, runOf("The Sunken Archive"))
        compose.onNodeWithText("Bookmarks").performClick()
        compose.waitUntil {
            compose
                .onAllNodesWithText(BOOKMARKED, substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertEquals(ResolvedTextDirection.Ltr, runOf(BOOKMARKED, part = true))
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
        const val ENGLISH_LINE = "Hello there"

        /** "Shalom olam", in Hebrew, which runs right to left. */
        const val HEBREW_LINE = "\u05E9\u05DC\u05D5\u05DD \u05E2\u05D5\u05DC\u05DD"

        /** A number, which runs either way, and then "boker tov", in Hebrew. */
        const val NUMBERED_HEBREW = "1. \u05D1\u05D5\u05E7\u05E8 \u05D8\u05D5\u05D1"

        /** English, and then "the cave", in Hebrew. */
        const val ENGLISH_THEN_HEBREW = "Go to \u05D4\u05DE\u05E2\u05E8\u05D4"

        /** Four wide letters, Chinese for "Chinese characters" twice, before a bar. */
        const val WIDE_ROW = "\u6F22\u5B57\u6F22\u5B57| Kanji"

        /** Eight letters, as many columns as [WIDE_ROW]'s, before a bar. */
        const val NARROW_ROW = "abcdefgh| Latin"

        /** A guide of English lines 40 letters wide, after [WIDE_ROW] and [NARROW_ROW]. */
        val WIDE_LETTERS_GUIDE =
            (listOf(WIDE_ROW, NARROW_ROW) + List(30) { "Line ${it + 1} ".padEnd(40, '.') })
                .joinToString("\n")

        /** A table's row drawn in boxes, of "shalom", in Hebrew, and a number. */
        const val TABLE_ROW = "│ \u05E9\u05DC\u05D5\u05DD │ 12 │"

        /** A table's row ruled in ASCII, of "boker", in Hebrew, and a number. */
        const val RULED_ROW = "| \u05D1\u05D5\u05E7\u05E8 | 34 |"

        /** A rule with "shem", in Hebrew, in it. */
        const val TITLED_RULE = "===== \u05E9\u05DD ====="

        /** "Sof", in Hebrew, between short rules, as a heading. */
        const val HEADING = "*** \u05E1\u05D5\u05E3 ***"

        /** "Shalom" and "olam", in Hebrew, with a bar between them. */
        const val BARRED_HEBREW = "\u05E9\u05DC\u05D5\u05DD | \u05E2\u05D5\u05DC\u05DD"

        /** One of [RIGHT_TO_LEFT_GUIDE]'s widest lines, which set its width. */
        val FULL_LINE = "Line 1 ".padEnd(40, '.')

        /**
         * A guide of English lines 40 letters wide, after lines in English and Hebrew and a
         * table's.
         */
        val RIGHT_TO_LEFT_GUIDE =
            (listOf(
                    ENGLISH_LINE,
                    HEBREW_LINE,
                    NUMBERED_HEBREW,
                    ENGLISH_THEN_HEBREW,
                    TABLE_ROW,
                    RULED_ROW,
                    TITLED_RULE,
                    HEADING,
                    BARRED_HEBREW,
                ) + List(30) { "Line ${it + 1} ".padEnd(40, '.') })
                .joinToString("\n")

        /** A moment, after which a guide being read through says how far it's got. */
        const val SOON = 400L

        /** How long a slow pinch takes, of over a hundred steps. */
        const val SLOW_PINCH_MILLIS = 2_000L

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
                OpenFailure.NoSpace to "There's no room to open this guide",
                OpenFailure.Damaged to "Kendai can't read this guide",
            )

        /** What a screen that's only shown asks for: nothing. */
        val NO_ACTIONS =
            GuideActions(
                onMove = { _, _ -> },
                bookmark = {},
                bookmarks = BookmarkActions(rename = { _, _ -> }, remove = {}),
                jumped = { _, _, _ -> },
                back = { null },
                search = SearchActions(find = {}, stop = {}),
                toggleNight = {},
                readAloud =
                    ReadAloudActions(
                        start = {},
                        stop = {},
                        playOrPause = {},
                        previous = {},
                        next = {},
                        setSpeed = {},
                        sleepIn = {},
                        choose = {},
                        sample = {},
                        stopSample = {},
                        refreshVoices = {},
                        hold = {},
                        from = {},
                    ),
            )

        const val CODE_MIDDLE = 5.5f
        const val SHORT_SWIPE = 40f
        const val SHORT_LINE = "A short line."

        /** A line 80 letters wide, as wide as the lines of [WIDE_GUIDE]. */
        val WIDE_LINE = wideRow(1)

        /** A line of a table of numbers, with no letters in it to say which way it runs. */
        const val NUMBERS_LINE = "1  |  20  |  300"

        /** A guide whose lines are 80 letters wide. */
        val WIDE_GUIDE =
            (1..20).joinToString(
                "\n",
                prefix = "$SHORT_LINE\n$NUMBERS_LINE\n",
                transform = ::wideRow,
            )

        /** The line at the top of the Starfall walkthrough as it opens, a tenth of it showing. */
        const val SLIVER_LINE = 4
        const val SLIVER = 0.9f
    }
}
