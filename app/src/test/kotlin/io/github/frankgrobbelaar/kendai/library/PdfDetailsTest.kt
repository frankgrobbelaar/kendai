package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.ReadAhead
import io.github.frankgrobbelaar.kendai.files.Source
import io.legere.pdfiumandroid.api.Meta
import java.io.File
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
 * A PDF as PDFium's handed it for its details: always the whole of it, never in part. PDFium only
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
    fun `a PDF on a server over the limit never reaches PDFium, and is cut short`() {
        val ahead = ReadAhead(LongPdf(474L * MB))

        assertThrows(ReadAhead.TooMuch::class.java) { read(ahead) }

        assertEquals(emptyList<PdfInput>(), handed)
        assertTrue(ahead.failure is ReadAhead.TooMuch)
        // Only its start was asked for, which says it's a PDF.
        assertEquals(16L * 1024, ahead.asked)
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

    /** A PDF [size] bytes long on a pretend server: its first line, then spaces. */
    private class LongPdf(override val size: Long) : Source {
        override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
            if (position >= size) return -1
            val count = minOf(length.toLong(), size - position).toInt()
            for (index in 0 until count) {
                val here = position + index
                into[at + index] = if (here < HEADER.size) HEADER[here.toInt()] else SPACE
            }
            return count
        }

        override fun close() = Unit
    }

    private companion object {
        const val MB = 1024 * 1024
        const val SPACE = ' '.code.toByte()
        val HEADER = "%PDF-1.7\n".toByteArray()
    }
}
