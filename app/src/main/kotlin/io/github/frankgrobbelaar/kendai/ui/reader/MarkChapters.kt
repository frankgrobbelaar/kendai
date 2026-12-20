package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.books.ChapterText
import io.github.frankgrobbelaar.kendai.books.withTextAt
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/**
 * The chapters the reader's marks are in, from the book's [contents]: in a file holding several of
 * their lines (`#scene-2`), the one a mark's words have reached, as the bars name the one the
 * screen has reached, the file read from [publication] once for all the marks in it. Words before
 * the file's first line, as a chapter's number before its heading, are in that line if it's on the
 * file's first screen, taken to reach [firstScreen] letters ([wordsIn]).
 */
internal class MarkChapters(
    private val publication: Publication,
    private val contents: List<ContentsItem>,
    private val firstScreen: Int = FIRST_SCREEN_LETTERS,
) {
    private val inside = placesInside(contents)
    private val texts = mutableMapOf<Int, ChapterText?>()

    /**
     * The chapter [place], in [resource], is in: where its [words] are in the file, if they're
     * known and found there, or else as far through the file's letters as it is through the file.
     */
    suspend fun of(resource: Int, place: Locator, words: Locator.Text? = place.text): String? {
        val text = textOf(resource, place) ?: return chapterAt(resource, contents)
        val found = words?.let(text::lettersOf)
        val letter =
            found?.first ?: ((place.locations.progression ?: 0.0) * text.letterCount).toInt()
        val first = letter.coerceIn(0, (text.letterCount - 1).coerceAtLeast(0))
        val taken = first until first + (found?.count() ?: 1)
        return chapterAt(
            resource,
            contents,
            wordsIn(resource, taken, text.letterCount, text.places, firstScreen),
        )
    }

    /**
     * The chapter a find of [length] [at] that far into [resource]'s text, at [place], is in: by
     * the letters it takes, as a mark's words are counted, so both name the same for the same
     * words.
     */
    suspend fun ofFind(resource: Int, place: Locator, at: Int, length: Int): String? {
        val text = textOf(resource, place) ?: return chapterAt(resource, contents)
        val first = text.lettersBefore(at)
        val taken = first until maxOf(text.lettersBefore(at + length), first + 1)
        return chapterAt(
            resource,
            contents,
            wordsIn(resource, taken, text.letterCount, text.places, firstScreen),
        )
    }

    /** The text of [resource], at [place], if the contents have lines inside it. */
    private suspend fun textOf(resource: Int, place: Locator): ChapterText? {
        val ids = inside[place.href.removeFragment()]?.second ?: return null
        return texts.getOrPut(resource) { publication.withTextAt(place, ids.toSet()) { it } }
    }
}

/**
 * Words taking [range] of the [letters] of [resource]'s text, where the places the contents point
 * to are as [places] has them, as the bars would place them on the screen. Words don't know their
 * screen, so the file's first screen is taken to reach [firstScreen] letters: words before the
 * file's first line, if that's on it, are in that line's chapter, as a chapter's number before its
 * heading is, and further before it they're the end of the chapter before.
 */
internal fun wordsIn(
    resource: Int,
    range: IntRange,
    letters: Int,
    places: Map<String, Int>,
    firstScreen: Int,
) =
    TextOnScreen(
        resource,
        range.first,
        letters,
        places,
        end = range.last + 1,
        firstScreen = firstScreen,
    )

/**
 * How far a file's first screen reaches, in letters, by the screen [shown] as the page last said
 * it: to its end, if it's a file's first; else as far as it holds, as screens hold about as many;
 * or about as far as a phone's, before the page has said.
 */
internal fun firstScreenBy(shown: TextOnScreen?): Int =
    when {
        shown == null -> FIRST_SCREEN_LETTERS
        shown.first == 0 -> shown.end
        else -> shown.end - shown.first
    }.takeIf { it > 0 } ?: FIRST_SCREEN_LETTERS

/**
 * The chapter of the book's [contents] that words selected on the screen in [resource] are in, as
 * the Highlights tab will name it: by the [letters] of the file's text they take, where the page's
 * [text] places the contents' lines, if both are known; else [bars], the chapter the bars name, if
 * the screen is in the file; else the file's first.
 */
internal fun chapterOfSelected(
    resource: Int,
    contents: List<ContentsItem>,
    letters: IntRange?,
    text: TextOnScreen?,
    bars: String?,
): String? {
    val screen = text?.takeIf { it.resource == resource }
    val words = letters?.let {
        screen?.let { wordsIn(resource, letters, it.letters, it.places, firstScreenBy(it)) }
    }
    return words?.let { chapterAt(resource, contents, it) } ?: bars ?: chapterAt(resource, contents)
}

/**
 * About as many letters as a phone's screen shows at the size books open at, a little fewer, so
 * words before a chapter's heading that a screen can't show with it stay in the chapter before: how
 * far a file's first screen is taken to reach until the page says how far one does.
 */
private const val FIRST_SCREEN_LETTERS = 800
