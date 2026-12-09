package io.github.frankgrobbelaar.kendai

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class KendaiSettingsTest {
    @Test
    fun `starts as the device is, in Washi's colours, with e-ink mode automatic`() = runTest {
        assertEquals(Choices(), KendaiSettings(MemoryStore()).choices.first())
        assertEquals(Theme.System, Choices().theme)
        assertEquals(EinkMode.Automatic, Choices().einkMode)
    }

    @Test
    fun `keeps each choice`() = runTest {
        val settings = KendaiSettings(MemoryStore())

        settings.setTheme(Theme.Dark)
        settings.setDynamicColor(true)
        settings.setEinkMode(EinkMode.On)

        assertEquals(
            Choices(Theme.Dark, dynamicColor = true, EinkMode.On),
            settings.choices.first(),
        )
    }

    @Test
    fun `the folder view keeps its sort and its layout apart`() = runTest {
        val settings = KendaiSettings(MemoryStore())

        settings.setFoldersSort(SortBy.Author)
        settings.setFoldersLayout(Layout.Covers)

        assertEquals(SortAndView(SortBy.Author, Layout.Covers), settings.choices.first().folders)
    }

    @Test
    fun `the reading look starts on Paper in Literata, and keeps each choice`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        assertEquals(ReadingLook(), settings.choices.first().reading)

        settings.setReadingTheme(ReadingTheme.Sepia)
        settings.setReadingFont(ReadingFont.AtkinsonHyperlegible)
        settings.setReadingSpacing(Spacing.Loose)
        settings.setReadingMargins(Margins.Wide)
        settings.setReadingJustify(false)

        assertEquals(
            ReadingLook(
                theme = ReadingTheme.Sepia,
                dayTheme = ReadingTheme.Sepia,
                font = ReadingFont.AtkinsonHyperlegible,
                spacing = Spacing.Loose,
                margins = Margins.Wide,
                justify = false,
            ),
            settings.choices.first().reading,
        )
    }

    @Test
    fun `night goes back to the day theme it came from`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        settings.setReadingTheme(ReadingTheme.Dusk)

        settings.toggleNight()
        assertEquals(ReadingTheme.Night, settings.choices.first().reading.theme)

        settings.toggleNight()
        assertEquals(ReadingTheme.Dusk, settings.choices.first().reading.theme)
    }

    @Test
    fun `the text size steps from where it is, within the sizes offered`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        val start = ReadingLook().size

        // Two quick taps are two steps, even before the first is seen.
        settings.stepReadingSize(1)
        settings.stepReadingSize(1)
        assertEquals(start + 2, settings.choices.first().reading.size)

        settings.stepReadingSize(-100)
        assertEquals(12, settings.choices.first().reading.size)
        settings.stepReadingSize(100)
        assertEquals(32, settings.choices.first().reading.size)
    }

    @Test
    fun `PDFs start out scrolling, guides keeping the screen on, and the volume keys turn pages`() =
        runTest {
            val defaults = KendaiSettings(MemoryStore()).choices.first().defaults

            assertEquals(setOf(ReadingKind.Pdfs), defaults.scrolling)
            assertEquals(setOf(ReadingKind.Guides), defaults.screenOn)
            assertEquals(true, defaults.volumeTurnsPages)
        }

    @Test
    fun `the reading defaults keep each kind's choices`() = runTest {
        val settings = KendaiSettings(MemoryStore())

        settings.setScrolling(ReadingKind.Pdfs, false)
        settings.setScrolling(ReadingKind.Books, true)
        settings.setScreenOn(ReadingKind.Comics, true)
        settings.setScreenOn(ReadingKind.Pdfs, true)
        settings.setScreenOn(ReadingKind.Comics, false)
        settings.setScreenOn(ReadingKind.Guides, false)
        settings.setVolumeTurnsPages(false)

        assertEquals(
            ReadingDefaults(
                scrolling = setOf(ReadingKind.Books),
                screenOn = setOf(ReadingKind.Pdfs),
                volumeTurnsPages = false,
            ),
            settings.choices.first().defaults,
        )
    }

    @Test
    fun `read-aloud keeps its speed, and a voice for each language`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        assertEquals(ReadAloudChoices(), settings.choices.first().readAloud)

        settings.setReadAloudSpeed(1.25)
        settings.setVoice("en", "en-gb-x-rjs-local")
        settings.setVoice("de", "de-de-x-deb-local")
        settings.setVoice("en", "en-us-x-iol-local")

        assertEquals(
            ReadAloudChoices(
                speed = 1.25,
                voices = mapOf("en" to "en-us-x-iol-local", "de" to "de-de-x-deb-local"),
            ),
            settings.choices.first().readAloud,
        )
    }
}
