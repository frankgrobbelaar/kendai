package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The read-aloud bar under a PDF's pages, in windows of each shape. */
@RunWith(RobolectricTestRunner::class)
class ReadAloudBarTest : PagesScreenHarness() {
    private fun show() {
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
    }

    private fun bounds(description: String): DpRect =
        compose.onNodeWithContentDescription(description).getBoundsInRoot()

    private val sleep
        get() = bounds("Sleep timer")

    private val pause
        get() = bounds("Pause")

    private val voice
        get() = compose.onNodeWithText("Voice 1 · English (United States)").getBoundsInRoot()

    private val DpRect.middle
        get() = (top + bottom).value / 2

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `in a phone's screen, the bar is as on its board, the voice under the buttons under the rest`() {
        show()

        assertTrue("The timer is $sleep, the buttons $pause", sleep.bottom <= pause.top)
        assertTrue("The buttons are $pause, the voice $voice", pause.bottom <= voice.top)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp")
    fun `on a phone on its side, the bar is one row, and the pages keep most of the screen`() {
        show()

        assertEquals(sleep.middle, pause.middle, 1f)
        assertEquals(pause.middle, voice.middle, 1f)
        assertTrue("The timer is $sleep, the buttons $pause", sleep.right < pause.left)
        assertTrue("The buttons are $pause, the voice $voice", pause.right < voice.left)
        val height = compose.onRoot().getBoundsInRoot().bottom
        // The bar starts 8 dp above its buttons.
        val bar = pause.top - 8.dp
        assertTrue("The bar starts at $bar of $height", height - bar <= height / 4)
        val page = bounds("Page 1")
        assertTrue("The page is $page, the bar starts at $bar", page.bottom <= bar)
    }

    @Test
    @Config(qualifiers = "w411dp-h380dp")
    fun `in half a phone's screen, the buttons are under the timer, the speed and the voice`() {
        show()

        assertEquals(sleep.middle, voice.middle, 1f)
        val speed = bounds("Reading speed, 1.0×")
        assertTrue("The speed is $speed, the voice $voice", speed.right <= voice.left)
        assertTrue("The timer is $sleep, the buttons $pause", sleep.bottom <= pause.top)
        val height = compose.onRoot().getBoundsInRoot().bottom
        // The bar starts 8 dp above the timer.
        val bar = sleep.top - 8.dp
        assertTrue("The bar starts at $bar of $height", height - bar <= 130.dp)
    }

    private companion object {
        private val english = VoiceChoice("en-x-test-local", Locale.US, number = 1)

        /** A PDF's first sentence read aloud, in the only voice. */
        val speech =
            SpeechState(
                playing = true,
                sentence = Locator(checkNotNull(Url("part-1.xhtml")), MediaType.XHTML),
                voice = english,
                speed = 1.0,
                minutesLeft = null,
                voices = listOf(english),
                language = Locale.US,
                failed = false,
                skips = 0,
            )
    }
}
