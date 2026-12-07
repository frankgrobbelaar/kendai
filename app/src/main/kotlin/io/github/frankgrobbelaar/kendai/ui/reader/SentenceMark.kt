@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.ReadingTheme
import org.readium.navigator.common.Decoration
import org.readium.navigator.web.common.WebDecorationTemplate
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * How the sentence being read aloud is marked on the page: drawn by [SentenceTemplate] in [css].
 */
@Immutable internal data class SentenceMark(val css: String) : Decoration.Style

/**
 * The sentence's mark in each look: seal soft behind its text, as docs/design.md has highlights.
 * Readium draws marks over the text, so the box blends into the page instead of covering it,
 * leaving the text as crisp as the rest: multiplied into a light page and screened onto a dark one,
 * in the colour that comes out seal soft on Paper and dark seal soft on Dusk and Night. E-ink has
 * no colours, so there the sentence is underlined in black. Where the book's own colours give way
 * to the look's, as in the dark looks and e-ink, Readium's stylesheet makes everything on the page
 * see-through and its borders the colour of the text, so the mark's own say they're important.
 */
internal fun sentenceMark(theme: ReadingTheme, eink: Boolean): SentenceMark =
    SentenceMark(
        when {
            eink -> "border-bottom: 2px solid #000000 !important;"
            theme == ReadingTheme.Night -> box("#401F15", blend = "screen")
            theme.isDark -> box("#250500", blend = "screen")
            else -> box("#FCE8E8", blend = "multiply")
        }
    )

private fun box(colour: String, blend: String) =
    "background-color: $colour !important; mix-blend-mode: $blend !important;"

/** Draws a [SentenceMark] on each line of the sentence, with soft corners. */
internal val SentenceTemplate =
    WebDecorationTemplate(
        layout = WebDecorationTemplate.Layout.BOXES,
        element = { style ->
            """<div class="kendai-sentence" style="${(style as? SentenceMark)?.css.orEmpty()}"></div>"""
        },
        stylesheet = ".kendai-sentence { border-radius: 3px; box-sizing: border-box; }",
    )
