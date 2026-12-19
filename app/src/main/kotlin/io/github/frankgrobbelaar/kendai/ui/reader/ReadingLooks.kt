@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.ui.theme.WashiDark
import io.github.frankgrobbelaar.kendai.ui.theme.WashiEink
import io.github.frankgrobbelaar.kendai.ui.theme.WashiLight
import kotlinx.collections.immutable.persistentListOf
import org.readium.navigator.web.common.FontFamilyDeclarations
import org.readium.navigator.web.common.FontStyle
import org.readium.navigator.web.common.FontWeight
import org.readium.navigator.web.common.WebDecorationTemplates
import org.readium.navigator.web.fixedlayout.FixedWebConfiguration
import org.readium.navigator.web.fixedlayout.preferences.FixedWebPreferences
import org.readium.navigator.web.reflowable.ReflowableWebConfiguration
import org.readium.navigator.web.reflowable.preferences.ReflowableWebPreferences
import org.readium.r2.navigator.preferences.Color as ReadiumColor
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.navigator.preferences.TextAlign
import org.readium.r2.shared.ExperimentalReadiumApi

/** The page's colour in each reading theme, from docs/design.md. */
internal val ReadingTheme.page: Color
    get() =
        when (this) {
            ReadingTheme.Paper -> Color(0xFFF5EFE4)
            ReadingTheme.Sepia -> Color(0xFFEADCC2)
            ReadingTheme.Dusk -> Color(0xFF2B2621)
            ReadingTheme.Night -> Color(0xFF0E0D0C)
        }

/** The text's colour in each reading theme. */
internal val ReadingTheme.text: Color
    get() =
        when (this) {
            ReadingTheme.Paper -> Color(0xFF26211C)
            ReadingTheme.Sepia -> Color(0xFF3A2E21)
            ReadingTheme.Dusk -> Color(0xFFE8DDCC)
            ReadingTheme.Night -> Color(0xFFCDC3B4)
        }

/**
 * The desk under a PDF's white pages in each reading theme: a shade darker than the theme's page,
 * so the pages stand out on it.
 */
internal val ReadingTheme.desk: Color
    get() =
        when (this) {
            ReadingTheme.Paper -> Color(0xFFE4DACB)
            ReadingTheme.Sepia -> Color(0xFFD9C7A9)
            ReadingTheme.Dusk -> Color(0xFF221E1A)
            ReadingTheme.Night -> Color(0xFF050505)
        }

internal val ReadingTheme.isDark: Boolean
    get() = this == ReadingTheme.Dusk || this == ReadingTheme.Night

/**
 * The reader's bars and sheets, in the colours of the page under them. On Sepia's page the seal and
 * the outline are a touch darker, so they keep 4.5:1 and 3:1 there as on the other pages.
 */
internal fun readerColors(theme: ReadingTheme, eink: Boolean): ColorScheme {
    if (eink) return WashiEink
    val base = if (theme.isDark) WashiDark else WashiLight
    val sepia = theme == ReadingTheme.Sepia
    return base.copy(
        primary = if (sepia) SEPIA_SEAL else base.primary,
        outline = if (sepia) SEPIA_OUTLINE else base.outline,
        background = theme.page,
        surface = theme.page,
        onBackground = theme.text,
        onSurface = theme.text,
    )
}

/**
 * What Readium shows a reflowed book with, for [look], in pages or [scroll]ing; e-ink is black on
 * white and always turns pages. Its pages show in as many columns as lines of [OPTIMAL_LINE] fit,
 * with their margins, so in two on a tablet on its side.
 */
internal fun preferencesOf(
    look: ReadingLook,
    scroll: Boolean,
    eink: Boolean,
): ReflowableWebPreferences {
    val page = if (eink) Color.White else look.theme.page
    val text = if (eink) Color.Black else look.theme.text
    val link =
        when {
            eink -> Color.Black
            look.theme.isDark -> DARK_SEAL
            else -> SEAL
        }
    return ReflowableWebPreferences(
        backgroundColor = ReadiumColor(page.toArgb()),
        textColor = ReadiumColor(text.toArgb()),
        linkColor = ReadiumColor(link.toArgb()),
        visitedColor = ReadiumColor(link.toArgb()),
        // A book's own colours would be unreadable on a dark page or in black and white.
        overridePublisherColors = eink || look.theme.isDark,
        fontFamily = look.font.family,
        fontSize = look.size / BASE_SIZE,
        lineHeight = look.spacing.lineHeight,
        minMargins = look.margins.factor,
        optimalLineLength = OPTIMAL_LINE,
        textAlign = if (look.justify) TextAlign.JUSTIFY else TextAlign.START,
        hyphens = look.justify,
        scroll = scroll && !eink,
    )
}

/**
 * Whether showing a book with these preferences instead of [before] lays its pages out again, as
 * everything but the colours does.
 */
internal fun ReflowableWebPreferences.reflowsFrom(before: ReflowableWebPreferences): Boolean =
    withoutColours() != before.withoutColours()

