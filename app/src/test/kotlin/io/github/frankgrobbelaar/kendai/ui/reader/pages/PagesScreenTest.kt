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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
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
        compose.onNodeWithContentDescription("Read aloud").performClick()

        assertEquals(listOf("start", "stop"), readAloud)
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

    private val actions =
        PagesActions(
            onMove = { _, _ -> },
            setFit = {},
            setTwoPages = {},
            setRightToLeft = {},
            bookmark = {},
            bookmarks = BookmarkActions(rename = { _, _ -> }, remove = {}),
            jumped = {},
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
