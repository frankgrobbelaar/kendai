@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.toColorInt
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentList
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.DecorationLocation
import org.readium.navigator.web.common.WebDecorationTemplate
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * How words are marked on the page, as the sentence being read aloud is, the words found that the
 * reader went to, and highlights: drawn by [PageMarkTemplate] in [css].
 */
@Immutable internal data class PageMark(val css: String) : Decoration.Style

/** The mark in each look: seal soft behind the text, as a highlight in seal is. */
internal fun pageMark(theme: ReadingTheme, eink: Boolean): PageMark =
    highlightMark(HighlightColour.Seal, theme, eink)

/**
 * A highlight's mark in each look: its colour behind the text, from docs/design.md, and a seal
 * underline if it has a note, as on the design's reading-tools board. Readium draws marks over the
 * text, so the box blends into the page instead of covering it, leaving the text as crisp as the
 * rest: multiplied into a light page and screened onto a dark one, in the colour that comes out as
 * the design's on Paper, and as its dark tint on Dusk and Night. E-ink has no colours, so there the
 * words are underlined in black. Where the book's own colours give way to the look's, as in the
 * dark looks and e-ink, Readium's stylesheet makes everything on the page see-through and its
 * borders the colour of the text, so the mark's own say they're important.
 */
internal fun highlightMark(
    colour: HighlightColour,
    theme: ReadingTheme,
    eink: Boolean,
    noted: Boolean = false,
): PageMark =
    PageMark(
        when {
            eink -> "border-bottom: 2px solid #000000 !important;"
            theme == ReadingTheme.Night ->
                box(colour.onNight, blend = "screen", underline = "#E38467".takeIf { noted })
            theme.isDark ->
                box(colour.onDusk, blend = "screen", underline = "#E07658".takeIf { noted })
            else ->
                box(
                    colour.onPaper,
                    blend = "multiply",
                    underline = PAPER_NOTE_LINE.takeIf { noted },
                )
        }
    )

/** What multiplied into Paper comes out as the colour's soft tint. */
private val HighlightColour.onPaper: String
    get() =
        when (this) {
            HighlightColour.Seal -> "#FCE8E8"
            HighlightColour.Ochre -> "#FBF0D3"
            HighlightColour.Sage -> "#E6F2E9"
            // As near as multiplying gets: slate is bluer than Paper.
            HighlightColour.Slate -> "#E2EDFF"
        }

/** What screened onto Dusk comes out as the colour's dark tint. */
private val HighlightColour.onDusk: String
    get() =
        when (this) {
            HighlightColour.Seal -> "#250500"
            HighlightColour.Ochre -> "#281C00"
            HighlightColour.Sage -> "#132611"
            HighlightColour.Slate -> "#06162F"
        }

/** What screened onto Night comes out as the colour's dark tint. */
private val HighlightColour.onNight: String
    get() =
        when (this) {
            HighlightColour.Seal -> "#401F15"
            HighlightColour.Ochre -> "#423413"
            HighlightColour.Sage -> "#303C26"
            HighlightColour.Slate -> "#242E41"
        }

/** The underline under a noted highlight on a light look's page. */
private const val PAPER_NOTE_LINE = "#B04430"

/**
 * A highlight's colour on a white page, multiplied into it as on a light look's: a PDF's pages are
 * white in every look.
 */
internal val HighlightColour.onWhitePage: Color
    get() = Color(onPaper.toColorInt())

/** The mark on a white page, as a highlight in seal is. */
internal val WhitePageMark = HighlightColour.Seal.onWhitePage

/** The underline under a noted highlight on a white page, as on a light look's. */
internal val WhitePageNoteLine = Color(PAPER_NOTE_LINE.toColorInt())

/**
 * A box behind the words in [colour], blended into the page by [blend], and with an [underline] in
 * that colour if there's one: blended too, so it comes out seal, or the dark looks' lighter seal.
 */
private fun box(colour: String, blend: String, underline: String? = null) =
    "background-color: $colour !important; mix-blend-mode: $blend !important;" +
        underline?.let { " border-bottom: 2px solid $it !important;" }.orEmpty()

/** Draws a [PageMark] on each line of the words it marks, with soft corners. */
internal val PageMarkTemplate =
    WebDecorationTemplate(
        layout = WebDecorationTemplate.Layout.BOXES,
        element = { style ->
            """<div class="kendai-mark" style="${(style as? PageMark)?.css.orEmpty()}"></div>"""
        },
        stylesheet = ".kendai-mark { border-radius: 3px; box-sizing: border-box; }",
    )

/**
 * The marks on the page in [theme], or in [eink]: the book's [highlights], the [sentence] being
 * read aloud and the words [found] that the reader went to, those there are, each where [place]
 * puts it on the page. A tap on a highlight says its id.
 */
internal fun <L : DecorationLocation> marksOn(
    highlights: List<HighlightRow>,
    sentence: Locator?,
    found: Locator?,
    theme: ReadingTheme,
    eink: Boolean,
    place: (Locator) -> L?,
): PersistentMap<String, PersistentList<Decoration<L>>> {
    val marks = persistentMapOf<String, PersistentList<Decoration<L>>>().builder()
    marks[HIGHLIGHTS] =
        highlights
            .mapNotNull { highlight ->
                place(highlight.locator)?.let { location ->
                    val noted = highlight.note.isNotBlank()
                    val style = highlightMark(highlight.colour, theme, eink, noted)
                    Decoration(Decoration.Id(highlight.id), location, style)
                }
            }
            .toPersistentList()
    val style = pageMark(theme, eink)
    for ((group, words) in listOf(READ_ALOUD to sentence, FOUND to found)) {
        val location = words?.let(place) ?: continue
        marks[group] = persistentListOf(Decoration(Decoration.Id(group), location, style))
    }
    return marks.build()
}

/** The name of read-aloud's mark, on the sentence being read. */
internal const val READ_ALOUD = "read-aloud"

/** The name of the search's mark, on the words found that the reader went to. */
internal const val FOUND = "found"

/** The name of the highlights' marks. */
internal const val HIGHLIGHTS = "highlights"