/** These preferences without the ones that only paint the page. */
private fun ReflowableWebPreferences.withoutColours() =
    copy(
        backgroundColor = null,
        textColor = null,
        linkColor = null,
        visitedColor = null,
        overridePublisherColors = null,
    )

/**
 * What Readium shows a fixed-layout book with: [twoPages] side by side or one at a time, turning
 * right to left if [rightToLeft] says so, or as the book says for null. Its pages keep their look.
 */
internal fun fixedPreferencesOf(twoPages: Boolean, rightToLeft: Boolean?): FixedWebPreferences =
    FixedWebPreferences(
        readingProgression =
            rightToLeft?.let { if (it) ReadingProgression.RTL else ReadingProgression.LTR },
        spreads = twoPages,
    )

/** The font family Readium knows each reading font by, as [ReaderConfiguration] declares it. */
internal val ReadingFont.family: FontFamily
    get() =
        when (this) {
            ReadingFont.Literata -> FontFamily("Literata")
            ReadingFont.AtkinsonHyperlegible -> FontFamily("Atkinson Hyperlegible")
            ReadingFont.PlexSerif -> FontFamily("IBM Plex Serif")
        }

private val Spacing.lineHeight: Double
    get() =
        when (this) {
            Spacing.Tight -> 1.4
            Spacing.Normal -> 1.62
            Spacing.Loose -> 1.9
        }

/** How much of Readium's standard margin each choice gives. */
private val Margins.factor: Double
    get() =
        when (this) {
            Margins.Narrow -> 0.5
            Margins.Normal -> 1.0
            Margins.Wide -> 1.75
        }

/** Literata's weights: it varies, so one file covers them all. */
private val VARIABLE_WEIGHTS = 200..900

/**
 * The marks kendai draws on a book's pages: on the sentence being read aloud, and on the words
 * found that the reader went to.
 */
private val Marks =
    WebDecorationTemplates(defaultTemplates = null) { set(PageMark::class, PageMarkTemplate) }

/**
 * What a fixed-layout book is shown with: the marks alone, as its pages keep their own fonts and
 * colours.
 */
internal val FixedConfiguration = FixedWebConfiguration(decorationTemplates = Marks)

/** The reading fonts, served to books from kendai's assets, and the marks. */
internal val ReaderConfiguration =
    ReflowableWebConfiguration(
        servedAssets = persistentListOf("fonts/.*"),
        decorationTemplates = Marks,
        fontFamilyDeclarations =
            FontFamilyDeclarations {
                addFontFamilyDeclaration(ReadingFont.Literata.family) {
                    addFontFace {
                        addSource("fonts/Literata.ttf")
                        setFontStyle(FontStyle.NORMAL)
                        setFontWeight(VARIABLE_WEIGHTS)
                    }
                    addFontFace {
                        addSource("fonts/Literata-Italic.ttf")
                        setFontStyle(FontStyle.ITALIC)
                        setFontWeight(VARIABLE_WEIGHTS)
                    }
                }
                addFontFamilyDeclaration(ReadingFont.AtkinsonHyperlegible.family) {
                    for ((file, style, weight) in staticFaces("AtkinsonHyperlegible")) {
                        addFontFace {
                            addSource(file)
                            setFontStyle(style)
                            setFontWeight(weight)
                        }
                    }
                }
                addFontFamilyDeclaration(ReadingFont.PlexSerif.family) {
                    for ((file, style, weight) in staticFaces("IBMPlexSerif")) {
                        addFontFace {
                            addSource(file)
                            setFontStyle(style)
                            setFontWeight(weight)
                        }
                    }
                }
            },
    )

/** A family's regular, italic, bold and bold italic files, named as Google Fonts names them. */
private fun staticFaces(name: String) =
    listOf(
        Triple("fonts/$name-Regular.ttf", FontStyle.NORMAL, FontWeight.NORMAL),
        Triple("fonts/$name-Italic.ttf", FontStyle.ITALIC, FontWeight.NORMAL),
        Triple("fonts/$name-Bold.ttf", FontStyle.NORMAL, FontWeight.BOLD),
        Triple("fonts/$name-BoldItalic.ttf", FontStyle.ITALIC, FontWeight.BOLD),
    )

/** Readium's 100% text size, in CSS pixels, which the reader's sizes are counted against. */
private const val BASE_SIZE = 16.0

/**
 * The share of Readium's optimal line, 640 dp, that a column needs: with its margins, two fit from
 * about 950 dp, as a tablet on its side is wide and a phone on its side isn't. Readium's own, a
 * whole line, fits two only from 1,400 dp.
 */
private const val OPTIMAL_LINE = 0.65

private val SEAL = Color(0xFFA9402B)
private val DARK_SEAL = Color(0xFFE58A6E)

/** The seal a touch darker, as a converted document's links are: 4.7:1 on Sepia's page. */
private val SEPIA_SEAL = Color(0xFFA43D29)

/** The outline a touch darker: 3.0:1 on Sepia's page, where the light theme's is 2.9:1. */
private val SEPIA_OUTLINE = Color(0xFF887C6D)
