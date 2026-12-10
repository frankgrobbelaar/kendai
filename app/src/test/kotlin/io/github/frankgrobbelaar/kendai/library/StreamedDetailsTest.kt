package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.ReadAhead
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A book on a server, read a part at a time for its details, as the library reads it. */
@RunWith(RobolectricTestRunner::class)
class StreamedDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    /**
     * [file]'s details read as if it were on a server after its fingerprint, as the library reads
     * them, which leaves what it skipped between the fingerprint's samples to read.
     */
    private fun fingerprintedFromServer(file: File, format: BookFormat): Found = withinTime {
        ReadAhead(CountingSource(file.readBytes())).use {
            Fingerprint.of(it)
            BookDetails.read(it, file.name, format)
        }
    }

    /**
     * What [read] gives, or a failure once it's taken longer than any read here should, as one that
     * loops for ever would: Robolectric doesn't time tests out.
     */
    private fun <T> withinTime(read: () -> T): T {
        val reader = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
        return try {
            reader.submit(Callable { read() }).get(HANG_MILLIS, TimeUnit.MILLISECONDS)
        } finally {
            reader.shutdownNow()
        }
    }

    /** [file]'s details read as if it were on a server, and how much of it that read. */
    private fun fromServer(file: File, format: BookFormat): Pair<Found, Long> {
        val server = CountingSource(file.readBytes())
        val found = ReadAhead(server).use { BookDetails.read(it, file.name, format) }
        return found to server.read
    }

    @Test
    fun `a book on a server gives the details it gives on the device`() {
        Samples.epub(file("Moby-Dick.epub"))
        Samples.fb2(file("Valley.fb2"))
        Samples.cbz(file("Nemo.cbz"))
        KindleSamples.mobi(file("Tale.mobi"))
        KindleSamples.azw3(file("Two.azw3"))
        Samples.text(file("Notes.txt"), "Call me Ishmael. Some years ago, never mind how long.")
        Samples.text(file("Loomings.md"), "# Loomings\n\nCall me Ishmael.")
        Samples.text(file("Page.html"), "<html><title>The Whale</title></html>")

        for (book in folder.root.listFiles().orEmpty()) {
            val format = checkNotNull(BookFormat.of(book.name))
            val onDevice = BookDetails.read(book, format)
            val (onServer, _) = fromServer(book, format)

            assertEquals(book.name, onDevice.details, onServer.details)
            assertArrayEquals(book.name, onDevice.cover, onServer.cover)
        }
    }

    @Test
    fun `an EPUB's details read its package and cover, not its chapters`() {
        val book = Samples.epub(file("Moby-Dick.epub"), chapters = listOf(noise(MB * 3)))

        val (found, read) = fromServer(book, BookFormat.Epub)

        assertEquals("Moby-Dick", found.details.title)
        assertArrayEquals(Samples.PNG, found.cover)
        assertTrue("$read of ${book.length()}", read < book.length() / 8)
    }

    @Test
    fun `a comic's details read its first page and ComicInfo, not every page`() {
        val book = file("Nemo.cbz")
        ZipOutputStream(book.outputStream()).use { zip ->
            val pages =
                listOf("page1.png" to Samples.PNG) +
                    (2..4).map { "page$it.jpg" to Random(it).nextBytes(MB) }
            for ((name, bytes) in pages) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }

        val (found, read) = fromServer(book, BookFormat.Cbz)

        assertArrayEquals(Samples.PNG, found.cover)
        assertTrue("$read of ${book.length()}", read < book.length() / 8)
    }

    @Test
    fun `a fingerprint reads five samples of a file on a server, not the whole file`() {
        val book = file("Big.pdf").apply { writeBytes(Random(5).nextBytes(MB * 8)) }
        val server = CountingSource(book.readBytes())

        val fingerprint = ReadAhead(server).use { Fingerprint.of(it) }

        assertEquals(Fingerprint.of(book), fingerprint)
        assertTrue("${server.read}", server.read <= 5 * 80 * 1024)
    }

    @Test
    fun `a big FB2 on a server reads to its cover at the end after its fingerprint`() {
        val book = Samples.fb2(file("book.fb2"), chapter = noise(MB / 2))

        val found = fingerprintedFromServer(book, BookFormat.Fb2)

        assertEquals("The Valley of Fear", found.details.title)
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `an EPUB's cover reads whole across what its fingerprint skipped`() {
        // A picture can carry more after its end, as this one does, to reach past the samples.
        val cover = Samples.PNG + Random(5).nextBytes(MB * 3 / 5)
        val book = Samples.epub(file("book.epub"), cover = cover)

        val found = fingerprintedFromServer(book, BookFormat.Epub)

        assertEquals("Moby-Dick", found.details.title)
        assertArrayEquals(cover, found.cover)
    }

    @Test
    fun `the ZIP reader can't be sent before a book's start`() {
        val channel = SourceChannel(CountingSource(ByteArray(10)))

        assertThrows(IllegalArgumentException::class.java) { channel.position(-1) }
    }

    /** [length] letters that don't compress much, as a long chapter's text doesn't. */
    private fun noise(length: Int): String {
        val random = Random(1)
        return String(CharArray(length) { 'a' + random.nextInt(LETTERS) })
    }

    private companion object {
        const val MB = 1024 * 1024
        const val LETTERS = 26

        /** Long enough for any of these reads; a read that loops for ever fails instead. */
        const val HANG_MILLIS = 20_000L
    }
}
