package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.books.DrawnText
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightRow
import io.github.frankgrobbelaar.kendai.ui.reader.Selected
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.mediatype.MediaType

/**
 * A highlight as its page draws it: in [boxes], one for each line its words are on, in its
 * [colour], and underlined if it's [noted].
 */
@Immutable
data class PageHighlight(
    val id: String,
    val boxes: List<PageBox>,
    val colour: HighlightColour,
    val noted: Boolean,
)

/**
 * The words [range] of a PDF page's [text] takes, as they're kept once they're highlighted: on
 * [page] of [pages], counting from 0, as the page's place says it ([toLocator]); how far down its
 * text they start, and so how far through the PDF; and where they're drawn, so the page draws them
 * without reading its text again. Their letters are PDFium's characters, as the page's own text
 * counts them.
 */
internal fun selectedOn(page: Int, pages: Int, text: DrawnText, range: IntRange): Selected {
    val place = PagePlace(page).toLocator(pages, MediaType.PDF)
    val progression = range.first.toDouble() / text.text.length
    val sides = text.boxesOf(range).flatMap { listOf(it.left, it.top, it.right, it.bottom) }
    val locator =
        place.copy(
            locations =
                place.locations.copy(
                    progression = progression,
                    totalProgression = (page + progression) / pages,
                    // Instead of the zoom and the spot on the page a place has.
                    otherLocations = mapOf(BOXES to sides.map(Float::toDouble)),
                ),
            text = Locator.Text(highlight = text.wordsOf(range)),
        )
    return Selected(locator, text.indicesOf(range))
}

/**
 * Where the words a highlight's place holds are drawn on its page, as [selectedOn] keeps them; none
 * if it doesn't say.
 */
internal fun Locator.boxes(): List<PageBox> {
    val sides = locations.otherLocations[BOXES] as? List<*> ?: return emptyList()
    val numbers = sides.map { (it as? Number)?.toFloat() ?: return emptyList() }
    return numbers
        .chunked(SIDES)
        .filter { it.size == SIDES }
        .map { (left, top, right, bottom) -> PageBox(left, top, right, bottom) }
}

/** The book's [highlights] as its pages draw them, by page, counting from 0. */
internal fun pageHighlightsOf(
    highlights: List<HighlightRow>
): ImmutableMap<Int, ImmutableList<PageHighlight>> =
    highlights
        .mapNotNull { row ->
            val page = row.locator.toPagePlace()?.page ?: return@mapNotNull null
            val boxes = row.locator.boxes().ifEmpty { null } ?: return@mapNotNull null
            page to PageHighlight(row.id, boxes, row.colour, noted = row.note.isNotBlank())
        }
        .groupBy({ it.first }, { it.second })
        .mapValues { it.value.toImmutableList() }
        .toImmutableMap()

/** What a highlight's place keeps where its words are drawn under, a box's sides at a time. */
private const val BOXES = "boxes"
private const val SIDES = 4
