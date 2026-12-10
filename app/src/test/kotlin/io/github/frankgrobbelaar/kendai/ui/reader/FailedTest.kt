package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class FailedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a book that can't be opened keeps the library's title, and says which file it is`() {
        compose.setContent {
            KendaiTheme {
                Failed(OpenFailure.TooBig, title = "Heap Bomb", name = "Heap Bomb.md", onBack = {})
            }
        }

        compose.onNodeWithText("Heap Bomb").assertExists()
        compose.onNodeWithText("Heap Bomb.md").assertDoesNotExist()
        compose
            .onNodeWithText(
                "Kendai turns Heap Bomb.md into an EPUB to open it, and the book is too big to do " +
                    "that on this device."
            )
            .assertExists()
    }
}
