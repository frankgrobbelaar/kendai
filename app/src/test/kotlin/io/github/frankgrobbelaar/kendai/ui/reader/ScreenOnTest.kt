package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ScreenOnTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the screen stays on while a book that keeps it on is open, and not after`() {
        var open by mutableStateOf(true)
        lateinit var screen: View
        compose.setContent {
            screen = LocalView.current
            if (open) KeepScreenOn()
        }
        assertTrue(screen.keepScreenOn)

        open = false
        compose.waitForIdle()

        assertFalse(screen.keepScreenOn)
    }

    @Test
    fun `the page bar says the screen stays on`() {
        compose.setContent {
            KendaiTheme {
                PageBar(
                    progression = 0.5,
                    page = 10,
                    pages = 20,
                    detail = "6 min left in chapter",
                    screenOn = true,
                    onSeek = {},
                )
            }
        }

        compose.onNodeWithText("Screen stays on").assertExists()
    }
}
