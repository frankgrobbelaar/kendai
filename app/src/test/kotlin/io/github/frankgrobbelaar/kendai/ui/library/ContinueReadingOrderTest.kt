package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ContinueReadingOrderTest {
    private fun book(title: String, readAt: Long?, markedAt: Long? = null) =
        LibraryBook(
            BookEntity(
                fingerprint = title,
                title = title,
                author = "",
                series = "",
                seriesIndex = null,
                format = BookFormat.Epub,
                kind = BookFormat.Epub.kind,
                size = 1,
                addedAt = 0,
                hasCover = false,
                excerpt = "",
            ),
            path = "/Books/$title",
            locator = null,
            progression = null,
            readAt = readAt,
            marked = ReadingStatus.Reading,
            markedAt = markedAt,
        )

    private fun page(vararg books: LibraryBook) =
        books
            .map { itemOf(it, { File(it) }, where = null, page = true) }
            .sortedWith(orderOf(SortBy.LastRead))
            .map { it.title }

    @Test
    fun `Continue reading's page puts a book marked by hand where Home does, not last`() {
        val read = book("Read", readAt = 100)
        val marked = book("Marked", readAt = null, markedAt = 200)

        assertEquals(listOf("Marked", "Read"), page(read, marked))
        // Home's row is by the same time.
        assertEquals(listOf(marked, read), listOf(read, marked).sortedByDescending(::lastReadOf))
    }
}
