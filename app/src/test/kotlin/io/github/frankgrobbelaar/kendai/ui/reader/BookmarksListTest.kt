package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Bookmarks tab, as TalkBack and a tap find it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class BookmarksListTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    private fun row(id: String, name: String, excerpt: String, page: Int) =
        BookmarkRow(
            id = id,
            locator =
                Locator(
                    href = checkNotNull(Url("OEBPS/ch$page.xhtml")),
                    mediaType = MediaType.XHTML,
                ),
            name = name,
            excerpt = excerpt,
            page = page,
            chapter = "Chapter 1 · Loomings",
        )

    @Test
    fun `each bookmark is a button that goes to its page, and its More can remove it`() {
        compose.setContent {
            KendaiTheme {
                BookmarksList(
                    bookmarks =
                        persistentListOf(
                            row("ishmael", name = "", excerpt = "Call me Ishmael.", page = 3),
                            row("whale", name = "The whale", excerpt = "", page = 40),
                        ),
                    actions =
                        BookmarkActions(
                            rename = { id, _ -> asked += "rename $id" },
                            remove = { ids -> asked += "remove ${ids.single()}" },
                        ),
                    onGo = { asked += "go ${it.id}" },
                )
            }
        }

        compose
            .onNodeWithText("Call me Ishmael.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
            .performClick()
        compose
            .onNodeWithText("The whale")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onAllNodesWithContentDescription("More for this bookmark")[1].performClick()
        compose.onNodeWithText("Remove").performClick()

        assertEquals(listOf("go ishmael", "remove whale"), asked)
    }
}
