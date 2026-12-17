package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Details
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Clean up writing a book's details, alone or with its fixes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanerDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private val scans = FakePdfPages(listOf(Pages.text(), Pages.blank(), Pages.text(seed = 2)))

    @Test
    fun `a PDF whose details alone change gets them added to its end, its pages as they were`() =
        runTest {
            val source = File(folder.root, "scans.pdf")
            PDDocument().use { document ->
                repeat(3) { document.addPage(PDPage()) }
                document.save(source)
            }
            val to = File(folder.root, "clean.pdf")
            val cleaner = BookCleaner(open = { _, _, _ -> scans })
            val cleanup =
                Cleanup(
                    Fixes.none,
                    List(3) { PlannedPage(it) },
                    details = NewDetails(title = "Ledger", author = "Clerk"),
                )

            val made = cleaner.clean(source, BookFormat.Pdf, cleanup, to) {}

            assertEquals(List(3) { Piece(it) }, made)
            val before = source.readBytes()
            assertArrayEquals(before, to.readBytes().copyOf(before.size))
            PDDocument.load(to).use { document ->
                assertEquals("Ledger", document.documentInformation.title)
                assertEquals("Clerk", document.documentInformation.author)
            }
        }

    @Test
    fun `a PDF whose details alone are asked for, its pages not planned, keeps them as they were`() =
        runTest {
            val source = File(folder.root, "scans.pdf")
            PDDocument().use { document ->
                repeat(3) { document.addPage(PDPage()) }
                document.save(source)
            }
            val to = File(folder.root, "clean.pdf")
            val cleaner = BookCleaner(open = { _, _, _ -> scans })
            // As Edit details asks.
            val cleanup = Cleanup(Fixes.none, emptyList(), details = NewDetails(title = "Ledger"))

            val made = cleaner.clean(source, BookFormat.Pdf, cleanup, to) {}

            assertEquals(List(3) { Piece(it) }, made)
            PDDocument.load(to).use { document ->
                assertEquals(3, document.numberOfPages)
                assertEquals("Ledger", document.documentInformation.title)
            }
        }

    @Test
    fun `an EPUB's details are all Clean up writes in it`() = runTest {
        val source = Samples.epub(File(folder.root, "moby.epub"))
        val to = File(folder.root, "clean.epub")
        val cleanup = Cleanup(Fixes.none, emptyList(), details = NewDetails(title = "The Whale"))

        val made = BookCleaner().clean(source, BookFormat.Epub, cleanup, to) {}

        assertEquals(emptyList<Piece>(), made)
        assertEquals("The Whale", BookDetails.read(to, BookFormat.Epub).details.title)
    }

    @Test
    fun `a PDF whose pages are kept, or drawn again, gets its new details`() = runTest {
        val source = File(folder.root, "scans.pdf")
        PDDocument().use { document ->
            repeat(3) { document.addPage(PDPage()) }
            document.documentInformation.author = "Clerk"
            document.save(source)
        }
        val details = NewDetails(title = "Ledger", author = "")
        val kept = Cleanup(Fixes.none, listOf(PlannedPage(2), PlannedPage(0)), details = details)
        val drawn = kept.copy(fixes = Fixes.none.copy(blackAndWhite = true))

        for (cleanup in listOf(kept, drawn)) {
            val to = File(folder.root, "clean.pdf")
            cleanPages(source, scans, cleanup, to, folder.newFolder()) {}

            PDDocument.load(to).use { document ->
                assertEquals(2, document.numberOfPages)
                assertEquals("Ledger", document.documentInformation.title)
                assertEquals(null, document.documentInformation.author)
            }
        }
    }

    @Test
    fun `a comic cleaned up gets its new details, its cover the page chosen where it went`() =
        runTest {
            val source = comic("1.png" to Samples.PNG, "2.png" to Samples.PNG)
            val to = File(folder.root, "clean.cbz")
            val details =
                NewDetails(
                    title = "Dreams",
                    series = NewSeries("Nemo", "3"),
                    cover = NewCover.Page(0),
                )
            val cleanup =
                Cleanup(Fixes.none, listOf(PlannedPage(1), PlannedPage(0)), details = details)

            val made = clean(source, cleanup, to)

            assertEquals(listOf(Piece(1), Piece(0)), made)
            val found = BookDetails.read(to, BookFormat.Cbz)
            assertEquals(Details("Dreams", "", "Nemo", 3.0, "3"), found.details)
            ZipFile(to).use { zip ->
                val info = zip.getInputStream(zip.getEntry("ComicInfo.xml")).readBytes()
                assertTrue(String(info).contains("""<Page Image="1" Type="FrontCover"/>"""))
            }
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
}
