package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.io.IOException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComicArchivesTest {
    @get:Rule val folder = TemporaryFolder()

    private val cache
        get() = File(folder.root, "cache")

    @Test
    fun `a CBZ's pictures are its pages, in page order, until it's closed`() = runTest {
        val archive = ComicArchives.open(Samples.cbz(File(folder.root, "Nemo.cbz")), cache) { true }

        assertEquals(listOf("page2.png", "page10.png"), archive.pictures)
        assertArrayEquals(Samples.PNG, archive.bytes(0))
        assertArrayEquals(byteArrayOf(1, 2, 3), archive.bytes(1))
        archive.close()
        assertNull(archive.bytes(0))
    }

    @Test
    fun `a comic closes even when whatever asked it to is cancelled`() = runTest {
        val archive = ComicArchives.open(Samples.cbz(File(folder.root, "Nemo.cbz")), cache) { true }

        launch {
            cancel()
            archive.close()
        }
            .join()

        assertNull(archive.bytes(0))
    }

    @Test
    fun `a comic called a CBR that's really a ZIP opens as one`() = runTest {
        val archive = ComicArchives.open(Samples.cbz(File(folder.root, "Nemo.cbr")), cache) { true }

        assertEquals(2, archive.pictures.size)
        archive.close()
    }

    @Test
    fun `a comic's ComicInfo names it and says which way it reads`() = runTest {
        val comic =
            Comic(
                ComicArchives.open(
                    Samples.cbz(File(folder.root, "Nemo.cbz"), manga = true),
                    cache,
                ) {
                    true
                }
            )

        assertEquals("Little Nemo 1", comic.title)
        assertEquals(true, comic.rightToLeft)
        assertEquals(2, comic.pageCount)
        comic.close()
    }

    @Test
    fun `a comic's ComicInfo is read in the encoding it says it's in`() = runTest {
        for (encoding in listOf(Charsets.ISO_8859_1, Charsets.UTF_16)) {
            val cbz =
                Samples.cbz(
                    File(folder.root, "${encoding.name()}.cbz"),
                    manga = true,
                    more = "<Title>Rêverie</Title>",
                    encoding = encoding,
                )
            val comic = Comic(ComicArchives.open(cbz, cache) { true })

            assertEquals(encoding.name(), "Rêverie", comic.title)
            assertEquals(encoding.name(), true, comic.rightToLeft)
            comic.close()
        }
    }

    @Test
    fun `a comic without ComicInfo doesn't say which way it reads`() = runTest {
        val plain = Samples.cbz(File(folder.root, "Plain.cbz"), plain = true)
        val comic = Comic(ComicArchives.open(plain, cache) { true })

        assertNull(comic.title)
        assertNull(comic.rightToLeft)
        comic.close()
    }

    @Test
    fun `a file that isn't an archive isn't a comic`() {
        val text = Samples.text(File(folder.root, "Nemo.cbz"), "not really a comic")

        assertThrows(IOException::class.java) { ComicArchives.open(text, cache) { true } }
    }
}
