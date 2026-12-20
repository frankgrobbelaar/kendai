package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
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
        val page = page(einkScreen = false)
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

    /** The page, on a phone whose speech engine can't be reached. */
    private fun page(einkScreen: Boolean) =
        ReadingDefaultsViewModel(settings, einkScreen, openVoices = { null }, sample = "")

    @Test
    fun `with no speech engine, there's no voice to choose, and the sheet says why`() = runTest {
        val page = page(einkScreen = false)
        backgroundScope.launch { page.state.collect {} }

        val voice = page.state.first { it.voice.found }.voice

        assertEquals(ReadAloudTrouble.NoEngine, voice.trouble)
        assertEquals(null, voice.chosen)
    }

    @Test
    fun `the look set here is every book's, as the Appearance sheet sets it`() = runTest {
        val page = page(einkScreen = false)
        backgroundScope.launch { page.state.collect {} }

        page.look.setTheme(ReadingTheme.Sepia)
        page.look.setFont(ReadingFont.AtkinsonHyperlegible)
        page.look.stepSize(1)
        page.look.setSpacing(Spacing.Loose)
        page.look.setMargins(Margins.Wide)
        page.look.setJustify(false)

        val look = page.state.first { !it.look.justify }.look
        assertEquals(look, settings.choices.first().reading)
        assertEquals(
            ReadingLook(
                theme = ReadingTheme.Sepia,
                dayTheme = ReadingTheme.Sepia,
                font = ReadingFont.AtkinsonHyperlegible,
                size = 18,
                spacing = Spacing.Loose,
                margins = Margins.Wide,
                justify = false,
            ),
            look,
        )
    }

    @Test
    fun `e-ink mode, where every book turns pages, is on by itself on an e-ink reader`() = runTest {
        val page = page(einkScreen = true)
        backgroundScope.launch { page.state.collect {} }
        assertTrue(page.state.value.einkOn)

        settings.setEinkMode(EinkMode.Off)

        page.state.first { !it.einkOn }
    }
}
