package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.allocatedBy
import io.github.frankgrobbelaar.kendai.library.KindleSamples
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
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
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BookOpenerTest {
    @get:Rule val folder = TemporaryFolder()

    private val opener = BookOpener(RuntimeEnvironment.getApplication())

    private fun file(name: String) = File(folder.root, name)

    @Test
    fun `what PDFBox kept reading PDFs' links in an earlier run goes as kendai starts`() = runTest {
        val cache = File(folder.root, "pdf-links")
        val earlier =
            File(cache, "earlier/PDFBox1.tmp").apply {
                parentFile?.mkdirs()
                writeText("streams")
            }

        BookOpener(RuntimeEnvironment.getApplication(), linksCache = cache).clearLeftovers()

        assertTrue(cache.isDirectory)
        assertEquals(emptyList<String>(), cache.list().orEmpty().toList())
        assertFalse(earlier.exists())
    }

    @Test
    fun `an EPUB opens as a publication with its own title`() = runTest {
        val opening = opener.open(Samples.epub(file("Moby-Dick.epub")).path)

        assertTrue(opening is Opening.Ready)
        val publication = (opening as Opening.Ready).book
        assertEquals("Moby-Dick", publication.metadata.title)
        publication.close()
    }

    @Test
    fun `an EPUB's chapters keep their links in the link colour`() = runTest {
        val opening = opener.open(Samples.epub(file("Moby-Dick.epub")).path)
        val publication = (opening as Opening.Ready).book
        val chapter = checkNotNull(publication.get(publication.readingOrder.first()))

        val html = String(checkNotNull(chapter.read().getOrNull()))

        assertTrue(html, "<body style=\"--USER__linkColor: var(--RS__linkColor);" in html)
        publication.close()
    }

    @Test
    fun `an EPUB's chapters without a head are given one, as Readium needs`() = runTest {
        // The samples' chapters have none.
        val opening = opener.open(Samples.epub(file("Moby-Dick.epub")).path)
        val publication = (opening as Opening.Ready).book
        val chapter = checkNotNull(publication.get(publication.readingOrder.first()))

        val html = String(checkNotNull(chapter.read().getOrNull()))

        val headed = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head></head><body style="
        assertTrue(html, html.startsWith(headed))
        publication.close()
    }

    @Test
    fun `a chapter is given a head if its book says it's HTML, whatever its name`() = runTest {
        // Readium serves a chapter as HTML, and writes into its head, by the type the book gives
        // it.
        val book = Samples.epub(file("Moby-Dick.epub"), extension = "xml")
        val publication = (opener.open(book.path) as Opening.Ready).book
        val chapter = checkNotNull(publication.get(publication.readingOrder.first()))

        val html = String(checkNotNull(chapter.read().getOrNull()))

        assertTrue(
            html,
            html.startsWith("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head></head>"),
        )
        publication.close()
    }

    @Test
    fun `a chapter Readium asks for is told by its type at once, however many the book has`() =
        runTest {
            val chapters = List(MANY_CHAPTERS) { "<p>Chapter ${it + 1}</p>" }
            val book = Samples.epub(file("Long.epub"), chapters = chapters)
            val publication = (opener.open(book.path) as Opening.Ready).book

            // Readium asks for every chapter as it counts their pages, and again as it shows,
            // searches and reads them aloud: looking through the manifest each time took seconds.
            val made = allocatedBy {
                for (chapter in publication.readingOrder) publication.get(chapter)?.close()
            }

            assertTrue("$made bytes made", made < MANY_CHAPTERS * MOST_BYTES_PER_CHAPTER)
            publication.close()
        }

    @Test
    fun `once a book is closed, a page still loading gets an error instead of a crash`() = runTest {
        val opening = opener.open(Samples.epub(file("Moby-Dick.epub")).path)
        val publication = (opening as Opening.Ready).book
        val chapter = checkNotNull(publication.get(publication.readingOrder.first()))
        assertTrue(chapter.read().isSuccess)

        publication.close()

        assertTrue(chapter.read().isFailure)
        assertNull(publication.get(publication.readingOrder.first()))
    }

    @Test
    fun `an FB2 book opens as an EPUB converted from it`() = runTest {
        val opening = opener.open(Samples.fb2(file("Valley.fb2")).path)

        assertTrue(opening is Opening.Ready)
        val publication = (opening as Opening.Ready).book
        assertEquals("The Valley of Fear", publication.metadata.title)
        publication.close()
    }

    @Test
    fun `a book converted as it opens says how far the conversion has got, an EPUB nothing`() =
        runTest {
            val converting = mutableListOf<Float>()
            val opening = mutableListOf<Float>()

            val converted = opener.open(Samples.fb2(file("Valley.fb2")).path) { converting += it }
            val epub = opener.open(Samples.epub(file("Moby-Dick.epub")).path) { opening += it }

            listOf(converted, epub).forEach { (it as Opening.Ready).book.close() }
            assertTrue(converting.toString(), converting.size > 2)
            assertEquals(converting.sorted(), converting)
            assertEquals(1f, converting.last())
            assertEquals(emptyList<Float>(), opening)
        }

    @Test
    fun `Kindle books open as EPUBs converted from them`() = runTest {
        KindleSamples.mobi(file("Tale.mobi"))
        val books = listOf(file("Tale.mobi"), KindleSamples.azw3(file("Two.azw3")))

        val titles = books.map { book ->
            val publication = (opener.open(book.path) as Opening.Ready).book
            publication.metadata.title.also { publication.close() }
        }

        assertEquals(listOf("A Tale of Two Cities", "Two Files"), titles)
    }

    @Test
    fun `a Kindle book locked with DRM says so`() = runTest {
        KindleSamples.mobi(file("Locked.azw"), encryption = 2)

        assertEquals(Opening.Failed(OpenFailure.Locked), opener.open(file("Locked.azw").path))
    }

    @Test
    fun `a file that's gone is missing`() = runTest {
        assertEquals(Opening.Failed(OpenFailure.Missing), opener.open(file("Gone.epub").path))
    }

    @Test
    fun `formats kendai has no reader for yet say so`() = runTest {
        val notes = Samples.text(file("Notes.docx"), "Starfall Tactics")

        assertEquals(Opening.Failed(OpenFailure.NotYet), opener.open(notes.path))
        assertEquals(Opening.Failed(OpenFailure.NotYet), opener.openPages(notes.path))
    }

    @Test
    fun `a comic opens as its pages`() = runTest {
        val opening = opener.openPages(Samples.cbz(file("Nemo.cbz")).path)

        assertTrue(opening is Opening.Ready)
        val comic = (opening as Opening.Ready).book
        assertEquals(2, comic.pageCount)
        assertEquals("Little Nemo 1", comic.title)
        comic.close()
    }

    @Test
    fun `a PDF or a comic that isn't one is damaged, and one that's gone is missing`() = runTest {
        val pdf = Samples.text(file("Taxes.pdf"), "not really a PDF")
        val comic = Samples.text(file("Nemo.cbr"), "not really a comic")

        assertEquals(Opening.Failed(OpenFailure.Damaged), opener.openPages(pdf.path))
        assertEquals(Opening.Failed(OpenFailure.Damaged), opener.openPages(comic.path))
        assertEquals(Opening.Failed(OpenFailure.Missing), opener.openPages(file("Gone.pdf").path))
    }

    @Test
    fun `an archive with no pictures in it is damaged`() = runTest {
        val empty = Samples.epub(file("NotAComic.cbz"), cover = null)

        assertEquals(Opening.Failed(OpenFailure.Damaged), opener.openPages(empty.path))
    }

    @Test
    fun `a book locked with DRM says so`() = runTest {
        val locked = Samples.epub(file("Locked.epub"), locked = true)

        assertEquals(Opening.Failed(OpenFailure.Locked), opener.open(locked.path))
    }

    @Test
    fun `an EPUB that isn't one is damaged`() = runTest {
        val broken = Samples.text(file("Broken.epub"), "this is not a zip")

        assertEquals(Opening.Failed(OpenFailure.Damaged), opener.open(broken.path))
    }

    private companion object {
        /** As many chapters as a long document is split into. */
        const val MANY_CHAPTERS = 2_000

        /** Far less than looking through a manifest of them takes, and far more than a lookup. */
        const val MOST_BYTES_PER_CHAPTER = 16 * 1024
    }
}
