package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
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
class GuideFindsTest : GuideScreenTesting() {
    /** Searches the guide for [words], and goes to the find on line [line], counting from 0. */
    private fun goToFind(words: String, line: Int) {
        search(words, line)
        compose.onNodeWithText("line ${line + 1}").performClick()
        compose.waitForText("Back to line 1")
    }

    /** Turns a screen on, or back, with a tap at that side of it. */
    private fun turn(forward: Boolean) {
        compose.onRoot().performTouchInput {
            click(Offset(if (forward) width - 1f else 1f, centerY))
        }
        compose.waitForIdle()
    }

    /**
     * The line of [SHORT_GUIDE] on the screen whose top is nearest over a third of the way down the
     * guide, where a find's row comes: a find on it comes less than a row up.
     */
    private fun lineOverAThird(): Int {
        val guide =
            compose
                .onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                .fetchSemanticsNode()
        val third = guide.positionInRoot.y + guide.size.height / 3
        return (0 until SHORT_LINES).last { line ->
            compose.onAllNodesWithText(shortLine(line)).fetchSemanticsNodes().any {
                it.positionInRoot.y <= third
            }
        }
    }

    /** Where [words] are on the screen, in the line of the guide that's [text]. */
    private fun boxOf(text: String, words: String): Rect {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        return layoutOf(node).getBoundingBox(text.indexOf(words)).translate(node.positionInRoot)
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
    @Config(qualifiers = "w360dp-h400dp")
    fun `a find tapped again where it already is goes nowhere, and Back still goes back first`() {
        open(LONG_LINE_GUIDE)
        goToFind("needle", LONG_AT)

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("line ${LONG_AT + 1}").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Back to line 1").performClick()
        compose.waitForText("Line 1 of ${LONG_AT * 2}")
    }

    @Test
    fun `a find already about a third of the way down goes nowhere, if only just off the line`() {
        open(SHORT_GUIDE)
        // A screen on, the top of the screen is at the top of a line.
        turn(forward = true)
        val line = lineOverAThird()

        search("Line $line is", line)
        compose.onNodeWithText("line ${line + 1}").performClick()
        compose.waitForIdle()

        // It came less than a row up, into the line before, which isn't going anywhere.
        compose.onAllNodesWithText("Back to", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a find on the line at the top, which brings it down the screen, can be gone back from`() {
        open()
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")
        compose.onNodeWithContentDescription("Sections").performClick()
        compose.onNodeWithText("The Sunken Archive").performClick()
        compose.waitForText("WLK03 · line ${archive + 1} of $total")

        search("sunken archive", archive)
        compose.onNodeWithText("line ${archive + 1}").performClick()

        // Back to the section, where the find was tapped, rather than to the first line.
        val back = "Back to WLK03 · line ${archive + 1}"
        compose.waitForText(back)
        compose.onNodeWithText(back).performClick()
        compose.waitForText("WLK03 · line ${archive + 1} of $total")
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp")
    fun `a find after letters with marks over them, which take no room, still comes onto the screen`() {
        open(MARKED_GUIDE)

        goToFind("needle", MARKED_AT)

        val needle = boxOf(MARKED_LINE, "needle")
        val window = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue(needle.top > 0f && needle.bottom < window * 2 / 3f)
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp")
    fun `a find on a line not read yet comes a third of the way down once it's read`() {
        open(UNREAD_GUIDE)

        goToFind("straw", UNREAD_AT)
        // The line is read from the file as it comes onto the screen, and the words land once it's
        // set with its text.
        compose.waitUntil(OPENING_MILLIS) {
            compose.onAllNodesWithText(UNREAD_LINE).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        val straw = boxOf(UNREAD_LINE, "straw")
        val window = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue(straw.top > 0f && straw.bottom < window * 2 / 3f)
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp")
    fun `a find on a line not read yet doesn't pull the screen to it once the reader has moved on`() {
        val gate = Gate()
        open(UNREAD_GUIDE, guides = Guides(File(app.root, "Held guides"), io = gate))
        search("needle", UNREAD_AT)
        // Its line isn't read until the reader has turned a screen on.
        gate.shut()
        compose.onNodeWithText("line ${UNREAD_AT + 1}").performClick()
        compose.waitForText("Back to line 1")
        turn(forward = true)
        gate.open()
        compose.waitUntil(timeoutMillis = OPENING_MILLIS) {
            compose
                .onAllNodesWithText("is short, and plain.", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Back onto the foot of the line, which is long, as it's been read.
        turn(forward = false)

        // The needle, at the start of the line, is still far above the screen.
        assertTrue(boxOf(UNREAD_LINE, "needle").bottom < 0f)
    }

    @Test
    fun `zoomed in, a find in Hebrew amid English pans to where its letters are drawn`() {
        open(HEBREW_GUIDE)
        compose.onNodeWithText(panned(TOP_ROW)).performTouchInput {
            spread(Offset(width * NEAR_LEFT, centerY))
        }
        val screen = compose.onRoot().fetchSemanticsNode().size.width

        goToFind(IN_HEBREW, PANNED_AT)

        // Right to left, the first of its words, which is found, is drawn the furthest right.
        val needle = boxOf(HEBREW_LINE, IN_HEBREW)
        assertTrue(needle.left > screen / 6f && needle.right < screen * 2 / 3f)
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

    private companion object {
        /** More rows than a find's line and the next take unless they wrap. */
        const val SNIPPET_ROWS = 4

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

        /** The line of [LONG_LINE_GUIDE] that's long, with a needle at its very end. */
        const val LONG_AT = 50
        val LONG_LINE_TEXT = "hay ".repeat(698) + "needle"

        /** A guide of lines 40 letters wide, but for one that wraps onto seventy rows. */
        val LONG_LINE_GUIDE =
            (0 until LONG_AT * 2).joinToString("\n") { line ->
                if (line == LONG_AT) LONG_LINE_TEXT else shortLine(line)
            }

        /** Line [line] of a guide of lines 40 letters wide. */
        fun shortLine(line: Int): String = "Line $line is short, and plain.".padEnd(40)

        /** A guide of [SHORT_LINES] lines 40 letters wide. */
        const val SHORT_LINES = 100
        val SHORT_GUIDE = (0 until SHORT_LINES).joinToString("\n", transform = ::shortLine)

        /**
         * The line of [MARKED_GUIDE] of letters each with an accent written after it, as a mark
         * that takes no room, so it wraps onto half as many rows as its length says, and then a
         * needle.
         */
        const val MARKED_AT = 50
        val MARKED_LINE = "e\u0301".repeat(600) + " needle"
        val MARKED_GUIDE =
            (0 until MARKED_AT * 2).joinToString("\n") { line ->
                if (line == MARKED_AT) MARKED_LINE else shortLine(line)
            }

        /**
         * The line of [UNREAD_GUIDE] that's long, past the lines read as it opens, with a needle at
         * its start and straw at its end.
         */
        const val UNREAD_AT = 600
        val UNREAD_LINE = "needle " + "hay ".repeat(698) + "straw"
        val UNREAD_GUIDE =
            (0 until 900).joinToString("\n") { line ->
                if (line == UNREAD_AT) UNREAD_LINE else shortLine(line)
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

        /** A needle, in Hebrew. */
        const val IN_HEBREW = "\u05DE\u05D7\u05D8"

        /** Words in Hebrew, of three of its letters each, none of them the needle. */
        const val HEBREW_WORDS =
            "\u05D0\u05D1\u05D2 \u05D3\u05D4\u05D5 \u05D6\u05D9\u05DB \u05DC\u05E0\u05E1 " +
                "\u05E2\u05E4\u05E6 \u05E7\u05E8\u05E9 \u05EA\u05D0\u05D1"

        /**
         * [PANNED_GUIDE]'s line with a needle in it, in Hebrew, the first of words in Hebrew
         * halfway along it, which run right to left, so it's drawn at their right.
         */
        val HEBREW_LINE =
            ("Row 60 " + ".".repeat(30) + " $IN_HEBREW " + HEBREW_WORDS + " ").padEnd(100, '.')

        /** [PANNED_GUIDE], with its needle in Hebrew. */
        val HEBREW_GUIDE =
            PANNED_GUIDE.lines()
                .mapIndexed { line, text -> if (line == PANNED_AT) HEBREW_LINE else text }
                .joinToString("\n")
    }
}

/**
 * Runs what's sent to it on Android's threads for reading files, but holds it back while it's
 * [shut], until it's [open] again.
 */
private class Gate : CoroutineDispatcher() {
    private val held = mutableListOf<Runnable>()
    private var shut = false

    @Synchronized
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (shut) held += block else Dispatchers.IO.dispatch(context, block)
    }

    @Synchronized
    fun shut() {
        shut = true
    }

    @Synchronized
    fun open() {
        shut = false
        held.forEach { Dispatchers.IO.dispatch(EmptyCoroutineContext, it) }
        held.clear()
    }
}
