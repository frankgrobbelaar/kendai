package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.Choices
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.ui.library.SortActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the default sort and view says what it is, and its sheet sets it`() {
        val sorted = mutableListOf<Pair<BookList, SortBy>>()
        val lists =
            BookList.entries.associateWith { it.default } +
                (BookList.Default to SortAndView(SortBy.Author, Layout.Covers))
        compose.setContent {
            KendaiTheme {
                SettingsScreen(
                    state = SettingsUiState(choices = Choices(lists = lists)),
                    actions =
                        actions(SortActions(onSort = { list, sort -> sorted += list to sort })),
                )
            }
        }

        compose.onNodeWithText("Author · Covers").performScrollTo().performClick()
        compose.onNodeWithText("Date added").performClick()

        assertEquals(listOf(BookList.Default to SortBy.Added), sorted)
    }

    private fun actions(sorting: SortActions) =
        SettingsActions(
            onTheme = {},
            onDynamicColor = {},
            onEinkMode = {},
            onReadingDefaults = {},
            onLibraryFolders = {},
            onServer = {},
            onAddServer = {},
            onSync = {},
            onTextRecognition = {},
            onCheckUpdates = {},
            onCheckNow = {},
            onDownload = {},
            onCancelDownload = {},
            onInstall = {},
            onLicences = {},
            sorting = sorting,
        )
}
