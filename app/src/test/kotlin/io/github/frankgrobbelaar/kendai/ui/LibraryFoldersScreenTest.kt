package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    @Test
    fun `each place has a section headed with its name, and Remove says where a folder is`() {
        val removed = mutableListOf<String>()
        val state =
            LibraryFoldersUiState(
                places =
                    listOf(
                        PlaceFolders(
                            Place.Device,
                            listOf(FolderItem("/storage/emulated/0/Books", "Books", BookCount(42))),
                        ),
                        PlaceFolders(
                            Place.OnServer("nas", "NAS"),
                            listOf(FolderItem("server:nas/Comics", "Comics", comics)),
                        ),
                        PlaceFolders(
                            Place.OnServer("box", "Seedbox"),
                            listOf(FolderItem("server:box", "Seedbox", comics)),
                        ),
                    )
            )
        compose.setContent {
            KendaiTheme {
                LibraryFoldersScreen(
                    state = state,
                    onBack = {},
                    onAdd = {},
                    onRemove = { removed += it },
                )
            }
        }

        for (heading in listOf("DEVICE", "NAS", "SEEDBOX")) {
            compose.onNodeWithText(heading).assertExists()
        }
        compose.onNodeWithContentDescription("Remove Books on this device").assertExists()
        compose.onNodeWithContentDescription("Remove Seedbox").assertExists()
        compose.onNodeWithContentDescription("Remove Comics on NAS").performClick()

        assertEquals(listOf("server:nas/Comics"), removed)
    }
}
