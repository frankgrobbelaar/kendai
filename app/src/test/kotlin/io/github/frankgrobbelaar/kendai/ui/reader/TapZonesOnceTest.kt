package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class TapZonesOnceTest {
    @get:Rule val compose = createComposeRule()

    private val settings = KendaiSettings(MemoryStore())
    private val zones = TapZonesViewModel(settings, einkScreen = false)
    private var reading by mutableStateOf(false)
    private lateinit var back: OnBackPressedDispatcher

    @Test
    fun `in e-ink, where to tap waits for the page`() {
        eink(on = true)
        show()
        compose.waitUntil { zones.shown.value }

        compose.onNodeWithText(TITLE).assertDoesNotExist()
        reading = true

        compose.onNodeWithText(TITLE).assertExists()
    }

    @Test
    fun `out of e-ink, it doesn't show`() {
        eink(on = false)
        reading = true
        show()

        compose.onNodeWithText(TITLE).assertDoesNotExist()
        // And it would, once e-ink is on.
        eink(on = true)
        compose.waitUntil { shows() }
    }

    @Test
    fun `while it's over the page, TalkBack reads only it`() {
        eink(on = true)
        reading = true
        show()
        compose.waitUntil { shows() }

        compose.onNodeWithText(PAGE).assertDoesNotExist()
        compose.onNodeWithText("Got it").performClick()

        compose.waitUntil { !shows() }
        compose.onNodeWithText(PAGE).assertExists()
    }

    @Test
    fun `Back puts it away for good`() {
        eink(on = true)
        reading = true
        show()
        compose.waitUntil { shows() }

        compose.runOnIdle { back.onBackPressed() }

        compose.waitUntil { !shows() }
        assertTrue(runBlocking { settings.choices.first().tapZonesSeen })
    }

    private fun eink(on: Boolean) = runBlocking {
        settings.setEinkMode(if (on) EinkMode.On else EinkMode.Off)
    }

    private fun show() {
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            KendaiTheme(darkTheme = false, eink = true) {
                TapZonesOnce(reading = reading, rightToLeft = false, viewModel = zones) {
                    Text(PAGE)
                }
            }
        }
    }

    private fun shows() = compose.onAllNodesWithText(TITLE).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val TITLE = "Turning pages"
        const val PAGE = "Call me Ishmael."
    }
}
