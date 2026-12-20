package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanerTest {
    @get:Rule val folder = TemporaryFolder()

    private val scans =
        FakePdfPages(
            listOf(
                Pages.text(),
                Pages.blank(),
                Pages.sideBySide(Pages.text(seed = 2), Pages.text(seed = 3)),
            )
        )

    @Test
    fun `a PDF's pages drawn again make a new PDF, without its blank pages, its spreads split`() =
        runTest {
            val to = File(folder.root, "clean.pdf")
            val cleanup = Cleanup(Fixes(split = true), pages = List(3) { PlannedPage(it) })
            var progress = 0f

            val made =
                cleanPages(File("scans.pdf"), scans, cleanup, to, folder.newFolder()) {
                    progress = it.done
                }

            assertEquals(listOf(Piece(0), Piece(2, Half.Left), Piece(2, Half.Right)), made.uncut())
            // Each says how it was cut from its page, so what was drawn on it goes with it.
            assertEquals(0.5f, made[1].cut.part.right, 0.06f)
            assertTrue(made[0].cut.keeps != Share.Whole)
            assertEquals(1f, progress)
            PDDocument.load(to).use { document ->
                assertEquals(3, document.numberOfPages)
                assertEquals("Scans", document.documentInformation.title)
                val outline = document.documentCatalog.documentOutline.children().toList()
                // The blank page's line goes to the nearest page kept, the later of two as near.
                assertEquals(
                    listOf("Start" to 0, "Blank" to 1, "Spread" to 1),
                    outline.map {
                        it.title to document.pages.indexOf(it.findDestinationPage(document))
                    },
                )
            }
        }

    @Test
    fun `Shrink draws a 600 dpi colour scan again at 300 dpi, smaller`() = runTest {
        // A page 2 by 3 inches, scanned at 600 dpi.
        val scan = FakePdfPages(listOf(Pages.text(1200, 1800)), dpi = 600f, colour = true)
        val shrunk = File(folder.root, "shrunk.pdf")
        val kept = File(folder.root, "kept.pdf")
        val pages = listOf(PlannedPage(0))

        cleanPages(
            File("scan.pdf"),
            scan,
            Cleanup(Fixes.forScans, pages),
            shrunk,
            folder.newFolder(),
        ) {}
        cleanPages(
            File("scan.pdf"),
            scan,
            Cleanup(Fixes.forScans.copy(shrink = false), pages),
            kept,
            folder.newFolder(),
        ) {}

        PDDocument.load(shrunk).use { document ->
            val page = document.getPage(0)
            val image =
                page.resources.getXObject(page.resources.xObjectNames.single()) as PDImageXObject
            val inches = page.mediaBox.width / 72 to page.mediaBox.height / 72
            assertEquals(300f, image.width / inches.first, 1f)
            assertEquals(300f, image.height / inches.second, 1f)
            assertEquals(PDDeviceRGB.INSTANCE, image.colorSpace)
        }
        assertTrue(
            "${shrunk.length()} against ${kept.length()}",
            shrunk.length() < kept.length() / 2,
        )
    }

    /** These pieces, without how they were cut. */
    private fun List<Piece>.uncut() = map { it.copy(cut = Cut()) }

    @Test
    fun `a blank page put back is kept`() = runTest {
        val to = File(folder.root, "clean.pdf")
        val pages = listOf(PlannedPage(0), PlannedPage(1, keepBlank = true))

        val made =
            cleanPages(File("scans.pdf"), scans, Cleanup(Fixes(), pages), to, folder.newFolder()) {}

        assertEquals(listOf(Piece(0), Piece(1)), made.uncut())
    }

    @Test
    fun `a PDF whose pages aren't drawn again keeps them, its spreads cut in two`() = runTest {
        val source = File(folder.root, "scans.pdf")
        PDDocument().use { document ->
            for (width in listOf(432f, 432f, 864f)) document.addPage(
                PDPage(PDRectangle(width, 576f))
            )
            document.save(source)
        }
        val to = File(folder.root, "clean.pdf")
        val fixes =
            Fixes(straighten = false, crop = false, whiten = false, sharpen = false, split = true)
        val cleanup = Cleanup(fixes, pages = listOf(PlannedPage(2), PlannedPage(1), PlannedPage(0)))

        val made = cleanPages(source, scans, cleanup, to, folder.newFolder()) {}

        assertEquals(listOf(Piece(2, Half.Left), Piece(2, Half.Right), Piece(0)), made.uncut())
        PDDocument.load(to).use { document ->
            val (left, right, first) = document.pages.toList()
            assertEquals(left.cropBox.upperRightX, right.cropBox.lowerLeftX, 0.01f)
            assertTrue(left.cropBox.upperRightX in 864 * 0.45f..864 * 0.55f)
            assertEquals(432f, first.cropBox.width, 0.01f)
        }
    }

    @Test
    fun `pictures shrunk in place say how far they've got, and stop when asked`() = runTest {
        // Three scanned pages, each a picture of grain drawn at 600 dpi.
        val source = File(folder.root, "scans.pdf")
        PDDocument().use { document ->
            repeat(3) { i ->
                val page = PDPage(PDRectangle.LETTER).also(document::addPage)
                val grain = Plane(600, 600).apply { Random(i).nextBytes(levels) }
                val picture = JPEGFactory.createFromByteArray(document, jpeg(grain, 90))
                PDPageContentStream(document, page).use {
                    it.drawImage(picture, 72f, 600f, 72f, 72f)
                }
            }
            document.save(source)
        }
        // Only Shrink, so nothing looks at the pages, and the pictures take all of the progress.
        val fixes = Fixes.forText.copy(dropBlank = false, shrink = true)
        val cleanup = Cleanup(fixes, List(3) { PlannedPage(it) })
        val pages = FakePdfPages(List(3) { Pages.text() })
        val steps = mutableListOf<Float>()

        cleanPages(source, pages, cleanup, File(folder.root, "clean.pdf"), folder.newFolder()) {
            steps += it.done
        }

        assertEquals(listOf(0f, 1f / 3, 2f / 3, 1f), steps.distinct())
        val stopped = File(folder.root, "stopped.pdf")
        val told = mutableListOf<Float>()
        lateinit var work: Job
        work = launch {
            cleanPages(source, pages, cleanup, stopped, folder.newFolder()) {
                told += it.done
                if (it.done > 0f) work.cancel()
            }
        }
        work.join()
        // Stopped after its first picture, it wrote nothing.
        assertTrue(work.isCancelled)
        assertEquals(listOf(0f, 1f / 3), told.distinct())
        assertFalse(stopped.exists())
    }

    @Test
    fun `a book Clean up trips over in a way nobody foresaw is damaged, and one too big says so`() =
        runTest {
            val source = File(folder.root, "Scan.pdf").apply { writeText("A scan") }
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))
            suspend fun failureFrom(trouble: Throwable): ConvertFailure? {
                val pages =
                    object : PdfPages by FakePdfPages(listOf(Pages.text())) {
                        override suspend fun draw(
                            index: Int,
                            longest: Int?,
                            shrunk: Boolean,
                            annotations: Boolean,
                        ): DrawnPage = throw trouble
                    }
                val cleaner = BookCleaner { _, _, _ -> pages }
                val to = File(folder.newFolder(), "clean.pdf")
                val failure = runCatching { cleaner.clean(source, BookFormat.Pdf, cleanup, to) {} }
                assertFalse(to.exists())
                return (failure.exceptionOrNull() as? ConvertException)?.why
            }

            assertEquals(ConvertFailure.Damaged, failureFrom(StackOverflowError("A loop")))
            assertEquals(ConvertFailure.TooBig, failureFrom(OutOfMemoryError("A huge page")))
        }

    @Test
    fun `a PDF of blank pages alone says so, rather than leaving nothing`() = runTest {
        val blank = FakePdfPages(listOf(Pages.blank(), Pages.blank(seed = 2)))
        val cleanup = Cleanup(Fixes(), pages = List(2) { PlannedPage(it) })

        val to = File(folder.root, "clean.pdf")

        val failure = runCatching {
            cleanPages(File("blank.pdf"), blank, cleanup, to, folder.newFolder()) {}
        }

        assertEquals(ConvertFailure.Blank, (failure.exceptionOrNull() as? ConvertException)?.why)
    }

    @Test
    fun `a page scanned under 200 dpi has its text read scaled up to 300, its words in place`() =
        runTest {
            // A page 2 by 3 inches, scanned at 150 dpi, drawn again but not cropped, so the page
            // read is the page as it's kept, scaled.
            val scan = FakePdfPages(listOf(Pages.text(300, 450)), dpi = 150f)
            val engine = FakeRecogniser()
            val fixes = Fixes(straighten = false, crop = false, recognise = true)
            val cleanup = Cleanup(fixes, listOf(PlannedPage(0)), languages = listOf("eng"))
            val to = File(folder.root, "clean.pdf")

            cleanPages(
                File("scan.pdf"),
                scan,
                cleanup,
                to,
                folder.newFolder(),
                recogniser = { engine },
            ) {}

            assertEquals(listOf(FakeRecogniser.Read(600, 900, 300f)), engine.pages)
            PDDocument.load(to).use { document ->
                val page = document.pages.single()
                val (word) = textOn(page)
                // Where the engine found it on the page it read, on the page as it is.
                val (width, height) = page.mediaBox.width to page.mediaBox.height
                assertEquals(width * 0.1f, word.box.left, 0.5f)
                assertEquals(width * 0.4f, word.box.right, 0.5f)
                assertEquals(height * 0.9f, word.box.top, 0.5f)
                assertEquals(height * 0.85f, word.box.bottom, 0.5f)
            }
        }

    @Test
    fun `Recognise text lays the words read over each page drawn again, read as it's drawn`() =
        runTest {
            // Pages 2 by 3 inches, scanned at 400 dpi, the most a PDF's pages are drawn at: three,
            // the second left out.
            val scan = FakePdfPages(List(3) { Pages.text(800, 1200, seed = it) }, dpi = 400f)
            val engine = FakeRecogniser()
            var languages = emptyList<String>()
            val cleanup =
                Cleanup(
                    Fixes(recognise = true),
                    listOf(PlannedPage(0), PlannedPage(2)),
                    languages = listOf("eng", "deu"),
                )
            val to = File(folder.root, "clean.pdf")
            val steps = mutableListOf<CleanProgress>()

            cleanPages(
                File("scan.pdf"),
                scan,
                cleanup,
                to,
                folder.newFolder(),
                recogniser = {
                    languages = it
                    engine
                },
            ) {
                steps += it
            }

            assertEquals(listOf("eng", "deu"), languages)
            assertEquals(listOf(400f, 400f), engine.pages.map { it.dpi })
            assertEquals(1, engine.closed)
            PDDocument.load(to).use { document ->
                for (page in document.pages) {
                    val (word) = textOn(page)
                    assertEquals("Kendai", word.text)
                    assertTrue(word.invisible)
                    // Where the engine found it on the page, from a tenth of the way across and
                    // down to 40% across and 15% down.
                    val (width, height) = page.mediaBox.width to page.mediaBox.height
                    assertEquals(width * 0.1f, word.box.left, 0.5f)
                    assertEquals(width * 0.4f, word.box.right, 0.5f)
                    assertEquals(height * 0.9f, word.box.top, 0.5f)
                    assertEquals(height * 0.85f, word.box.bottom, 0.5f)
                }
            }
            // It says which of the book's own pages it's reading as it goes, never going back.
            assertEquals(
                listOf(Reading(1, 3), Reading(3, 3)),
                steps.mapNotNull { it.reading }.distinct(),
            )
            assertTrue(steps.zipWithNext().all { (a, b) -> a.done <= b.done })
            assertEquals(1f, steps.last().done)
        }

    @Test
    fun `a scan's page kept as it is keeps its picture's bytes, with the words read on it`() =
        runTest {
            val source = File(folder.root, "scan.pdf")
            val picture = jpeg(Pages.text(), 80)
            PDDocument().use { document ->
                val page = PDPage(PDRectangle(432f, 576f)).also(document::addPage)
                val image = JPEGFactory.createFromByteArray(document, picture)
                PDPageContentStream(document, page).use { it.drawImage(image, 0f, 0f, 432f, 576f) }
                document.save(source)
            }
            val fixes =
                Fixes(
                    straighten = false,
                    crop = false,
                    whiten = false,
                    sharpen = false,
                    recognise = true,
                )
            val engine = FakeRecogniser()
            val to = File(folder.root, "clean.pdf")
            val pages = FakePdfPages(listOf(Pages.text()))
            val closedAsTold = mutableListOf<Int>()

            cleanPages(
                source,
                pages,
                Cleanup(fixes, listOf(PlannedPage(0)), languages = listOf("eng")),
                to,
                folder.newFolder(),
                recogniser = { engine },
            ) {
                if (it.reading != null) closedAsTold += engine.closed
            }

            PDDocument.load(to).use { document ->
                val page = document.getPage(0)
                assertArrayEquals(picture, imageBytesOn(page))
                assertEquals(listOf("Kendai"), textOn(page).map { it.text })
            }
            assertEquals(1, engine.closed)
            // Let go as soon as the last page is read, before pictures are shrunk and it's saved.
            assertEquals(1, closedAsTold.last())
            // Read without its annotations, which it keeps as they are.
            assertEquals(listOf(0), pages.drawnBare)
        }

    @Test
    fun `Tesseract is let go once the last page drawn again is read, before the PDF's written`() =
        runTest {
            val engine = FakeRecogniser()
            var closedAsWritten = -1
            val scan =
                object : PdfPages by FakePdfPages(List(2) { Pages.text(seed = it) }) {
                    // Asked for as the new PDF is written, once every page is drawn and read.
                    override fun outline(): List<OutlineEntry> {
                        closedAsWritten = engine.closed
                        return emptyList()
                    }
                }
            val cleanup =
                Cleanup(
                    Fixes(recognise = true),
                    List(2) { PlannedPage(it) },
                    languages = listOf("eng"),
                )

            cleanPages(
                File("scan.pdf"),
                scan,
                cleanup,
                File(folder.root, "clean.pdf"),
                folder.newFolder(),
                recogniser = { engine },
            ) {}

            assertEquals(1, closedAsWritten)
            assertEquals(1, engine.closed)
            assertEquals(2, engine.pages.size)
        }

    @Test
    fun `reading text stops partway through a page or between two, and lets the engine go`() =
        runTest {
            val scans = FakePdfPages(List(3) { Pages.text(seed = it) })
            val cleanup =
                Cleanup(
                    Fixes(recognise = true),
                    List(3) { PlannedPage(it) },
                    languages = listOf("eng"),
                )
            val stopped = File(folder.root, "stopped.pdf")

            // Stopped while the engine reads the first page.
            val holding = FakeRecogniser(holding = true)
            val partway = launch {
                cleanPages(
                    File("scans.pdf"),
                    scans,
                    cleanup,
                    stopped,
                    folder.newFolder(),
                    recogniser = { holding },
                ) {}
            }
            testScheduler.runCurrent()
            assertEquals(1, holding.pages.size)
            partway.cancel()
            partway.join()
            assertEquals(1, holding.closed)

            // Stopped once the first page is done, before the second is read.
            val engine = FakeRecogniser()
            lateinit var between: Job
            between = launch {
                cleanPages(
                    File("scans.pdf"),
                    scans,
                    cleanup,
                    stopped,
                    folder.newFolder(),
                    recogniser = { engine },
                ) {
                    if (it.done >= 1f / 3) between.cancel()
                }
            }
            between.join()
            assertTrue(between.isCancelled)
            assertEquals(1, engine.pages.size)
            assertEquals(1, engine.closed)
            assertFalse(stopped.exists())
        }

    @Test
    fun `a comic keeps the pictures of pages nothing changes, and draws the rest again`() =
        runTest {
            // Pictures that run to their pages' edges, which the crop keeps whole.
            val first = png(Pages.text(300, 400, paper = 120, margin = 20))
            val last = png(Pages.text(300, 400, paper = 120, margin = 20, seed = 3))
            val info =
                """<?xml version="1.0"?><ComicInfo><Series>Little Nemo</Series>""" +
                    """<PageCount>4</PageCount><Pages><Page Image="0" Type="FrontCover"/>""" +
                    "</Pages></ComicInfo>"
            val source = File(folder.root, "Nemo.cbz")
            ZipOutputStream(source.outputStream()).use { zip ->
                for ((name, bytes) in
                    listOf(
                        "01.png" to first,
                        "02.png" to png(Pages.blank(300, 400)),
                        "03.png" to png(Pages.text(300, 400, seed = 2)),
                        "04.png" to last,
                        "ComicInfo.xml" to info.toByteArray(),
                    )) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            val to = File(folder.root, "clean.cbz")
            val planned =
                listOf(PlannedPage(3), PlannedPage(2), PlannedPage(1), PlannedPage(0, turns = 1))
            val cleanup = Cleanup(Fixes.forComics, planned)

            val pages = PageSource.open(source, BookFormat.Cbz, folder.newFolder())
            val made =
                try {
                    cleanPages(source, pages, cleanup, to, folder.newFolder()) {}
                } finally {
                    pages.close()
                }

            assertEquals(listOf(Piece(3), Piece(2), Piece(0)), made.uncut())
            assertTrue(made[0].cut.whole && !made[1].cut.whole)
            ZipFile(to).use { zip ->
                fun picture(name: String) =
                    BitmapFactory.decodeStream(zip.getInputStream(zip.getEntry(name)))
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("0001.png", "0002.png", "0003.png", "ComicInfo.xml"), names)
                assertArrayEquals(last, zip.getInputStream(zip.getEntry("0001.png")).readBytes())
                val cropped = picture("0002.png")
                assertTrue(cropped.width < 300 && cropped.height < 400)
                val turned = picture("0003.png")
                assertEquals(400 to 300, turned.width to turned.height)
                val newInfo = zip.getInputStream(zip.getEntry("ComicInfo.xml")).reader().readText()
                assertTrue(newInfo, "<PageCount>3</PageCount>" in newInfo && "<Pages" !in newInfo)
            }
        }

    @Test
    fun `a comic's page drawn again is saved at about its own quality`() = runTest {
        val page = jpeg(Pages.text(600, 800), quality = 60)
        val source = comic("01.jpg" to page)
        val to = File(folder.root, "clean.cbz")

        clean(source, Cleanup(Fixes.forComics, listOf(PlannedPage(0))), to)

        ZipFile(to).use { zip ->
            val cropped = zip.getInputStream(zip.getEntry("0001.jpg")).readBytes()
            assertEquals(60, Jpeg.qualityOf(cropped))
            assertTrue("${cropped.size} bytes against ${page.size}", cropped.size < page.size)
        }
    }

    @Test
    fun `Shrink keeps a comic's small pages as they are and brings a bigger one down`() = runTest {
        val small = png(Pages.text(300, 400))
        // Grain throughout, as a page drawn and scanned has, which takes most of a JPEG's room.
        val random = Random(3)
        val grain = Plane(2600, 3000).apply { random.nextBytes(levels) }
        val big = jpeg(grain, quality = 80)
        val source = comic("01.png" to small, "02.jpg" to big)
        val to = File(folder.root, "clean.cbz")
        val shrinkOnly = Fixes.forComics.copy(crop = false, dropBlank = false)

        val made = clean(source, Cleanup(shrinkOnly, listOf(PlannedPage(0), PlannedPage(1))), to)

        assertEquals(listOf(Piece(0), Piece(1)), made)
        ZipFile(to).use { zip ->
            fun bytes(name: String) = zip.getInputStream(zip.getEntry(name)).readBytes()
            assertArrayEquals(small, bytes("0001.png"))
            val shrunk = bytes("0002.jpg")
            val picture = BitmapFactory.decodeByteArray(shrunk, 0, shrunk.size)
            // Its shorter side as many pixels as the largest screens show across a page.
            assertEquals(2400 to 2769, picture.width to picture.height)
            assertTrue("${shrunk.size} bytes against ${big.size}", shrunk.size < big.size)
            assertEquals(80, Jpeg.qualityOf(shrunk))
        }
    }

    @Test
    fun `a comic's page Shrink would make bigger is kept as it was`() = runTest {
        // A few specks of black on white, which a one-bit PNG keeps small; scaled down, they're
        // greys that won't be, even as a grey PNG.
        val random = Random(5)
        val specks =
            Plane(3000, 3000).apply {
                for (i in levels.indices) levels[i] = if (random.nextInt(SPECKS) == 0) 0 else -1
            }
        val page = GreyPng.of(specks, bilevel = true)
        // A second page, left out, so it's not Shrink alone, which would offer nothing here.
        val source = comic("01.png" to page, "02.png" to png(Pages.blank()))
        val to = File(folder.root, "clean.cbz")
        val shrinkOnly = Fixes.forComics.copy(crop = false, dropBlank = false)

        clean(source, Cleanup(shrinkOnly, listOf(PlannedPage(0))), to)

        ZipFile(to).use { zip ->
            assertArrayEquals(page, zip.getInputStream(zip.getEntry("0001.png")).readBytes())
        }
    }

    @Test
    fun `a comic's BMP is kept if Shrink would make it bigger in its CBZ, where it's deflated`() =
        runTest {
            // Specks again, as a BMP: deflated, they're far smaller than a PNG of the greys
            // they're scaled down to, though that's smaller than the BMP as it is.
            val random = Random(5)
            val specks =
                Plane(2600, 2600).apply {
                    for (i in levels.indices) levels[i] = if (random.nextBoolean()) 0 else -1
                }
            val page = bmp(specks)
            // A second page, left out, so it's not Shrink alone, which would offer nothing here.
            val source = comic("01.bmp" to page, "02.png" to png(Pages.blank()))
            val to = File(folder.root, "clean.cbz")
            val shrinkOnly = Fixes.forComics.copy(crop = false, dropBlank = false)

            clean(source, Cleanup(shrinkOnly, listOf(PlannedPage(0))), to)

            ZipFile(to).use { zip ->
                val entry = zip.entries().toList().single()
                assertEquals("0001.bmp", entry.name)
                assertEquals(ZipEntry.DEFLATED, entry.method)
                assertArrayEquals(page, zip.getInputStream(entry).readBytes())
            }
        }

    @Test
    fun `Shrink alone that would make a book no smaller says so, and offers nothing`() = runTest {
        // Pages that run to their edges, which the crop keeps whole, and neither is blank: with a
        // comic's own fixes, Shrink is all that could change them.
        val first = png(Pages.text(300, 400, paper = 120, margin = 20))
        val second = png(Pages.text(300, 400, paper = 120, margin = 20, seed = 2))
        val source = comic("01.png" to first, "02.png" to second)
        val to = File(folder.newFolder(), "clean.cbz")
        val cleaner = BookCleaner { file, format, scratch ->
            PageSource.open(file, format, scratch)
        }

        val failure = runCatching {
            cleaner.clean(
                source,
                BookFormat.Cbz,
                Cleanup(Fixes.forComics, List(2) { PlannedPage(it) }),
                to,
            ) {}
        }

        assertEquals(
            ConvertFailure.NotSmaller,
            (failure.exceptionOrNull() as? ConvertException)?.why,
        )
        assertFalse(to.exists())
    }

    @Test
    fun `a comic's page drawn again keeps the colour of a small logo`() = runTest {
        // A page of text on paper, which the crop cuts, with a red logo of 100 pixels in it.
        val planes = List(3) { Pages.text(600, 800) }
        Pages.fill(planes[0], 300, 400, 310, 410, 220)
        Pages.fill(planes[1], 300, 400, 310, 410, 30)
        Pages.fill(planes[2], 300, 400, 310, 410, 30)
        val page = Picture(planes).toBitmap()
        val bytes =
            ByteArrayOutputStream().also { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val source = comic("01.png" to bytes.toByteArray())
        val to = File(folder.root, "clean.cbz")

        val made = clean(source, Cleanup(Fixes.forComics, listOf(PlannedPage(0))), to)

        assertTrue(!made.single().cut.whole)
        ZipFile(to).use { zip ->
            val picture = BitmapFactory.decodeStream(zip.getInputStream(zip.getEntry("0001.png")))
            val pixels = IntArray(picture.width * picture.height)
            picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
            assertTrue(pixels.any { (it shr 16 and 0xFF) - (it shr 8 and 0xFF) > 100 })
        }
    }

    @Test
    fun `a comic's page is drawn to be saved with no more pixels than it may have`() = runTest {
        val source = File(folder.root, "Big.cbz")
        ZipOutputStream(source.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("01.png"))
            zip.write(png(Pages.text(1600, 1200)))
            zip.closeEntry()
        }

        val pages =
            PageSource.open(source, BookFormat.Cbz, folder.newFolder(), mostPixels = 1_200_000)
        val drawn =
            try {
                pages.draw(0).picture
            } finally {
                pages.close()
            }

        assertTrue(drawn.width * drawn.height <= 1_200_000)
        assertTrue("${drawn.width} × ${drawn.height}", drawn.width >= 1260)
        // As many as an A4 page at 300 dpi has, or fewer on a device with less memory.
        assertEquals(MOST_PIXELS, mostPixelsFor(256))
        assertEquals(128 * 1024 * 1024 / 24, mostPixelsFor(128))
    }

    /** A CBZ of these [pictures], by name. */
    private fun comic(vararg pictures: Pair<String, ByteArray>): File {
        val source = File(folder.root, "Comic.cbz")
        ZipOutputStream(source.outputStream()).use { zip ->
            for ((name, bytes) in pictures) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return source
    }

    /** Cleans up [source], a CBZ, as [cleanup] says, into [to]: the pages it made. */
    private suspend fun clean(source: File, cleanup: Cleanup, to: File): List<Piece> {
        val pages = PageSource.open(source, BookFormat.Cbz, folder.newFolder())
        try {
            return cleanPages(source, pages, cleanup, to, folder.newFolder()) {}
        } finally {
            pages.close()
        }
    }

    private fun jpeg(page: Plane, quality: Int): ByteArray {
        val bitmap = Picture(listOf(page)).toBitmap()
        return ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            .toByteArray()
    }

    private fun png(page: Plane): ByteArray {
        val bitmap = Picture(listOf(page)).toBitmap()
        return ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()
    }

    /** [page] as a BMP, 24 bits a pixel and not compressed, its rows bottom up as a BMP's are. */
    private fun bmp(page: Plane): ByteArray {
        val header = 14 + 40
        val row = (page.width * 3 + 3) / 4 * 4
        val pixels = row * page.height
        val bytes = ByteBuffer.allocate(header + pixels).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put('B'.code.toByte()).put('M'.code.toByte())
        bytes.putInt(header + pixels).putInt(0).putInt(header)
        bytes.putInt(40).putInt(page.width).putInt(page.height)
        bytes.putShort(1).putShort(24).putInt(0).putInt(pixels)
        bytes.putInt(0).putInt(0).putInt(0).putInt(0)
        for (y in page.height - 1 downTo 0) {
            for (x in 0 until page.width) {
                val grey = page.levels[y * page.width + x]
                bytes.put(grey).put(grey).put(grey)
            }
            repeat(row - page.width * 3) { bytes.put(0) }
        }
        return bytes.array()
    }
}

