@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

/**
 * Splits text into the sentences read aloud: Readium's, but for those it ends after a title, as at
 * "Mr." in "Mr. Holmes", which go on into the next. It's one splitter for every place that says
 * what a sentence is, so a book, a PDF and a guide agree.
 */
internal fun sentencesIn(language: Language?): TextTokenizer {
    val readium = DefaultTextContentTokenizer(TextUnit.Sentence, language)
    return object : TextTokenizer {
        override fun tokenize(data: String): List<IntRange> {
            val sentences = mutableListOf<IntRange>()
            for (range in readium.tokenize(data)) {
                val before = sentences.lastOrNull()
                if (before != null && endsInAbbreviation(data.substring(before))) {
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
 * Whether [sentence] ends with a capitalised abbreviation that's followed by a name, as "Mr." is.
 */
private fun endsInAbbreviation(sentence: String): Boolean {
    val words = sentence.trimEnd()
    if (!words.endsWith('.')) return false
    val last = words.dropLast(1).takeLastWhile { it.isLetter() }
    return last.firstOrNull()?.isUpperCase() == true && last.lowercase() in TITLES
}

private val TITLES = setOf("mr", "mrs", "ms", "mx", "dr", "prof", "capt", "sgt", "rev")
