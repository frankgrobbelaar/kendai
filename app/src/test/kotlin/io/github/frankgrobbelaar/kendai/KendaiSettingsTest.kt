package io.github.frankgrobbelaar.kendai

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KendaiSettingsTest {
    @Test
    fun `starts as the device is, in Washi's colours, with e-ink mode automatic`() = runTest {
        assertEquals(Choices(), KendaiSettings(MemoryStore()).choices.first())
        assertEquals(Theme.System, Choices().theme)
        assertEquals(EinkMode.Automatic, Choices().einkMode)
    }

    @Test
    fun `the languages Clean up left out are kept for the next, none at first`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        assertEquals(emptySet<String>(), settings.languagesLeftOut.first())

        settings.setLanguagesLeftOut(setOf("jpn"))

        assertEquals(setOf("jpn"), settings.languagesLeftOut.first())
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
    fun `each list starts out in its own order, home's pages as covers`() = runTest {
        val lists = KendaiSettings(MemoryStore()).choices.first().lists

        assertEquals(SortAndView(), lists[BookList.Folders])
        assertEquals(SortAndView(SortBy.SeriesOrder), lists[BookList.Series])
        assertEquals(SortAndView(SortBy.LastRead, Layout.Covers), lists[BookList.ContinueReading])
        assertEquals(SortAndView(SortBy.Added, Layout.Covers), lists[BookList.RecentlyAdded])
        assertEquals(BookList.entries.toSet(), lists.keys)
    }

    @Test
    fun `each list keeps its sort, its layout and its finished books apart`() = runTest {
        val settings = KendaiSettings(MemoryStore())

        settings.setSort(BookList.Groups, SortBy.Progress)
        settings.setLayout(BookList.Groups, Layout.Covers)
        settings.setShowFinished(BookList.Groups, false)
        settings.setSort(BookList.Authors, SortBy.LastRead)

        val lists = settings.choices.first().lists
        assertEquals(
            SortAndView(SortBy.Progress, Layout.Covers, finished = false),
            lists[BookList.Groups],
        )
        assertEquals(SortAndView(SortBy.LastRead), lists[BookList.Authors])
        assertEquals(SortAndView(), lists[BookList.Kinds])
    }

    @Test
    fun `the lists start as the default sort and view, but Home's and those given their own`() =
        runTest {
            val settings = KendaiSettings(MemoryStore())
            settings.setSort(BookList.Groups, SortBy.Progress)

            settings.setSort(BookList.Default, SortBy.Author)
            settings.setLayout(BookList.Default, Layout.Covers)
            settings.setShowFinished(BookList.Default, false)

            val lists = settings.choices.first().lists
            val default = SortAndView(SortBy.Author, Layout.Covers, finished = false)
            assertEquals(default, lists[BookList.Default])
            assertEquals(default, lists[BookList.Authors])
            assertEquals(default.copy(sort = SortBy.Progress), lists[BookList.Groups])
            // A series' page stays in its own order, and the search's status filter hides books.
            assertEquals(default.copy(sort = SortBy.SeriesOrder), lists[BookList.Series])
            assertEquals(default.copy(finished = true), lists[BookList.Search])
            assertEquals(
                SortAndView(SortBy.LastRead, Layout.Covers),
                lists[BookList.ContinueReading],
            )
            assertEquals(SortAndView(SortBy.Added, Layout.Covers), lists[BookList.RecentlyAdded])
        }

    @Test
    fun `a list keeps only what its sheet offers`() = runTest {
        val settings = KendaiSettings(MemoryStore())

        // A series' own order is a series' page's alone.
        settings.setSort(BookList.Folders, SortBy.SeriesOrder)
        // Continue reading has no finished books, and the search's status filter hides them.
        settings.setShowFinished(BookList.ContinueReading, false)
        settings.setShowFinished(BookList.Search, false)

        val lists = settings.choices.first().lists
        assertEquals(SortBy.Title, lists.getValue(BookList.Folders).sort)
        assertTrue(lists.getValue(BookList.ContinueReading).finished)
        assertTrue(lists.getValue(BookList.Search).finished)
    }

    @Test
    fun `the folder view's sort and layout are read where they always were`() = runTest {
        val store = MemoryStore()
        store.edit {
            it[stringPreferencesKey("folders_sort")] = "Author"
            it[stringPreferencesKey("folders_layout")] = "Covers"
        }

        assertEquals(
            SortAndView(SortBy.Author, Layout.Covers),
            KendaiSettings(store).choices.first().lists[BookList.Folders],
        )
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
            assertEquals(TapSides.Sides, defaults.tapSides)
            assertEquals(false, defaults.splitWide)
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
        settings.setTapSides(TapSides.BothOn)
        settings.setSplitWide(true)
        settings.setFullRefresh(FullRefresh.Every3)

        assertEquals(
            ReadingDefaults(
                scrolling = setOf(ReadingKind.Books),
                screenOn = setOf(ReadingKind.Pdfs),
                volumeTurnsPages = false,
                tapSides = TapSides.BothOn,
                splitWide = true,
                fullRefresh = FullRefresh.Every3,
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
