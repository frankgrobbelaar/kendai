package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.EditEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** What's left of a book's edits once details are written into its file. */
class NewDetailsTest {
    private val edit =
        EditEntity(
            "emma",
            title = "Emma",
            author = "Jane Austen, Cassandra Austen",
            series = "Austen",
            seriesNumber = "2,5",
            language = "en",
            description = "Her matchmaking.",
            cover = "emma-5",
        )

    @Test
    fun `what's written into a file is kept in kendai no longer`() {
        val written =
            NewDetails(
                title = "Emma",
                author = "Jane Austen",
                series = NewSeries("Austen", "2.5"),
                cover = NewCover.Picture("/jobs/1/cover.jpg"),
                others = listOf("Cassandra Austen"),
            )

        assertEquals(
            EditEntity("emma", language = "en", description = "Her matchmaking."),
            written.leftOf(edit, BookFormat.Epub),
        )
    }

    @Test
    fun `what a format has no room for, or what's edited again since, stays`() {
        // A PDF has room for a title and authors alone, parted by semicolons.
        val written = NewDetails(title = "Emma, again", author = "Jane Austen; Cassandra Austen")

        assertEquals(edit.copy(author = null), written.leftOf(edit, BookFormat.Pdf))
    }
}