/**
 * A PDF's pages as these pictures, drawn at [dpi], for cleaning up without PDFium, with [text] or
 * only pictures of pages, saying it's in the language [lang], if it says.
 */
internal class FakePdfPages(
    private val pages: List<Plane>,
    private val dpi: Float = 100f,
    private val text: Boolean = false,
    private val protected: Boolean = false,
    private val colour: Boolean = false,
    private val lang: String? = null,
) : PdfPages {
    override val count = pages.size
    override val rightToLeft = false
    override val title = "Scans"
    override val author = null

    override fun outline() =
        listOf(
            OutlineEntry("Start", 0, 0),
            OutlineEntry("Blank", 0, 1),
            OutlineEntry("Spread", 0, 2),
        )

    /** The pages drawn, in order, and those drawn without their annotations, as for their text. */
    val drawn = mutableListOf<Int>()
    val drawnBare = mutableListOf<Int>()

    /** The page, in red ink on white paper if it's in [colour], and scaled down if [shrunk]. */
    override suspend fun draw(
        index: Int,
        longest: Int?,
        shrunk: Boolean,
        annotations: Boolean,
    ): DrawnPage {
        drawn += index
        if (!annotations) drawnBare += index
        val factor = if (shrunk) maxOf(1, (dpi / SHRUNK_DPI).toInt()) else 1
        val page = pages[index].let { if (factor > 1) it.shrunk(factor) else it.copy() }
        val paper = { Plane(page.width, page.height).apply { levels.fill(WHITE.toByte()) } }
        val planes = if (colour) listOf(page, paper(), paper()) else listOf(page)
        return DrawnPage(Picture(planes), dpi / factor)
    }

    override suspend fun thumbnail(index: Int, longest: Int): Bitmap =
        draw(index, longest).picture.toBitmap()

    override suspend fun hasText() = text

    override suspend fun protectedFromChanges() = protected

    override suspend fun language() = lang

    override suspend fun close() = Unit
}

