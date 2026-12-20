package io.github.frankgrobbelaar.kendai.speech

import org.readium.r2.shared.publication.Locator

/**
 * A book read aloud whose sentences kendai knows, as a PDF's and a guide's are, made from their own
 * text; [S] says where one is.
 */
internal interface KnownSentences<S : Any> {
    /** Where the speech reader starts to read [sentence]. */
    fun readFrom(sentence: S): Locator

    /** Where [sentence], one the speech reader reads or is sent to, is; null if it's not one. */
    suspend fun sentenceOn(sentence: Locator): S?

    /** The sentence [by] sentences on from [sentence], or back for less than none. */
    suspend fun sentenceFrom(sentence: S, by: Int): S
}
