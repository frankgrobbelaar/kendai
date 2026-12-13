package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.test.assertCountEquals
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
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersScreen
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersUiState
import io.github.frankgrobbelaar.kendai.ui.settings.PlaceFolders
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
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
        compose.setContent {
            KendaiTheme {
                LibraryFoldersScreen(
                    state = state,
                    onBack = {},
                    onAdd = { added += "device" },
                    onAddOn = { added += it },
                    onRemove = { removed += it },
                )
            }
        }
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
    fun `without a server, Add a folder goes straight to Android's picker`() {
        show(LibraryFoldersUiState(places = emptyList()))

        compose.onNodeWithText("Add a folder").performClick()

        assertEquals(listOf("device"), added)
    }
}
