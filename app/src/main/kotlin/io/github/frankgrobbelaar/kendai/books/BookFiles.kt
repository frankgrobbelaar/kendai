package io.github.frankgrobbelaar.kendai.books

import kotlin.coroutines.cancellation.CancellationException
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.DebugError
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.file.FileSystemError
import org.readium.r2.shared.util.resource.Resource

/**
 * The files inside a book, such as an EPUB's, which answer with an error once the book is closed.
 * Readium's reader doesn't destroy its WebViews, so they can go on loading a page after the book is
 * left, and a read from a closed ZIP throws, which crashes kendai from inside the WebView. While
 * the book is open, each file it doesn't have, or can't read, is told to [failed]: Readium's reader
 * says nothing of a page it couldn't load, so the book would never show.
 */
internal class BookFiles(
    private val files: Container<Resource>,
    private val failed: (Url) -> Unit = {},
) : Container<Resource> {
    @Volatile private var closed = false

    override val sourceUrl: AbsoluteUrl?
        get() = files.sourceUrl

    override val entries: Set<Url>
        get() = files.entries

    override fun get(url: Url): Resource? {
        if (closed) return null
        val file = files[url]
        if (file == null) failed(url)
        return file?.let { BookFile(url, it) }
    }

    override fun close() {
        closed = true
        files.close()
    }

    private inner class BookFile(private val url: Url, private val file: Resource) : Resource {
        override val sourceUrl: AbsoluteUrl?
            get() = file.sourceUrl

        override suspend fun properties() = whileOpen(url) { file.properties() }

        override suspend fun length() = whileOpen(url) { file.length() }

        override suspend fun read(range: LongRange?) = whileOpen(url) { file.read(range) }

        override fun close() = file.close()
    }

    /**
     * What [read] answers of the file at [url] while the book is open, told to [failed] if it's an
     * error; and an error once it's closed.
     */
    private inline fun <T> whileOpen(url: Url, read: () -> Try<T, ReadError>): Try<T, ReadError> {
        if (closed) return Try.failure(ReadError.Access(FileSystemError.IO(DebugError(CLOSED))))
        val answer =
            try {
                read()
            } catch (e: CancellationException) {
                // A cancellation is an IllegalStateException too, and is passed on as one.
                throw e
            } catch (e: IllegalStateException) {
                // The ZIP closed while the read was under way.
                if (closed) return Try.failure(ReadError.Access(FileSystemError.IO(e))) else throw e
            }
        if (answer.isFailure && !closed) failed(url)
        return answer
    }

    private companion object {
        const val CLOSED = "The book is closed"
    }
}
