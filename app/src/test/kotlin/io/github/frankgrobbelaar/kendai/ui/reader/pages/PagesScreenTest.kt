package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
    fun `a PDF that can't be read aloud says why`() {
        compose.setContent {
            KendaiTheme {
                PagesScreen(
                    state = pdf(ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead)),
                    actions = actions,
                    leaving = false,
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Nothing to read aloud").assertIsDisplayed()
    }

    /** Taps the middle of the page, which brings the bars once it's not a double tap. */
    private fun showBars() {
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
    }

    private fun pdf(readAloud: ReadAloudUi? = null) =
        comic().copy(kind = PagesKind.Pdf, readAloud = readAloud)

    private fun comic(screenOn: Boolean = false) =
        PagesUiState.Reading(
            title = "Nemo",
            kind = PagesKind.Comic,
            pages = 3,
            aspects = null,
            outline = persistentListOf(),
            start = PagePlace(page = 0),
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
            sentence = Locator(checkNotNull(Url("page-1.xhtml")), MediaType.XHTML),
            voice = voice,
            speed = 1.0,
            minutesLeft = null,
            voices = listOf(voice),
            language = Locale.US,
            failed = false,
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
    }
}
