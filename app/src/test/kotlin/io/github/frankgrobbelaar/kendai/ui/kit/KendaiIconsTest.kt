package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KendaiIconsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, icons are drawn in 2 dp lines`() {
        assertEquals(2f, widthOf(eink = true) { KendaiIcons.Search })
    }

    @Test
    fun `out of e-ink, icons keep their thin lines`() {
        assertEquals(1.6f, widthOf(eink = false) { KendaiIcons.Search })
    }

    @Test
    fun `in e-ink, a line drawn bolder than 2 dp stays as it is`() {
        assertEquals(2.4f, widthOf(eink = true) { KendaiIcons.Check })
    }

    /** How wide the line of the [icon] is drawn, in dp. */
    private fun widthOf(eink: Boolean, icon: @Composable () -> ImageVector): Float {
        var drawn: ImageVector? = null
        compose.setContent { KendaiTheme(eink = eink) { drawn = icon() } }
        compose.waitForIdle()
        return (checkNotNull(drawn).root.first() as VectorPath).strokeLineWidth
    }
}
