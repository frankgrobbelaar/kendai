package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookFormat.Pdf
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ActionsSheetTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<Pair<String, OneBookAction>>()

    private fun show(book: BookItem, cleanUp: BookItem?) {
        compose.setContent {
            KendaiTheme {
                ActionsSheet(
                    books = listOf(book),
                    conversions = emptyList(),
                    offline = OfflineChoice(),
                    onConvert = {},
                    onKeepOffline = {},
                    onFreeOffline = {},
                    onDismiss = {},
                    cleanUp = cleanUp,
                    fixDetails = book.takeIf { it.format != BookFormat.Txt },
                    convertGuide = book.takeIf { it.format == BookFormat.Txt },
                    screens =
                        BookScreens(onOne = { chosen, action -> opened += chosen.path to action }),
                )
            }
        }
    }

    private fun book(name: String, format: BookFormat) =
        BookItem(
            fingerprint = name,
            path = "/storage/emulated/0/Books/$name",
            title = name.substringBefore('.'),
            author = "",
            format = format,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `a PDF is cleaned up, or its details alone fixed, each in Clean up`() {
        val scan = book("Manual.pdf", BookFormat.Pdf)
        show(scan, cleanUp = scan)

        compose.onNodeWithText("Straighten, crop and tidy its pages").assertExists()
        compose.onNodeWithText("Title, author, series and cover").assertExists()
        compose.onNodeWithText("Fix the details").performScrollTo().performClick()
        compose.onNodeWithText("Clean up").performScrollTo().performClick()

        assertEquals(
            listOf(scan.path to OneBookAction.FixDetails, scan.path to OneBookAction.CleanUp),
            opened,
        )
    }

    @Test
    fun `an EPUB's details are fixed, as it has no pages to clean up`() {
        val novel = book("Emma.epub", BookFormat.Epub)
        show(novel, cleanUp = null)

        compose.onNodeWithText("Clean up").assertDoesNotExist()
        compose.onNodeWithText("Convert to UTF-8").assertDoesNotExist()
        compose.onNodeWithText("Read as a book").assertDoesNotExist()
        compose.onNodeWithText("Fix the details").performScrollTo().performClick()

        assertEquals(listOf(novel.path to OneBookAction.FixDetails), opened)
    }

    @Test
    fun `a guide is converted to UTF-8, or read as a book, each in a screen of its own`() {
        val guide = book("Walkthrough.txt", BookFormat.Txt)
        show(guide, cleanUp = null)

        compose.onNodeWithText("Choose the encoding it was written in").assertExists()
        compose.onNodeWithText("Its text flows to fit the screen").assertExists()
        compose.onNodeWithText("Convert to UTF-8").performScrollTo().performClick()
        compose.onNodeWithText("Read as a book").performScrollTo().performClick()

        assertEquals(
            listOf(
                guide.path to OneBookAction.ConvertGuide,
                guide.path to OneBookAction.ReadAsBook,
            ),
            opened,
        )
    }

    @Test
    fun `the sheet offers the statuses, stars and hiding that would change the books`() {
        val marked = mutableListOf<String>()
        val novel = book("Emma.epub", BookFormat.Epub)
        var marks by
            mutableStateOf(
                ChosenMarks(setOf(ReadingStatus.New, ReadingStatus.Reading), others = true)
            )
        compose.setContent {
            KendaiTheme {
                ActionsSheet(
                    books = listOf(novel, book("Kokoro.epub", BookFormat.Epub)),
                    conversions = emptyList(),
                    offline = OfflineChoice(),
                    onConvert = {},
                    onKeepOffline = {},
                    onFreeOffline = {},
                    onDismiss = {},
                    marks = marks,
                    marking =
                        MarkActions(
                            onMark = { marked += "mark $it" },
                            onFavour = { marked += "favourite $it" },
                            onHide = { marked += "hide" },
                        ),
                )
            }
        }

        compose.onNodeWithText("Mark finished").performScrollTo().performClick()
        compose.onNodeWithText("Mark reading").performScrollTo().performClick()
        compose.onNodeWithText("Mark new").performScrollTo().performClick()
        compose.onNodeWithText("Favourite").performScrollTo().performClick()
        compose.onNodeWithText("Remove from favourites").assertDoesNotExist()
        compose.onNodeWithText("Hide").performScrollTo().performClick()

        // All of them finished favourites: marking them so again changes nothing.
        marks = ChosenMarks(setOf(ReadingStatus.Finished), favourites = true)
        compose.onNodeWithText("Mark finished").assertDoesNotExist()
        compose.onNodeWithText("Favourite").assertDoesNotExist()
        compose.onNodeWithText("Remove from favourites").performScrollTo().performClick()

        assertEquals(
            listOf(
                "mark Finished",
                "mark Reading",
                "mark New",
                "favourite true",
                "hide",
                "favourite false",
            ),
            marked,
        )
    }

    /** The sheet for [books], with what reading has left of them, as [reading] says. */
    private fun showOutside(
        books: List<BookItem>,
        asked: MutableList<String>,
        reading: () -> ChosenReading = { ChosenReading() },
        folderShown: Boolean = false,
    ) {
        compose.setContent {
            KendaiTheme {
                ActionsSheet(
                    books = books,
                    conversions = emptyList(),
                    offline = OfflineChoice(),
                    onConvert = {},
                    onKeepOffline = {},
                    onFreeOffline = {},
                    onDismiss = {},
                    reading = reading(),
                    readingActions =
                        ReadingActions(
                            onExport = { asked += "export" },
                            onClear = { asked += "clear" },
                        ),
                    outside =
                        OutsideActions(
                            onShare = { asked += "share" },
                            onOpenWith = { asked += "open with" },
                            onShowInFolder = { asked += "show in folder" },
                        ),
                    folderShown = folderShown,
                )
            }
        }
    }

    @Test
    fun `one book is shared, opened with another app, or shown in its folder`() {
        val asked = mutableListOf<String>()
        showOutside(listOf(book("Emma.epub", BookFormat.Epub)), asked)

        compose
            .onNodeWithText("Share")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithText("Open with…").performScrollTo().performClick()
        compose.onNodeWithText("Show in folder").performScrollTo().performClick()

        assertEquals(listOf("share", "open with", "show in folder"), asked)
    }

    @Test
    fun `several books are shared together, but only one is opened or shown in a folder`() {
        val asked = mutableListOf<String>()
        showOutside(listOf(book("Emma.epub", BookFormat.Epub), book("Ulysses.pdf", Pdf)), asked)

        compose.onNodeWithText("Open with…").assertDoesNotExist()
        compose.onNodeWithText("Show in folder").assertDoesNotExist()
        compose.onNodeWithText("Share").performScrollTo().performClick()

        assertEquals(listOf("share"), asked)
    }

    @Test
    fun `the folder view doesn't offer the folder it has open`() {
        showOutside(listOf(book("Emma.epub", BookFormat.Epub)), mutableListOf(), folderShown = true)

        compose.onNodeWithText("Open with…").assertExists()
        compose.onNodeWithText("Show in folder").assertDoesNotExist()
    }

    @Test
    fun `highlights are exported, and reading data cleared, only while the books have some`() {
        val asked = mutableListOf<String>()
        val novel = book("Emma.epub", BookFormat.Epub)
        var reading by mutableStateOf(ChosenReading())
        showOutside(listOf(novel), asked, reading = { reading })

        compose.onNodeWithText("Export highlights and notes").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("No highlights yet").assertExists()
        compose.onNodeWithText("Clear reading data").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Nothing to clear").assertExists()

        // Only a bookmark: nothing to export, but something to clear.
        reading = ChosenReading(bookmarks = 1)
        compose.onNodeWithText("Export highlights and notes").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Clear reading data").performScrollTo().performClick()
        reading = ChosenReading(highlights = 2, notes = 1, placed = 1, exported = listOf(novel))
        compose.onNodeWithText("Export highlights and notes").performScrollTo().performClick()

        assertEquals(listOf("clear", "export"), asked)
    }
}
