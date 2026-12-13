package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GuideScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the place stays put as the rows change height again and again, as split screen's divider is dragged`() {
        val place = GuidePlace(line = 120, down = 0.37f)
        var row by mutableIntStateOf(ROWS.first())
        lateinit var scroll: GuideScroll
        compose.setContent {
            scroll = rememberGuideScroll(place, opened = 1L)
            // As the guide's page does, each time the type is fitted to a new width.
            SideEffect { scroll.layOut(row) }
            val height = with(LocalDensity.current) { row.toDp() }
            LazyColumn(state = scroll.list, modifier = Modifier.fillMaxSize()) {
                items(LINES) { Box(Modifier.fillMaxWidth().height(height)) }
            }
        }

        repeat(DRAGS) {
            for (height in ROWS) {
                row = height
                compose.waitForIdle()
            }
        }

        assertEquals(place, scroll.where()?.place)
    }

    private companion object {
        /** How tall rows are, in pixels, as the type is fitted to the width at each step. */
        val ROWS = listOf(41, 39, 37, 34, 31, 29, 33, 36, 40)
        const val DRAGS = 5
        const val LINES = 1_000
    }
}
