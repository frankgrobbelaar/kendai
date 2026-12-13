package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Locale
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PagesScreenTest {
    @get:Rule val compose = createComposeRule()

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

    /** Taps the middle of the page, which brings the bars once it's not a double tap. */
    private fun showBars() {
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
    }

    private fun pdf(readAloud: ReadAloudUi? = null) =
        comic().copy(kind = PagesKind.Pdf, readAloud = readAloud)

    /** A PDF of ten pages scrolling down the screen. */
    private fun scrollingPdf(readAloud: ReadAloudUi? = null) =
        pdf(readAloud)
            .copy(
                pages = SCROLLING_PAGES,
                aspects =
                    List(SCROLLING_PAGES) { PAGE_WIDTH / PAGE_HEIGHT.toFloat() }.toImmutableList(),
                scroll = true,
            )

    private fun comic(screenOn: Boolean = false) =
        PagesUiState.Reading(
            title = "Nemo",
            kind = PagesKind.Comic,
            pages = 3,
            aspects = null,
            outline = persistentListOf(),
            start = PagePlace(page = 0),
            opened = 1,
            shown = 0..0,
            layout = PageLayout(),
            bookRightToLeft = false,
            pictures = PagePictures(Blank),
            look = ReadingLook(),
            eink = false,
            screenOn = screenOn,
        )

    /** What the read-aloud controls were asked to do. */
    private val readAloud = mutableListOf<String>()

    /** Where the pages said they were, in order. */
    private val moves = mutableListOf<PagePlace>()

    private val actions =
        PagesActions(
            unlock = {},
            onMove = { place, _ -> moves += place },
            setFit = {},
            setTwoPages = {},
            setRightToLeft = {},
            bookmark = {},
            bookmarks = BookmarkActions(rename = { _, _ -> }, remove = {}),
            jumped = { _, _ -> },
            back = { null },
            search = SearchActions(find = {}, stop = {}),
            readAloud =
                ReadAloudActions(
                    start = { readAloud += "start" },
                    stop = { readAloud += "stop" },
                    playOrPause = { readAloud += "play or pause" },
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

    /** A comic of three plain pages. */
    private object Blank : PagedBook {
        override val title: String? = null
        override val pageCount = 3
        override val aspects: List<Float>? = null
        override val outline = emptyList<OutlineEntry>()
        override val rightToLeft: Boolean? = null

        override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap =
            Bitmap.createBitmap(PAGE_WIDTH, PAGE_HEIGHT, Bitmap.Config.ARGB_8888)

        override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap =
            page(index, width, height)

        override suspend fun close() = Unit
    }

    private companion object {
        const val PAGE_WIDTH = 70
        const val PAGE_HEIGHT = 100

        /** Longer than a double tap takes. */
        const val DOUBLE_TAP_MILLIS = 500L

        /** Longer than a double tap's zoom takes. */
        const val ZOOM_MILLIS = 1_000L

        const val SCROLLING_PAGES = 10

        /** How far the reader drags the pages, and spreads two fingers to pinch them, in pixels. */
        const val DRAG = 120f
        const val PINCH = 50f

        /** Where across the screen a tap turns the page on. */
        const val RIGHT_SIDE = 0.9f
    }
}
