package io.github.frankgrobbelaar.kendai.ui.settings

import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.recognition.Languages
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Settings › Text recognition, as removing a language changes what Clean up reads in. */
@OptIn(ExperimentalCoroutinesApi::class)
class TextRecognitionViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `a language removed is no longer left out, so downloaded again it's read in`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        settings.setLanguagesLeftOut(setOf("jpn", "deu"))
        val viewModel =
            TextRecognitionViewModel(
                Languages(temporary.newFolder(), backgroundScope, get = { throw IOException() }),
                jobs = MutableStateFlow(emptyList()),
                first = "eng",
                appScope = backgroundScope,
                forgetLeftOut = settings::forgetLeftOut,
            )

        viewModel.remove("jpn")
        advanceUntilIdle()

        assertEquals(setOf("deu"), settings.languagesLeftOut.first())
    }
}
