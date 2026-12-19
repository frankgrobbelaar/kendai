package io.github.frankgrobbelaar.kendai.convert

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegLookTest {
    private val baseline = EpubSamples.jpeg(Color.RED)

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    /** A JPEG that is only a start and a frame header, of the [kind] marker with [components]. */
    private fun frame(kind: Int, components: Int): ByteArray =
        bytes(0xFF, 0xD8, 0xFF, kind, 0, 8 + 3 * components, 8, 0, 16, 0, 16, components) +
            ByteArray(3 * components)

    @Test
    fun `a plain baseline JPEG, or one upright by its EXIF, is left as it is`() {
        assertFalse(JpegLook.needsRedrawing(baseline))
        assertFalse(JpegLook.needsRedrawing(EpubSamples.oriented(baseline, 1)))
    }

    @Test
    fun `a JPEG turned by its EXIF orientation, or progressive, or CMYK, is drawn again`() {
        for (orientation in 2..8) {
            assertTrue(
                "$orientation",
                JpegLook.needsRedrawing(EpubSamples.oriented(baseline, orientation)),
            )
        }
        assertTrue(JpegLook.needsRedrawing(frame(0xC2, 3)))
        assertTrue(JpegLook.needsRedrawing(frame(0xC0, 4)))
        assertFalse(JpegLook.needsRedrawing(frame(0xC0, 3)))
        assertFalse(JpegLook.needsRedrawing(bytes(0xFF, 0xD8)))
    }

    @Test
    fun `a turned picture comes out upright of its own accord, with no orientation left`() {
        val turned = EpubSamples.oriented(baseline, 6)

        val fitted = checkNotNull(MobiPictures.fit(turned))

        assertEquals("image/jpeg", pictureTypeOf(fitted))
        assertFalse(JpegLook.needsRedrawing(fitted))
    }
}
