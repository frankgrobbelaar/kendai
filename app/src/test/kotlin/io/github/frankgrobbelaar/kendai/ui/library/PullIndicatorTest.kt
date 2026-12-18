package io.github.frankgrobbelaar.kendai.ui.library

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalMaterial3Api::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class PullIndicatorTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, a pull shows nothing until it's far enough to look again`() {
        val drawn = drawn(eink = true, pulled = 0.5f, refreshing = false)

        assertTrue(drawn.pixels().all { it == WHITE })
    }

    @Test
    fun `in e-ink, looking again shows a still ring where Material's comes to rest`() {
        val drawn = drawn(eink = true, pulled = 1f, refreshing = true)
        val middle = drawn.width / 2

        // Its top 40 dp down, at 3 pixels to the dp, black; white inside it.
        assertEquals(WHITE, drawn.getPixel(middle, RING_TOP - 1))
        assertEquals(BLACK, drawn.getPixel(middle, RING_TOP + 1))
        assertEquals(WHITE, drawn.getPixel(middle, RING_TOP + INSIDE))
    }

    @Test
    fun `out of e-ink, Material's sign follows a pull down`() {
        val drawn = drawn(eink = false, pulled = 0.5f, refreshing = false)

        assertTrue(drawn.pixels().any { it != WHITE })
    }

    private fun drawn(eink: Boolean, pulled: Float, refreshing: Boolean): Bitmap {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = eink) {
                Box(Modifier.size(360.dp, 200.dp).background(Color.White).testTag(BOX)) {
                    PullIndicator(Pulled(pulled), refreshing, Modifier.align(Alignment.TopCenter))
                }
            }
        }
        return compose.onNodeWithTag(BOX).captureToImage().asAndroidBitmap()
    }

    private fun Bitmap.pixels(): List<Int> =
        IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.toList()

    /** A pull [distanceFraction] of the way to where letting go looks again, and still. */
    private class Pulled(override val distanceFraction: Float) : PullToRefreshState {
        override val isAnimating = false

        override suspend fun animateToThreshold() = Unit

        override suspend fun animateToHidden() = Unit

        override suspend fun snapTo(targetValue: Float) = Unit
    }

    private companion object {
        const val BOX = "box"
        const val RING_TOP = 120

        /** Past the 2 dp ring, into the white between it and the arrow. */
        const val INSIDE = 9
        val BLACK = Color.Black.toArgb()
        val WHITE = Color.White.toArgb()
    }
}
