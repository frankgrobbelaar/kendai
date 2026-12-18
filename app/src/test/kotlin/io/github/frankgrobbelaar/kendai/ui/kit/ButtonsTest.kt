package io.github.frankgrobbelaar.kendai.ui.kit

import android.graphics.Bitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class ButtonsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, a button that can't be used yet is paper inside a dotted rule`() {
        val button = drawn(eink = true, enabled = false)
        val side = (CORNER until button.height - CORNER).map { button.getPixel(RULE / 2, it) }
        val middle = (0 until button.width).map { button.getPixel(it, button.height / 2) }

        // Ink and paper by turns down its side.
        assertTrue(BLACK in side && WHITE in side)
        // Paper inside, and its words in ink on it.
        assertEquals(WHITE, button.getPixel(button.width / 2, RULE * 2))
        assertTrue(BLACK in middle && WHITE in middle)
    }

    @Test
    fun `in e-ink, a button that can be used is ink`() {
        val button = drawn(eink = true, enabled = true)

        assertEquals(BLACK, button.getPixel(button.width / 2, RULE * 2))
    }

    @Test
    fun `out of e-ink, a button that can't be used yet has no rule`() {
        val button = drawn(eink = false, enabled = false)
        val side = (CORNER until button.height - CORNER).map { button.getPixel(RULE / 2, it) }

        assertFalse(BLACK in side)
    }

    private fun drawn(eink: Boolean, enabled: Boolean): Bitmap {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = eink) {
                InkButton(
                    text = "Save",
                    onClick = {},
                    modifier = Modifier.testTag("button"),
                    enabled = enabled,
                )
            }
        }
        return compose.onNodeWithTag("button").captureToImage().asAndroidBitmap()
    }

    private companion object {
        val BLACK = Color.Black.toArgb()
        val WHITE = Color.White.toArgb()

        /** A 2 dp rule, and a button's 6 dp corners, in pixels at xxhdpi. */
        const val RULE = 6
        const val CORNER = 18
    }
}
