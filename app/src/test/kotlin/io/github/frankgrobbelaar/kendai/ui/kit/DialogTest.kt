package io.github.frankgrobbelaar.kendai.ui.kit

import android.view.WindowManager
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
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
class DialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, a dialog's window neither dims the page nor moves`() {
        show(eink = true)
        val window = attributes()

        assertEquals(0f, window.dimAmount)
        assertEquals(android.R.style.Animation, window.windowAnimations)
    }

    @Test
    fun `out of e-ink, a dialog's window dims the page`() {
        show(eink = false)
        val window = attributes()

        assertTrue(window.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0)
        assertTrue(window.dimAmount > 0f)
    }

    @Test
    fun `in e-ink, a black rule edges a dialog`() {
        show(eink = true)
        val drawn = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        val middle = drawn.height / 2
        val left = (0 until drawn.width).first { drawn.getPixel(it, middle) != CLEAR }

        assertEquals(BLACK, drawn.getPixel(left, middle))
        assertEquals(WHITE, drawn.getPixel(left + RULE_AND_MORE, middle))
    }

    private fun show(eink: Boolean) {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = eink) {
                KendaiDialog(title = "Delete for good?", onDismiss = {}, buttons = {}) {
                    Text("Moby-Dick goes from this phone.")
                }
            }
        }
        compose.waitForIdle()
    }

    private fun attributes(): WindowManager.LayoutParams =
        checkNotNull(ShadowDialog.getLatestDialog().window).attributes

    private companion object {
        /** Past the 2 dp rule, in pixels at xxhdpi's 3 to the dp. */
        const val RULE_AND_MORE = 9
        val CLEAR = Color.Transparent.toArgb()
        val BLACK = Color.Black.toArgb()
        val WHITE = Color.White.toArgb()
    }
}
