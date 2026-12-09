package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReadingDefaultsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val settings = KendaiSettings(MemoryStore())

    @Test
    fun `the page shows the reading defaults, and changes them`() = runTest {
        val page = ReadingDefaultsViewModel(settings, einkScreen = false)
        backgroundScope.launch { page.state.collect {} }
        assertEquals(ReadingDefaults(), page.state.value.defaults)
        assertFalse(page.state.value.einkOn)

        page.setScrolling(ReadingKind.Books, true)
        page.setScreenOn(ReadingKind.Comics, true)
        page.setVolumeTurnsPages(false)

        val changed = page.state.first { !it.defaults.volumeTurnsPages }.defaults
        assertEquals(
            ReadingDefaults(
                scrolling = setOf(ReadingKind.Books, ReadingKind.Pdfs),
                screenOn = setOf(ReadingKind.Comics, ReadingKind.Guides),
                volumeTurnsPages = false,
            ),
            changed,
        )
    }

    @Test
    fun `e-ink mode, where every book turns pages, is on by itself on an e-ink reader`() = runTest {
        val page = ReadingDefaultsViewModel(settings, einkScreen = true)
        backgroundScope.launch { page.state.collect {} }
        assertTrue(page.state.value.einkOn)

        settings.setEinkMode(EinkMode.Off)

        page.state.first { !it.einkOn }
    }
}
