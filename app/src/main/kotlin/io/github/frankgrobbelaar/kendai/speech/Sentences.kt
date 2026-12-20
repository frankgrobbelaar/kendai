@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

/**
 * Splits text into the sentences read aloud: Readium's, but for those it ends after a title or an
 * initial, which go on into the next, as at "Mr." in "Mr. Holmes", "M." in "M. Poirot", "Sr." in
 * "Sr. Silva" or "J." in "J. R. R. Tolkien". It's one splitter for every place that says what a
 * sentence is, so a book, a PDF and a guide agree.
 *
 * Other abbreviations end a sentence only where Readium's splitter ends one, before a capital, as
 * "etc." mostly does there; before a small letter, it reads on.
 */
internal fun sentencesIn(language: Language?): TextTokenizer {
    val readium = DefaultTextContentTokenizer(TextUnit.Sentence, language)
    return object : TextTokenizer {
        override fun tokenize(data: String): List<IntRange> {
            val sentences = mutableListOf<IntRange>()
            for (range in readium.tokenize(data)) {
                val before = sentences.lastOrNull()
                if (before != null && endsBeforeName(data.substring(before))) {
                    sentences[sentences.lastIndex] = before.first..range.last
                } else {
                    sentences += range
                }
            }
            return sentences
        }
    }
}

/**
 * Whether [sentence] ends with what comes before a name: a capitalised title, as "Mr." or "Mme."
 * is, in English or another language a book is often in ([TITLES]), or an initial, a capital on its
 * own, as "J." is, but not the last letter of one written with stops, as "U.S." is.
 */
private fun endsBeforeName(sentence: String): Boolean {
    val words = sentence.trimEnd()
    if (!words.endsWith('.')) return false
    val last = words.dropLast(1).takeLastWhile { it.isLetter() }
    if (last.firstOrNull()?.isUpperCase() != true) return false
    val before = words.getOrNull(words.length - last.length - 2)
    val initial = last.length == 1 && (before == null || before.isWhitespace())
    return initial || last.lowercase() in TITLES
}

/**
 * Titles written before a name, as abbreviations ending in a stop: English's, then French's,
 * German's, Spanish's, Portuguese's, Italian's and Dutch's. A title that's also a word a sentence
 * can end on, as French "Me" is, isn't one, nor is "Jr.", which comes after a name.
 */
private val TITLES =
    ("mr mrs ms mx messrs dr prof rev fr br sr st mt ft capt sgt lt col gen adm cmdr gov sen " +
            "rep hon pres mme mmes mlle mlles mm mgr pr hr hrn frl sra srta sres dra dña profa " +
            "sig sigg dott ing avv dhr mevr drs ir")
        .split(' ')
        .toSet()
