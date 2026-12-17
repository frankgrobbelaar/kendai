package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.kit.BookCard
import io.github.frankgrobbelaar.kendai.ui.kit.BookCover
import io.github.frankgrobbelaar.kendai.ui.kit.BookTile
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BooksTest {
    @get:Rule val compose = createComposeRule()

    private fun book(
        title: String,
        author: String = "",
        meta: String = "",
        excerpt: String = "",
        cover: File? = null,
    ) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = author,
            format = BookFormat.Epub,
            meta = meta,
            cover = cover,
            kind = BookKind.Book,
            excerpt = excerpt,
            addedAt = 0,
        )

    @Test
    fun `a drawn cover picks its cloth from any title`() {
        // The one title whose hash has no positive opposite.
        val title = "polygenelubricants"
        assertEquals(Int.MIN_VALUE, title.hashCode())

        compose.setContent { KendaiTheme { BookTile(book(title), Modifier.width(96.dp)) } }

        compose.onNodeWithText(title).assertExists()
    }

    @Test
    fun `TalkBack reads a tile's title then its line, whatever its cover shows`() {
        val line = "Natsume Sōseki · EPUB · 520 KB"
        val books =
            listOf(
                book("Kokoro", author = "Natsume Sōseki", meta = line),
                book("Kokoro", meta = line, excerpt = "KOKORO\n======"),
                book("Kokoro", meta = line, cover = File("Kokoro.jpg")),
            )
        var shown by mutableStateOf(books.first())
        compose.setContent {
            KendaiTheme { BookTile(shown, Modifier.width(96.dp).clickable {}) }
        }

        for (book in books) {
            shown = book
            compose.waitForIdle()

            assertEquals(listOf("Kokoro, $line"), spoken())
        }
    }

    @Test
    fun `TalkBack reads a card's title, its author, then how far through it is`() {
        val line = "Natsume Sōseki · EPUB · 520 KB"
        compose.setContent {
            KendaiTheme {
                BookCard(
                    book("Kokoro", author = "Natsume Sōseki", meta = line),
                    label = "61%",
                    modifier = Modifier.width(96.dp).clickable {},
                )
            }
        }

        assertEquals(listOf("Kokoro, Natsume Sōseki", "61%"), spoken())
    }

    @Test
    fun `a drawn cover alone says nothing, as what's around it names the book`() {
        compose.setContent {
            KendaiTheme {
                BookCover(
                    book("Kokoro", author = "Natsume Sōseki"),
                    Modifier.size(width = 96.dp, height = 144.dp),
                )
            }
        }

        compose.onNodeWithText("Kokoro").assertDoesNotExist()
        compose.onNodeWithText("Natsume Sōseki").assertDoesNotExist()
    }

    /**
     * What TalkBack reads of the one book on the screen, a tap away: what Android's accessibility
     * is given of each part of it, in order, its description if it has one, or else its text. A
     * part Android isn't given, such as one with no room on the screen, says nothing.
     */
    private fun spoken(): List<String> {
        val book = compose.onNode(hasClickAction(), useUnmergedTree = true).fetchSemanticsNode()
        val android = checkNotNull((book.root as ViewRootForTest).view.accessibilityNodeProvider)
        return book.parts().mapNotNull { part ->
            android
                .createAccessibilityNodeInfo(part.id)
                ?.let { it.contentDescription ?: it.text }
                ?.toString()
        }
    }

    private fun SemanticsNode.parts(): List<SemanticsNode> = children.flatMap {
        listOf(it) + it.parts()
    }
}
