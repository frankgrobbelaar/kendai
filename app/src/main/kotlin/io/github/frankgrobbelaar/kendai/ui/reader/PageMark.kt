@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import io.github.frankgrobbelaar.kendai.ReadingTheme
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.DecorationLocation
import org.readium.navigator.web.common.WebDecorationTemplate
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * How words are marked on the page, as the sentence being read aloud is, and the words found that
 * the reader went to: drawn by [PageMarkTemplate] in [css].
 */
@Immutable internal data class PageMark(val css: String) : Decoration.Style

/**
 * The mark in each look: seal soft behind the text, as docs/design.md has highlights. Readium draws
 * marks over the text, so the box blends into the page instead of covering it, leaving the text as
 * crisp as the rest: multiplied into a light page and screened onto a dark one, in the colour that
 * comes out seal soft on Paper and dark seal soft on Dusk and Night. E-ink has no colours, so there
 * the words are underlined in black. Where the book's own colours give way to the look's, as in the
 * dark looks and e-ink, Readium's stylesheet makes everything on the page see-through and its
 * borders the colour of the text, so the mark's own say they're important.
 */
internal fun pageMark(theme: ReadingTheme, eink: Boolean): PageMark =
    PageMark(
        when {
            eink -> "border-bottom: 2px solid #000000 !important;"
            theme == ReadingTheme.Night -> box("#401F15", blend = "screen")
            theme.isDark -> box("#250500", blend = "screen")
            else -> box("#FCE8E8", blend = "multiply")
        }
    )

/**
 * The mark on a white page, multiplied into it as on a light look's: a PDF's pages are white in
 * every look.
 */
internal val WhitePageMark = Color(0xFFFCE8E8)

private fun box(colour: String, blend: String) =
    "background-color: $colour !important; mix-blend-mode: $blend !important;"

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
 * The marks on the page, in [style]: the [sentence] being read aloud and the words [found] that the
 * reader went to, those there are, each where [place] puts it on the page.
 */
internal fun <L : DecorationLocation> marksOn(
    sentence: Locator?,
    found: Locator?,
    style: Decoration.Style,
    place: (Locator) -> L?,
): PersistentMap<String, PersistentList<Decoration<L>>> {
    val marks = persistentMapOf<String, PersistentList<Decoration<L>>>().builder()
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
