package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegTest {
    @Test
    fun `a grey JPEG is one grey component that decodes to its page`() {
        // Sides that aren't whole blocks, so the edge blocks are filled out.
        val page = Pages.text(203, 117, margin = 10)

        val jpeg = Jpeg.grey(page, quality = 90)

        assertEquals(1, componentsOf(jpeg))
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(203 to 117, bitmap.width to bitmap.height)
        val decoded = bitmap.toPicture().luminance()
        val off = page.levels.indices.sumOf { abs(page.levelAt(it) - decoded.levelAt(it)) }
        assertTrue("Off by ${off / page.levels.size} on average", off < page.levels.size * 3)
    }

    @Test
    fun `a lower quality makes a smaller grey JPEG`() {
        val page = Pages.text(400, 300)

        assertTrue(Jpeg.grey(page, quality = 50).size < Jpeg.grey(page, quality = 90).size)
    }

    @Test
    fun `the quality a JPEG was written at is read from its tables`() {
        val page = Pages.text(160, 120)
        fun android(format: Bitmap.CompressFormat, quality: Int) =
            ByteArrayOutputStream()
                .also { Picture(listOf(page)).toBitmap().compress(format, quality, it) }
                .toByteArray()

        assertEquals(60, Jpeg.qualityOf(android(Bitmap.CompressFormat.JPEG, 60)))
        assertEquals(90, Jpeg.qualityOf(android(Bitmap.CompressFormat.JPEG, 90)))
        assertEquals(75, Jpeg.qualityOf(Jpeg.grey(page, quality = 75)))
        assertNull(Jpeg.qualityOf(android(Bitmap.CompressFormat.PNG, 100)))
    }

    private fun Plane.levelAt(i: Int) = levels[i].toInt() and 0xFF

    /** How many components [jpeg]'s baseline frame has. */
    private fun componentsOf(jpeg: ByteArray): Int {
        var at = 2
        while (jpeg[at + 1] != 0xC0.toByte()) {
            at += 2 + ((jpeg[at + 2].toInt() and 0xFF) shl 8 or (jpeg[at + 3].toInt() and 0xFF))
        }
        return jpeg[at + 9].toInt()
    }
}
