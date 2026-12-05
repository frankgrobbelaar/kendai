@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.TextAlign
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReadingLooksTest {
    @Test
    fun `a book shows in the look chosen for every book`() {
        val look =
            ReadingLook(
                theme = ReadingTheme.Sepia,
                font = ReadingFont.AtkinsonHyperlegible,
                size = 20,
                spacing = Spacing.Loose,
                margins = Margins.Wide,
                justify = true,
            )

        val preferences = preferencesOf(look, scroll = false, eink = false)

        assertEquals(Color(0xFFEADCC2).toArgb(), preferences.backgroundColor?.int)
        assertEquals(Color(0xFF3A2E21).toArgb(), preferences.textColor?.int)
        assertEquals(FontFamily("Atkinson Hyperlegible"), preferences.fontFamily)
        assertEquals(1.25, preferences.fontSize)
        assertEquals(1.9, preferences.lineHeight)
        assertEquals(1.75, preferences.minMargins)
        assertEquals(TextAlign.JUSTIFY, preferences.textAlign)
        assertEquals(true, preferences.hyphens)
        assertEquals(false, preferences.scroll)
        // A light page keeps the book's own colours.
        assertEquals(false, preferences.overridePublisherColors)
    }

    @Test
    fun `a dark page overrides the book's colours, and text can be left ragged and scrolled`() {
        val preferences =
            preferencesOf(
                ReadingLook(theme = ReadingTheme.Night, justify = false),
                scroll = true,
                eink = false,
            )

        assertEquals(Color(0xFF0E0D0C).toArgb(), preferences.backgroundColor?.int)
        assertEquals(true, preferences.overridePublisherColors)
        assertEquals(TextAlign.START, preferences.textAlign)
        assertEquals(false, preferences.hyphens)
        assertEquals(true, preferences.scroll)
    }

    @Test
    fun `e-ink is black on white whatever the theme, and turns pages even in a scrolled book`() {
        val preferences =
            preferencesOf(ReadingLook(theme = ReadingTheme.Dusk), scroll = true, eink = true)

        assertEquals(Color.White.toArgb(), preferences.backgroundColor?.int)
        assertEquals(Color.Black.toArgb(), preferences.textColor?.int)
        assertEquals(Color.Black.toArgb(), preferences.linkColor?.int)
        assertEquals(true, preferences.overridePublisherColors)
        assertEquals(false, preferences.scroll)
    }

    @Test
    fun `a new theme only repaints the page, while a new size or layout lays it out again`() {
        val paper = preferencesOf(ReadingLook(), scroll = false, eink = false)
        val night =
            preferencesOf(ReadingLook(theme = ReadingTheme.Night), scroll = false, eink = false)
        val larger =
            preferencesOf(ReadingLook(size = ReadingLook().size + 1), scroll = false, eink = false)
        val scrolled = preferencesOf(ReadingLook(), scroll = true, eink = false)

        assertFalse(night.reflowsFrom(paper))
        assertTrue(larger.reflowsFrom(paper))
        assertTrue(scrolled.reflowsFrom(paper))
    }

    @Test
    fun `the bars take the colours of the page under them`() {
        val sepia = readerColors(ReadingTheme.Sepia, eink = false)
        val night = readerColors(ReadingTheme.Night, eink = false)

        assertEquals(Color(0xFFEADCC2), sepia.background)
        assertEquals(Color(0xFF3A2E21), sepia.onSurface)
        assertEquals(Color(0xFF0E0D0C), night.surface)
        assertTrue(ReadingTheme.Dusk.isDark)
        assertFalse(ReadingTheme.Paper.isDark)
    }
}
