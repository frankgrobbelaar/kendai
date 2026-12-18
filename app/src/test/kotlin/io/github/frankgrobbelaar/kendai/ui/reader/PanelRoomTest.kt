package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The page making room for a panel beside it, and giving it back. */
@RunWith(RobolectricTestRunner::class)
class PanelRoomTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the page is readied to be laid out again before it makes room for the panel, or gives it back`() {
        var open by mutableStateOf(false)
        val said = mutableListOf<String>()
        compose.setContent {
            val room = rememberPanelRoom(open) { said += "resize" }
            LaunchedEffect(room) { said += "room $room" }
        }

        compose.runOnIdle { open = true }
        compose.runOnIdle { open = false }
        compose.waitForIdle()

        assertEquals(listOf("room false", "resize", "room true", "resize", "room false"), said)
    }
}
