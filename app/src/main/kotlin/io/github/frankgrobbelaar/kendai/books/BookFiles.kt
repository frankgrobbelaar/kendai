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
 * left, and a read from a closed ZIP throws, which crashes kendai from inside the WebView.
 */
internal class BookFiles(private val files: Container<Resource>) : Container<Resource> {
    @Volatile private var closed = false

    override val sourceUrl: AbsoluteUrl?
        get() = files.sourceUrl

    override val entries: Set<Url>
        get() = files.entries

    override fun get(url: Url): Resource? = if (closed) null else files[url]?.let(::BookFile)

    override fun close() {
        closed = true
        files.close()
    }

    private inner class BookFile(private val file: Resource) : Resource {
        override val sourceUrl: AbsoluteUrl?
            get() = file.sourceUrl

        override suspend fun properties() = whileOpen { file.properties() }

        override suspend fun length() = whileOpen { file.length() }

        override suspend fun read(range: LongRange?) = whileOpen { file.read(range) }

        override fun close() = file.close()
    }

    /** What [read] answers while the book is open, and an error once it's closed. */
    private inline fun <T> whileOpen(read: () -> Try<T, ReadError>): Try<T, ReadError> {
        if (closed) return Try.failure(ReadError.Access(FileSystemError.IO(DebugError(CLOSED))))
        return try {
            read()
        } catch (e: CancellationException) {
            // A cancellation is an IllegalStateException too, and is passed on as one.
            throw e
        } catch (e: IllegalStateException) {
            // The ZIP closed while the read was under way.
            if (closed) Try.failure(ReadError.Access(FileSystemError.IO(e))) else throw e
        }
    }

    private companion object {
        const val CLOSED = "The book is closed"
    }
}
