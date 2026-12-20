package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.places.PlaceMove
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.ReadException
import org.readium.r2.shared.util.mediatype.MediaType

/**
 * Where a PDF's highlights go in the EPUB converted from it: to their words in its [chapters],
 * found as search finds them, whatever their case and accents, and where they're found more than
 * once, to the find nearest where they were ([wantedOf]). Words that aren't in it, as a figure's
 * labels aren't, stay on their page, which the EPUB doesn't show. A place stays as it is, as the
 * EPUB opens a page's place as far through the book as the page was.
 */
class WordMoves
internal constructor(private val chapters: List<WordsChapter>, private val locale: Locale) :
    PlaceMove {
    /** Where each chapter's text starts in the book's, and the last one's ends. */
    private val starts = chapters.runningFold(0) { at, chapter -> at + chapter.text.text.length }
    private val length = starts.last().coerceAtLeast(1)

    /**
     * Where each page of the PDF starts in the book's text, by page, counting from 0, as the book
     * marks its pages' breaks, as kendai marks them in a PDF it converts.
     */
    private val pageStarts =
        TreeMap<Int, Int>().apply {
            chapters.forEachIndexed { i, chapter ->
                for ((number, at) in chapter.text.pages) {
                    number.toIntOrNull()?.let { putIfAbsent(it - 1, starts[i] + at) }
                }
            }
        }

    override fun place(locator: Locator): Locator = locator

    override fun highlight(locator: Locator): Locator {
        val words = locator.text.highlight?.takeIf { it.isNotBlank() } ?: return locator
        val wanted = wantedOf(locator) ?: return locator
        val (i, range) = nearest(words, wanted) ?: return locator
        val chapter = chapters[i]
        return Locator(
            href = chapter.href,
            mediaType = chapter.mediaType,
            title = chapter.title,
            locations =
                Locator.Locations(
                    progression = range.first.toDouble() / chapter.text.text.length,
                    totalProgression = through(i, range.first),
                ),
            text = chapter.text.quoteOf(range),
        )
    }

    override fun letters(locator: Locator, were: IntRange?): IntRange? {
        val chapter = chapters.firstOrNull { it.href == locator.href } ?: return were
        return chapter.text.lettersOf(locator.text)
    }

    /**
     * The chapter and the letters of its text of the find of [words] nearest [wanted] through the
     * book: the chapters nearest it are looked in first, and only as far out as one could have a
     * find nearer than the nearest yet.
     */
    private fun nearest(words: String, wanted: Double): Pair<Int, IntRange>? {
        var nearest: Pair<Int, IntRange>? = null
        var away = Double.MAX_VALUE
        for (i in chapters.indices.sortedBy { awayFrom(it, wanted) }) {
            if (awayFrom(i, wanted) >= away) break
            for (range in rangesOf(words, chapters[i].text.text, locale, BookSearch.MOST_FOUND)) {
                val off = abs(through(i, range.first) - wanted)
                if (off < away) {
                    nearest = i to range
                    away = off
                }
            }
        }
        return nearest
    }

    /**
     * How far through the book's text [locator]'s words were, from 0 to 1: as far into their page's
     * text as they were into the page's, its start and end where the book marks them, a page it
     * doesn't mark sharing the text of those either side. A book without its pages marked has them
     * as far through the book as their page was through the PDF.
     */
    private fun wantedOf(locator: Locator): Double? {
        val page = locator.toPagePlace()?.page
        if (page == null || pageStarts.isEmpty()) return locator.locations.totalProgression
        val (from, start) = pageStarts.floorEntry(page) ?: pageStarts.firstEntry()
        val next = pageStarts.higherEntry(from)
        val to = next?.key ?: (from + 1)
        val end = next?.value ?: length
        val into = page - from + (locator.locations.progression ?: 0.0)
        return (start + (end - start) * (into / (to - from)).coerceIn(0.0, 1.0)) / length
    }

    /** How far through the book's text the letter [at] of chapter [i]'s is, from 0 to 1. */
    private fun through(i: Int, at: Int): Double = (starts[i] + at).toDouble() / length

    /** How far [wanted], through the book, is from chapter [i]: none if it's in it. */
    private fun awayFrom(i: Int, wanted: Double): Double =
        maxOf(0.0, through(i, 0) - wanted, wanted - through(i + 1, 0))

    companion object {
        /** Reads [publication]'s chapters' text to find the words in, leaving out any it can't. */
        suspend fun of(publication: Publication): WordMoves {
            val chapters =
                publication.readingOrder.mapNotNull { link ->
                    val mediaType = link.mediaType?.takeIf { it.isHtml } ?: return@mapNotNull null
                    val text =
                        try {
                            publication.textOf(link)
                        } catch (_: ReadException) {
                            null
                        }
                    text?.let { WordsChapter(link.url(), mediaType, link.title, it) }
                }
            val language = publication.metadata.languages.firstOrNull()
            return WordMoves(chapters, language?.let(Locale::forLanguageTag) ?: Locale.getDefault())
        }
    }
}

/** A chapter of a book, at [href], and its [text]. */
internal class WordsChapter(
    val href: Url,
    val mediaType: MediaType,
    val title: String?,
    val text: ChapterText,
)
