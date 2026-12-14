package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LicencesScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a work whose licence asks for its notice shows it`() {
        compose.setContent { KendaiTheme { LicencesScreen(onBack = {}) } }

        compose
            .onNode(hasScrollAction())
            .performScrollToNode(hasText("Apache PDFBox", substring = true))
        compose
            .onNodeWithText("developed at The Apache Software Foundation", substring = true)
            .assertExists()
    }
}
