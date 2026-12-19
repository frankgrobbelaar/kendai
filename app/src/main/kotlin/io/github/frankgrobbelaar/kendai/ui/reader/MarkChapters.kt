package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.books.ChapterText
import io.github.frankgrobbelaar.kendai.books.withTextAt
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/**
 * The chapters the reader's marks are in, from the book's [contents]: in a file holding several of
 * their lines (`#scene-2`), the one a mark's words have reached, as the bars name the one the
 * screen has reached, the file read from [publication] once for all the marks in it.
 */
internal class MarkChapters(
    private val publication: Publication,
    private val contents: List<ContentsItem>,
) {
    private val inside = placesInside(contents)
    private val texts = mutableMapOf<Int, ChapterText?>()

    /**
     * The chapter [place], in [resource], is in: where its [words] are in the file, if they're
     * known and found there, or else as far through the file's letters as it is through the file.
     */
    suspend fun of(resource: Int, place: Locator, words: Locator.Text? = place.text): String? {
        val text = textOf(resource, place) ?: return chapterAt(resource, contents)
        val letter =
            words?.let(text::lettersOf)?.first
                ?: ((place.locations.progression ?: 0.0) * text.letterCount).toInt()
        val first = letter.coerceIn(0, (text.letterCount - 1).coerceAtLeast(0))
        return chapterAt(
            resource,
            contents,
            TextOnScreen(resource, first, text.letterCount, text.places),
        )
    }

    /** The chapter a find [at] that far into [resource]'s text, at [place], is in. */
    suspend fun ofFind(resource: Int, place: Locator, at: Int): String? {
        val text = textOf(resource, place) ?: return chapterAt(resource, contents)
        return chapterAt(
            resource,
            contents,
            TextOnScreen(resource, at, text.text.length, text.placesInText),
        )
    }

    /** The text of [resource], at [place], if the contents have lines inside it. */
    private suspend fun textOf(resource: Int, place: Locator): ChapterText? {
        val ids = inside[place.href.removeFragment()]?.second ?: return null
        return texts.getOrPut(resource) { publication.withTextAt(place, ids.toSet()) { it } }
    }
}
