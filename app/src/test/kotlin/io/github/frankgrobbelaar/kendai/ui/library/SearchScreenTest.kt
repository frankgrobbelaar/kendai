package io.github.frankgrobbelaar.kendai.ui.library

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The library's search, as on the design's search board. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class SearchScreenTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private lateinit var view: View

    private fun show(state: () -> LibraryUiState) {
        compose.setContent {
            view = LocalView.current
            KendaiTheme {
                LibraryScreen(
                    state = state(),
                    onView = {},
                    onOpenFolder = {},
                    onPlace = {},
                    onRefresh = {},
                    onAllowAccess = {},
                    onChooseFolders = {},
                    onOpenBook = { calls += "read ${it.title}" },
                    onToggle = { calls += "choose ${it.title}" },
                    onSelectAll = { calls += "select all" },
                    onClearSelection = {},
                    onConvert = {},
                    organise =
                        OrganiseActions(
                            search =
                                LibrarySearchActions(
                                    onOpen = { calls += "open" },
                                    onType = { calls += "type $it" },
                                    onClose = { calls += "close" },
                                )
                        ),
                )
            }
        }
    }

    private fun book(title: String) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = "Arthur Conan Doyle",
            format = BookFormat.Epub,
            meta = "Arthur Conan Doyle · EPUB · Device",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    private val hound = book("The Hound of the Baskervilles")
    private val valley = book("The Valley of Fear")

    /** The search for [words], which found [books]. */
    private fun searching(words: String, vararg books: BookItem) =
        LibraryUiState(
            recent = emptyList(),
            search =
                SearchShelf(
                    typed = words,
                    words = words,
                    looked = words.isNotBlank(),
                    books = books.toList(),
                    count = BookCount(books.size, BookKind.Book),
                ),
        )

    private val polite =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun `search opens from the library's bar`() {
        show { LibraryUiState(recent = emptyList()) }

        compose.onNodeWithContentDescription("Search").performClick()

        assertEquals(listOf("open"), calls)
    }

    @Test
    fun `what's found is under the field, counted, a row each in its order`() {
        show { searching("holmes", hound, valley) }

        val field =
            compose.onNodeWithContentDescription("Search the library").assert(hasText("holmes"))
        val box = field.getUnclippedBoundsInRoot()
        assertTrue(box.bottom - box.top >= 48.dp)
        val clear =
            compose
                .onNodeWithContentDescription("Clear the search")
                .assertTouchWidthIsEqualTo(48.dp)
                .assertTouchHeightIsEqualTo(48.dp)
                .getUnclippedBoundsInRoot()
        assertTrue(clear.left > box.left && clear.right <= box.right)
        // How many match, said politely as it changes, between the field and the books.
        val count =
            compose
                .onNodeWithContentDescription("2 books match")
                .assert(polite)
                .getUnclippedBoundsInRoot()
        val first =
            compose.onNodeWithText(hound.title, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val second =
            compose.onNodeWithText(valley.title, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(count.top >= box.bottom)
        assertTrue(first.top >= count.bottom)
        assertTrue(second.top - first.top >= 70.dp)

        compose.onNodeWithText(valley.title).performClick()
        compose.onNodeWithText(hound.title).performTouchInput { longClick() }

        assertEquals(
            listOf("type holmes", "read The Valley of Fear", "choose ${hound.title}"),
            calls,
        )
    }

    @Test
    fun `what's typed is searched for, and clear and back do as they say`() {
        show { searching("holmes", hound) }

        compose.onNodeWithContentDescription("Search the library").performTextInput(" fear")
        compose.onNodeWithContentDescription("Clear the search").performClick()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf("type holmes", "type holmes fear", "type ", "close"), calls)
    }

    @Test
    fun `before anything's typed, and when nothing matches, the search says so`() {
        var state by mutableStateOf(searching(""))
        show { state }
        compose.onNodeWithContentDescription("Search the library").assert(hasText(""))

        val start =
            compose
                .onNodeWithContentDescription(
                    "Search your library. Type part of a title, an author or a series, or " +
                        "choose a filter. Accents and capitals don't matter."
                )
                .assert(polite)
                .getUnclippedBoundsInRoot()
        assertTrue(start.top >= 60.dp)

        state = searching("zebra")
        compose
            .onNodeWithContentDescription(
                "No books match. Try part of a title, an author or a series. " +
                    "Hidden books aren't searched."
            )
            .assert(polite)
    }

    @Test
    fun `choosing what's found names the search, and select all chooses it`() {
        show { searching("holmes", hound, valley).copy(selected = setOf(hound.path)) }

        compose.onNodeWithText("1 selected").assertExists()
        compose.onNodeWithText("“holmes” · 2 books").assertExists()
        compose.onNodeWithText("Select all").performClick()

        assertEquals(listOf("select all"), calls)
    }

    /** Android saying the keyboard is [height] high. */
    private fun keyboardAt(height: Dp) {
        val bottom = with(compose.density) { height.roundToPx() }
        ViewCompat.dispatchApplyWindowInsets(
            view,
            WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build(),
        )
    }

    @Test
    fun `what's found is kept above the keyboard as it comes up, and back down as it goes`() {
        val found = (1..30).map { book("Volume $it") }.toTypedArray()
        show { searching("volume", *found) }
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val rows = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        val lower = compose.onAllNodes(rows).onFirst().getUnclippedBoundsInRoot().bottom

        keyboardAt(300.dp)
        compose.waitForIdle()

        val raised = compose.onAllNodes(rows).onFirst().getUnclippedBoundsInRoot().bottom
        assertTrue(
            "The books end at $raised, the keyboard starts at ${screen.bottom - 300.dp}",
            raised <= screen.bottom - 300.dp,
        )
        assertTrue("The books end at $raised, as they did at $lower", raised < lower)

        keyboardAt(0.dp)
        compose.waitForIdle()

        assertEquals(lower, compose.onAllNodes(rows).onFirst().getUnclippedBoundsInRoot().bottom)
    }
}
