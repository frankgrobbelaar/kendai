package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Source
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

/** A PDF on a server as PDFium reads it, which can't be handed a failure. */
class PdfFeedTest {
    /** A file whose reads fail with [failure]. */
    private fun failingWith(failure: Exception) =
        object : Source {
            override val size = 100L

            override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int =
                throw failure

            override fun close() = Unit
        }

    @Test
    fun `a read that fails any way is no bytes`() {
        val bytes = ByteArray(10)

        assertEquals(0, PdfFeed(failingWith(IOException("Dropped"))).read(0, bytes, 10))
        assertEquals(0, PdfFeed(failingWith(IllegalStateException("A bug"))).read(0, bytes, 10))
    }
}
