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

    private companion object {
        const val SIDE = 600
        const val ACROSS = 301
        const val DOWN = 151
    }
}
