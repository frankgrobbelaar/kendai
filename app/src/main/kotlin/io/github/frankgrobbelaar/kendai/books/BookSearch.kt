@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.books

import java.io.ByteArrayInputStream
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.data.ReadException
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.use

/**
 * Words found in a book's [chapter], counted in reading order from 0, [at] that many letters into
 * its text. The [locator] says how far through the chapter they are, and holds them with the text
 * either side, which is how Readium finds them on the page; [snippet] is what to show of them.
 */
data class Found(val chapter: Int, val at: Int, val locator: Locator, val snippet: Snippet)

/**
 * Found words amid the text around them, as a list of finds shows them: [before] and [after] start
 * and end with "…" where the sentence goes on.
 */
data class Snippet(val before: String, val words: String, val after: String)

/**
 * What a search found in one more part of a book, as a chapter, and how much of the book it has
 * [done], from 0 to 1. Once it's [full], it has found as many as it lists, and stops.
 */
data class Searched<out T>(val found: List<T>, val done: Float, val full: Boolean = false)

/**
 * Finds words in a [publication]'s text, a chapter at a time, ignoring case and accents as the
 * book's language does. Readium's own search only answers once it has found something, so a long
 * book with few finds would say nothing for a while; this says how far it's got after each chapter.
 * It also quotes the words as the page has them, line breaks and soft hyphens and all, where
 * Readium's quotes its text tidied, which the page then can't find them by.
 */
class BookSearch(
    private val publication: Publication,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val locale =
        publication.metadata.languages.firstOrNull()?.let(Locale::forLanguageTag)
            ?: Locale.getDefault()

    /**
     * Looks for [words], which mustn't be blank, from the book's start to its end, stopping once it
     * has found [most]. A chapter that can't be read stops it with a [ReadException].
     */
    fun find(words: String, most: Int = MOST_FOUND): Flow<Searched<Found>> = flow {
        val chapters = publication.readingOrder.size
        var left = most
        for (chapter in 0 until chapters) {
            // One more than are wanted says whether there are more.
            val found = findIn(chapter, words, left + 1)
            if (found.size > left) {
                // It got as far as the last find it lists, or the chapter's start if that's none.
                val listed = found.take(left)
                val through = listed.lastOrNull()?.locator?.locations?.progression ?: 0.0
                emit(Searched(listed, (chapter + through.toFloat()) / chapters, full = true))
                return@flow
            }
            emit(Searched(found, (chapter + 1f) / chapters))
            left -= found.size
        }
    }
        .flowOn(io)

    private suspend fun findIn(chapter: Int, words: String, most: Int): List<Found> {
        val link = publication.readingOrder[chapter]
        val mediaType = link.mediaType?.takeIf { it.isHtml } ?: return emptyList()
        val text = publication.textOf(link) ?: return emptyList()
        return rangesOf(words, text.text, locale, most).map { range ->
            Found(
                chapter = chapter,
                at = range.first,
                // As Readium would make it from the link, but without looking the link up again
                // in the whole book for each chapter.
                locator =
                    Locator(
                        href = link.url(),
                        mediaType = mediaType,
                        title = link.title,
                        locations =
                            Locator.Locations(
                                progression = range.first.toDouble() / text.text.length
                            ),
                        text = text.quoteOf(range),
                    ),
                snippet = snippetOf(text.text, range),
            )
        }
    }

    companion object {
        /**
         * The most finds a search lists: a word as common as "the" is everywhere, and so many finds
         * would be no use, and fill the memory.
         */
        const val MOST_FOUND = 1_000
    }
}

/**
 * The words at [range] in [text] amid the text around them, for a list of finds: from the start of
 * their sentence, if it starts close enough, and to its end, if that comes soon enough; or else
 * from and to a whole word, with "…". Text without spaces between its words, as Japanese, is cut
 * where it has to be.
 */
internal fun snippetOf(text: String, range: IntRange): Snippet {
    val from = (range.first - SNIPPET_BEFORE).coerceAtLeast(0)
    val lead = text.substring(from, range.first)
    val sentenceStart = SENTENCE_END.findAll(lead).lastOrNull()
    val before =
        when {
            sentenceStart != null -> lead.substring(sentenceStart.range.last + 1)
            from == 0 -> lead
            text[from - 1].isWhitespace() -> ELLIPSIS + lead
            else -> ELLIPSIS + lead.substringAfter(' ', lead)
        }
    val end = range.last + 1
    val to = (end + SNIPPET_AFTER).coerceAtMost(text.length)
    val tail = text.substring(end, to)
    val sentenceEnd = SENTENCE_END.find(tail)
    val after =
        when {
            sentenceEnd != null -> tail.substring(0, sentenceEnd.range.last + 1)
            to == text.length -> tail
            text[to].isWhitespace() -> tail + ELLIPSIS
            else -> tail.substringBeforeLast(' ', tail) + ELLIPSIS
        }
    return Snippet(before.trimStart(), text.substring(range), after.trimEnd())
}

/** How far back before found words a list of finds looks for the start of their sentence. */
private const val SNIPPET_BEFORE = 70

/** How far on after found words a list of finds looks for the end of their sentence. */
private const val SNIPPET_AFTER = 160

private const val ELLIPSIS = "…"

/**
 * Where a sentence ends: a full stop, a question or an exclamation, maybe in closing quotes, and a
 * space; or, in Chinese and Japanese, their own full stops, which need no space.
 */
private val SENTENCE_END = Regex("""[.!?][”’"')\]]*\s|[。！？][」』”’）)]*""")

/**
 * What [read] finds in the text of the page [locator] is on, with where the elements [ids] name
 * start in it, the text read from the book and gone through off the main thread; null if the page
 * has none, or isn't a page of HTML, as a picture isn't, or can't be read.
 */
internal suspend fun <T> Publication.withTextAt(
    locator: Locator,
    ids: Set<String> = emptySet(),
    read: (ChapterText) -> T,
): T? {
    val link = linkWithHref(locator.href.removeFragment()) ?: return null
    // A picture's bytes aren't a page to read words from.
    if (link.mediaType?.isHtml != true) return null
    return withContext(Dispatchers.IO) {
        try {
            textOf(link, ids)?.let(read)
        } catch (_: ReadException) {
            null
        }
    }
}

/**
 * The text of the chapter at [link], a page of HTML, with where the elements [ids] name start in
 * it, or null if it has none, decoded as the page says it's encoded. Throws a [ReadException] if
 * the chapter can't be read.
 */
internal suspend fun Publication.textOf(link: Link, ids: Set<String> = emptySet()): ChapterText? {
    val resource =
        get(link) ?: throw ReadException(ReadError.Decoding("${link.href} isn't in the book"))
    val bytes = resource.use { it.read().getOrElse { error -> throw ReadException(error) } }
    val body = Jsoup.parse(ByteArrayInputStream(bytes), null, "").body()
    return ChapterText.of(body, ids).takeIf { it.text.isNotEmpty() }
}
