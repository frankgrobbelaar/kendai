package io.github.frankgrobbelaar.kendai.ui.kit

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class SheetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, a sheet is up at once`() {
        val first = firstTop(eink = true)

        assertEquals(settledTop(), first)
    }

    @Test
    fun `out of e-ink, a sheet rises`() {
        val first = firstTop(eink = false)

        assertNotEquals(settledTop(), first)
    }

    @Test
    fun `in e-ink, a sheet leaves the page as it is, with a black rule round it`() {
        show(eink = true)
        val window = drawn()
        val middle = window.width / 2
        val top = window.topOfSheet(middle)

        // Nothing over the page above the sheet: no scrim.
        assertEquals(CLEAR, window.getPixel(middle, top / 2))
        // The rule along its top, and down its side, and the sheet white inside it.
        assertEquals(BLACK, window.getPixel(middle, top))
        assertEquals(BLACK, window.getPixel(0, top + window.height / 20))
        assertEquals(WHITE, window.getPixel(middle, top + RULE_AND_MORE))
        // And Android doesn't dim the page under its window either.
        val attributes = checkNotNull(ShadowDialog.getLatestDialog().window).attributes
        assertTrue(
            attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND == 0 ||
                attributes.dimAmount == 0f
        )
    }

    @Test
    fun `in e-ink, the rule stays round a sheet as it's dragged`() {
        show(eink = true)
        val settled = drawn().let { it.topOfSheet(it.width / 2) }

        compose.onNodeWithText(WORDS).performTouchInput {
            down(center)
            repeat(DRAG_STEPS) { moveBy(Offset(0f, DRAG_STEP)) }
        }
        val window = drawn()
        val middle = window.width / 2
        val top = window.topOfSheet(middle)

        assertTrue(top > settled)
        assertEquals(BLACK, window.getPixel(middle, top))
        assertEquals(BLACK, window.getPixel(0, top + window.height / 20))
        assertEquals(WHITE, window.getPixel(middle, top + RULE_AND_MORE))
    }

    @Test
    fun `in e-ink, Back closes a sheet at once, as its gesture goes, without shrinking it`() {
        var closed = false
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = true) {
                KendaiSheet(onDismiss = { closed = true }) { Text(WORDS, Modifier.height(200.dp)) }
            }
        }
        val before = drawn()
        val back = (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher

        compose.runOnUiThread {
            back.dispatchOnBackStarted(gesture(0f))
            back.dispatchOnBackProgressed(gesture(HALFWAY))
        }
        assertTrue(drawn().sameAs(before))
        compose.runOnUiThread { back.onBackPressed() }

        assertTrue(closed)
    }

    @Test
    fun `out of e-ink, a sheet shrinks as Back's gesture goes, as Material's does`() {
        show(eink = false)
        val before = drawn()
        val back = (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher

        compose.runOnUiThread {
            back.dispatchOnBackStarted(gesture(0f))
            back.dispatchOnBackProgressed(gesture(HALFWAY))
        }

        assertFalse(drawn().sameAs(before))
    }

    /** Back's gesture [progress] of the way, from the screen's left edge. */
    private fun gesture(progress: Float) =
        BackEventCompat(
            touchX = 0f,
            touchY = 900f,
            progress = progress,
            swipeEdge = BackEventCompat.EDGE_LEFT,
        )

    @Test
    fun `out of e-ink, a sheet dims the page above it`() {
        show(eink = false)
        val window = drawn()

        assertNotEquals(CLEAR, window.getPixel(window.width / 2, 0))
    }

    /** Where the sheet's words are a few frames after it's asked for. */
    private fun firstTop(eink: Boolean): Float {
        compose.mainClock.autoAdvance = false
        show(eink)
        repeat(FRAMES) { compose.mainClock.advanceTimeByFrame() }
        return compose.onNodeWithText(WORDS).getBoundsInRoot().top.value
    }

    /** Where the sheet's words are once it's come to rest. */
    private fun settledTop(): Float {
        compose.mainClock.advanceTimeBy(SETTLED_MILLIS)
        return compose.onNodeWithText(WORDS).getBoundsInRoot().top.value
    }

    private fun show(eink: Boolean) {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = eink) {
                KendaiSheet(onDismiss = {}) { Text(WORDS, Modifier.height(200.dp)) }
            }
        }
    }

    /** The sheet's window as it's drawn. */
    private fun drawn(): Bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()

    /** The first row down the window, at [x], with anything drawn in it. */
    private fun Bitmap.topOfSheet(x: Int): Int = (0 until height).first { getPixel(x, it) != CLEAR }

    private companion object {
        const val WORDS = "On the sheet"
        const val FRAMES = 5
        const val SETTLED_MILLIS = 2_000L

        /** A finger held down on the sheet and moved 100 dp down it, in pixels at xxhdpi. */
        const val DRAG_STEPS = 10
        const val DRAG_STEP = 30f

        /** Past the 2 dp rule, in pixels at xxhdpi's 3 to the dp. */
        const val RULE_AND_MORE = 9

        /** Halfway through Back's gesture, where Material's sheet would have shrunk. */
        const val HALFWAY = 0.5f
        val CLEAR = Color.Transparent.toArgb()
        val BLACK = Color.Black.toArgb()
        val WHITE = Color.White.toArgb()
    }
}
