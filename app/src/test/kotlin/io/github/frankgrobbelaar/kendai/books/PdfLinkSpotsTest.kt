package io.github.frankgrobbelaar.kendai.books

import com.tom_roush.pdfbox.pdmodel.PDDestinationNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Where a PDF's links go on the pages they go to, as PDFBox reads it where PDFium can't. */
@RunWith(RobolectricTestRunner::class)
class PdfLinkSpotsTest {
    @get:Rule val folder = TemporaryFolder()

    /**
     * A PDF of three US Letter pages, 612 by 792 points, the last drawn on its side, whose first
     * page has a note and then links to places on the others; locked with [password], if there's
     * one.
     */
    private fun guide(password: String? = null): File {
        val file = folder.newFile()
        PDDocument().use { document ->
            repeat(3) { document.addPage(PDPage(PDRectangle.LETTER)) }
            val (first, second, third) = document.pages.toList()
            third.rotation = 90
            val soil =
                PDPageXYZDestination().apply {
                    page = second
                    top = 594
                }
            document.documentCatalog.names =
                PDDocumentNameDictionary(document.documentCatalog).apply {
                    dests = PDDestinationNameTreeNode().apply { names = mapOf("soil" to soil) }
                }
            first.annotations =
                listOf(
                    PDAnnotationText().placed(),
                    link(
                        PDPageXYZDestination().apply {
                            page = second
                            top = 396
                        }
                    ),
                    PDAnnotationLink().placed().apply {
                        action =
                            PDActionGoTo().apply {
                                destination =
                                    PDPageFitWidthDestination().apply {
                                        page = second
                                        top = 198
                                    }
                            }
                    },
                    link(PDNamedDestination("soil")),
                    link(PDPageFitDestination().apply { page = second }),
                    link(
                        PDPageXYZDestination().apply {
                            page = third
                            left = 153
                        }
                    ),
                )
            password?.let {
                document.protect(
                    StandardProtectionPolicy("$it, the owner's", it, AccessPermission())
                )
            }
            document.save(file)
        }
        return file
    }

    private fun link(destination: PDDestination) =
        PDAnnotationLink().placed().apply { this.destination = destination }

    private fun <A : PDAnnotation> A.placed(): A = apply {
        rectangle = PDRectangle(72f, 72f, 144f, 18f)
    }

    /**
     * How far down page [to] link [index] on page [from] of [pdf], opened with [password], goes; -1
     * for nowhere said.
     */
    private fun spot(pdf: File, index: Int, to: Int, from: Int = 0, password: String? = null) =
        PdfLinkSpots(pdf, password).use { it.spotOf(from, index, to) } ?: -1f

    @Test
    fun `a link goes to where the place it names is on its page, from the page's top`() {
        val guide = guide()

        // The note isn't a link, so PDFium counts the links from the one after it.
        assertEquals(0.5f, spot(guide, index = 0, to = 1), CLOSE)
        assertEquals(0.75f, spot(guide, index = 1, to = 1), CLOSE)
        assertEquals(0.25f, spot(guide, index = 2, to = 1), CLOSE)
    }

    @Test
    fun `a page drawn on its side is gone down by where the place's left is`() {
        assertEquals(0.25f, spot(guide(), index = 4, to = 2), CLOSE)
    }

    @Test
    fun `a link to a whole page, or that isn't there, goes to the page's top`() {
        val guide = guide()

        assertEquals(-1f, spot(guide, index = 3, to = 1))
        assertEquals(-1f, spot(guide, index = 5, to = 1))
        assertEquals(-1f, spot(guide, index = 0, to = 1, from = 1))
        assertEquals(-1f, spot(File(folder.root, "gone.pdf"), index = 0, to = 1))
    }

    @Test
    fun `a PDF locked with a password is read with it`() {
        val locked = guide(password = "loam")

        assertEquals(0.5f, spot(locked, index = 0, to = 1, password = "loam"), CLOSE)
        assertEquals(-1f, spot(locked, index = 0, to = 1))
    }

    @Test
    fun `the PDF stays open for the links after the first, and closed, it says nothing`() {
        val spots = PdfLinkSpots(guide(), null)

        assertEquals(0.5f, spots.spotOf(0, 0, 1) ?: -1f, CLOSE)
        assertEquals(0.75f, spots.spotOf(0, 1, 1) ?: -1f, CLOSE)
        spots.close()
        assertNull(spots.spotOf(0, 0, 1))
    }

    private companion object {
        /** How far a share of the page can be out, as PDFBox keeps places in whole points. */
        const val CLOSE = 0.002f
    }
}
