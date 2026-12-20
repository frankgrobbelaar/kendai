package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PageSpot
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Locale
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PagesScreenTest : PagesScreenHarness() {
    @Test
    fun `a comic read through first says it's getting ready, and how far it's got`() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = PagesUiState.Opening(PagesKind.Comic, title = "Nemo", listed = 0.4f),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }
        compose.mainClock.advanceTimeBy(GETTING_READY_MILLIS)

        compose.onNodeWithText("Nemo").assertExists()
        compose.onNodeWithText("Getting ready…").assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.4f, 0f..1f))).assertExists()
    }

    @Test
    fun `a comic keeps the screen on while Settings says comics do`() {
        var reading by mutableStateOf(comic(screenOn = true))
        lateinit var screen: View
        compose.setContent {
            screen = LocalView.current
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        assertTrue(screen.keepScreenOn)

        reading = reading.copy(screenOn = false)
        compose.waitForIdle()

        assertFalse(screen.keepScreenOn)
    }

    @Test
    fun `a PDF scrolls as Settings says, but turns pages in e-ink, and a comic always turns them`() {
        val pdf = comic().copy(kind = PagesKind.Pdf)

        assertTrue(pdf.copy(scroll = true).scrolling)
        assertFalse(pdf.copy(scroll = false).scrolling)
        assertFalse(pdf.copy(scroll = true, eink = true).scrolling)
        assertFalse(comic().copy(scroll = true).scrolling)
        assertEquals(Fit.Page, pdf.copy(scroll = false).fit)
    }

    @Test
    fun `a PDF's bar turns its scrolling off and on, but not in e-ink, and a comic has none`() {
        var reading by mutableStateOf(scrollingPdf())
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }

        showBars()
        compose.onNodeWithContentDescription("Scrolling").assertIsOn().performClick()
        reading = reading.copy(scroll = false)
        compose.onNodeWithContentDescription("Scrolling").assertIsOff().performClick()
        assertEquals(listOf(false, true), scrolls)

        reading = reading.copy(eink = true)
        compose.onNodeWithContentDescription("Scrolling").assertDoesNotExist()
        reading = comic()
        compose.onNodeWithContentDescription("Scrolling").assertDoesNotExist()
    }

    @Test
    fun `a PDF's bars start reading it aloud, and stop it`() {
        var reading by mutableStateOf(pdf())
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }

        showBars()
        compose.onNodeWithContentDescription("Read aloud").performClick()
        reading = reading.copy(readAloud = ReadAloudUi.Starting)
        showBars()
        compose.onNodeWithContentDescription("Read aloud").performClick()

        assertEquals(listOf("start", "stop"), readAloud)
    }

    @Test
    fun `starting to read aloud hides the bars, which stay as they are as the screen is made anew`() {
        val restoration = StateRestorationTester(compose)
        var reading by mutableStateOf(pdf())
        restoration.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }

        showBars()
        compose.onNodeWithContentDescription("Read aloud").performClick()
        compose.onNodeWithContentDescription("Contents").assertDoesNotExist()

        reading = reading.copy(readAloud = ReadAloudUi.On(speech))
        showBars()
        // As when the phone turns.
        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithContentDescription("Contents").assertIsDisplayed()
    }

    @Test
    fun `the pages follow each of the voice's moves once, and not again as the screen is made anew`() {
        val restoration = StateRestorationTester(compose)
        var reading by mutableStateOf(pdf(ReadAloudUi.On(speech)))
        restoration.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }

        reading = reading.copy(voice = VoiceAt(PdfSentence(2, 0, emptyList()), move = 1))
        compose.waitForIdle()
        assertEquals(2, moves.last().page)

        // The reader turns back a page while the voice reads on.
        compose.onRoot().performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(1, moves.last().page)
        // As when the phone turns.
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(1, moves.last().page)

        // The voice moves on twice while kendai is out of sight, and the pages go where it is.
        reading = reading.copy(voice = VoiceAt(PdfSentence(0, 3, emptyList()), move = 3))
        compose.waitForIdle()
        assertEquals(0, moves.last().page)
    }

    @Test
    fun `scrolling pages follow the voice once the reader has let go of them`() {
        var reading by mutableStateOf(scrollingPdf(ReadAloudUi.On(speech)))
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        // The voice moves on while the reader drags the pages, and they follow it once let go.
        compose.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, -DRAG))
        }
        reading = reading.copy(voice = VoiceAt(PdfSentence(5, 0, emptyList()), move = 1))
        compose.waitForIdle()
        assertEquals(0, moves.last().page)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(5, moves.last().page)

        // The same while they're pinched.
        compose.onRoot().performTouchInput {
            down(0, center - Offset(PINCH, 0f))
            down(1, center + Offset(PINCH, 0f))
            moveBy(1, Offset(PINCH, 0f))
        }
        reading = reading.copy(voice = VoiceAt(PdfSentence(8, 0, emptyList()), move = 2))
        compose.waitForIdle()
        assertTrue(moves.last().page < 8)
        compose.onRoot().performTouchInput {
            up(1)
            up(0)
        }
        compose.waitForIdle()
        assertEquals(8, moves.last().page)
    }

    @Test
    fun `turned pages follow the voice once the reader has let go of them`() {
        var reading by mutableStateOf(pdf(ReadAloudUi.On(speech)))
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        // The voice moves on while the reader pinches the page, which turns to it once let go.
        compose.onRoot().performTouchInput {
            down(0, center - Offset(PINCH, 0f))
            down(1, center + Offset(PINCH, 0f))
            moveBy(1, Offset(PINCH, 0f))
        }
        reading = reading.copy(voice = VoiceAt(PdfSentence(1, 0, emptyList()), move = 1))
        compose.waitForIdle()
        assertEquals(0, moves.last().page)
        compose.onRoot().performTouchInput {
            up(1)
            up(0)
        }
        compose.waitForIdle()
        assertEquals(1, moves.last().page)

        // The same while it's zoomed in and dragged across.
        compose.onRoot().performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, -DRAG))
        }
        reading = reading.copy(voice = VoiceAt(PdfSentence(2, 0, emptyList()), move = 2))
        compose.waitForIdle()
        assertEquals(1, moves.last().page)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(2, moves.last().page)
    }

    @Test
    fun `turned pages made anew after Android stopped kendai go where the book opened again`() {
        val restoration = StateRestorationTester(compose)
        var reading by mutableStateOf(pdf())
        restoration.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(1, moves.last().page)

        // The pages stay where they were as the phone turns.
        moves.clear()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(listOf(1), moves.map { it.page }.distinct())

        // Android stops kendai in the background while the voice reads on, and opens the book
        // where it was kept as kendai comes back.
        reading = reading.copy(opened = 2, start = PagePlace(page = 2), shown = 2..2)
        moves.clear()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(listOf(2), moves.map { it.page }.distinct())
    }

    @Test
    fun `scrolling pages made anew after Android stopped kendai go where the book opened again`() {
        val restoration = StateRestorationTester(compose)
        var reading by mutableStateOf(scrollingPdf())
        restoration.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        // A tap at the right side scrolls most of a screen down.
        compose.onRoot().performTouchInput { click(Offset(width * RIGHT_SIDE, centerY)) }
        compose.waitForIdle()
        assertEquals(1, moves.last().page)

        moves.clear()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(listOf(1), moves.map { it.page }.distinct())

        reading = reading.copy(opened = 2, start = PagePlace(page = 6, zoom = 2f), shown = 6..6)
        moves.clear()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(listOf(6), moves.map { it.page }.distinct())
        assertEquals(2f, moves.last().zoom)
    }

    @Test
    fun `while a PDF is read aloud, the volume keys set its volume, and its sentence is marked`() {
        val voice = VoiceAt(PdfSentence(page = 0, index = 0, boxes = emptyList()), move = 1)
        val reading = pdf().copy(voice = voice)
        val aloud = pdf(ReadAloudUi.On(speech)).copy(voice = voice)

        assertTrue(reading.volumeKeysTurnPages)
        assertFalse(reading.copy(volumeTurnsPages = false).volumeKeysTurnPages)
        assertFalse(aloud.volumeKeysTurnPages)
        assertNull(reading.marked)
        assertEquals(voice.sentence, aloud.marked)
    }

    @Test
    fun `a comic isn't read aloud`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = comic(), actions = actions, leaving = false, onBack = {})
            }
        }

        showBars()

        compose.onNodeWithContentDescription("Contents").assertIsDisplayed()
        compose.onNodeWithContentDescription("Read aloud").assertDoesNotExist()
    }

    @Test
    fun `a PDF read aloud has its controls under the pages, in place of the footer`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = pdf(ReadAloudUi.On(speech)),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }

        compose.onNodeWithContentDescription("Pause").performClick()

        assertEquals(listOf("play or pause"), readAloud)
        compose.onNodeWithText("Page 1 of 3", substring = true).assertDoesNotExist()
    }

    @Test
    fun `turned pages in e-ink follow the voice once a swipe has turned them`() {
        var reading by mutableStateOf(pdf(ReadAloudUi.On(speech)).copy(eink = true))
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        // The voice moves on to the next page as the reader swipes to it, which turns it once.
        compose.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(-DRAG, 0f))
        }
        reading = reading.copy(voice = VoiceAt(PdfSentence(1, 0, emptyList()), move = 1))
        compose.waitForIdle()
        assertEquals(0, moves.last().page)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()

        assertEquals(1, moves.last().page)
    }

    @Test
    fun `scrolling pages follow the voice once a double tap has zoomed them`() {
        var reading by mutableStateOf(scrollingPdf(ReadAloudUi.On(speech)))
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        // The voice moves on while the pages zoom in.
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { doubleClick(center) }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        reading = reading.copy(voice = VoiceAt(PdfSentence(5, 0, emptyList()), move = 1))
        compose.mainClock.advanceTimeBy(ZOOM_MILLIS)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals(5, moves.last().page)
        assertTrue(moves.last().zoom > 1f)
        // They followed once the zoom had finished, not on the way.
        assertEquals(moves.last().zoom, moves.first { it.page == 5 }.zoom)
    }

    @Test
    fun `a PDF that can't be read aloud says why`() {
        var trouble: ReadAloudTrouble by mutableStateOf(ReadAloudTrouble.NothingToRead)
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = pdf(ReadAloudUi.CantStart(trouble)),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Nothing to read aloud").assertIsDisplayed()
        // A scan, from its fifth page; and reading on, after the second page.
        trouble = ReadAloudTrouble.NoTextOn(4..23)
        compose
            .onNodeWithText("There's no text on pages 5 to 24", substring = true)
            .assertIsDisplayed()
        trouble = ReadAloudTrouble.NoTextAfter(page = 1)
        compose.onNodeWithText("Read-aloud stopped after page 2").assertIsDisplayed()
    }

    @Test
    fun `a tap on a link jumps to its page, and doesn't show the bars`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = linkedPdf(), actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Link to page 3").performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.waitForIdle()

        assertEquals(listOf(2), jumps)
        assertEquals(2, moves.last().page)
        compose.onNodeWithContentDescription("Contents").assertDoesNotExist()
    }

    @Test
    fun `a link out of the PDF goes nowhere, as in a book, and a tap on it doesn't turn the page`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = linkedPdf(), actions = actions, leaving = false, onBack = {})
            }
        }
        compose.waitForIdle()

        // It's at the side of the screen, where a tap turns the page.
        compose.onNodeWithContentDescription("Link to example.com").performTouchInput {
            click(center)
        }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.waitForIdle()

        assertEquals(emptyList<Int>(), jumps)
        assertEquals(listOf(0), moves.map { it.page }.distinct())
        compose.onNodeWithContentDescription("Contents").assertDoesNotExist()
    }

    @Test
    fun `TalkBack names each link, and follows those to the PDF's pages`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = linkedPdf(), actions = actions, leaving = false, onBack = {})
            }
        }

        compose.onNodeWithContentDescription("Link to example.com").assert(hasNoClickAction())
        compose
            .onNodeWithContentDescription("Link to page 3")
            .assert(hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        // Once it's read where on the page the link goes.
        compose.waitForIdle()

        assertEquals(listOf(2), jumps)
    }

    @Test
    fun `a link to a place on a page goes there, a third of the way down the screen`() {
        val placed =
            PageLinks(
                FakePdf(
                    List(SCROLLING_PAGES) { emptyList() },
                    links = mapOf(0 to listOf(PageLink.ToPage(LINK, page = 2, index = 0))),
                    spots = mapOf((0 to 0) to PageSpot(across = null, down = FAR_DOWN)),
                )
            )
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = scrollingPdf().copy(links = placed),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Link to page 3").performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.waitForIdle()

        assertEquals(listOf(2), jumps)
        assertEquals(2, moves.last().page)
        // Not the page's top, but down it, where the link goes.
        assertTrue(moves.last().y > 0.2f)
    }

    @Test
    fun `a link whose place is slow to read goes to its page's top in a second, once however often it's tapped`() {
        val gate = CompletableDeferred<Unit>()
        val pdf =
            FakePdf(
                List(SCROLLING_PAGES) { emptyList() },
                links = mapOf(0 to listOf(PageLink.ToPage(LINK, page = 2, index = 0))),
                spots = mapOf((0 to 0) to PageSpot(across = null, down = FAR_DOWN)),
            )
        // As PDFBox reads a big PDF, which the wait running out doesn't stop.
        pdf.beforeSpot = { withContext(NonCancellable) { gate.await() } }
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = scrollingPdf().copy(links = PageLinks(pdf)),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        val link = compose.onNodeWithContentDescription("Link to page 3")
        link.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        // Tapped again while it waits, as when nothing seems to happen.
        link.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS + SPOT_WAIT_MILLIS)
        compose.waitForIdle()

        assertEquals(listOf(2), jumps)
        assertEquals(2, moves.last().page)
        assertEquals(0f, moves.last().y, PLACE_TOLERANCE)
        // Read at last, it's let go, as the reader is there already.
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(listOf(2), jumps)
        assertEquals(1, pdf.spotsAsked)
    }

    @Test
    fun `links stay over what they're drawn on as scrolling pages zoom`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = scrollingPdf().copy(links = links),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        val link = compose.onNodeWithContentDescription("Link to page 3")
        val page = compose.onNodeWithContentDescription("Page 1")
        val before = link.getBoundsInRoot()

        // A double tap just under the link zooms in on it.
        compose.onRoot().performTouchInput {
            doubleClick(Offset(centerX, before.bottom.toPx() + LINK_GAP))
        }
        compose.mainClock.advanceTimeBy(ZOOM_MILLIS)
        compose.waitForIdle()

        assertEquals(DOUBLE_TAP_ZOOM, link.getBoundsInRoot().width / before.width, ZOOM_TOLERANCE)
        // Where it is on the whole page, much of which is off the screen now.
        val linked = link.fetchSemanticsNode().positionInRoot
        val sheet = page.fetchSemanticsNode()
        val (left, top) = linked - sheet.positionInRoot
        assertEquals(LINK.left, left / sheet.size.width, PLACE_TOLERANCE)
        assertEquals(LINK.top, top / sheet.size.height, PLACE_TOLERANCE)
    }

    /** Taps the middle of the page, which brings the bars once it's not a double tap. */
    private fun showBars() {
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
    }

    /** A PDF whose first page has [links] on it. */
    private fun linkedPdf() = pdf().copy(links = links)

    /**
     * The links on the first page of a PDF of three: one to page 3 across its middle, and one out
     * of it, at its right, where a tap turns the page.
     */
    private val links =
        PageLinks(
            FakePdf(
                List(3) { emptyList() },
                links =
                    mapOf(
                        0 to
                            listOf(
                                PageLink.ToPage(LINK, page = 2, index = 0),
                                PageLink.Out(
                                    PageBox(0.8f, 0.6f, 0.95f, 0.65f),
                                    "https://example.com/guide",
                                ),
                            )
                    ),
            )
        )

    /** A PDF of ten pages scrolling down the screen. */
    private fun scrollingPdf(readAloud: ReadAloudUi? = null) =
        pdf(readAloud)
            .copy(
                pages = SCROLLING_PAGES,
                aspects =
                    List(SCROLLING_PAGES) { PAGE_WIDTH / PAGE_HEIGHT.toFloat() }.toImmutableList(),
                scroll = true,
            )

    private val voice = VoiceChoice("en-x-test-local", Locale.US, number = 1)

    /** A PDF's first sentence read aloud, in the only voice. */
    private val speech =
        SpeechState(
            playing = true,
            sentence = Locator(checkNotNull(Url("part-1.xhtml")), MediaType.XHTML),
            voice = voice,
            speed = 1.0,
            minutesLeft = null,
            voices = listOf(voice),
            language = Locale.US,
            failed = false,
            skips = 0,
        )

    private companion object {
        /** Longer than a double tap's zoom takes. */
        const val ZOOM_MILLIS = 1_000L

        /** Past the moment a book opening waits before it says it's getting ready. */
        const val GETTING_READY_MILLIS = 400L

        const val SCROLLING_PAGES = 10

        /** Where a link goes on its page: so far down, the page scrolls to bring it into view. */
        const val FAR_DOWN = 0.9f

        /** How long a link waits to be told where on its page it goes. */
        const val SPOT_WAIT_MILLIS = 1_000L

        /** How far the reader drags the pages, and spreads two fingers to pinch them, in pixels. */
        const val DRAG = 120f
        const val PINCH = 50f

        /** Where a link to a page is drawn on the first page. */
        val LINK = PageBox(0.3f, 0.4f, 0.7f, 0.45f)

        /** How far under a link a double tap zooms in, in pixels. */
        const val LINK_GAP = 20f

        /** How far a double tap zooms in, and how near what's measured comes to what's expected. */
        const val DOUBLE_TAP_ZOOM = 2.5f
        const val ZOOM_TOLERANCE = 0.05f
        const val PLACE_TOLERANCE = 0.01f
    }
}
