package io.github.frankgrobbelaar.kendai.ui.move

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.ui.folders.FolderChoice
import io.github.frankgrobbelaar.kendai.ui.folders.Holding
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class MoveBooksScreenTest {
    @get:Rule val compose = createComposeRule()

    private val books = "/storage/emulated/0/Books"

    private val root = deviceStorageRoot()

    /** The paths of three books going: two on the NAS, and one on the phone. */
    private val from =
        listOf(
            "server:nas/Books/Holmes/Hound.epub",
            "server:nas/Books/Holmes/Scandal.epub",
            "$root/Download/Kokoro.epub",
        )

    private fun state(here: Boolean = false, inLibrary: Boolean = true) =
        MoveBooksUiState(
            count = 3,
            from = if (here) emptyList() else from,
            size = 8_400_000,
            places = listOf(Place.Device, Place.OnServer("nas", "NAS")),
            crumbs = listOf(Crumb("", "/storage/emulated/0"), Crumb("Books", books)),
            folders =
                listOf(
                    FolderChoice("$books/Classics", "Classics", Holding.Books(BookCount(18))),
                    FolderChoice("$books/Travel", "Travel", Holding.Counting),
                ),
            here = here,
            inLibrary = inLibrary,
        )

    @Test
    fun `says what goes where, as on the board, and moves or copies it there`() {
        val asked = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                MoveBooksScreen(
                    state = state(),
                    actions =
                        MoveActions(
                            onOpen = { asked += "open $it" },
                            onStart = { copies, named -> asked += "$copies $named" },
                        ),
                )
            }
        }

        compose.onNodeWithText("Move or copy 3 books").assertExists()
        compose.onNodeWithText("NAS").assertExists()
        compose.onNodeWithText("18 books").assertExists()
        compose.onNodeWithText("Counting books…").assertExists()
        compose
            .onNodeWithText(
                "3 books, 8.4 MB, from NAS (Books › Holmes) and this device (Download), into " +
                    "Device › Books"
            )
            .assertExists()
        compose.onNodeWithText("Classics").performClick()
        compose.onNodeWithText("Copy here").performClick()
        compose.onNodeWithText("Move here").performClick()

        assertEquals(listOf("open $books/Classics", "true Books", "false Books"), asked)
    }

    @Test
    fun `a folder the books are in already, or the library doesn't look in, says so`() {
        var here by mutableStateOf(true)
        compose.setContent {
            KendaiTheme { MoveBooksScreen(state(here = here, inLibrary = false), MoveActions()) }
        }

        compose.onNodeWithText("3 books into Device › Books, where they are already").assertExists()
        compose.onNodeWithText("Move here").assertIsNotEnabled()
        here = false
        compose
            .onNodeWithText(
                "3 books, 8.4 MB, from NAS (Books › Holmes) and this device (Download), into " +
                    "Device › Books. The library doesn't look in this folder."
            )
            .assertExists()
    }

    @Test
    fun `nothing's said while the books are read, and what's gone by then is said to be`() {
        var count by mutableStateOf<Int?>(null)
        compose.setContent {
            KendaiTheme {
                MoveBooksScreen(state().copy(count = count, from = emptyList()), MoveActions())
            }
        }

        compose.onNodeWithText("from", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Move here").assertIsNotEnabled()
        count = 0
        compose.onNodeWithText("What you chose isn't in the library any more.").assertExists()
        compose.onNodeWithText("from", substring = true).assertDoesNotExist()
    }

    @Test
    fun `books there already, and copies elsewhere, stay, and the crumbs are big enough to tap`() {
        val one = state().copy(from = from.take(1), size = 4_000_000, others = 1)
        compose.setContent { KendaiTheme { MoveBooksScreen(one, MoveActions()) } }

        compose
            .onNodeWithText(
                "1 book, 4.0 MB, from NAS (Books › Holmes), into Device › Books. 2 more are there " +
                    "already. Other copies of 1 book stay where they are"
            )
            .assertExists()

        compose
            .onAllNodesWithText("Device")
            .filter(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .onFirst()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }
}
