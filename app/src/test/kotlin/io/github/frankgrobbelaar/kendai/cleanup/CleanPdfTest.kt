package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDPageLabelRange
import com.tom_roush.pdfbox.pdmodel.common.PDPageLabels
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
            writer.add(
                writer.encode(Cleaned.Toned(Picture(listOf(Pages.text(300, 400))))),
                dpi = 100f,
            )
            writer.add(
                writer.encode(Cleaned.Bilevel(Picture(listOf(Pages.text(400, 600))))),
                dpi = 200f,
            )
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
    fun `a black and white page keeps each of its pixels, compressed as faxes are`() {
        val page = Plane(10, 2).apply { levels.fill(WHITE.toByte()) }
        page[0, 0] = 0
        page[9, 1] = 0
        PdfPagesWriter(folder.newFolder()).use { writer ->
            writer.add(writer.encode(Cleaned.Bilevel(Picture(listOf(page)))), dpi = 72f)
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            val image = imageOn(document.getPage(0))
            assertEquals(COSName.CCITTFAX_DECODE, image.cosObject.getItem(COSName.FILTER))
            val black = blackOf(image.image.toPicture().luminance())
            assertEquals(listOf(0 to 0, 9 to 1), black)
        }
    }

    @Test
    fun `a black and white page is written compactly`() {
        // An A4 page of text at 150 dpi, black and white.
        val page = Pages.text(1240, 1754, ink = 0, paper = WHITE)
        PdfPagesWriter(folder.newFolder()).use { writer ->
            writer.add(writer.encode(Cleaned.Bilevel(Picture(listOf(page)))), dpi = 150f)
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            val image = imageOn(document.getPage(0))
            val packed = (1240 + 7) / 8 * 1754
            val size = image.cosObject.length
            assertTrue("$size bytes", size < packed / 20)
            assertEquals(blackOf(page), blackOf(image.image.toPicture().luminance()))
        }
    }

    @Test
    fun `a grey page is written grey, and a colour one in colour`() {
        val grey = Pages.text(300, 400)
        val colour =
            Picture(listOf(Pages.text(300, 400), Pages.blank(300, 400), Pages.blank(300, 400)))
        PdfPagesWriter(folder.newFolder()).use { writer ->
            writer.add(writer.encode(Cleaned.Toned(Picture(listOf(grey)))), dpi = 100f)
            writer.add(writer.encode(Cleaned.Toned(colour)), dpi = 100f)
            writer.save(to)
        }

        PDDocument.load(to).use { document ->
            val (greyImage, colourImage) = document.pages.map(::imageOn)
            assertEquals(COSName.DCT_DECODE, greyImage.cosObject.getItem(COSName.FILTER))
            assertEquals(PDDeviceGray.INSTANCE, greyImage.colorSpace)
            assertEquals(8, greyImage.bitsPerComponent)
            val decoded = greyImage.image.toPicture().luminance()
            assertEquals(300 to 400, decoded.width to decoded.height)
            assertEquals(PDDeviceRGB.INSTANCE, colourImage.colorSpace)
        }
    }

    @Test
    fun `the outline goes to the pages its pages became, without those that went`() {
        PdfPagesWriter(folder.newFolder()).use { writer ->
            repeat(2) {
                writer.add(writer.encode(Cleaned.Toned(Picture(listOf(Pages.blank(60, 80))))), 72f)
            }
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
    fun `a PDF's own pages are put in order, turned, split and left out, as they are`() = runTest {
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
    fun `what points at a PDF's pages goes with them, and nothing at a page left out`() = runTest {
        val halves = listOf(Share(0f, 0f, 0.5f, 1f), Share(0.5f, 0f, 1f, 1f))
        val plan = listOf(KeptPage(0)) + halves.map { KeptPage(2, show = it) } + KeptPage(3)

        PdfRearranger.rearrange(pdfWithLinks(), plan, to, folder.newFolder())

        PDDocument.load(to).use { document ->
            val pages = document.pages.toList()
            val catalog = document.documentCatalog
            fun pageOf(destination: PDDestination?) =
                pages.indexOf((destination as PDPageDestination).page)
            // The page left out's outline and links go to the nearest page kept, its first half.
            val outline = catalog.documentOutline.children().map(::destinationOf)
            assertEquals(listOf(0, 1, 1, 3), outline.map(::pageOf))
            val (goTo, named) = pages[0].annotations.filterIsInstance<PDAnnotationLink>()
            assertEquals(1, pageOf((goTo.action as PDActionGoTo).destination))
            assertEquals(1, pageOf(named.destination))
            // Read without the form's defaults, which need the fonts left out of the APK.
            assertEquals(listOf("kept"), catalog.getAcroForm(null).fields.map { it.partialName })
            assertEquals(
                listOf("i", "1", "1", "2"),
                catalog.pageLabels.labelsByPageIndices.toList(),
            )
            assertNull(catalog.cosObject.getDictionaryObject(COSName.STRUCT_TREE_ROOT))
            assertNull(catalog.cosObject.getDictionaryObject(COSName.DESTS))
            // Each half has its own highlight, on it.
            val (first, second) = pages.subList(1, 3).map { it.annotations.single().cosObject }
            assertNotSame(first, second)
            assertSame(pages[2].cosObject, second.getDictionaryObject(COSName.P))
        }
        // Nothing points at the page left out, so it isn't saved.
        val saved = to.readBytes().toString(Charsets.ISO_8859_1)
        assertEquals(4, Regex("""/Type\s*/Page[^s]""").findAll(saved).count())
    }

    private fun destinationOf(item: PDOutlineItem): PDDestination? =
        (item.action as? PDActionGoTo)?.destination ?: item.destination

    /**
     * A PDF of four pages and what points at them: an outline, links, a named destination, a form,
     * page labels and a structure tree. Its second page is the one to leave out.
     */
    private fun pdfWithLinks(): File {
        val source = File(folder.root, "linked.pdf")
        PDDocument().use { document ->
            val pages = List(4) { PDPage(PDRectangle(400f, 300f)).also(document::addPage) }
            val catalog = document.documentCatalog
            val dests = COSDictionary().apply { setItem("two", fit(pages[1])) }
            catalog.cosObject.setItem(COSName.DESTS, dests)
            catalog.documentOutline = outline(pages)
            val (kept, gone) = widgets(document, pages)
            pages[0].annotations =
                listOf(kept, link(goTo(pages[1])), link(PDNamedDestination("two")))
            pages[1].annotations = listOf(gone)
            pages[2].annotations =
                listOf(PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT))
            catalog.pageLabels = romanThenDecimal(document)
            val tagged = COSDictionary().apply { setItem(COSName.PG, pages[1].cosObject) }
            val structure = COSDictionary().apply { setItem(COSName.K, tagged) }
            catalog.cosObject.setItem(COSName.STRUCT_TREE_ROOT, structure)
            document.save(source)
        }
        return source
    }

    private fun fit(page: PDPage) = PDPageFitDestination().apply { this.page = page }

    private fun goTo(page: PDPage) = PDActionGoTo().apply { destination = fit(page) }

    private fun link(action: PDActionGoTo) = PDAnnotationLink().apply { this.action = action }

    private fun link(destination: PDDestination) =
        PDAnnotationLink().apply { this.destination = destination }

    /**
     * An outline going to the top of the first of [pages], to a named destination, and to the third
     * and fourth pages, the third by an action.
     */
    private fun outline(pages: List<PDPage>) =
        PDDocumentOutline().apply {
            val top = PDPageXYZDestination().apply { page = pages[0] }
            addLast(PDOutlineItem().apply { destination = top })
            addLast(PDOutlineItem().apply { destination = PDNamedDestination("two") })
            addLast(PDOutlineItem().apply { action = goTo(pages[2]) })
            addLast(PDOutlineItem().apply { destination = fit(pages[3]) })
        }

    /** Pages labelled i and ii, then 1 on. */
    private fun romanThenDecimal(document: PDDocument) =
        PDPageLabels(document).apply {
            setLabelItem(0, PDPageLabelRange().apply { style = PDPageLabelRange.STYLE_ROMAN_LOWER })
            setLabelItem(2, PDPageLabelRange().apply { style = PDPageLabelRange.STYLE_DECIMAL })
        }

    /** A form with two fields, "kept" and "gone", and their widgets, on the first two [pages]. */
    private fun widgets(document: PDDocument, pages: List<PDPage>): List<PDAnnotationWidget> {
        val form = PDAcroForm(document).also { document.documentCatalog.acroForm = it }
        val fields = listOf("kept", "gone").map { PDTextField(form).apply { partialName = it } }
        form.fields = fields
        return fields.mapIndexed { i, field ->
            field.widgets.single().apply {
                rectangle = PDRectangle(10f, 10f, 40f, 10f)
                page = pages[i]
            }
        }
    }

    @Test
    fun `a PDF a password only protects from changes says so, and is kept without it`() = runTest {
        val source = File(folder.root, "protected.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage(PDRectangle(400f, 300f)))
            val policy =
                StandardProtectionPolicy(
                    "owner",
                    "",
                    AccessPermission().apply { setCanModify(false) },
                )
            document.protect(policy.apply { encryptionKeyLength = 128 })
            document.save(source)
        }

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder())

        assertTrue(PdfPageSource.protectedFromChanges(source, folder.newFolder()))
        assertFalse(PdfPageSource.protectedFromChanges(to, folder.newFolder()))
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

    @Test
    fun `Shrink keeps a PDF's text, and shrinks only its oversized pictures`() = runTest {
        val random = kotlin.random.Random(4)
        // Grain, which a JPEG keeps smaller than Flate does, 600 pixels drawn an inch wide.
        val big = Plane(600, 600).apply { random.nextBytes(levels) }
        val small = Plane(100, 100).apply { random.nextBytes(levels) }
        val source = picturesPdf("Big" to big, "Small" to small)
        val smallBytes = rawPicture(source, "Small")

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder(), shrink = true)

        PDDocument.load(to).use { document ->
            val page = document.getPage(0)
            val drawing = page.contents.readBytes().decodeToString()
            assertTrue(drawing, "(Loomings) Tj" in drawing)
            assertNotNull(page.resources.cosObject.getCOSDictionary(COSName.FONT))
            val shrunk = page.resources.getXObject(COSName.getPDFName("Big")) as PDImageXObject
            assertEquals(300 to 300, shrunk.width to shrunk.height)
            assertEquals(COSName.DCT_DECODE, shrunk.cosObject.getItem(COSName.FILTER))
            assertEquals(PDDeviceGray.INSTANCE, shrunk.colorSpace)
        }
        assertArrayEquals(smallBytes, rawPicture(to, "Small"))
        assertTrue("${to.length()} against ${source.length()}", to.length() < source.length() / 2)
    }

    @Test
    fun `Shrink follows a form drawn within itself only so deep, and still shrinks`() = runTest {
        val big = Plane(600, 600).apply { kotlin.random.Random(8).nextBytes(levels) }
        val pictures = picturesPdf("Big" to big)
        // A form that draws itself, as a damaged PDF's can, drawn on the page too.
        val source = File(folder.root, "loop.pdf")
        PDDocument.load(pictures).use { document ->
            val page = document.getPage(0)
            val loop = PDFormXObject(document)
            loop.bBox = PDRectangle(10f, 10f)
            loop.resources = PDResources().apply { put(COSName.getPDFName("Loop"), loop) }
            loop.stream.createOutputStream().use { it.write("/Loop Do".toByteArray()) }
            page.resources.put(COSName.getPDFName("Loop"), loop)
            val drawing = page.contents.readBytes().decodeToString() + " /Loop Do"
            page.setContents(PDStream(document, drawing.toByteArray().inputStream()))
            document.save(source)
        }

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder(), shrink = true)

        PDDocument.load(to).use { document ->
            val resources = document.getPage(0).resources
            val shrunk = resources.getXObject(COSName.getPDFName("Big")) as PDImageXObject
            assertEquals(300, shrunk.width)
        }
    }

    @Test
    fun `Shrink keeps an oversized picture as it was if it wouldn't come out smaller`() = runTest {
        // A blank picture, which Flate keeps in a few hundred bytes.
        val blank = Plane(600, 600).apply { levels.fill(WHITE.toByte()) }
        val source = picturesPdf("Blank" to blank)
        val bytes = rawPicture(source, "Blank")

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder(), shrink = true)

        assertArrayEquals(bytes, rawPicture(to, "Blank"))
    }

    @Test
    fun `Shrink keeps every pixel of a black and white picture, saved again as a fax if smaller`() =
        runTest {
            // 601 pixels drawn an inch wide, its rows not whole bytes, with lines a pixel wide and
            // a patch of 25% halftone, which a picture made smaller loses or turns black.
            val scan =
                Plane(601, 600).apply {
                    for (y in 0 until height) {
                        for (x in 0 until width) {
                            val dot = x in 100..199 && y in 100..199 && x % 4 < 2 && y % 4 < 2
                            this[x, y] = if (dot || x == 301 || y == 451) 0 else WHITE
                        }
                    }
                }
            // In hex, as an old PDF might keep it, which a fax is far smaller than; and a fax
            // already, which saving again makes no smaller.
            val source = pdfOf("Hex" to { hexPicture(it, scan) }, "Fax" to { faxPicture(it, scan) })
            val fax = rawPicture(source, "Fax")

            PdfRearranger.rearrange(
                source,
                listOf(KeptPage(0)),
                to,
                folder.newFolder(),
                shrink = true,
            )

            PDDocument.load(to).use { document ->
                val resources = document.getPage(0).resources
                val saved = resources.getXObject(COSName.getPDFName("Hex")) as PDImageXObject
                assertEquals(COSName.CCITTFAX_DECODE, saved.cosObject.getItem(COSName.FILTER))
                assertEquals(scan.width to scan.height, saved.width to saved.height)
                val bits = saved.createInputStream().use { it.readBytes() }
                val changed =
                    (0 until scan.width * scan.height).count {
                        isBlack(bits, scan.width, it) !=
                            (scan[it % scan.width, it / scan.width] == 0)
                    }
                assertEquals(0, changed)
            }
            assertArrayEquals(fax, rawPicture(to, "Fax"))
        }

    /** Black and white [plane] as a picture in hex, as an old PDF might keep one. */
    private fun hexPicture(document: PDDocument, plane: Plane): PDImageXObject =
        PDImageXObject(
            document,
            (bitsOf(plane).toHexString() + ">").byteInputStream(),
            COSName.ASCII_HEX_DECODE,
            plane.width,
            plane.height,
            1,
            PDDeviceGray.INSTANCE,
        )

    /** Black and white [plane] as a fax. */
    private fun faxPicture(document: PDDocument, plane: Plane): PDImageXObject =
        PDImageXObject(
                document,
                fax(plane).inputStream(),
                COSName.CCITTFAX_DECODE,
                plane.width,
                plane.height,
                1,
                PDDeviceGray.INSTANCE,
            )
            .apply {
                cosObject.setItem(COSName.DECODE_PARMS, faxParameters(plane.width, plane.height))
            }

    /**
     * [plane]'s pixels as a black and white picture's bits, a row at a time in whole bytes, the
     * first pixel in a byte's high bit and 0 for black, as grey has it.
     */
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

    /** Whether pixel [at], counting row by row, is black in [bits] of a picture [width] wide. */
    private fun isBlack(bits: ByteArray, width: Int, at: Int): Boolean {
        val x = at % width
        val byte = bits[at / width * ((width + 7) / 8) + x / 8].toInt()
        return byte and (0x80 ushr (x % 8)) == 0
    }

    /**
     * A letter-size PDF of one page, with a line of text and these grey [pictures], deflated, each
     * drawn an inch wide.
     */
    private fun picturesPdf(vararg pictures: Pair<String, Plane>): File =
        pdfOf(
            *pictures
                .map { (name, plane) ->
                    name to
                        { document: PDDocument ->
                            flateImage(document, plane.levels, plane, PDDeviceGray.INSTANCE)
                        }
                }
                .toTypedArray()
        )

    /** [levels], deflated, as a picture as big as [size] in [colours]. */
    private fun flateImage(
        document: PDDocument,
        levels: ByteArray,
        size: Plane,
        colours: com.tom_roush.pdfbox.pdmodel.graphics.color.PDColorSpace,
    ): PDImageXObject {
        val deflated = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(deflated).use { it.write(levels) }
        return PDImageXObject(
            document,
            deflated.toByteArray().inputStream(),
            COSName.FLATE_DECODE,
            size.width,
            size.height,
            8,
            colours,
        )
    }

    /** A letter-size PDF of one page with a line of text and [pictures], each an inch wide. */
    private fun pdfOf(vararg pictures: Pair<String, (PDDocument) -> PDImageXObject>): File {
        val file = File(folder.root, "pictures.pdf")
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            val resources = com.tom_roush.pdfbox.pdmodel.PDResources()
            val drawing = StringBuilder()
            pictures.forEachIndexed { i, (name, made) ->
                val image = made(document)
                resources.put(COSName.getPDFName(name), image)
                drawing.append("q 72 0 0 72 ${72 + 100 * i} 600 cm /$name Do Q ")
            }
            val font =
                COSDictionary().apply {
                    setItem(COSName.TYPE, COSName.FONT)
                    setItem(COSName.SUBTYPE, COSName.TYPE1)
                    setName(COSName.BASE_FONT, "Helvetica")
                }
            resources.cosObject.setItem(
                COSName.FONT,
                COSDictionary().apply { setItem(COSName.getPDFName("F1"), font) },
            )
            drawing.append("BT /F1 12 Tf 72 500 Td (Loomings) Tj ET")
            page.resources = resources
            page.setContents(
                com.tom_roush.pdfbox.pdmodel.common.PDStream(
                    document,
                    drawing.toString().toByteArray().inputStream(),
                )
            )
            document.save(file)
        }
        return file
    }

    /** The bytes of the picture called [name] on [pdf]'s first page, as they're saved. */
    private fun rawPicture(pdf: File, name: String): ByteArray =
        PDDocument.load(pdf).use { document ->
            val resources = document.getPage(0).resources
            val image = resources.getXObject(COSName.getPDFName(name)) as PDImageXObject
            image.cosObject.createRawInputStream().use { it.readBytes() }
        }

    @Test
    fun `Shrink keeps a picture's ICC profile`() = runTest {
        // A photo in colour, as a JPEG with an ICC profile of red, green and blue.
        val random = kotlin.random.Random(6)
        val photo =
            jpegOf(Picture(List(3) { Plane(600, 600).apply { random.nextBytes(levels) } }), 95)
        val source =
            pdfOf(
                "Photo" to
                    { document ->
                        val image =
                            PDImageXObject(
                                document,
                                photo.inputStream(),
                                COSName.DCT_DECODE,
                                600,
                                600,
                                8,
                                PDDeviceRGB.INSTANCE,
                            )
                        val profile =
                            document.document.createCOSStream().apply { setInt(COSName.N, 3) }
                        val colours =
                            COSArray().apply {
                                add(COSName.ICCBASED)
                                add(profile)
                            }
                        image.apply { cosObject.setItem(COSName.COLORSPACE, colours) }
                    }
            )

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder(), shrink = true)

        PDDocument.load(to).use { document ->
            val resources = document.getPage(0).resources
            val shrunk = resources.getXObject(COSName.getPDFName("Photo")) as PDImageXObject
            assertEquals(300, shrunk.width)
            val colours = shrunk.cosObject.getDictionaryObject(COSName.COLORSPACE)
            assertEquals(COSName.ICCBASED, (colours as COSArray).getObject(0))
        }
    }

    @Test
    fun `Shrink keeps a picture's few coloured pixels in colour`() = runTest {
        // A grey scan with a small blue signature, a ninth of a percent of it.
        val grey = ByteArray(600 * 600).also(kotlin.random.Random(7)::nextBytes)
        val rgb =
            ByteArray(600 * 600 * 3) { i ->
                val pixel = i / 3
                val signature = pixel / 600 in 290 until 310 && pixel % 600 in 290 until 310
                if (signature) (if (i % 3 == 2) 230 else 20).toByte() else grey[pixel]
            }
        val source =
            pdfOf("Signed" to { flateImage(it, rgb, Plane(600, 600), PDDeviceRGB.INSTANCE) })

        PdfRearranger.rearrange(source, listOf(KeptPage(0)), to, folder.newFolder(), shrink = true)

        PDDocument.load(to).use { document ->
            val resources = document.getPage(0).resources
            val signed = resources.getXObject(COSName.getPDFName("Signed")) as PDImageXObject
            assertEquals(300, signed.width)
            assertEquals(
                COSName.DEVICERGB,
                signed.cosObject.getDictionaryObject(COSName.COLORSPACE),
            )
            val jpeg = signed.cosObject.createRawInputStream().use { it.readBytes() }
            val pixel =
                android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    .getPixel(150, 150)
            // Coloured still. Its hue isn't checked: PDFBox's Android port fills its bitmaps a byte
            // at a time, which Robolectric reads in another order than a phone does.
            assertTrue(
                "Signature ${Integer.toHexString(pixel)}",
                abs((pixel and 0xFF) - (pixel shr 16 and 0xFF)) > 100,
            )
        }
    }

    /** Where [plane]'s black pixels are. */
    private fun blackOf(plane: Plane): List<Pair<Int, Int>> =
        (0 until plane.height).flatMap { y ->
            (0 until plane.width).filter { x -> plane[x, y] < LEVELS / 2 }.map { x -> x to y }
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
