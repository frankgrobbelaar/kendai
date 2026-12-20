package io.github.frankgrobbelaar.kendai.ui.sync

import android.text.format.DateFormat
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.OtherDevice
import io.github.frankgrobbelaar.kendai.sync.SyncProblem
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A day, in milliseconds. */
private const val DAY = 24L * 60 * 60 * 1000

/** When it is, as the screen's told. */
private const val NOW = 1_800_000_000_000L

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class SyncScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `changes that came dated far ahead are said beside what went wrong, and noted as said`() {
        var said = 0
        val state =
            SyncUiState(
                servers = emptyList(),
                folder = SyncFolder("server:nas/Books", "NAS", listOf("Books")),
                lastSynced = 1_000L,
                problem = SyncProblem.Unreadable(1),
                ahead = true,
            )
        // Its clock moved on by hand, as "Last synced" keeps itself true as the minutes pass.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme { SyncScreen(state, SyncActions(onAheadShow = { said++ })) }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        compose
            .onNodeWithText(
                "1 file in the kendai folder couldn't be read or replaced, so it's left alone."
            )
            .assertExists()
        compose
            .onNodeWithText(
                "A sync brought in changes dated more than a day ahead. Check the date and time " +
                    "on your devices."
            )
            .assertExists()
        assertEquals(1, said)
    }

    @Test
    fun `how it went says how many devices sync through the folder, and names them`() {
        val state =
            SyncUiState(
                servers = emptyList(),
                folder = SyncFolder("server:nas/Books", "NAS", listOf("Books")),
                lastSynced = NOW - 30_000L,
                devices =
                    listOf(
                        UserDevice("Galaxy S24", DeviceKind.Phone),
                        UserDevice("Galaxy Tab", DeviceKind.Tablet),
                    ),
                now = NOW,
            )
        compose.mainClock.autoAdvance = false
        compose.setContent { KendaiTheme { SyncScreen(state, SyncActions()) } }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        compose.onNodeWithText("Last synced just now · 2 devices").assertExists()
        compose.onNodeWithText("Galaxy S24 (this phone) and Galaxy Tab").assertExists()
    }

    @Test
    fun `More forgets one of the other devices, each told apart by when it last synced`() {
        var forgot: String? = null
        val pixel = UserDevice("Pixel 7", DeviceKind.Phone)
        val tab = UserDevice("Galaxy Tab", DeviceKind.Tablet)
        val state =
            SyncUiState(
                servers = emptyList(),
                folder = SyncFolder("server:nas/Books", "NAS", listOf("Books")),
                lastSynced = NOW,
                devices = listOf(UserDevice("Galaxy S24", DeviceKind.Phone), pixel, pixel, tab),
                others =
                    listOf(
                        OtherDevice("before", pixel, NOW - 3 * DAY),
                        OtherDevice("pixel", pixel, NOW - 60_000L),
                        // Its clock a day ahead of this one's.
                        OtherDevice("tab", tab, NOW + DAY),
                    ),
                now = NOW,
            )
        compose.setContent {
            KendaiTheme { SyncScreen(state, SyncActions(onForget = { forgot = it })) }
        }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Forget a device").performClick()
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .assertExists()
        compose.onNodeWithText("Pixel 7 · synced 3 days ago").performClick()
        compose.onNodeWithText("Pixel 7 · synced 1 minute ago").assertExists()
        compose.onNodeWithText("Galaxy Tab · synced just now").assertExists()
        compose.onNodeWithText("Forget").performClick()

        assertEquals("before", forgot)
    }

    @Test
    fun `a sync that stopped says when it's tried again`() {
        val at = NOW + 4 * 60_000L
        val state =
            SyncUiState(
                servers = emptyList(),
                folder = SyncFolder("server:nas/Books", "NAS", listOf("Books")),
                problem = SyncProblem.NoAnswer,
                retryAt = at,
                now = NOW,
            )
        compose.mainClock.autoAdvance = false
        compose.setContent { KendaiTheme { SyncScreen(state, SyncActions()) } }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val time = DateFormat.getTimeFormat(RuntimeEnvironment.getApplication()).format(Date(at))
        compose.onNodeWithText("NAS didn't answer.").assertExists()
        compose.onNodeWithText("Trying again at $time.").assertExists()
    }
}
