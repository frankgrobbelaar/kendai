package io.github.frankgrobbelaar.kendai.books

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource
import org.robolectric.RobolectricTestRunner

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class BookFilesTest {
    private val page = checkNotNull(Url("text.xhtml"))

    @Test
    fun `an open book's files read as they are`() = runTest {
        val files = BookFiles(OneFile { PAGE })

        assertArrayEquals(PAGE, checkNotNull(files[page]).read().getOrNull())
    }

    @Test
    fun `a read under way as the book closes gets an error`() = runTest {
        lateinit var files: BookFiles
        files = BookFiles(OneFile { closing(files, IllegalStateException("zip file closed")) })

        assertTrue(checkNotNull(files[page]).read().isFailure)
        assertNull(files[page])
    }

    @Test
    fun `a read that fails while the book is open isn't hidden`() = runTest {
        val files = BookFiles(OneFile { throw IllegalStateException("broken") })

        val failure = runCatching { checkNotNull(files[page]).read() }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
    }

    @Test
    fun `a read cancelled as the book closes stays cancelled`() = runTest {
        lateinit var files: BookFiles
        files = BookFiles(OneFile { closing(files, CancellationException("left")) })

        val failure = runCatching { checkNotNull(files[page]).read() }.exceptionOrNull()

        assertTrue(failure is CancellationException)
    }

    /** Closes [files] in the middle of a read, which then ends with [failure]. */
    private fun closing(files: BookFiles, failure: Exception): Nothing {
        files.close()
        throw failure
    }

    /** A book of one file, text.xhtml, whose reads give what [answer] does. */
    private class OneFile(private val answer: () -> ByteArray) : Container<Resource> {
        override val sourceUrl: AbsoluteUrl? = null

        override val entries: Set<Url> = setOfNotNull(Url("text.xhtml"))

        override fun get(url: Url): Resource? = if (url in entries) Page() else null

        override fun close() = Unit

        private inner class Page : Resource {
            override val sourceUrl: AbsoluteUrl? = null

            override suspend fun properties(): Try<Resource.Properties, ReadError> =
                Try.success(Resource.Properties())

            override suspend fun length(): Try<Long, ReadError> =
                Try.success(answer().size.toLong())

            override suspend fun read(range: LongRange?): Try<ByteArray, ReadError> =
                Try.success(answer())

            override fun close() = Unit
        }
    }

    private companion object {
        val PAGE = "<html><body><p>Call me Ishmael.</p></body></html>".toByteArray()
    }
}
