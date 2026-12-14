package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class DetailsFormTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private val actions =
        DetailsActions(
            type = { asked += "type $it" },
            changeCover = { asked += "change" },
            keepCover = { asked += "keep" },
            coverOf = { null },
        )
    private val holmes =
        DetailsFields("The Valley of Fear", "Arthur Conan Doyle", "Sherlock Holmes", "4")

    private fun show(form: DetailsFormState) {
        val now = mutableStateOf(form)
        compose.setContent { KendaiTheme { DetailsForm(now.value, actions) } }
    }

    private fun offerFor(format: BookFormat) = checkNotNull(DetailsOffer.of(format))

    @Test
    fun `the fields are filled in as the book has them, and what's typed is passed on`() {
        show(DetailsFormState(holmes, offerFor(BookFormat.Epub)))

        compose.onNodeWithText("Arthur Conan Doyle").assertExists()
        compose.onNodeWithText("Sherlock Holmes").assertExists()
        compose.onNodeWithText("4").assertExists()
        compose.onNodeWithText("As the book has it").assertExists()
        compose.onNodeWithText("The Valley of Fear").performTextReplacement("Fear")
        compose.waitForIdle()

        assertEquals(listOf("type ${holmes.copy(title = "Fear")}"), asked)
    }

    @Test
    fun `a number is typed as one, and one the book writes oddly can still be taken away`() {
        val odd = holmes.copy(number = "NaN")
        show(DetailsFormState(odd, offerFor(BookFormat.Epub)))

        compose.onNodeWithText("NaN").performTextReplacement("NaN1")
        compose.onNodeWithText("NaN").performTextReplacement("Na")
        compose.onNodeWithText("Na").performTextReplacement("-2,5")
        compose.waitForIdle()

        assertEquals(
            listOf("type ${odd.copy(number = "Na")}", "type ${odd.copy(number = "-2,5")}"),
            asked,
        )
    }

    @Test
    fun `a PDF's form has a title and an author, and says why there's no more`() {
        show(DetailsFormState(holmes, offerFor(BookFormat.Pdf)))

        compose.onNodeWithText("Title").assertExists()
        compose.onNodeWithText("Author").assertExists()
        compose.onNodeWithText("Series").assertDoesNotExist()
        compose.onNodeWithText("Cover").assertDoesNotExist()
        compose.onNodeWithText("A PDF has no place for a series or a cover.").assertExists()
    }

    @Test
    fun `the cover chosen says which page it is, and can go back to the book's own`() {
        val form = DetailsFormState(holmes, offerFor(BookFormat.Cbz), cover = NewCover.Page(2))
        show(form)

        compose.onNodeWithText("Page 3").assertExists()
        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithText("Keep the book's own cover").performClick()

        assertEquals(listOf("change", "keep"), asked)
    }

    @Test
    fun `a blank title, a number that isn't one, and a picture that can't be read say so`() {
        val typed = holmes.copy(title = "", number = "2.5")
        val refused = PictureProblem.Unreadable
        show(DetailsFormState(holmes, offerFor(BookFormat.Fb2), typed = typed, refused = refused))

        compose.onNodeWithText("A book needs a title.").assertExists()
        compose.onNodeWithText("A whole number, as FB2 has them.").assertExists()
        compose.onNodeWithText("Kendai can't read that picture. Try another.").assertExists()
    }

    @Test
    fun `a picture too big for a cover says so`() {
        val refused = PictureProblem.TooBig
        show(DetailsFormState(holmes, offerFor(BookFormat.Epub), refused = refused))

        compose
            .onNodeWithText(
                "That picture is over 20 MB, more than a cover needs. Try a smaller one."
            )
            .assertExists()
    }
}
