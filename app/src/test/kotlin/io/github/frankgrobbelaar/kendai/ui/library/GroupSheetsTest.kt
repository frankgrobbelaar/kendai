package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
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

/** The sheets that list every group, each under the group it's in. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GroupSheetsTest {
    @get:Rule val compose = createComposeRule()

    private val kokoro =
        BookItem(
            fingerprint = "kokoro",
            path = "/storage/emulated/0/Books/Kokoro.epub",
            title = "Kokoro",
            author = "",
            format = BookFormat.Epub,
            meta = "EPUB · Books",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    /** [deep] groups, each inside the one before it: Level 0 at the top. */
    private fun nested(deep: Int): List<GroupLine> =
        List(deep) { depth ->
            val parent = if (depth == 0) null else "level-${depth - 1}"
            GroupLine(GroupItem("level-$depth", "Level $depth", parent = parent), depth)
        }

    /** Shows the sheet that adds the book chosen to [groups]. */
    private fun addToGroups(groups: List<GroupLine>) {
        compose.setContent {
            KendaiTheme {
                GroupQuestions(
                    asking = Asking.AddChosen,
                    state =
                        LibraryUiState(
                            groups = groups,
                            selected = setOf(kokoro.path),
                            chosen = listOf(kokoro),
                        ),
                    actions = OrganiseActions(),
                    onAsk = {},
                    onDoneChoosing = {},
                )
            }
        }
    }

    /** How wide its row lets the name [name] be. */
    private fun roomFor(name: String): Dp {
        val node = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true
        )
        return with(compose.density) { layouts.single().multiParagraph.width.toDp() }
    }

    /** Where the name [name] is drawn. */
    private fun boundsOf(name: String): DpRect =
        compose.onNodeWithText(name, useUnmergedTree = true).getUnclippedBoundsInRoot()

    @Test
    fun `each group down goes in a step, as the board draws them`() {
        addToGroups(nested(4))

        val top = boundsOf("Level 0").left
        assertEquals(33f, (boundsOf("Level 1").left - top).value, 0.5f)
        assertEquals(99f, (boundsOf("Level 3").left - top).value, 0.5f)
    }

    @Test
    fun `groups nested twenty deep go in less each, so the deepest keeps its name in sight`() {
        addToGroups(nested(20))

        compose.onNodeWithText("Level 19", useUnmergedTree = true).performScrollTo()
        compose.onNodeWithText("Level 19", useUnmergedTree = true).assertIsDisplayed()
        val top = boundsOf("Level 0")
        val deepest = boundsOf("Level 19")
        // The sheet's row is the screen less 20 dp either side, and keeps 200 dp for the group.
        assertTrue(deepest.left - top.left <= 120.dp)
        // Every step the same, so each hairline stays under its group's tile.
        val step = (deepest.left - top.left) / 19
        assertEquals(step.value * 10, (boundsOf("Level 10").left - top.left).value, 0.5f)
        // Room for about a dozen letters of its name, beside its tile and tick box.
        assertTrue(roomFor("Level 19") >= 100.dp)
    }
}
