package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Color
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShrunkFaxTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a black and white picture Shrink scales down keeps its lines a pixel wide`() = runTest {
        // 600 pixels drawn an inch wide, with a line down and one across on odd pixels, which
        // taking one pixel in every two misses.
        val scan =
            Plane(SIDE, SIDE).apply {
                levels.fill(WHITE.toByte())
                for (i in 0 until SIDE) {
                    this[ACROSS, i] = 0
                    this[i, DOWN] = 0
                }
            }
        val source = File(folder.root, "fax.pdf")
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            val image =
                PDImageXObject(
                        document,
                        fax(scan).inputStream(),
                        COSName.CCITTFAX_DECODE,
                        SIDE,
                        SIDE,
                        1,
                        PDDeviceGray.INSTANCE,
                    )
                    .apply {
                        cosObject.setItem(COSName.DECODE_PARMS, faxParameters(SIDE, SIDE))
                    }
            PDPageContentStream(document, page).use { it.drawImage(image, 72f, 600f, 72f, 72f) }
            document.save(source)
        }
        val to = File(folder.root, "shrunk.pdf")

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder(), shrink = true)

        PDDocument.load(to).use { document ->
            val resources = document.getPage(0).resources
            val shrunk = resources.getXObject(resources.xObjectNames.single()) as PDImageXObject
            assertEquals(SIDE / 2 to SIDE / 2, shrunk.width to shrunk.height)
            assertEquals(COSName.CCITTFAX_DECODE, shrunk.cosObject.getItem(COSName.FILTER))
            val picture = shrunk.image
            fun dark(x: Int, y: Int) = Color.red(picture.getPixel(x, y)) < WHITE / 2
            assertTrue((0 until SIDE / 2).all { dark(ACROSS / 2, it) })
            assertTrue((0 until SIDE / 2).all { dark(it, DOWN / 2) })
            assertTrue(!dark(ACROSS / 2 + 2, 10) && !dark(10, DOWN / 2 + 2))
        }
    }

    @Test
    fun `a halftone's grey and a dither's keep their tone, scaled down`() {
        // A 25% grey as print has it, a dot 2 pixels across in every 4, and as a scanner dithers
        // it.
        val halftone =
            Plane(SIDE, SIDE).apply {
                for (y in 0 until SIDE) {
                    for (x in 0 until SIDE) this[x, y] = if (x % 4 < 2 && y % 4 < 2) 0 else WHITE
                }
            }

        for (grey in listOf(halftone, dithered(QUARTER))) {
            val shrunk = shrunkFax(bitsOf(grey), SIDE, SIDE, SIDE / 2, SIDE / 2)
            assertEquals(QUARTER, blackShare(shrunk), 0.03f)
        }
    }

    @Test
    fun `a line a pixel wide is kept across a grey, which keeps its tone`() {
        val grey = dithered(QUARTER).apply { for (i in 0 until SIDE) this[ACROSS, i] = 0 }

        val shrunk = shrunkFax(bitsOf(grey), SIDE, SIDE, SIDE / 2, SIDE / 2)

        assertTrue((0 until SIDE / 2).all { shrunk[ACROSS / 2, it] == 0 })
        assertEquals(QUARTER, blackShare(shrunk), 0.03f)
    }

    /** A [SIDE] pixels square of [share] black, dithered as Floyd and Steinberg do. */
    private fun dithered(share: Float): Plane {
        val plane = Plane(SIDE, SIDE)
        var errors = FloatArray(SIDE + 2)
        var below = FloatArray(SIDE + 2)
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) {
                val dark = share + errors[x + 1]
                val black = dark >= 0.5f
                plane[x, y] = if (black) 0 else WHITE
                val off = if (black) dark - 1 else dark
                errors[x + 2] += off * 7 / 16
                below[x] += off * 3 / 16
                below[x + 1] += off * 5 / 16
                below[x + 2] += off / 16
            }
            errors = below
            below = FloatArray(SIDE + 2)
        }
        return plane
    }

    /** [plane]'s pixels as a black and white picture's bits, a bit each, 0 for black. */
    private fun bitsOf(plane: Plane): ByteArray {
        val rowBytes = (plane.width + 7) / 8
        val bits = ByteArray(rowBytes * plane.height)
        for (y in 0 until plane.height) {
            for (x in 0 until plane.width) {
                if (plane[x, y] != 0) {
                    val at = y * rowBytes + x / 8
                    bits[at] = (bits[at].toInt() or (0x80 ushr (x % 8))).toByte()
                }
            }
        }
        return bits
    }

    private fun blackShare(plane: Plane): Float =
        plane.levels.count { (it.toInt() and 0xFF) < WHITE / 2 }.toFloat() / plane.levels.size

    private companion object {
        const val QUARTER = 0.25f
        const val SIDE = 600
        const val ACROSS = 301
        const val DOWN = 151
    }
}
