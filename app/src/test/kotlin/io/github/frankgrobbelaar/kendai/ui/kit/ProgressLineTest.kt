package io.github.frankgrobbelaar.kendai.ui.kit

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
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
import io.github.frankgrobbelaar.kendai.ui.theme.WashiLight
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class ProgressLineTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, a progress line shows how far it's got in black and white`() {
        val line = drawn(fraction = 0.25f, eink = true)

        // What's done is black, and what's still to do white inside a black outline.
        assertEquals(BLACK, line.colourAt(0.1f, line.height / 2))
        assertEquals(WHITE, line.colourAt(0.75f, line.height / 2))
        assertEquals(BLACK, line.colourAt(0.75f, 0))
    }

    @Test
    fun `in colour, a progress line fills its track`() {
        val line = drawn(fraction = 0.25f, eink = false)

        assertEquals(WashiLight.primary.toArgb(), line.colourAt(0.1f, line.height / 2))
        assertEquals(WashiLight.outlineVariant.toArgb(), line.colourAt(0.75f, line.height / 2))
    }

    /** A progress line [fraction] of the way along, as the kit draws it, in e-ink or not. */
    private fun drawn(fraction: Float, eink: Boolean): Bitmap {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = eink) {
                val colors = MaterialTheme.colorScheme
                Box(Modifier.background(colors.background).padding(16.dp)) {
                    ProgressLine(
                        fraction = fraction,
                        track = colors.outlineVariant,
                        fill = colors.primary,
                        modifier = Modifier.width(200.dp).testTag(LINE),
                    )
                }
            }
        }
        return compose.onNodeWithTag(LINE).captureToImage().asAndroidBitmap()
    }

    /** The colour [along] the line's width, from 0 to 1, in its row [y]. */
    private fun Bitmap.colourAt(along: Float, y: Int): Int = getPixel((width * along).toInt(), y)

    private companion object {
        const val LINE = "line"
        val BLACK = Color.Black.toArgb()
        val WHITE = Color.White.toArgb()
    }
}
