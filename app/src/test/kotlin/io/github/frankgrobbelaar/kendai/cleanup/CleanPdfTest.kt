package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanPdfTest {
    @get:Rule val folder = TemporaryFolder()

    private val to
        get() = File(folder.root, "clean.pdf")

    @Test
    fun `pages drawn again are pictures as big as the pages were on paper`() {
        PdfPagesWriter(folder.newFolder()).use { writer ->
            writer.add(Cleaned.Toned(Picture(listOf(Pages.text(300, 400)))), dpi = 100f)
            writer.add(Cleaned.Bilevel(Picture(listOf(Pages.text(400, 600)))), dpi = 200f)
            writer.details(title = "Scans", author = null)
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            val (toned, bilevel) = document.pages.toList()
            assertEquals(216f to 288f, toned.mediaBox.width to toned.mediaBox.height)
            assertEquals(144f to 216f, bilevel.mediaBox.width to bilevel.mediaBox.height)
            assertEquals(COSName.DCT_DECODE, imageOn(toned).cosObject.getItem(COSName.FILTER))
            assertEquals(1, imageOn(bilevel).bitsPerComponent)
            assertEquals("Scans", document.documentInformation.title)
            assertEquals("kendai", document.documentInformation.producer)
        }
    }

    @Test
    fun `a black and white page keeps each of its pixels, a bit each`() {
        val page = Plane(10, 2).apply { levels.fill(WHITE.toByte()) }
        page[0, 0] = 0
        page[9, 1] = 0
        PdfPagesWriter(folder.newFolder()).use { writer ->
            writer.add(Cleaned.Bilevel(Picture(listOf(page))), dpi = 72f)
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            val bits = imageOn(document.getPage(0)).cosObject.createInputStream().readBytes()
            // Rows of two bytes, the bits past the row's end left 0; 0 is black.
            assertEquals(listOf(0x7F, 0xC0, 0xFF, 0x80), bits.map { it.toInt() and 0xFF })
        }
    }

    @Test
    fun `the outline goes to the pages its pages became, without those that went`() {
        PdfPagesWriter(folder.newFolder()).use { writer ->
            repeat(2) { writer.add(Cleaned.Toned(Picture(listOf(Pages.blank(60, 80)))), 72f) }
            val outline =
                listOf(
                    OutlineEntry("Loomings", depth = 0, page = 0),
                    OutlineEntry("The Carpet-Bag", depth = 1, page = 3),
                    OutlineEntry("Gone", depth = 1, page = 5),
                    OutlineEntry("The Spouter-Inn", depth = 0, page = 4),
                )
            writer.outline(outline) { mapOf(0 to 0, 3 to 1, 4 to 1)[it] }
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            fun pageOf(
                item:
                    com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
            ) = document.pages.indexOf(item.findDestinationPage(document))
            val top = document.documentCatalog.documentOutline.children().toList()
            assertEquals(listOf("Loomings", "The Spouter-Inn"), top.map { it.title })
            assertEquals(listOf(0, 1), top.map(::pageOf))
            val inside = top[0].children().toList()
            assertEquals(listOf("The Carpet-Bag"), inside.map { it.title })
            assertEquals(1, pageOf(inside[0]))
        }
    }

    @Test
    fun `a PDF's own pages are put in order, turned, split and left out, as they are`() {
        val source = pdf(432f to 576f, 864f to 576f, 432f to 576f)

        PdfRearranger.rearrange(
            source,
            listOf(
                KeptPage(2, turns = 1),
                KeptPage(1, show = Share(0f, 0f, 0.5f, 1f)),
                KeptPage(1, show = Share(0.5f, 0f, 1f, 1f)),
            ),
            to,
            folder.newFolder(),
        )

        PDDocument.load(to).use { document ->
            val (turned, left, right) = document.pages.toList()
            assertEquals(3, document.numberOfPages)
            assertEquals(90, turned.rotation)
            assertEquals(box(0f, 0f, 432f, 576f), boxOf(turned.cropBox))
            // The page was given the size it had from the pages above it, as it moved.
            assertNotNull(turned.cosObject.getDictionaryObject(COSName.MEDIA_BOX))
            assertEquals(box(0f, 0f, 432f, 576f), boxOf(left.cropBox))
            assertEquals(box(432f, 0f, 864f, 576f), boxOf(right.cropBox))
            // The halves share the page's own drawing, which isn't drawn again.
            assertSame(
                left.cosObject.getDictionaryObject(COSName.CONTENTS),
                right.cosObject.getDictionaryObject(COSName.CONTENTS),
            )
        }
    }

    @Test
    fun `a part of a turned page is the part of the page as it's shown`() {
        val page = UserBox(left = 10f, bottom = 20f, right = 610f, top = 820f)
        val topLeft = Share(0f, 0f, 0.5f, 0.5f)

        assertEquals(UserBox(10f, 420f, 310f, 820f), shownToPdf(topLeft, page, rotation = 0))
        // Turned clockwise, the page's bottom left corner is shown at the top left; and so on.
        assertEquals(UserBox(10f, 20f, 310f, 420f), shownToPdf(topLeft, page, rotation = 90))
        assertEquals(UserBox(310f, 20f, 610f, 420f), shownToPdf(topLeft, page, rotation = 180))
        assertEquals(UserBox(310f, 420f, 610f, 820f), shownToPdf(topLeft, page, rotation = 270))
        assertEquals(page, shownToPdf(Share.Whole, page, rotation = -90))
    }

    /** A PDF with pages of these sizes in points, each with a square drawn on it. */
    private fun pdf(vararg sizes: Pair<Float, Float>): File {
        val file = File(folder.root, "source.pdf")
        PDDocument().use { document ->
            for ((width, height) in sizes) {
                val page = PDPage(PDRectangle(width, height))
                document.addPage(page)
                PDPageContentStream(document, page).use {
                    it.addRect(10f, 10f, 20f, 20f)
                    it.fill()
                }
            }
            // The last page takes its size from the pages above it, as many PDFs' do.
            val last = document.getPage(sizes.lastIndex)
            document.pages.cosObject.setItem(COSName.MEDIA_BOX, last.mediaBox.cosArray)
            last.cosObject.removeItem(COSName.MEDIA_BOX)
            document.save(file)
        }
        return file
    }

    private fun imageOn(page: PDPage): PDImageXObject =
        page.resources.xObjectNames.single().let { page.resources.getXObject(it) as PDImageXObject }

    private fun box(left: Float, bottom: Float, right: Float, top: Float) =
        UserBox(left, bottom, right, top)

    private fun boxOf(rectangle: PDRectangle) =
        UserBox(
            rectangle.lowerLeftX,
            rectangle.lowerLeftY,
            rectangle.upperRightX,
            rectangle.upperRightY,
        )
}
