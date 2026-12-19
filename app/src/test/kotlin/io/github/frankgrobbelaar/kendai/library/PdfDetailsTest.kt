package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.ReadAhead
import io.github.frankgrobbelaar.kendai.files.Source
import io.legere.pdfiumandroid.api.Meta
import java.io.File
import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A PDF as PDFium's handed it for its details, never as reads that can fail part-way. PDFium only
 * runs on a phone, so what it's handed is noted instead.
 */
@RunWith(RobolectricTestRunner::class)
class PdfDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private val fallback = Details(title = "Atlas")

    /** What PDFium was handed. */
    private val handed = mutableListOf<PdfInput>()

    private fun read(source: Source): Found =
        PdfDetails.read(source, fallback) { input ->
            handed += input
            Found(fallback)
        }

    /** [size] bytes, starting as a PDF does. */
    private fun pdf(size: Int): ByteArray = Random(3).nextBytes(size).also { HEADER.copyInto(it) }

    @Test
    fun `a PDF on the device is handed to PDFium where it is`() {
        val file = File(folder.root, "Atlas.pdf").apply { writeBytes(pdf(MB)) }

        FileSource(file).use { read(it) }

        assertEquals(file, (handed.single() as PdfInput.OnDevice).file)
    }

    @Test
    fun `a PDF on a server within the limit is read whole before PDFium is handed it`() {
        val pdf = pdf(15 * MB)

        ReadAhead(CountingSource(pdf)).use { ahead ->
            Fingerprint.of(ahead)
            read(ahead)
            assertNull(ahead.failure)
        }

        assertArrayEquals(pdf, (handed.single() as PdfInput.InMemory).bytes)
    }

    @Test
    fun `a PDF on a server over the limit is read in the pieces PDFium reads, and only those`() {
        val ahead = ReadAhead(LongPdf(474L * MB, mapOf(TABLE to "page $PAGE", PAGE to "Atlas")))

        val found = PdfDetails.read(ahead, fallback, pdfium = ::firstPage)

        assertEquals("Atlas", found.details.title)
        // Short of the page the first time, as it was yet to be read.
        assertEquals(2, handed.size)
        assertNull(ahead.failure)
        // Its start, its end, the table its end points to, and the page the table points to.
        assertEquals((16L + 64 + 16 + 16) * 1024, ahead.asked)
    }

    @Test
    fun `a PDF on a server that PDFium reads a piece at a time is read further ahead each time`() {
        val ahead = ReadAhead(LongPdf(474L * MB))

        PdfDetails.read(ahead, fallback) { input ->
            handed += input
            // A long run, as of a table of where a big PDF's objects are.
            val pieces = (input as PdfInput.InPieces).pieces
            for (at in 0 until MB step 16 * 1024) pieces.read(TABLE + at, ByteArray(10), 10)
            Found(fallback)
        }

        // The table's first piece, read with the end, then 2 more, 4, 8, 16, 32 and 64: seven
        // readings, rather than one a piece.
        assertEquals(7, handed.size)
        assertNull(ahead.failure)
    }

    @Test
    fun `a PDF on a server whose pieces take too many readings is cut short`() {
        val ahead = ReadAhead(LongPdf(474L * MB))

        assertThrows(ReadAhead.TooMuch::class.java) {
            PdfDetails.read(ahead, fallback) { input ->
                handed += input
                // Pieces far apart, each needed only once the one before it is read.
                val pieces = (input as PdfInput.InPieces).pieces
                var at = TABLE
                while (pieces.whole) pieces.read(at, ByteArray(10), 10).also { at += 10L * MB }
                throw IOException("Damaged, for want of a piece")
            }
        }

        assertEquals(PdfDetails.MOST_READINGS, handed.size)
        assertTrue(ahead.failure is ReadAhead.TooMuch)
    }

    @Test
    fun `a PDF on a server whose cover is too big to read keeps its title and author, without it`() {
        val ahead = ReadAhead(LongPdf(474L * MB, mapOf(TABLE to "page $PAGE", PAGE to "Atlas")))

        val found =
            PdfDetails.read(ahead, fallback) { input ->
                val details = firstPage(input)
                // Drawn as PDFium draws a cover, once the rest was read whole: from a picture more
                // than a book's details may ask of the server.
                val pieces = (input as PdfInput.InPieces).pieces
                if (!pieces.whole) return@read details
                pieces.read(COVER, ByteArray(COVER_SIZE), COVER_SIZE)
                Found(details.details, cover = ByteArray(1))
            }

        assertEquals("Atlas", found.details.title)
        assertNull(found.cover)
        assertTrue(ahead.failure is ReadAhead.TooMuch)
        // Not one piece of the picture asked for.
        assertTrue(ahead.asked < MB)
    }

    @Test
    fun `a PDF on a server whose reads fail part-way through never reaches PDFium`() {
        val server = CountingSource(pdf(MB * 3 / 2))
        val ahead = ReadAhead(server)
        Fingerprint.of(ahead)
        val sampled = server.read
        server.dropsAt = MB.toLong()

        val lost = assertThrows(ConnectionLost::class.java) { read(ahead) }

        assertTrue("${server.read} after $sampled", server.read > sampled)
        assertEquals(emptyList<PdfInput>(), handed)
        assertSame(lost, ahead.dropped)
    }

    @Test
    fun `a PDF's Subject is what it's about, and PDFium counts its pages`() {
        assertEquals(
            About("Maps of the world.", pages = 12),
            PdfDetails.aboutOf(Meta(subject = " Maps of the world. "), 12),
        )
        assertEquals(About(), PdfDetails.aboutOf(Meta(), 0))
    }

    @Test
    fun `what a PDF says of itself is read on the device alone, not read whole from a server`() {
        val file = File(folder.root, "Atlas.pdf").apply { writeBytes(pdf(MB)) }
        fun about(source: Source) =
            PdfDetails.aboutOf(source) { input ->
                handed += input
                About(pages = 3)
            }

        assertEquals(About(pages = 3), FileSource(file).use(::about))
        assertEquals(file, (handed.single() as PdfInput.OnDevice).file)
        assertEquals(About(), ReadAhead(CountingSource(pdf(MB))).use(::about))
        assertEquals(1, handed.size)
    }

    /**
     * As PDFium reads a PDF's first page: from its table of where things are, which its end says
     * where to find, as PDFium reads it, a word saying where the page is, then the page.
     */
    private fun firstPage(input: PdfInput): Found {
        handed += input
        val pieces = (input as PdfInput.InPieces).pieces
        val end = ByteArray(END.length).also { pieces.read(pieces.length - it.size, it, it.size) }
        val table = String(end).substringAfter("startxref").trim().substringBefore('\n').toLong()
        val word = ByteArray(20).also { pieces.read(table, it, it.size) }
        val page =
            String(word).substringAfter("page ").trim().toLongOrNull() ?: return Found(fallback)
        val title = ByteArray(5).also { pieces.read(page, it, it.size) }
        return Found(fallback.copy(title = String(title)))
    }

    /**
     * A PDF [size] bytes long on a pretend server: its first line, [words] where they're put, and
     * an end saying where its table is, with spaces between.
     */
    private class LongPdf(override val size: Long, words: Map<Long, String> = emptyMap()) : Source {
        private val written = words + mapOf(0L to HEADER.decodeToString(), size - END.length to END)

        override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
            if (position >= size) return -1
            val count = minOf(length.toLong(), size - position).toInt()
            into.fill(SPACE, at, at + count)
            for ((where, word) in written) {
                for (index in word.indices) {
                    val inRead = where + index - position
                    if (inRead in 0 until count)
                        into[at + inRead.toInt()] = word[index].code.toByte()
                }
            }
            return count
        }

        override fun close() = Unit
    }

    private companion object {
        const val MB = 1024 * 1024
        const val SPACE = ' '.code.toByte()
        val HEADER = "%PDF-1.7\n".toByteArray()

        /** Where a long PDF's table is, which its end points to, and its first page. */
        const val TABLE = 200L * MB
        const val PAGE = 300L * MB

        /** Where a long PDF's cover picture is, and how big it is. */
        const val COVER = 400L * MB
        const val COVER_SIZE = 20 * MB

        /** A long PDF's end, pointing to its table. */
        val END = listOf("startxref", "$TABLE", "%%EOF", "").joinToString("\n")
    }
}
