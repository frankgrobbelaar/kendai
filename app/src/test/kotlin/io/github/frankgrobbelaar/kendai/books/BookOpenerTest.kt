package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
    fun `an EPUB opens as a publication with its own title`() = runTest {
        val opening = opener.open(Samples.epub(file("Moby-Dick.epub")).path)

        assertTrue(opening is Opening.Ready)
        val publication = (opening as Opening.Ready).book
        assertEquals("Moby-Dick", publication.metadata.title)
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
    fun `a file that's gone is missing`() = runTest {
        assertEquals(Opening.Failed(OpenFailure.Missing), opener.open(file("Gone.epub").path))
    }

    @Test
    fun `formats kendai has no reader for yet say so`() = runTest {
        val guide = Samples.text(file("Starfall.txt"), "STARFALL TACTICS")

        assertEquals(Opening.Failed(OpenFailure.NotYet), opener.open(guide.path))
        assertEquals(Opening.Failed(OpenFailure.NotYet), opener.openPages(guide.path))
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
}
