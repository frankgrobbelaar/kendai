package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class EditBooksScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun book(
        fingerprint: String,
        title: String,
        path: String? = null,
        series: String = "",
        number: String = "",
    ) =
        EditedBook(
            ShelvedBook(
                BookEntity(
                    fingerprint = fingerprint,
                    title = title,
                    author = "Arthur Conan Doyle",
                    series = series,
                    seriesIndex = number.toDoubleOrNull(),
                    seriesNumber = number,
                    format = BookFormat.Epub,
                    kind = BookFormat.Epub.kind,
                    size = 412_000,
                    addedAt = 1,
                    hasCover = false,
                    excerpt = "",
                ),
                path ?: "/storage/emulated/0/Books/Holmes/$fingerprint.epub",
            )
        )

    private val study = book("study", "A Study in Scarlet")
    private val sign = book("sign", "The Sign of the Four")
    private val hound =
        book("hound", "The Hound of the Baskervilles", serverLocation("nas", "/Books/Hound.epub"))

    private val moved = mutableListOf<Pair<String, Int>>()
    private var written = 0

    /** Shows Edit details for [books], typing into its state as the screen's view model does. */
    private fun show(vararg books: EditedBook, about: About? = null, asking: Boolean = false) {
        val start = EditFields.of(books.toList(), about)
        var state by
            mutableStateOf(
                EditUiState(
                    form = EditForm(books.toList(), start, about = about),
                    languages = listOf("en", "fr"),
                    asking =
                        books
                            .filter { it.offer != null }
                            .map {
                                AskedBook(
                                    it.path,
                                    it.title,
                                    listOf("Books", "Holmes"),
                                    it.own.book.size,
                                )
                            }
                            .takeIf { asking },
                )
            )
        val actions =
            EditActions(
                type = { typed ->
                    state = state.copy(form = state.form?.copy(typed = typed))
                },
                move = { fingerprint, by -> moved += fingerprint to by },
                choosePage = {},
                pickPage = {},
                closePages = {},
                choosePicture = {},
                ownCover = {},
                save = {},
                write = { written++ },
                dontWrite = {},
                thumbnail = { null },
                coverOf = { null },
            )
        compose.setContent { KendaiTheme { EditBooksScreen(state, actions, onClose = {}) } }
    }

    @Test
    fun `emptying the series empties the number shown with it`() {
        show(book("study", "A Study in Scarlet", series = "Holmes", number = "3"))

        compose.onNodeWithText("3").assertExists()

        compose.onNodeWithText("Holmes").performTextClearance()

        compose.onNodeWithText("3").assertDoesNotExist()
    }

    @Test
    fun `several books share a series, numbered in the order shown`() {
        show(study, sign, hound)

        compose.onNodeWithText("Edit 3 books").assertExists()
        compose.onNodeWithText("A Study in Scarlet and 2 more").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()

        compose.onNodeWithText("Series").performTextInput("Sherlock Holmes")
        compose.onNodeWithText("Number them in order from 1").performScrollTo().performClick()
        compose.onNodeWithText("The Sign of the Four").performScrollTo().assertExists()
        compose
            .onNodeWithContentDescription("Move The Sign of the Four up")
            .performScrollTo()
            .performClick()

        assertEquals(listOf("sign" to -1), moved)
    }

    @Test
    fun `the files that can take the details are said, and writing them is asked first`() {
        show(study, sign, hound, asking = true)

        compose.onNodeWithText("Also write into the files").performScrollTo().assertExists()
        compose
            .onNodeWithText("2 of 3 books: EPUB, PDF, FB2 and CBZ on this device. Asks first.")
            .assertExists()
        compose.onNodeWithText("Write the details into 2 files?").assertExists()
        compose
            .onNodeWithText(
                "824 KB on this device. Each file is written again with its new details, in place " +
                    "of the old one."
            )
            .assertExists()
        compose.onAllNodesWithText("Books › Holmes").assertCountEquals(2)
        compose.onNodeWithText("Write").performClick()

        assertEquals(1, written)
    }

    @Test
    fun `asked to write into many files, Write and Cancel stay in sight`() {
        val many = (1..500).map { book("book$it", "Book $it") }
        show(*many.toTypedArray(), asking = true)

        compose.onNodeWithText("Write the details into 500 files?").assertIsDisplayed()
        compose.onNodeWithText("Book 1").assertIsDisplayed()
        compose.onNodeWithText("Write").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun `one book's details are all there to edit, its language as its file has it`() {
        show(study, about = About("A first case.", "en"))

        compose.onNodeWithText("Edit details").assertExists()
        compose.onNodeWithText("Title").assertExists()
        compose.onNodeWithText("Number").assertExists()
        compose
            .onNodeWithContentDescription("Language: English. Change")
            .performScrollTo()
            .assertExists()
        compose.onNodeWithText("A first case.").performScrollTo().assertExists()
        compose.onNodeWithText("Cover").performScrollTo().assertExists()
        compose.onNodeWithText("Also write into the file").performScrollTo().assertExists()
    }

    @Test
    fun `books whose files can't take details say they're kept in kendai`() {
        show(hound)

        compose
            .onNodeWithText(
                "Kendai writes details only into EPUB, PDF, FB2 and CBZ files on this device, " +
                    "so this book's stay in kendai."
            )
            .performScrollTo()
            .assertExists()
    }
}
