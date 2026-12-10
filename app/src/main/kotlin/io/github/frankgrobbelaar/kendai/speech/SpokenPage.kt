package io.github.frankgrobbelaar.kendai.speech

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A PDF page's text as it's read aloud: its [paragraphs]' sentences one after another, each on a
 * line of its own, as Readium's speech reader reads them, a sentence at a time.
 */
internal class SpokenPage(paragraphs: List<List<String>>) {
    /** The page's sentences, in reading order. */
    val sentences: List<String> = paragraphs.flatten()

    val text: String = sentences.joinToString("\n")

    /** Where each sentence starts in the [text]. */
    private val starts = IntArray(sentences.size)

    /** The first sentence of each sentence's paragraph. */
    private val paragraphStarts = IntArray(sentences.size)

    init {
        var sentence = 0
        var at = 0
        for (paragraph in paragraphs) {
            val first = sentence
            for (words in paragraph) {
                starts[sentence] = at
                paragraphStarts[sentence] = first
                at += words.length + 1
                sentence++
            }
        }
    }

    /** Where [sentence], counting from 0, is in the [text]. */
    fun rangeOfSentence(sentence: Int): IntRange =
        starts[sentence] until starts[sentence] + sentences[sentence].length

    /**
     * Where [highlight], a sentence read aloud, is in the [text]: in the [sentence] its locator
     * names, counting from 0, after what the locator says comes [before] it there, as the speech
     * reader can split what kendai takes for one sentence in two; or where it first comes on the
     * page, if not. Null if it isn't on the page.
     */
    fun rangeOf(sentence: Int?, before: String, highlight: String): IntRange? {
        if (highlight.isEmpty()) return null
        val start =
            sentence?.let { inSentence(it, before, highlight) }
                ?: text.indexOf(highlight).takeIf { it >= 0 }
        return start?.let { it until it + highlight.length }
    }

    /** The sentence that [index] of the [text] is in, counting from 0. */
    fun sentenceAt(index: Int): Int {
        val found = starts.binarySearch(index)
        return (if (found >= 0) found else -found - 2).coerceIn(0, sentences.lastIndex)
    }

    /** The first sentence of the paragraph that [index] of the [text] is in. */
    fun paragraphStartAt(index: Int): Int = paragraphStarts[sentenceAt(index)]

    private fun inSentence(sentence: Int, before: String, highlight: String): Int? {
        val words = sentences.getOrNull(sentence) ?: return null
        val at =
            words.indexOf(before + highlight).takeIf { it >= 0 }?.plus(before.length)
                ?: words.indexOf(highlight).takeIf { it >= 0 }
        return at?.plus(starts[sentence])
    }
}

/**
 * Where on a PDF page a sentence read aloud is drawn: the part of [page], the letters of the page's
 * text as PDFium reads it, that holds the letters of [sentence], a range of [spoken], the letters
 * of the page's text as it's read aloud. The two are matched by their letters and digits alone, as
 * that's what's alike between them: read aloud, words broken across lines are whole, ligatures are
 * spelled out, running heads and page numbers are left out, and a drop cap is at the start of its
 * paragraph. Search's matching isn't used, as it compares text as it's typed, its spaces and
 * punctuation too, which differ between the two.
 *
 * Where the sentence's letters are on the page more than once, as a short sentence's or a heading
 * that's a running head too can be, it's the place with the most letters alike around it; of places
 * as alike, the one as far through the page as the sentence is through what's read of it. Its
 * punctuation is drawn too, as its quotes and closing full stop are, where the page has the same
 * next to its letters, so the mark runs through its end as a book's does. Null if they aren't on
 * the page, or the sentence has no letters or digits.
 */
internal fun drawnRange(spoken: Letters, sentence: IntRange, page: Letters): IntRange? {
    val from = spoken.firstFrom(sentence.first)
    val to = spoken.lastUpTo(sentence.last)
    if (from < 0 || from > to) return null
    // A drop cap PDFium reads apart from its paragraph is a letter or two elsewhere on the page.
    return (from..min(to, from + MOST_LEFT_OUT)).firstNotNullOfOrNull { start ->
        page.bestPlaceOf(spoken, start..to)?.let { letters ->
            val lead = spoken.source.substring(sentence.first, spoken.startOf(start))
            val tail = spoken.source.substring(spoken.endOf(to), sentence.last + 1)
            val before = lead.commonSuffixWith(page.source.substring(0, letters.first)).length
            val after = tail.commonPrefixWith(page.source.substring(letters.last + 1)).length
            letters.first - before..letters.last + after
        }
    }
}