/**
 * Reads "Kendai" on every page, a tenth of the way across, from a tenth of the way down to 15%,
 * saying it's halfway through each first; or, if it's [holding], waits there until it's stopped; or
 * fails as it starts to read the page at index [stopAt]. Keeps the size and resolution of each page
 * it's given, and counts how often it's closed.
 */
internal class FakeRecogniser(
    private val holding: Boolean = false,
    private val stopAt: Int = -1,
) : TextRecogniser {
    /** A page read: its size and the resolution it was drawn at. */
    data class Read(val width: Int, val height: Int, val dpi: Float)

    val pages = mutableListOf<Read>()
    var closed = 0
        private set

    override suspend fun read(page: Plane, dpi: Float, progress: (Float) -> Unit): List<TextLine> {
        check(closed == 0) { "Read once it was closed" }
        pages += Read(page.width, page.height, dpi)
        if (pages.size - 1 == stopAt) throw IOException("Stopped")
        progress(HALF)
        if (holding) awaitCancellation()
        val box =
            PixelBox(
                (page.width * 0.1f).roundToInt(),
                (page.height * 0.1f).roundToInt(),
                (page.width * 0.4f).roundToInt(),
                (page.height * 0.15f).roundToInt(),
            )
        return listOf(TextLine(listOf(Word("Kendai", box))))
    }

    override fun close() {
        closed++
    }

    private companion object {
        const val HALF = 0.5f
    }
}

/** How rare black specks are on a page of them: one pixel in this many. */
private const val SPECKS = 16
