package io.github.frankgrobbelaar.kendai.books

import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import android.icu.text.SearchIterator
import android.icu.text.StringSearch
import java.text.StringCharacterIterator
import java.util.Locale

/**
 * Where [words] are in [text], the first [most] of them, whatever their case or accents, as
 * [locale]'s language compares letters: ICU's collator at its first strength, as Readium's own
 * search finds them. It stops looking once it has found [most], however long the text.
 */
internal fun rangesOf(words: String, text: String, locale: Locale, most: Int): List<IntRange> {
    // ICU won't look for nothing, nor in nothing.
    if (words.isEmpty() || text.isEmpty()) return emptyList()
    val collator = Collator.getInstance(locale) as RuleBasedCollator
    collator.strength = Collator.PRIMARY
    val search = StringSearch(words, StringCharacterIterator(text), collator)
    val ranges = mutableListOf<IntRange>()
    var start = search.first()
    while (start != SearchIterator.DONE && ranges.size < most) {
        ranges += start until start + search.matchLength
        start = search.next()
    }
    return ranges
}