/**
 * Where words found on a PDF page are in its text as it's read aloud: the part of [spoken], the
 * letters of the page's text as it's read aloud, that holds the letters of [found], a range of
 * [page], the letters of the page's text as PDFium reads it, matched as [drawnRange] matches a
 * sentence the other way. Null if they aren't read aloud, as words in a running head aren't.
 */
internal fun saidRange(page: Letters, found: IntRange, spoken: Letters): IntRange? {
    val from = page.firstFrom(found.first)
    val to = page.lastUpTo(found.last)
    if (from < 0 || from > to) return null
    return spoken.bestPlaceOf(page, from..to)
}

/**
 * A text's letters and digits alone, as [text]: in small letters, without accents, ligatures and
 * other letters made of several spelled out, as Unicode's compatibility decomposition spells them.
 * Each one knows where it is in the [source] text.
 */
internal class Letters(val source: String, val text: String, private val at: IntArray) {
    /** The first letter at or after [index] of the source; -1 if there's none. */
    fun firstFrom(index: Int): Int = at.indexOfFirst { it >= index }

    /** The last letter at or before [index] of the source; -1 if there's none. */
    fun lastUpTo(index: Int): Int = at.indexOfLast { it <= index }

    /** Where in the source the character holding [letter] starts. */
    fun startOf(letter: Int): Int = at[letter]

    /** Where in the source the character holding [letter] ends: just after it. */
    fun endOf(letter: Int): Int = at[letter] + Character.charCount(source.codePointAt(at[letter]))

    /**
     * Where in the source the [wanted] letters of [said] are: of the places they are, the one with
     * the most letters alike around it, and of those, the one as far through the text as they are
     * through what's said. Null if they're nowhere.
     */
    fun bestPlaceOf(said: Letters, wanted: IntRange): IntRange? {
        val key = said.text.substring(wanted)
        val through = wanted.first.toFloat() / said.text.length
        val places =
            generateSequence(text.indexOf(key).takeIf { it >= 0 }) { place ->
                text.indexOf(key, place + 1).takeIf { it >= 0 }
            }
        val best =
            places.maxWithOrNull(
                compareBy<Int> { alike(said, wanted, it) }
                    .thenByDescending { abs(it.toFloat() / text.length - through) }
            ) ?: return null
        val last = at[best + key.length - 1]
        // A letter outside Unicode's first plane is two of the source's characters.
        return at[best]..if (source[last].isHighSurrogate()) last + 1 else last
    }

    /**
     * How many letters next to [place] are as they are next to the [wanted] letters of [said], up
     * to [CONTEXT] on each side.
     */
    private fun alike(said: Letters, wanted: IntRange, place: Int): Int {
        val end = place + wanted.count()
        val before =
            said.text
                .substring(max(0, wanted.first - CONTEXT), wanted.first)
                .commonSuffixWith(text.substring(max(0, place - CONTEXT), place))
        val after =
            said.text
                .substring(wanted.last + 1, min(said.text.length, wanted.last + 1 + CONTEXT))
                .commonPrefixWith(text.substring(end, min(text.length, end + CONTEXT)))
        return before.length + after.length
    }

    companion object {
        fun of(source: String): Letters {
            val letters = StringBuilder(source.length)
            val at = mutableListOf<Int>()
            var index = 0
            while (index < source.length) {
                val size = Character.charCount(source.codePointAt(index))
                for (letter in spelledOut(source.substring(index, index + size))) {
                    letters.append(letter)
                    at += index
                }
                index += size
            }
            return Letters(source, letters.toString(), at.toIntArray())
        }

        /** What [character] says in letters and digits, as [Letters] has them. */
        private fun spelledOut(character: String): String {
            val spelled =
                if (character[0].code < ASCII) character
                else Normalizer.normalize(character, Normalizer.Form.NFKD)
            return buildString {
                spelled
                    .codePoints()
                    .filter { Character.isLetterOrDigit(it) }
                    .forEach { appendCodePoint(Character.toLowerCase(it)) }
            }
        }
    }
}

/** Letters that are only themselves, with nothing to spell out. */
private const val ASCII = 128

/** How many of a sentence's first letters can be read apart from it, as a drop cap can. */
private const val MOST_LEFT_OUT = 2

/** How many letters on each side of a sentence tell its place on the page. */
private const val CONTEXT = 64
