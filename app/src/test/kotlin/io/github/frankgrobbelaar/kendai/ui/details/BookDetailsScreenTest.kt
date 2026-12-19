package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.Progress
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class BookDetailsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private val book =
        BookItem(
            fingerprint = "study",
            path = "/storage/emulated/0/Books/Holmes/Study.epub",
            title = "A Study in Scarlet",
            author = "Arthur Conan Doyle",
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 1_789_000_000_000,
            size = 412_000,
            progress = Progress(0.35f, 35),
        )

    private val shown =
        ShownDetails(
            book = book,
            series = "Sherlock Holmes",
            seriesNumber = "5",
            kind = BookKind.Book,
            pages = PageCount(240, exact = false),
            copies =
                listOf(
                    CopyPlace(path = NAS_COPY, server = "NAS", folders = listOf("Books", "Holmes")),
                    CopyPlace(path = DEVICE_COPY, server = null, folders = listOf("Download")),
                ),
            groups = listOf("Mysteries", "To read"),
            language = "en",
            description = "Holmes meets Watson.",
        )

    @Test
    fun `details show the book's rows, as on the board`() {
        val read = mutableListOf<BookItem>()
        var edits = 0
        compose.setContent {
            KendaiTheme {
                BookDetailsScreen(
                    state = BookDetailsUiState(shown),
                    onRead = { read += it },
                    onEdit = { edits++ },
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Sherlock Holmes · 5").assertExists()
        compose.onNodeWithText("EPUB · 412 KB").assertExists()
        compose.onNodeWithText("About 240").assertExists()
        compose.onNodeWithText("NAS › Books › Holmes").assertExists()
        compose.onNodeWithText("Device › Download").assertExists()
        compose.onNodeWithText("Mysteries · To read").performScrollTo().assertExists()
        compose.onNodeWithText("35%").performScrollTo().assertExists()
        compose.onNodeWithText("English").performScrollTo().assertExists()
        compose.onNodeWithText("Holmes meets Watson.").performScrollTo().assertExists()

        compose.onNodeWithText("Continue reading").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Edit details").performClick()

        assertEquals(listOf(book), read)
        assertEquals(1, edits)
    }

    @Test
    fun `the book's title is a heading, for TalkBack to jump to, and its author isn't`() {
        compose.setContent {
            KendaiTheme {
                BookDetailsScreen(
                    state = BookDetailsUiState(shown),
                    onRead = {},
                    onEdit = {},
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("A Study in Scarlet").assert(heading)
        compose.onNodeWithText("Arthur Conan Doyle").assert(heading.not())
    }

    @Test
    fun `each file's place is a link that shows it in its folder`() {
        val shownIn = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                BookDetailsScreen(
                    state = BookDetailsUiState(shown),
                    onRead = {},
                    onEdit = {},
                    onBack = {},
                    onShowInFolder = { shownIn += it },
                )
            }
        }

        compose.onNodeWithText("Device › Download").assertHasClickAction().performClick()
        compose.onNodeWithText("NAS › Books › Holmes").performClick()

        assertEquals(listOf(DEVICE_COPY, NAS_COPY), shownIn)
    }

    @Test
    fun `a book never opened is read from the start, and says when it was last read`() {
        compose.setContent {
            KendaiTheme {
                BookDetailsScreen(
                    state = BookDetailsUiState(shown.copy(book = book.copy(progress = null))),
                    onRead = {},
                    onEdit = {},
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Read").assertExists()
        compose.onNodeWithText("Not yet").assertExists()
    }

    @Test
    fun `a book whose place a clock far ahead dated was last read today, at the latest`() {
        val ahead = book.copy(lastRead = System.currentTimeMillis() + 30 * DAY)
        compose.setContent {
            KendaiTheme {
                BookDetailsScreen(
                    state = BookDetailsUiState(shown.copy(book = ahead)),
                    onRead = {},
                    onEdit = {},
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Today").performScrollTo().assertExists()
    }

    @Test
    fun `a book no longer in the library says so, with nothing to edit`() {
        compose.setContent {
            KendaiTheme {
                BookDetailsScreen(
                    state = BookDetailsUiState(gone = true),
                    onRead = {},
                    onEdit = {},
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Not in the library now").assertExists()
        compose.onNodeWithContentDescription("Edit details").assertDoesNotExist()
    }

    private companion object {
        const val NAS_COPY = "server:nas/Books/Holmes/Study.epub"
        const val DEVICE_COPY = "/storage/emulated/0/Download/Study.epub"
        const val DAY = 24L * 60 * 60 * 1000
    }
}
