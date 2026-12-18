package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The page reader in half of a phone's screen, beside another app, where Android keeps its bars on
 * the screen whatever the reader asks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h500dp")
class PagesSplitScreenTest : PagesScreenHarness() {
    private lateinit var screen: View
    private lateinit var activity: ComponentActivity

    /**
     * The reader showing [state] over Android's navigation bar, in a split screen unless it has the
     * [wholeScreen].
     */
    private fun show(state: PagesUiState, wholeScreen: Boolean = false) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        shadowOf(activity).setInMultiWindowMode(!wholeScreen)
        compose.setContent {
            screen = LocalView.current
            CompositionLocalProvider(LocalActivity provides activity) {
                KendaiTheme {
                    PagesScreen(state = state, actions = actions, leaving = false, onBack = {})
                }
            }
        }
        val bar = with(compose.density) { NAVIGATION_BAR.roundToPx() }
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                screen,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar))
                    .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                    .build(),
            )
        }
    }

    @Test
    fun `the page and its footer keep clear of Android's navigation bar`() {
        show(comic())

        val above = compose.onRoot().getBoundsInRoot().bottom - NAVIGATION_BAR
        val footer = compose.onNodeWithText("Page 1 of 3", substring = true).getBoundsInRoot()
        val page = compose.onNodeWithContentDescription("Page 1").getBoundsInRoot()
        assertTrue(
            "The footer ends at ${footer.bottom}, the bar starts at $above",
            footer.bottom <= above,
        )
        // The footer's room is between them.
        val foot = above - FOOTER_ROOM_AT_FULL_SIZE
        assertTrue("The page ends at ${page.bottom}, its foot at $foot", page.bottom <= foot)
    }

    @Test
    @Config(fontScale = 2f)
    fun `at a large font the footer's room grows, and the page stays above the footer`() {
        show(comic())

        val above = compose.onRoot().getBoundsInRoot().bottom - NAVIGATION_BAR
        val footer = compose.onNodeWithText("Page 1 of 3", substring = true).getBoundsInRoot()
        val page = compose.onNodeWithContentDescription("Page 1").getBoundsInRoot()
        assertTrue(
            "The footer takes ${above - footer.top} above the bar",
            above - footer.top > FOOTER_ROOM_AT_FULL_SIZE,
        )
        assertTrue(
            "The page ends at ${page.bottom}, the footer starts at ${footer.top}",
            page.bottom <= footer.top,
        )
    }

    @Test
    fun `with the whole screen, the footer keeps no room for Android's bars, which come and go`() {
        show(comic(), wholeScreen = true)

        val bottom = compose.onRoot().getBoundsInRoot().bottom
        val footer = compose.onNodeWithText("Page 1 of 3", substring = true).getBoundsInRoot()
        assertTrue("The footer ends at ${footer.bottom}", footer.bottom > bottom - NAVIGATION_BAR)
    }

    @Test
    fun `going into a split screen while reading, the footer makes room for Android's bar`() {
        show(comic(), wholeScreen = true)

        compose.runOnIdle {
            shadowOf(activity).setInMultiWindowMode(true)
            activity.onMultiWindowModeChanged(true, activity.resources.configuration)
        }

        val above = compose.onRoot().getBoundsInRoot().bottom - NAVIGATION_BAR
        val footer = compose.onNodeWithText("Page 1 of 3", substring = true).getBoundsInRoot()
        assertTrue(
            "The footer ends at ${footer.bottom}, the bar starts at $above",
            footer.bottom <= above,
        )
    }

    @Test
    fun `a PDF read aloud keeps all of its page above the read-aloud bar`() {
        show(pdf(ReadAloudUi.On(speech)))

        val page = compose.onNodeWithContentDescription("Page 1").getBoundsInRoot()
        // The bar starts 12 dp above its first row.
        val bar = compose.onNodeWithContentDescription("Sleep timer").getBoundsInRoot().top - 12.dp
        assertTrue("The page ends at ${page.bottom}, the bar starts at $bar", page.bottom <= bar)
    }

    private companion object {
        /** Three-button navigation's bar. */
        val NAVIGATION_BAR = 48.dp
        val FOOTER_ROOM_AT_FULL_SIZE = 36.dp

        private val voice = VoiceChoice("en-x-test-local", Locale.US, number = 1)

        /** A PDF's first sentence read aloud, in the only voice. */
        val speech =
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
    }
}
