package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.library.BookFormat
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
class ActionsSheetTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<Pair<String, Boolean>>()

    private fun show(book: BookItem, cleanUp: BookItem?) {
        compose.setContent {
            KendaiTheme {
                ActionsSheet(
                    books = listOf(book),
                    conversions = emptyList(),
                    offline = OfflineChoice(),
                    onConvert = {},
                    onKeepOffline = {},
                    onFreeOffline = {},
                    onDismiss = {},
                    cleanUp = cleanUp,
                    fixDetails = book,
                    onCleanUp = { chosen, detailsOnly -> opened += chosen.path to detailsOnly },
                )
            }
        }
    }

    private fun book(name: String, format: BookFormat) =
        BookItem(
            fingerprint = name,
            path = "/storage/emulated/0/Books/$name",
            title = name.substringBefore('.'),
            author = "",
            format = format,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `a PDF is cleaned up, or its details alone fixed, each in Clean up`() {
        val scan = book("Manual.pdf", BookFormat.Pdf)
        show(scan, cleanUp = scan)

        compose.onNodeWithText("Straighten, crop and tidy its pages").assertExists()
        compose.onNodeWithText("Title, author, series and cover").assertExists()
        compose.onNodeWithText("Fix the details").performClick()
        compose.onNodeWithText("Clean up").performClick()

        assertEquals(listOf(scan.path to true, scan.path to false), opened)
    }

    @Test
    fun `an EPUB's details are fixed, as it has no pages to clean up`() {
        val novel = book("Emma.epub", BookFormat.Epub)
        show(novel, cleanUp = null)

        compose.onNodeWithText("Clean up").assertDoesNotExist()
        compose.onNodeWithText("Fix the details").performClick()

        assertEquals(listOf(novel.path to true), opened)
    }
}
