package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ServerBookScreenTest {
    @get:Rule val compose = createComposeRule()

    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas.lan", port = 445)
    private var back = 0
    private var retried = 0
    private val edited = mutableListOf<Server>()

    private fun show(state: () -> ServerBookUiState) {
        compose.setContent {
            KendaiTheme {
                ServerBookScreen(
                    state = state(),
                    comic = false,
                    onBack = { back++ },
                    onRetry = { retried++ },
                    onEditServer = { edited += it },
                )
            }
        }
    }

    private fun failed(why: FetchFailure, server: Server? = nas) =
        ServerBookUiState.Failed(why, title = "Kokoro", name = "Kokoro.epub", server = server)

    @Test
    fun `a book that comes within a second shows nothing but its title and Back`() {
        compose.mainClock.autoAdvance = false
        show { ServerBookUiState.Fetching("Kokoro", "NAS", done = 0, size = 9_000_000) }

        compose.onNodeWithText("Kokoro").assertExists()
        compose.mainClock.advanceTimeBy(SHOWN_AFTER_MILLIS - MOMENT_MILLIS)

        compose.onNodeWithText("Getting the book from NAS").assertDoesNotExist()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, back)
    }

    @Test
    fun `a book called off from its notification goes back, still showing how far it got`() {
        show {
            ServerBookUiState.Fetching(
                "Kokoro",
                "NAS",
                done = 0,
                size = 9_000_000,
                calledOff = true,
            )
        }

        compose.waitForIdle()

        assertEquals(1, back)
        compose.onNodeWithText("Kokoro").assertExists()
    }

    @Test
    fun `a book on its way says how far it's got after a second, with Cancel, which leaves`() {
        var fetching by
            mutableStateOf(ServerBookUiState.Fetching("Kokoro", "NAS", done = 0, size = 9_000_000))
        compose.mainClock.autoAdvance = false
        show { fetching }

        compose.mainClock.advanceTimeBy(SHOWN_AFTER_MILLIS + MOMENT_MILLIS)
        fetching = fetching.copy(done = 4_500_000)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(MOMENT_MILLIS)

        // Said by a screen reader as it comes; the bytes, which change all the time, aren't.
        compose
            .onNodeWithText("Getting the book from NAS")
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            )
        compose.onNodeWithText("4.5 MB of 9.0 MB · 50%").assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f))).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, back)
    }

    @Test
    fun `a server out of reach says so in board 10_3's words, with Try again and Edit server`() {
        show { failed(FetchFailure.OutOfReach) }

        compose.onNodeWithText("Can't reach NAS").assertExists()
        compose
            .onNodeWithText(
                "It didn't answer. If you're away from home, check that Tailscale is on."
            )
            .assertExists()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Edit server").performClick()
        assertEquals(1, retried)
        assertEquals(listOf(nas), edited)
    }

    @Test
    fun `a server that turns kendai away says why in Settings' words, with Edit server`() {
        var why by mutableStateOf(FetchFailure.LoginRefused)
        show { failed(why) }

        compose
            .onNodeWithText("NAS didn't accept the login. Check the username and password.")
            .assertExists()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithText("Edit server").performClick()
        assertEquals(listOf(nas), edited)

        why = FetchFailure.Locked
        compose.onNodeWithText("NAS won't let this login open that folder.").assertExists()
    }

    @Test
    fun `a book gone from its server says so, never that it isn't where it was`() {
        show { failed(FetchFailure.Gone) }

        compose.onNodeWithText("This book is gone from NAS").assertExists()
        compose.onNodeWithText("This book isn't where it was").assertDoesNotExist()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithText("Edit server").assertDoesNotExist()
    }

    @Test
    fun `a book whose server isn't kendai's any more says so, with only the way back`() {
        show { failed(FetchFailure.ServerGone, server = null) }

        compose.onNodeWithText("This book's server is gone").assertExists()
        compose.onNodeWithText("Edit server").assertDoesNotExist()
    }

    private companion object {
        const val SHOWN_AFTER_MILLIS = 1_000L
        const val MOMENT_MILLIS = 100L
    }
}
