package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import io.github.frankgrobbelaar.kendai.books.ComicArchive
import io.github.frankgrobbelaar.kendai.books.ComicArchives
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PausedCleanupTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a paused PDF carries on from the page it reached, the pages before kept as made`() =
        runTest {
            val cleanup =
                Cleanup(
                    Fixes(split = true, recognise = true),
                    List(3) { PlannedPage(it) },
                    languages = listOf("eng"),
                )
            val whole = File(folder.newFolder(), "clean.pdf")
            val expected =
                cleanPages(
                    SOURCE,
                    scans(),
                    cleanup,
                    whole,
                    folder.newFolder(),
                    recogniser = {
                        FakeRecogniser()
                    },
                ) {}
            val job = folder.newFolder()
            val to = File(job, "clean.pdf")
            // Paused once two pages are made: the first, and the blank one left out.
            paused(2) { progress ->
                cleanPages(
                    SOURCE,
                    scans(),
                    cleanup,
                    to,
                    folder.newFolder(),
                    recogniser = {
                        FakeRecogniser()
                    },
                    progress = progress,
                )
            }

            val pages = scans()
            val engine = FakeRecogniser()
            val made =
                cleanPages(
                    SOURCE,
                    pages,
                    cleanup,
                    to,
                    folder.newFolder(),
                    recogniser = {
                        engine
                    },
                ) {}

            assertEquals(expected, made)
            // Only the page it reached is drawn, and only its halves read.
            assertEquals(setOf(2), pages.drawn.toSet())
            assertEquals(2, engine.pages.size)
            assertEquals(pictures(whole), pictures(to))
            // Whole, it lets what it kept go.
            assertFalse(File(job, "pages").exists())
        }

    @Test
    fun `pages made of another version of a book aren't carried on with`() = runTest {
        val cleanup = Cleanup(Fixes(split = true), List(3) { PlannedPage(it) })
        val source = File(folder.root, "scans.pdf").apply { writeText("Scans, as they were") }
        val to = File(folder.newFolder(), "clean.pdf")
        paused(2) { progress ->
            BookCleaner(open = { _, _, _ -> scans() })
                .clean(source, BookFormat.Pdf, cleanup, to, progress)
        }
        source.writeText("Scans, as they are now")

        val pages = scans()
        BookCleaner(open = { _, _, _ -> pages }).clean(source, BookFormat.Pdf, cleanup, to) {}

        // A job stops for a book changed since its pages were chosen; were one cleaned up,
        // the first page, made of the book as it was before the pause, would be made again.
        assertTrue(0 in pages.drawn)
        assertEquals(
            listOf(Fingerprint.of(source)),
            File(to.parentFile, "made").list()?.toList(),
        )
    }

    @Test
    fun `a paused comic carries on from the page it reached, its own pictures read again`() =
        runTest {
            // The first page's crop draws it again; the second runs to its edges, so it's kept.
            val source = File(folder.root, "Nemo.cbz")
            ZipOutputStream(source.outputStream()).use { zip ->
                for ((name, page) in
                    listOf(
                        "01.png" to Pages.text(300, 400, seed = 2),
                        "02.png" to Pages.text(300, 400, paper = 120, margin = 20),
                        "03.png" to Pages.text(300, 400, seed = 3),
                    )) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(png(page))
                    zip.closeEntry()
                }
            }
            val cleanup = Cleanup(Fixes.forComics, List(3) { PlannedPage(it) })
            val whole = File(folder.newFolder(), "clean.cbz")
            comic(source, cleanup, whole) {}
            val to = File(folder.newFolder(), "clean.cbz")
            paused(2) { progress -> comic(source, cleanup, to, progress = progress) }

            val read = mutableListOf<Int>()
            val made = comic(source, cleanup, to, read) {}

            assertEquals(listOf(0, 1, 2), made.map { it.page })
            // The first page isn't read again; the second, kept as it is, is, to be zipped.
            assertEquals(setOf(1, 2), read.toSet())
            assertEquals(entries(whole), entries(to))
        }

    @Test
    fun `a page kept that's cut short, or left as zeros, is made again`() {
        val kept = folder.newFolder()
        val pages = MadePages(kept, Piece.serializer())
        val picture = byteArrayOf(1, 2, 3)
        pages.keep(0, listOf(Piece(4) to picture, Piece(4, Half.Left) to picture))
        pages.keep(1, emptyList())

        val first = pages.of(0)
        assertEquals(listOf(Piece(4), Piece(4, Half.Left)), first?.map { it.first })
        assertArrayEquals(picture, first?.get(1)?.second)
        assertEquals(emptyList<Pair<Piece, ByteArray>>(), pages.of(1))
        assertNull(pages.of(2))

        val file = File(kept, "0")
        file.writeBytes(file.readBytes().copyOf(file.length().toInt() - 1))
        assertNull(pages.of(0))
        file.writeBytes(ByteArray(file.length().toInt()))
        assertNull(pages.of(0))
    }

    /**
     * Runs [clean], telling it how far it's got, and pauses it, as a job is paused, once the first
     * [pages] of three are made.
     */
    private suspend fun TestScope.paused(
        pages: Int,
        clean: suspend (progress: (CleanProgress) -> Unit) -> Unit,
    ) {
        lateinit var job: Job
        job = launch { clean { if (it.done >= pages / 3f) job.cancel() } }
        job.join()
    }

    /**
     * Cleans up the comic [source] as [cleanup] says into [to], noting each picture read from it in
     * [read], and telling [progress] how far it's got: the pages it made.
     */
    private suspend fun comic(
        source: File,
        cleanup: Cleanup,
        to: File,
        read: MutableList<Int> = mutableListOf(),
        progress: (CleanProgress) -> Unit,
    ): List<Piece> {
        val archive = ComicArchives.open(source, folder.newFolder()) { true }
        val pages = ComicPageSource(NotedArchive(archive, read))
        try {
            return cleanPages(source, pages, cleanup, to, folder.newFolder(), progress = progress)
        } finally {
            pages.close()
        }
    }

    /** Each file in the CBZ [cbz], by its name, as its bytes. */
    private fun entries(cbz: File): Map<String, List<Byte>> =
        ZipFile(cbz).use { zip ->
            zip.entries().toList().associate {
                it.name to zip.getInputStream(it).readBytes().toList()
            }
        }

    /** Each page's picture in [pdf], as the PDF keeps it. */
    private fun pictures(pdf: File): List<List<Byte>> =
        PDDocument.load(pdf).use { document ->
            document.pages.flatMap { page ->
                val resources = page.resources
                resources.xObjectNames.map { name ->
                    (resources.getXObject(name) as PDImageXObject).stream.toByteArray().toList()
                }
            }
        }

    private fun scans() =
        FakePdfPages(
            listOf(
                Pages.text(),
                Pages.blank(),
                Pages.sideBySide(Pages.text(seed = 2), Pages.text(seed = 3)),
            )
        )

    private fun png(page: Plane): ByteArray {
        val bitmap = Picture(listOf(page)).toBitmap()
        return ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()
    }

    private companion object {
        val SOURCE = File("scans.pdf")
    }
}

/** [archive], noting each picture read from it in [read]. */
private class NotedArchive(private val archive: ComicArchive, private val read: MutableList<Int>) :
    ComicArchive by archive {
    override suspend fun bytes(index: Int): ByteArray? = archive.bytes(index).also { read += index }
}
