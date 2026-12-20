package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.speech.GuideSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Text is measured as a phone measures it, so the guide is laid out in rows.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GuideReadAloudScreenTest : GuideScreenTesting() {
    /** Where the screen said it was, in order. */
    private val moves = mutableListOf<GuidePlace>()

    /** The sentence the voice reads, as the reader says it moved there. */
    private var voice by mutableStateOf<GuideVoice?>(null)

    /** [guide] open, read aloud, the voice reading [voice]. */
    private fun openAloud(
        guide: String = SAID_GUIDE,
        restoration: StateRestorationTester? = null,
    ): GuideViewModel =
        open(
            guide,
            onMove = { moves += it },
            restoration = restoration,
            shown = { it.copy(readAloud = ReadAloudUi.On(SPEECH), voice = voice) },
        )

    private val GuideViewModel.readAloud: ReadAloudUi?
        get() = (state.value as GuideUiState.Reading).readAloud

    /** Taps the middle of the guide, which brings the page bar. */
    private fun showBar() {
        compose.onRoot().performTouchInput { click(center) }
        compose.waitForIdle()
    }

    /** Turns a screen on, or back, with a tap at that side of it. */
    private fun turn(forward: Boolean) {
        compose.onRoot().performTouchInput {
            click(Offset(if (forward) width - 1f else 1f, centerY))
        }
        compose.waitForIdle()
    }

    /** Searches [SAID_GUIDE] for the name of line [line], and goes to the find. */
    private fun goToFind(line: Int) {
        search(saidLine(line).take(LINE_NAME), line)
        compose.onNodeWithText("line ${line + 1}").performClick()
        compose.waitForIdle()
    }

    /** Where [words] are on the screen, in the line of the guide that's [text]. */
    private fun boxOf(text: String, words: String): Rect {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        return layoutOf(node).getBoundingBox(text.indexOf(words)).translate(node.positionInRoot)
    }

    @Test
    fun `the page bar starts reading the guide aloud, going as it starts, and stops it`() {
        val reader = open()
        showBar()

        compose.onNodeWithContentDescription("Read aloud").performClick()

        // The guide shows, to be read from the top of the screen once a voice has started.
        compose.onNodeWithContentDescription("Read aloud").assertDoesNotExist()
        assertEquals(ReadAloudUi.Starting, reader.readAloud)
        showBar()
        compose.onNodeWithContentDescription("Read aloud").performClick()
        compose.waitForIdle()
        assertNull(reader.readAloud)
    }

    @Test
    fun `a guide read aloud has its controls under it, in place of the strip`() {
        val reader = openAloud()

        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
        val percent = (reader.state.value as GuideUiState.Reading).percent
        compose.onNodeWithText("$percent%").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp")
    fun `on a phone on its side, the read-aloud bar is one row, keeping most of the guide in sight`() {
        openAloud()

        val sleep = compose.onNodeWithContentDescription("Sleep timer").getBoundsInRoot()
        val pause = compose.onNodeWithContentDescription("Pause").getBoundsInRoot()
        assertEquals((sleep.top + sleep.bottom).value / 2, (pause.top + pause.bottom).value / 2, 1f)
        val height = compose.onRoot().getBoundsInRoot().bottom
        // The bar starts 8 dp above its buttons.
        assertTrue(
            "The buttons start at ${pause.top} of $height",
            height - (pause.top - 8.dp) <= height / 4,
        )
    }

    @Test
    fun `the sentence read aloud is marked, as words found are`() {
        voice = GuideVoice(GuideSentence(line = 3, column = 9, endLine = 3, endColumn = 23), 1)

        openAloud()

        val text =
            compose
                .onNodeWithText(saidLine(3))
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
        val marked = text.spanStyles.filter { it.item.background.isSpecified }
        assertEquals(listOf(9 until 23), marked.map { it.start until it.end })
    }

    @Test
    fun `the guide follows each of the voice's moves once, and not again as the screen is made anew`() {
        val restoration = StateRestorationTester(compose)
        openAloud(restoration = restoration)

        voice = GuideVoice(saidSentence(FAR), move = 1)
        compose.waitForIdle()
        assertEquals(FAR, moves.last().line)

        // The reader turns back a screen while the voice reads on.
        turn(forward = false)
        val turned = moves.last().line
        assertTrue(turned < FAR)
        // As when the phone turns.
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(turned, moves.last().line)

        // The voice moves on twice while kendai is out of sight, and the guide goes where it is.
        voice = GuideVoice(saidSentence(NEAR), move = 3)
        compose.waitForIdle()
        assertEquals(NEAR, moves.last().line)
    }

    @Test
    fun `a move cut short as the screen was made anew isn't followed again`() {
        val restoration = StateRestorationTester(compose)
        openAloud(restoration = restoration)
        val before = moves.last()

        // The voice moves on while a finger is on the guide, so following it waits, and the phone
        // turns meanwhile, which cuts it short.
        compose.onRoot().performTouchInput { down(center) }
        voice = GuideVoice(saidSentence(NEAR), move = 1)
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        // The guide stays where it was.
        assertEquals(before.line, moves.last().line)
    }

    @Test
    fun `the guide follows the voice once the reader has let go of it`() {
        openAloud()

        // The voice moves on while the reader drags the guide, which follows it once let go.
        compose.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, -DRAG))
        }
        voice = GuideVoice(saidSentence(FAR), move = 1)
        compose.waitForIdle()
        assertTrue(moves.last().line < FAR)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(FAR, moves.last().line)

        // The same while it's pinched.
        compose.onRoot().performTouchInput {
            down(0, center - Offset(PINCH, 0f))
            down(1, center + Offset(PINCH, 0f))
            moveBy(1, Offset(PINCH, 0f))
        }
        voice = GuideVoice(saidSentence(NEAR), move = 2)
        compose.waitForIdle()
        assertTrue(moves.last().line > NEAR)
        compose.onRoot().performTouchInput {
            up(1)
            up(0)
        }
        compose.waitForIdle()
        assertEquals(NEAR, moves.last().line)
    }

    @Test
    fun `a sentence all on the screen isn't followed, and one running off its foot comes to the top`() {
        openAloud()

        voice = GuideVoice(saidSentence(ON_SCREEN), move = 1)
        compose.waitForIdle()
        assertEquals(0, moves.last().line)

        voice = GuideVoice(GuideSentence(ON_SCREEN, 0, FAR, SAID_LINE.length), move = 2)
        compose.waitForIdle()
        assertEquals(ON_SCREEN, moves.last().line)
    }

    @Test
    @Config(qualifiers = "w360dp-h440dp")
    fun `in a short window, a sentence under the way back comes to the top, clear of it`() {
        openAloud()
        goToFind(NEAR)
        val way = compose.onNodeWithText("Back to line 1").fetchSemanticsNode().boundsInRoot
        val top = moves.last().line

        // A line the way back floats over, all on the screen but for it.
        val under =
            (top..top + SCREEN_LINES).first { line ->
                val row = compose.onAllNodesWithText(saidLine(line)).fetchSemanticsNodes()
                row.singleOrNull()?.boundsInRoot?.center?.y?.let { it in way.top..way.bottom } ==
                    true
            }
        voice = GuideVoice(saidSentence(under), move = 1)
        compose.waitForIdle()

        assertEquals(under, moves.last().line)
    }

    @Test
    fun `zoomed in, the guide keeps its zoom, and pans to where the sentence starts`() {
        openAloud(WIDE_GUIDE)
        compose.onRoot().performTouchInput { spread(Offset(width * NEAR_LEFT, centerY)) }
        compose.waitForIdle()
        val zoomed = moves.last().size
        val screen = compose.onRoot().fetchSemanticsNode().size.width

        voice = GuideVoice(GuideSentence(FAR, EAST, FAR, LONG_ROW), move = 1)
        compose.waitForIdle()

        assertEquals(FAR, moves.last().line)
        assertEquals(zoomed, moves.last().size)
        val words = boxOf(wideLine(FAR), GO_EAST)
        assertTrue(words.left > 0f && words.right < screen)
    }

    @Test
    fun `zoomed in, a sentence in words that run right to left is panned to from its right`() {
        openAloud(HEBREW_GUIDE)
        compose.onRoot().performTouchInput { spread(Offset(width * NEAR_LEFT, centerY)) }
        compose.waitForIdle()
        val screen = compose.onRoot().fetchSemanticsNode().size.width

        voice = GuideVoice(GuideSentence(FAR, 0, FAR, HEBREW.length), move = 1)
        compose.waitForIdle()

        // Its first word is drawn at its right, and the words after it to its left, so they're on
        // the screen too, rather than only its first word, at the left margin.
        assertTrue(boxOf(HEBREW, HEBREW_FIRST).right < screen)
        assertTrue(boxOf(HEBREW, HEBREW_THIRD).left > 0f)
    }

    @Test
    fun `a find on the screen picked from the search says so as it lands, for read-aloud`() {
        val jumps = mutableListOf<Jump>()
        open(SAID_GUIDE, onJump = { to, found, line -> jumps += Jump(to, found, line) })

        goToFind(ON_SCREEN)

        // Read-aloud reads on from it, the line it's on, rather than the one the screen's top
        // lands on, above it.
        val jump = jumps.single()
        assertEquals(ON_SCREEN, jump.found?.line)
        assertEquals(ON_SCREEN, jump.line)
        assertTrue(jump.to.line < ON_SCREEN)
    }

    @Test
    fun `a find off the screen picked from the search says so as it jumps, for read-aloud`() {
        val jumps = mutableListOf<Jump>()
        open(SAID_GUIDE, onJump = { to, found, line -> jumps += Jump(to, found, line) })

        goToFind(FAR)

        val jump = jumps.single()
        assertEquals(FAR, jump.found?.line)
        assertEquals(FAR, jump.line)
        assertTrue(jump.to.line < FAR)
    }

    /** A jump the screen made [to] a place, to words [found] or none, read aloud from [line]. */
    private data class Jump(val to: GuidePlace, val found: GuideFound?, val line: Int)

    @Test
    fun `made anew after Android stopped kendai, the guide goes where it opened again`() {
        val restoration = StateRestorationTester(compose)
        var reopened by mutableStateOf<GuidePlace?>(null)
        open(
            SAID_GUIDE,
            onMove = { moves += it },
            restoration = restoration,
            shown = { state ->
                reopened?.let { state.copy(start = it, opened = state.opened + 1) } ?: state
            },
        )

        // The guide opens again where the voice read on to while kendai was out of sight.
        reopened = GuidePlace(line = FAR)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertEquals(FAR, moves.last().line)
    }

    @Test
    fun `a guide that can't be read aloud says why`() {
        open(
            SAID_GUIDE,
            shown = {
                it.copy(readAloud = ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead))
            },
        )

        compose.onNodeWithText("Nothing to read aloud").assertIsDisplayed()
        compose
            .onNodeWithText(
                "There are no words from the top of the screen to the end of the guide."
            )
            .assertIsDisplayed()
    }

    private companion object {
        const val LINES = 300

        /** Lines of [SAID_GUIDE]: one on the screen as it opens, and ones off it. */
        const val ON_SCREEN = 5
        const val NEAR = 40
        const val FAR = 200

        /** More lines of [SAID_GUIDE] than a screen shows. */
        const val SCREEN_LINES = 40

        const val DRAG = 200f
        const val PINCH = 100f

        /** How long the name of a line of [SAID_GUIDE] is, as "Line 005". */
        const val LINE_NAME = 8

        /** How a line of [SAID_GUIDE] reads, after its name. */
        const val SAID_LINE = "Line 000 is read aloud."

        /** Line [line] of [SAID_GUIDE], a sentence a row wide. */
        fun saidLine(line: Int): String = "Line ${line.toString().padStart(3, '0')} is read aloud."

        /** Line [line] of [SAID_GUIDE] read aloud, whole. */
        fun saidSentence(line: Int) = GuideSentence(line, 0, line, SAID_LINE.length)

        /** A guide of sentences, each a line. */
        val SAID_GUIDE = (0 until LINES).joinToString("\n", transform = ::saidLine)

        /** The words at the end of each line of [WIDE_GUIDE], and where they start. */
        const val GO_EAST = "Go east."
        const val EAST = 92
        const val LONG_ROW = 100

        /** Line [line] of [WIDE_GUIDE], 100 letters wide, with words at the end. */
        fun wideLine(line: Int): String =
            "Row ${line.toString().padStart(3, '0')} ".padEnd(EAST - 1, '.') + " $GO_EAST"

        /** A guide of lines 100 letters wide, which zoomed in is far wider than the screen. */
        val WIDE_GUIDE = (0 until LINES).joinToString("\n", transform = ::wideLine)

        /** Words in Hebrew, which run right to left, of three of its letters each. */
        const val HEBREW_FIRST = "אבג"
        const val HEBREW_THIRD = "זיכ"
        const val HEBREW_WORDS = "$HEBREW_FIRST דהו $HEBREW_THIRD לנס " + "עפצ קרש תאב"

        /**
         * A sentence in Hebrew, wider than the screen zoomed in, so its start, which is at its
         * right, is off the screen while the guide's left is on it.
         */
        const val HEBREW = "$HEBREW_WORDS $HEBREW_WORDS."

        /** [WIDE_GUIDE], with a line in Hebrew. */
        val HEBREW_GUIDE =
            (0 until LINES).joinToString("\n") { line ->
                if (line == FAR) HEBREW else wideLine(line)
            }

        val SPEECH =
            SpeechState(
                playing = true,
                sentence = Locator(checkNotNull(Url("part-1.xhtml")), MediaType.XHTML),
                voice = VoiceChoice("en-x-test-local", Locale.US, number = 1),
                speed = 1.0,
                minutesLeft = null,
                voices = listOf(VoiceChoice("en-x-test-local", Locale.US, number = 1)),
                language = Locale.US,
                failed = false,
                skips = 0,
            )
    }
}
