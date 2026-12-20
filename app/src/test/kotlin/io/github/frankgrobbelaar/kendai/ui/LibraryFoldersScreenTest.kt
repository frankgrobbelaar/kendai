package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.settings.HiddenFolderItem
import io.github.frankgrobbelaar.kendai.ui.settings.LeftOutItem
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersScreen
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersUiState
import io.github.frankgrobbelaar.kendai.ui.settings.PlaceFolders
import io.github.frankgrobbelaar.kendai.ui.settings.RemovedItem
import io.github.frankgrobbelaar.kendai.ui.settings.Removing
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class LibraryFoldersScreenTest {
    @get:Rule val compose = createComposeRule()

    private val comics = BookCount(12, BookKind.Comic)
    private val nas = Place.OnServer("nas", "NAS")
    private val box = Place.OnServer("box", "Seedbox")
    private val removed = mutableListOf<String>()
    private val added = mutableListOf<String>()

    private fun show(state: LibraryFoldersUiState) {
        show { state }
    }

    /** The screen, as [state] says it is each time it's drawn. */
    private fun show(state: () -> LibraryFoldersUiState) {
        compose.setContent {
            KendaiTheme {
                LibraryFoldersScreen(
                    state = state(),
                    onBack = {},
                    onAdd = { added += "device" },
                    onAddOn = { added += it },
                    onRemove = { removed += it },
                    removing =
                        Removing(
                            onUndo = { removed += "undo" },
                            onForget = { removed += "gone $it" },
                        ),
                )
            }
        }
    }

    @Test
    fun `a folder removed says so, with Undo, for a while`() {
        show(
            LibraryFoldersUiState(
                places = emptyList(),
                removed = RemovedItem("/storage/emulated/0/Books", "Books"),
            )
        )
        compose.mainClock.autoAdvance = false

        compose.onNodeWithContentDescription("Books removed from the library").assertExists()
        compose.onNodeWithText("Undo").performClick()
        assertEquals(listOf("undo"), removed)
        compose.mainClock.advanceTimeBy(11_000)
        assertEquals(listOf("undo", "gone 0"), removed)
    }

    @Test
    fun `a folder removed again, added back between, says so for a while of its own`() {
        val books = "/storage/emulated/0/Books"
        var removal by mutableStateOf(RemovedItem(books, "Books", id = 1))
        show { LibraryFoldersUiState(places = emptyList(), removed = removal) }
        compose.mainClock.autoAdvance = false

        compose.mainClock.advanceTimeBy(6_000)
        removal = RemovedItem(books, "Books", id = 2)
        // Compose hears of the change once the test is idle, and shows it on the next frame.
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(6_000)
        assertEquals(emptyList<String>(), removed)
        compose.mainClock.advanceTimeBy(5_000)
        // Said of the second, as a later one says which it's for.
        assertEquals(listOf("gone 2"), removed)
    }

    @Test
    fun `each place has a section headed with its name, and Remove says where a folder is`() {
        show(
            LibraryFoldersUiState(
                places =
                    listOf(
                        PlaceFolders(
                            Place.Device,
                            listOf(FolderItem("/storage/emulated/0/Books", "Books", BookCount(42))),
                        ),
                        PlaceFolders(
                            nas,
                            listOf(FolderItem("server:nas/Comics", "Comics", comics)),
                        ),
                        PlaceFolders(box, listOf(FolderItem("server:box", "Seedbox", comics))),
                    ),
                servers = listOf(nas, box),
            )
        )

        for (heading in listOf("DEVICE", "NAS", "SEEDBOX")) {
            compose.onNodeWithText(heading).assertExists()
        }
        compose.onNodeWithContentDescription("Remove Books on this device").assertExists()
        compose.onNodeWithContentDescription("Remove Seedbox").assertExists()
        compose.onNodeWithContentDescription("Remove Comics on NAS").performClick()
        assertEquals(listOf("server:nas/Comics"), removed)
        // One Add a folder, after them all, as on the board.
        compose.onAllNodesWithText("Add a folder").assertCountEquals(1)
    }

    @Test
    fun `Add a folder asks where, offering the device and every server`() {
        show(
            LibraryFoldersUiState(
                places =
                    listOf(
                        PlaceFolders(nas, listOf(FolderItem("server:nas/Comics", "Comics", comics)))
                    ),
                servers = listOf(nas, box),
            )
        )

        compose.onNodeWithText("Add a folder").performScrollTo().performClick()
        // Seedbox has no folders in the library, and can still have one added.
        compose.onNodeWithText("Seedbox").performClick()
        compose.onNodeWithText("Add a folder").performClick()
        compose.onNodeWithText("This device").performClick()

        assertEquals(listOf("box", "device"), added)
    }

    @Test
    fun `Add a folder spans the screen, as on the board`() {
        show(LibraryFoldersUiState(places = emptyList()))

        // The screen's 360 dp, less its margins.
        assertEquals(320.dp, compose.onNodeWithText("Add a folder").getBoundsInRoot().width)
    }

    @Test
    fun `without a server, Add a folder goes straight to the device's folders`() {
        show(LibraryFoldersUiState(places = emptyList()))

        compose.onNodeWithText("Add a folder").performClick()

        assertEquals(listOf("device"), added)
    }

    @Test
    fun `the folders and books hidden wait below, each with Unhide`() {
        val unhidden = mutableListOf<String>()
        val work = "/storage/emulated/0/Download/Work PDFs"
        // Also a library folder, which, hidden, says so rather than that it holds no books.
        val folder = FolderItem(work, "Work PDFs", BookCount(0))
        val moby =
            BookItem(
                fingerprint = "moby",
                path = "/storage/emulated/0/Download/moby.epub",
                title = "Moby-Dick (sample)",
                author = "",
                format = BookFormat.Epub,
                meta = "EPUB · Download",
                cover = null,
                kind = BookKind.Book,
                excerpt = "",
                addedAt = 0,
            )
        compose.setContent {
            KendaiTheme {
                LibraryFoldersScreen(
                    state =
                        LibraryFoldersUiState(
                            places =
                                listOf(PlaceFolders(Place.Device, listOf(folder), setOf(work))),
                            hiddenFolders =
                                listOf(
                                    HiddenFolderItem(
                                        work,
                                        "Work PDFs",
                                        "Download",
                                        BookCount(23, BookKind.Document),
                                    )
                                ),
                            hiddenBooks = listOf(moby),
                        ),
                    onBack = {},
                    onAdd = {},
                    onAddOn = {},
                    onRemove = {},
                    onUnhideFolder = { unhidden += it },
                    onUnhide = { unhidden += it },
                )
            }
        }

        compose.onNodeWithText("Hidden").assertIsDisplayed()
        compose.onNodeWithText("0 books").assertDoesNotExist()
        compose.onNodeWithText("1 book · 1 folder").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Download · 23 documents").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("EPUB · Download").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Unhide Work PDFs").performScrollTo().performClick()
        compose
            .onNodeWithContentDescription("Unhide Moby-Dick (sample)")
            .performScrollTo()
            .performClick()

        assertEquals(listOf(work, "moby"), unhidden)
    }

    @Test
    fun `a folder left out shows under the one it's left out of, with Put back`() {
        val putBack = mutableListOf<String>()
        val books = FolderItem("server:nas/Books", "Books", comics)
        compose.setContent {
            KendaiTheme {
                LibraryFoldersScreen(
                    state =
                        LibraryFoldersUiState(
                            places =
                                listOf(
                                    PlaceFolders(
                                        nas,
                                        listOf(books),
                                        leftOut =
                                            mapOf(
                                                books.path to
                                                    listOf(
                                                        LeftOutItem(
                                                            "server:nas/Books/Comics/Older",
                                                            "Older",
                                                            "Comics",
                                                        )
                                                    )
                                            ),
                                    )
                                )
                        ),
                    onBack = {},
                    onAdd = {},
                    onAddOn = {},
                    onRemove = {},
                    onPutBack = { putBack += it },
                )
            }
        }

        compose.onNodeWithText("Left out of Comics").assertIsDisplayed()
        val older = compose.onNodeWithText("Older").getBoundsInRoot()
        assertTrue(older.top > compose.onNodeWithText("Books").getBoundsInRoot().top)
        compose.onNodeWithContentDescription("Put back Older").performClick()

        assertEquals(listOf("server:nas/Books/Comics/Older"), putBack)
    }
}
