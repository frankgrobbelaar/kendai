package io.github.frankgrobbelaar.kendai.ui.library

import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.places.ExportedHighlight
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The questions Clear reading data and Export highlights and notes ask once. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ReadingDialogsTest {
    @get:Rule val compose = createComposeRule()

    private val done = mutableListOf<String>()

    private fun book(title: String) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = "",
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    private fun ask(
        question: ReadingQuestion,
        books: List<BookItem>,
        reading: ChosenReading,
        exported: List<ExportedBook> = emptyList(),
    ) {
        compose.setContent {
            KendaiTheme {
                ReadingQuestions(
                    question = question,
                    state = LibraryUiState(chosen = books, chosenReading = reading),
                    changes =
                        ReadingChanges(
                            onClear = { done += "cleared" },
                            exported = { exported },
                            onExported = { done += "exported" },
                        ),
                    onClose = { done += "closed" },
                )
            }
        }
    }

    @Test
    fun `clearing asks once, counting what the books lose, and that it can't be undone`() {
        val books = listOf(book("Moby-Dick"), book("Kokoro"), book("Botchan"))
        ask(ReadingQuestion.Clear, books, ChosenReading(12, notes = 4, bookmarks = 2, placed = 3))

        compose
            .onNodeWithText("3 books: 12 highlights, 4 notes, 2 bookmarks and where you left off.")
            .assertExists()
        compose
            .onNodeWithText(
                "They start again as new; their groups, favourite stars and edited details " +
                    "stay. This can't be undone."
            )
            .assertExists()
        compose.onNodeWithText("Clear").performClick()

        assertEquals(listOf("closed", "cleared"), done)
    }

    @Test
    fun `one book's question names it, and says only what it has`() {
        ask(ReadingQuestion.Clear, listOf(book("Emma")), ChosenReading(highlights = 1, placed = 1))

        compose.onNodeWithText("Emma: 1 highlight and where you left off.").assertExists()
        compose.onNodeWithText("It starts again as new", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()

        assertEquals(listOf("closed"), done)
    }

    @Test
    fun `export counts the highlights, names the books left out, and shares the text`() {
        val moby = book("Moby-Dick").copy(author = "Herman Melville")
        val highlights =
            listOf(
                ExportedHighlight("Call me Ishmael.", "Famous", null, 0.01),
                ExportedHighlight("Some years ago", " ", null, 0.02),
            )
        ask(
            ReadingQuestion.Export,
            listOf(moby, book("Kokoro"), book("Botchan")),
            ChosenReading(highlights = 2, notes = 1, exported = listOf(moby)),
            exported = listOf(ExportedBook(moby, highlights)),
        )

        compose
            .onNodeWithText("2 highlights (1 with a note) from Moby-Dick, as a text file.")
            .assertExists()
        compose
            .onNodeWithText("Kokoro and Botchan have no highlights, so they're left out.")
            .assertExists()
        compose.onNodeWithText("Share").performClick()
        // The text is made off the main thread.
        compose.waitUntil(WAIT_MILLIS) { done.isNotEmpty() }

        val chooser = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        val sent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertEquals(
            """
            Moby-Dick
            Herman Melville

            1% through
            “Call me Ishmael.”
            Note: Famous

            2% through
            “Some years ago”

            """
                .trimIndent(),
            sent?.getStringExtra(Intent.EXTRA_TEXT),
        )
        assertEquals("Highlights from Moby-Dick", sent?.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals(listOf("closed", "exported"), done)
    }

    @Test
    fun `a book whose highlights can't be read back is named as left out, as it's read`() {
        val moby = book("Moby-Dick")
        val kokoro = book("Kokoro")
        ask(
            ReadingQuestion.Export,
            listOf(moby, kokoro, book("Botchan")),
            // Counted with highlights, though Kokoro's can't be read back.
            ChosenReading(highlights = 3, exported = listOf(moby, kokoro)),
            exported =
                listOf(ExportedBook(moby, listOf(ExportedHighlight("Loomings", "", null, 0.0)))),
        )

        compose.onNodeWithText("1 highlight from Moby-Dick, as a text file.").assertExists()
        compose.onNodeWithText("Botchan has no highlights, so it's left out.").assertExists()
        compose
            .onNodeWithText("Kendai can't read the highlights of Kokoro, so it's left out.")
            .assertExists()
    }

    @Test
    fun `the text exported has a part for each book, its highlights in reading order`() {
        val books =
            listOf(
                ExportedBook(
                    book = book("Moby-Dick").copy(author = "Herman Melville"),
                    highlights =
                        listOf(
                            ExportedHighlight("Call me Ishmael.", "Famous", null, 0.004),
                            ExportedHighlight("Some years ago", note = "", null, 0.02),
                        ),
                ),
                ExportedBook(
                    book = book("Router manual"),
                    highlights =
                        listOf(ExportedHighlight("Router settings", "Reset first", page = 5, 0.5)),
                ),
            )

        val text = exportText(RuntimeEnvironment.getApplication().resources, books)

        assertEquals(
            """
            Moby-Dick
            Herman Melville

            0% through
            “Call me Ishmael.”
            Note: Famous

            2% through
            “Some years ago”


            Router manual

            Page 5
            “Router settings”
            Note: Reset first

            """
                .trimIndent(),
            text,
        )
    }

    private companion object {
        const val WAIT_MILLIS = 5_000L
    }
}
