package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The questions asked once before books' files are deleted or renamed, and the sheet's rows. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class FileDialogsTest {
    @get:Rule val compose = createComposeRule()

    private val nas = Place.OnServer("nas", "NAS")

    private fun book(
        path: String,
        size: Long = 1000,
        title: String = "",
        author: String = "",
        fingerprint: String = path,
        series: String = "",
        number: String = "",
    ) =
        BookItem(
            fingerprint = fingerprint,
            path = path,
            title = title.ifEmpty { path.substringAfterLast('/').substringBefore('.') },
            author = author,
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
            size = size,
            series = series,
            seriesNumber = number,
        )

    @Test
    fun `the books' places are counted, the most first, each with the folder they're in`() {
        val books =
            listOf(
                book("/storage/emulated/0/Download/Kokoro.epub"),
                book("server:nas/Books/Holmes/Hound.epub"),
                book("server:nas/Books/Holmes/Scandal.epub"),
            )

        val places =
            placesOf(books.map { it.path }, listOf(Place.Device, nas), "/storage/emulated/0")

        assertEquals(
            listOf(
                InPlace("NAS", 2, listOf("Books", "Holmes")),
                InPlace(null, 1, listOf("Download")),
            ),
            places,
        )
        assertEquals("NAS", serversNamed(books.map { it.path }, listOf(Place.Device, nas)))
        // Books in several folders say no one folder.
        val apart = books + book("server:nas/Comics/Tintin.cbz")
        assertEquals(null, placesOf(apart.map { it.path }, listOf(nas), "/").first().folders)
    }

    @Test
    fun `a book on an SD card is in its folders, not in its card's storage`() {
        assertEquals(
            listOf("Books", "Holmes"),
            foldersIn("/storage/1234-5678/Books/Holmes/Hound.epub", "/storage/emulated/0"),
        )
        assertEquals(
            emptyList<String>(),
            foldersIn("/storage/1234-5678/Hound.epub", "/storage/emulated/0"),
        )
    }

    @Test
    fun `deleting asks once, saying what, how much and where`() {
        val root = deviceStorageRoot()
        val books =
            listOf(
                book("server:nas/Books/Holmes/Hound.epub", size = 4_000_000),
                book("server:nas/Books/Holmes/Scandal.epub", size = 3_400_000),
                book("$root/Download/Kokoro.epub", size = 1_000_000),
            )
        var deleted = 0
        compose.setContent {
            KendaiTheme {
                DeleteBooksDialog(
                    books.map(::listOf),
                    listOf(Place.Device, nas),
                    onDelete = { deleted++ },
                    {},
                )
            }
        }

        compose.onNodeWithText("Delete 3 books for good?").assertExists()
        compose
            .onNodeWithText(
                "8.4 MB: 2 on NAS (Books › Holmes) and 1 on this device (Download). " +
                    "There's no trash."
            )
            .assertExists()
        compose.onNodeWithText("Kokoro").assertExists()
        compose.onNodeWithText("This device").assertExists()
        compose.onNodeWithText("Delete").performClick()

        assertEquals(1, deleted)
    }

    @Test
    fun `deleting a book with files in two places lists each, and frees what both hold`() {
        val root = deviceStorageRoot()
        val kokoro = book("$root/Download/Kokoro.epub", size = 1_200_000, fingerprint = "k")
        val onNas = book("server:nas/Books/Kokoro.epub", size = 1_200_000, fingerprint = "k")
        compose.setContent {
            KendaiTheme {
                DeleteBooksDialog(listOf(listOf(kokoro, onNas)), listOf(Place.Device, nas), {}, {})
            }
        }

        compose.onNodeWithText("Delete Kokoro for good?").assertExists()
        compose
            .onNodeWithText(
                "2.4 MB: 1 on this device (Download) and 1 on NAS (Books). There's no trash."
            )
            .assertExists()
        compose.onNodeWithText("This device › Download").assertExists()
        compose.onNodeWithText("NAS › Books").assertExists()
    }

    @Test
    fun `renaming a book keeps its extension, and won't take a name a card can't`() {
        val kokoro = book("${deviceStorageRoot()}/Books/Kokoro.epub", author = "Natsume Soseki")
        val renamed = mutableListOf<Map<String, String>>()
        compose.setContent {
            KendaiTheme {
                RenameBooksDialog(
                    listOf(listOf(kokoro)),
                    listOf(Place.Device),
                    { renamed += it },
                    {},
                )
            }
        }

        compose.onNodeWithText("Ends in .epub, as now").assertExists()
        // It has no series to name it with.
        compose.onNodeWithText("Name it with its series too").assertDoesNotExist()
        compose.onNodeWithText("Rename").assertIsNotEnabled()
        compose.onNodeWithText("Kokoro").performTextReplacement("Kokoro: a novel?")
        compose.onNodeWithText("A name can't have : ? in it").assertExists()
        compose.onNodeWithText("Rename").assertIsNotEnabled()
        compose.onNodeWithText("Name it from its details").performClick()
        compose.onNodeWithText("Rename").assertIsEnabled().performClick()

        assertEquals(listOf(mapOf(kokoro.path to "Natsume Soseki – Kokoro.epub")), renamed)
    }

    @Test
    fun `renaming a book with two files renames both, an extension typed not doubled`() {
        val root = deviceStorageRoot()
        val kokoro = book("$root/Books/kokoro.epub", fingerprint = "k")
        val onNas = book("server:nas/Books/kokoro.epub", fingerprint = "k")
        val renamed = mutableListOf<Map<String, String>>()
        compose.setContent {
            KendaiTheme {
                RenameBooksDialog(
                    listOf(listOf(kokoro, onNas)),
                    listOf(Place.Device, nas),
                    { renamed += it },
                    {},
                )
            }
        }

        compose.onNodeWithText("kokoro.epub · NAS › Books").assertExists()
        compose.onNodeWithText("kokoro").performTextReplacement("Kokoro.EPUB")
        compose.onNodeWithText("Rename").performClick()

        val names = mapOf(kokoro.path to "Kokoro.epub", onNas.path to "Kokoro.epub")
        assertEquals(listOf(names), renamed)
        assertEquals("Kokoro.epub", typedName("Kokoro", "epub"))
        assertEquals("Kokoro.epub.pdf", typedName("Kokoro.epub", "pdf"))
        assertEquals("README", typedName("README", ""))
    }

    @Test
    fun `renaming several books names them from their details, as asked`() {
        val books =
            listOf(
                book("/Books/kokoro.epub", title = "Kokoro", author = "Natsume Soseki"),
                book("/Books/hound.pdf", title = "The Hound: A Mystery", author = ""),
            )
        val renamed = mutableListOf<Map<String, String>>()
        compose.setContent {
            KendaiTheme {
                RenameBooksDialog(books.map(::listOf), emptyList(), { renamed += it }, {})
            }
        }

        compose.onNodeWithText("Natsume Soseki – Kokoro.epub").assertExists()
        compose.onNodeWithText("The Hound - A Mystery.pdf").assertExists()
        // Neither has a series to name it with.
        compose.onNodeWithText("Author – Series N – Title").assertDoesNotExist()
        compose.onNodeWithText("Title").performClick()
        compose.onNodeWithText("Kokoro.epub").assertExists()
        compose.onNodeWithText("Rename").performClick()

        assertEquals(
            listOf(
                mapOf(
                    "/Books/kokoro.epub" to "Kokoro.epub",
                    "/Books/hound.pdf" to "The Hound - A Mystery.pdf",
                )
            ),
            renamed,
        )
    }

    @Test
    fun `books in a series can be named with their series and number too`() {
        val mort =
            book(
                "/Books/mort.epub",
                title = "Mort",
                author = "Terry Pratchett",
                series = "Discworld",
                number = "4",
            )
        val emma = book("/Books/emma.epub", title = "Emma", author = "Jane Austen")
        val renamed = mutableListOf<Map<String, String>>()
        var books by mutableStateOf(listOf(mort, emma))
        compose.setContent {
            KendaiTheme {
                RenameBooksDialog(books.map(::listOf), emptyList(), { renamed += it }, {})
            }
        }

        compose.onNodeWithText("Author – Series N – Title").performClick()
        compose.onNodeWithText("Terry Pratchett – Discworld 4 – Mort.epub").assertExists()
        // One with no series is named as it would be without.
        compose.onNodeWithText("Jane Austen – Emma.epub").assertExists()
        compose.onNodeWithText("Rename").performClick()
        books = listOf(mort)
        compose.onNodeWithText("Name it with its series too").performClick()
        compose.onNodeWithText("Rename").performClick()

        val named = "Terry Pratchett – Discworld 4 – Mort.epub"
        assertEquals(
            listOf(
                mapOf(mort.path to named, emma.path to "Jane Austen – Emma.epub"),
                mapOf(mort.path to named),
            ),
            renamed,
        )
        // What a book doesn't have, as an author, is left out.
        val anon = mort.copy(author = "")
        assertEquals("Discworld 4 – Mort.epub", nameFromDetails(anon, Naming.AuthorSeriesTitle))
    }

    @Test
    fun `the sheet's files are renamed, moved or copied, and deleted, saying how much`() {
        val taken = mutableListOf<String>()
        val books = listOf(book("/Books/Kokoro.epub", size = 412_000))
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
                    screens = BookScreens(onMove = { taken += "move" }),
                    files =
                        FileActions(
                            onRename = { taken += "rename" },
                            onDelete = { taken += "delete" },
                        ),
                )
            }
        }

        compose.onNodeWithText("Rename").performScrollTo().performClick()
        compose.onNodeWithText("Move or copy to…").performScrollTo().performClick()
        compose.onNodeWithText("412 KB").performScrollTo().assertExists()
        compose.onNodeWithText("Delete").performScrollTo().performClick()

        assertEquals(listOf("rename", "move", "delete"), taken)
    }
}
