package io.github.frankgrobbelaar.kendai.books

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDestinationNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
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
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Where a PDF's links go on the pages they go to, as PDFBox reads it where PDFium can't. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PdfLinkSpotsTest {
    @get:Rule val folder = TemporaryFolder()

    /** Where PDFBox keeps the streams it reads. */
    private val scratch by lazy { folder.newFolder("pdf-links") }

    /** What's in [scratch]. */
    private fun kept(): List<String> = scratch.list().orEmpty().toList()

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
            val soil = placeOn(second, top = 594)
            document.documentCatalog.names =
                PDDocumentNameDictionary(document.documentCatalog).apply {
                    dests = PDDestinationNameTreeNode().apply { names = mapOf("soil" to soil) }
                }
            first.annotations =
                listOf(
                    PDAnnotationText().placed(),
                    link(placeOn(second, top = 396)),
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
                    link(placeOn(third, left = 153)),
                    link(placeOn(second, left = 459, top = 198)),
                    link(placeOn(third, left = 153, top = 198)),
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

    /**
     * A PDF of two pages whose first links to the place called "soil", a third of the way down the
     * second, kept in the tree of names that [tree] makes of the place, as it's written.
     */
    private fun named(tree: (soil: COSArray) -> COSDictionary): File {
        val file = folder.newFile()
        PDDocument().use { document ->
            repeat(2) { document.addPage(PDPage(PDRectangle.LETTER)) }
            val (first, second) = document.pages.toList()
            val soil =
                PDPageXYZDestination().apply {
                    page = second
                    top = 528
                }
            val names = COSDictionary().apply { setItem(COSName.DESTS, tree(soil.cosObject)) }
            document.documentCatalog.cosObject.setItem(COSName.NAMES, names)
            first.annotations = listOf(link(PDNamedDestination("soil")))
            document.save(file)
        }
        return file
    }

    /** A node of a tree of names that holds [name] and its [value]. */
    private fun leaf(name: String, value: COSBase) =
        COSDictionary().apply {
            setItem(
                COSName.NAMES,
                COSArray().apply {
                    add(COSString(name))
                    add(value)
                },
            )
        }

    /** A node of a tree of names over [kids], which say they hold the names [from] to [to]. */
    private fun node(vararg kids: COSDictionary, from: String = "a", to: String = "z") =
        COSDictionary().apply {
            setItem(COSName.KIDS, COSArray().apply { kids.forEach(::add) })
            setItem(
                COSName.LIMITS,
                COSArray().apply {
                    add(COSString(from))
                    add(COSString(to))
                },
            )
        }

    /**
     * A place on [page], [left] and [top] points from its bottom-left corner, where they're said.
     */
    private fun placeOn(page: PDPage, left: Int? = null, top: Int? = null) =
        PDPageXYZDestination().apply {
            this.page = page
            left?.let { this.left = it }
            top?.let { this.top = it }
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
        spotAt(pdf, index, to, from, password)?.down ?: -1f

    /** Where on page [to] link [index] on page [from] of [pdf], opened with [password], goes. */
    private fun spotAt(pdf: File, index: Int, to: Int, from: Int = 0, password: String? = null) =
        PdfLinkSpots(pdf, password, scratch).use { it.spotOf(from, index, to) }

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
    fun `a link goes across to where the place's left is too, as the page is drawn, if it says`() {
        val guide = guide()
        val upright = spotAt(guide, index = 5, to = 1)
        val turned = spotAt(guide, index = 6, to = 2)

        assertEquals(0.75f, upright?.across ?: -1f, CLOSE)
        assertEquals(0.75f, upright?.down ?: -1f, CLOSE)
        // On its side, the page's bottom is drawn at its left, so how far up the place is goes
        // across.
        assertEquals(0.25f, turned?.across ?: -1f, CLOSE)
        assertEquals(0.25f, turned?.down ?: -1f, CLOSE)
        // A place that says only how far down says nothing of across.
        assertNull(spotAt(guide, index = 0, to = 1)?.across)
    }

    @Test
    fun `a link to a whole page, or that isn't there, goes to the page's top`() {
        val guide = guide()

        assertEquals(-1f, spot(guide, index = 3, to = 1))
        assertEquals(-1f, spot(guide, index = 7, to = 1))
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
        val spots = PdfLinkSpots(guide(), null, scratch)

        assertEquals(0.5f, spots.spotOf(0, 0, 1)?.down ?: -1f, CLOSE)
        assertEquals(0.75f, spots.spotOf(0, 1, 1)?.down ?: -1f, CLOSE)
        spots.close()
        assertNull(spots.spotOf(0, 0, 1))
    }

    @Test
    fun `a place is found down a tree of names, in the branches whose names it's between`() {
        val tree = named { soil ->
            // The first branch says it holds names from "a" to "m", so its "soil" isn't looked at.
            node(node(leaf("soil", COSArray()), to = "m"), node(leaf("soil", soil), from = "n"))
        }

        assertEquals(1 / 3f, spot(tree, index = 0, to = 1), CLOSE)
    }

    @Test
    fun `a tree of names that loops back on itself is walked once, and one deeper than any PDF's isn't`() {
        val looped = named { soil ->
            COSDictionary().also { top ->
                // Its first kid is itself, and the place is in its second.
                top.setItem(
                    COSName.KIDS,
                    COSArray().apply {
                        add(top)
                        add(leaf("soil", soil))
                    },
                )
            }
        }
        val deep = named { soil -> (1..40).fold(leaf("soil", soil)) { kid, _ -> node(kid) } }

        assertEquals(1 / 3f, spot(looped, index = 0, to = 1), CLOSE)
        assertEquals(-1f, spot(deep, index = 0, to = 1))
    }

    @Test
    fun `a PDF whose tree of pages loops back on itself goes nowhere, rather than stopping kendai`() {
        val looped = folder.newFile()
        PDDocument.load(guide()).use { document ->
            val pages = document.documentCatalog.cosObject.getDictionaryObject(COSName.PAGES)
            // The tree's first kid is itself, which PDFBox follows until the stack runs out.
            ((pages as COSDictionary).getDictionaryObject(COSName.KIDS) as COSArray).add(0, pages)
            document.save(looped)
        }

        assertEquals(-1f, spot(looped, index = 0, to = 1))
    }

    @Test
    fun `a PDF PDFBox can't open goes nowhere, and its file is let go, whatever stopped it`() {
        val deep = nested(depth = 500_000)

        assertEquals(-1f, spot(deep, index = 0, to = 0))
        // A file that's still open can't be deleted on Windows.
        assertTrue(deep.delete())
    }

    /**
     * A PDF of one page whose catalog holds an array [depth] arrays deep, which PDFBox reads into
     * as it opens the PDF, until the stack runs out.
     */
    private fun nested(depth: Int): File {
        val objects =
            listOf(
                "<< /Type /Catalog /Pages 2 0 R /Deep ${"[".repeat(depth)}${"]".repeat(depth)} >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>",
            )
        val pdf = StringBuilder().appendLine("%PDF-1.4")
        val starts = objects.mapIndexed { at, body ->
            pdf.length.also {
                pdf.appendLine("${at + 1} 0 obj").appendLine(body).appendLine("endobj")
            }
        }
        val xref = pdf.length
        pdf.appendLine("xref").appendLine("0 ${objects.size + 1}").appendLine("0000000000 65535 f ")
        for (start in starts) pdf.appendLine("${start.toString().padStart(10, '0')} 00000 n ")
        pdf.appendLine("trailer").appendLine("<< /Size ${objects.size + 1} /Root 1 0 R >>")
        pdf.appendLine("startxref").appendLine("$xref").appendLine("%%EOF")
        return folder.newFile().apply { writeText(pdf.toString(), Charsets.ISO_8859_1) }
    }

    @Test
    fun `a page with links opens the PDF ahead, in the background, and keeps it open for minutes`() =
        runTest {
            val spots =
                PdfLinkSpots(
                    guide(),
                    null,
                    scratch,
                    context = StandardTestDispatcher(testScheduler),
                )

            spots.openAhead()
            assertFalse(spots.isOpen)
            runCurrent()
            assertTrue(spots.isOpen)
            // Shown again four minutes on, it's kept a while longer.
            advanceTimeBy(4 * MINUTE)
            spots.openAhead()
            runCurrent()
            advanceTimeBy(4 * MINUTE)
            assertTrue(spots.isOpen)
            assertEquals(0.5f, spots.spotOf(0, 0, 1)?.down ?: -1f, CLOSE)
            advanceTimeBy(5 * MINUTE + 1)
            assertFalse(spots.isOpen)
            spots.close()
        }

    @Test
    fun `the PDF is let go once no link's been asked for a while, and opened again for the next`() =
        runTest {
            val spots =
                PdfLinkSpots(guide(), null, scratch, IDLE, StandardTestDispatcher(testScheduler))

            assertEquals(0.5f, spots.spotOf(0, 0, 1)?.down ?: -1f, CLOSE)
            advanceTimeBy(IDLE - 1)
            assertTrue(spots.isOpen)
            advanceTimeBy(2)
            assertFalse(spots.isOpen)
            assertEquals(0.75f, spots.spotOf(0, 1, 1)?.down ?: -1f, CLOSE)
            spots.close()
        }

    @Test
    fun `a PDF locked with a password stays open, as the password is let go once it's open`() =
        runTest {
            val locked = guide(password = "loam")
            val spots =
                PdfLinkSpots(locked, "loam", scratch, IDLE, StandardTestDispatcher(testScheduler))

            assertEquals(0.5f, spots.spotOf(0, 0, 1)?.down ?: -1f, CLOSE)
            advanceTimeBy(IDLE * 2)
            assertTrue(spots.isOpen)
            assertEquals(0.75f, spots.spotOf(0, 1, 1)?.down ?: -1f, CLOSE)
            spots.close()
        }

    @Test
    fun `a PDF over the size opened ahead opens as a link's followed, and stays open for the next`() =
        runTest {
            val guide = guide()
            val spots =
                PdfLinkSpots(
                    guide,
                    null,
                    scratch,
                    IDLE,
                    StandardTestDispatcher(testScheduler),
                    mostAhead = guide.length() - 1,
                )

            spots.openAhead()
            runCurrent()
            assertFalse(spots.isOpen)
            assertEquals(0.5f, spots.spotOf(0, 0, 1)?.down ?: -1f, CLOSE)
            advanceTimeBy(IDLE - 1)
            assertEquals(0.75f, spots.spotOf(0, 1, 1)?.down ?: -1f, CLOSE)
            assertTrue(spots.isOpen)
            spots.close()
        }

    @Test
    fun `pages with links shown while the PDF opens ahead leave it to, rather than each opening it`() {
        val waiting = mutableListOf<Runnable>()
        val spots = PdfLinkSpots(guide(), null, scratch, context = held(waiting))

        repeat(3) { spots.openAhead() }

        assertEquals(1, waiting.size)
        spots.close()
    }

    @Test
    fun `what PDFBox copies as it opens a PDF goes in kendai's own folder, and goes with the PDF`() {
        val spots = PdfLinkSpots(drawn(), null, scratch)

        assertNull(spots.spotOf(0, 0, 0))
        assertTrue(spots.isOpen)
        assertEquals(1, kept().size)
        spots.close()
        assertEquals(emptyList<String>(), kept())
    }

    @Test
    fun `a PDF closed as it opens ahead stays closed, keeping nothing, whichever comes first`() {
        val waiting = mutableListOf<Runnable>()
        val spots = PdfLinkSpots(drawn(), null, scratch, context = held(waiting))
        spots.openAhead()

        val opening = thread { waiting.single().run() }
        spots.close()
        opening.join()

        assertFalse(spots.isOpen)
        assertNull(spots.spotOf(0, 0, 0))
        assertEquals(emptyList<String>(), kept())
    }

    @Test
    fun `the PDF is let go as kendai goes into the background, unless it's locked`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val spots = PdfLinkSpots(guide(), null, scratch, context = dispatcher)
        val locked = PdfLinkSpots(guide(password = "loam"), "loam", scratch, context = dispatcher)
        spots.spotOf(0, 0, 1)
        locked.spotOf(0, 0, 1)

        spots.letGo()
        locked.letGo()
        runCurrent()

        assertFalse(spots.isOpen)
        assertTrue(locked.isOpen)
        // It's opened again as it's next wanted.
        assertEquals(0.75f, spots.spotOf(0, 1, 1)?.down ?: -1f, CLOSE)
        spots.close()
        locked.close()
    }

    /** A dispatcher that runs nothing, keeping what it's given to run in [waiting]. */
    private fun held(waiting: MutableList<Runnable>) =
        object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                waiting += block
            }
        }

    /** A PDF of one page with something drawn on it, in a stream, which PDFBox copies. */
    private fun drawn(): File {
        val file = folder.newFile()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            PDPageContentStream(document, page).use {
                it.addRect(72f, 72f, 144f, 144f)
                it.fill()
            }
            document.save(file)
        }
        return file
    }

    private companion object {
        /** How long the PDF is kept open in the tests after a link's asked for. */
        const val IDLE = 30_000L

        const val MINUTE = 60_000L

        /** How far a share of the page can be out, as PDFBox keeps places in whole points. */
        const val CLOSE = 0.002f
    }
}
