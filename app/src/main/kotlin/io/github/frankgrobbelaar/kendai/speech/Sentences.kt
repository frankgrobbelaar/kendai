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
 * "Sr. Silva" or "J." in "J. R. R. Tolkien"; unless the next starts with a word sentences in the
 * [language] often start with ([OPENERS]), as in "Press A. Then press B." or "He lived on Baker St.
 * It rained.", or there's no next, at the end of the paragraph. After a title, such a word starts a
 * name if another capitalised word follows it, as in "Dr. He Jiankui" or "Mr. And Mrs. Smith". A
 * text without a language, as a PDF or a guide is, is in the phone's, which it's read aloud in
 * ([readingLanguage]). It's one splitter for every place that says what a sentence is, so a book, a
 * PDF and a guide agree.
 *
 * Other abbreviations end a sentence only where Readium's splitter ends one, before a capital, as
 * "etc." mostly does there; before a small letter, it reads on.
 */
internal fun sentencesIn(language: Language?): TextTokenizer {
    val readium = DefaultTextContentTokenizer(TextUnit.Sentence, language)
    val openers = OPENERS[readingLanguage(language).language] ?: OPENERS.getValue("en")
    return object : TextTokenizer {
        override fun tokenize(data: String): List<IntRange> {
            val sentences = mutableListOf<IntRange>()
            for (range in readium.tokenize(data)) {
                val name = sentences.lastOrNull()?.let { nameBefore(data.substring(it)) }
                if (name != null && !opens(data, range, openers, afterTitle = name.length > 1)) {
                    sentences[sentences.lastIndex] = sentences.last().first..range.last
                } else {
                    sentences += range
                }
            }
            return sentences
        }
    }
}

/**
 * What [sentence] ends with that comes before a name, without its stop: a capitalised title, as
 * "Mr." or "Mme." is, in English or another language a book is often in ([TITLES]), or an initial,
 * a capital on its own, as "J." is, but not the last letter of one written with stops, as "U.S."
 * is. Null if it ends with neither.
 */
private fun nameBefore(sentence: String): String? {
    val words = sentence.trimEnd()
    if (!words.endsWith('.')) return null
    val last = words.dropLast(1).takeLastWhile { it.isLetter() }
    if (last.firstOrNull()?.isUpperCase() != true) return null
    val before = words.getOrNull(words.length - last.length - 2)
    val initial = last.length == 1 && (before == null || before.isWhitespace())
    return last.takeIf { initial || it.lowercase() in TITLES }
}

/**
 * Whether the sentence at [range] in [text] starts with one of [openers], capitalised, as "Then" or
 * "It" do, and not with an initial, as "I." is; nor, [afterTitle], with a name's first word, which
 * another capitalised word follows, as "He" in "He Jiankui" is.
 */
private fun opens(
    text: String,
    range: IntRange,
    openers: Set<String>,
    afterTitle: Boolean,
): Boolean {
    val start = range.firstOrNull { text[it].isLetterOrDigit() } ?: return false
    val sentence = text.substring(start, range.last + 1)
    val word = sentence.takeWhile { it.isLetter() }
    val after = sentence.substring(word.length)
    val named =
        afterTitle &&
            after.firstOrNull()?.isWhitespace() == true &&
            after.trimStart().firstOrNull()?.isUpperCase() == true
    return word.firstOrNull()?.isUpperCase() == true &&
        after.firstOrNull() != '.' &&
        word.lowercase() in openers &&
        !named
}

/**
 * Words sentences often start with, by language: a title or an initial before one ends its
 * sentence. None is a name, nor a name's particle, as French "Le", Italian "La" or Dutch "De" are.
 */
private val OPENERS: Map<String, Set<String>> =
    mapOf(
            "en" to
                "the a it he she we they i you then there this that these those but and so now " +
                    "when if in on at after as his her our their my its what why how",
            "fr" to
                "il elle ils elles nous vous je on puis ensuite alors mais et ce cette ces un " +
                    "une quand dans",
            "de" to "der die das er sie es wir ihr ich dann aber und ein eine als wenn",
            "es" to
                "el ella ellos ellas nosotros luego después pero los las un una cuando entonces",
            "pt" to "ele ela eles elas nós depois então mas os as um uma quando",
            "it" to "lui lei loro noi poi ma il gli un una quando allora",
            "nl" to "hij zij ze wij we het een dan maar en toen",
        )
        .mapValues { (_, words) -> words.split(' ').toSet() }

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
