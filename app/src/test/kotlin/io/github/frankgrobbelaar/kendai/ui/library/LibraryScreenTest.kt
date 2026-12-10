package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class LibraryScreenTest {
    @get:Rule val compose = createComposeRule()

    private val nas = Place.OnServer("nas", "NAS")
    private val picked = mutableListOf<Place>()

    private fun show(
        state: () -> LibraryUiState,
        servers: ServerActions = ServerActions({}, {}, {}, {}),
    ) {
        compose.setContent {
            KendaiTheme {
                LibraryScreen(
                    state = state(),
                    onView = {},
                    onOpenFolder = {},
                    onPlace = { picked += it },
                    onRefresh = {},
                    onAllowAccess = {},
                    onChooseFolders = {},
                    onOpenBook = {},
                    onSort = {},
                    onLayout = {},
                    onToggle = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onConvert = {},
                    servers = servers,
                )
            }
        }
    }

    /** The tab for the place called [name]. */
    private fun tab(name: String) = compose.onNode(hasText(name) and isSelectable())

    @Test
    fun `the folder view has a tab for each place, the one shown chosen`() {
        val state =
            LibraryUiState(
                view = LibraryView.Folders,
                places = listOf(Place.Device, nas),
                shelf =
                    Shelf(
                        place = nas,
                        folders =
                            listOf(
                                FolderItem(
                                    "server:nas/Comics",
                                    "Comics",
                                    BookCount(1, BookKind.Comic),
                                )
                            ),
                        count = BookCount(1, BookKind.Comic),
                    ),
            )
        show({ state })

        tab("NAS").assertIsSelected()
        tab("Device").assertIsNotSelected().performClick()

        assertEquals(listOf<Place>(Place.Device), picked)
    }
}
