package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.speech.KnownSentences
import io.github.frankgrobbelaar.kendai.speech.Speech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Skips sentences on or back for a reader whose book knows its sentences, as a PDF's or a guide's
 * does. After a jump made while the voice is paused, which it reads from once it plays
 * ([Speech.waitingJump]), the book finds the sentence skipped to, which the reader marks and
 * follows, and the voice reads from there instead: sent where the reader jumped, to skip from
 * there, Readium's speech reader would start a sentence twice if Play came while it still found it.
 * Skips made while one is found are made from there, as are those made since the jump from the
 * notification, the lock screen or a headset, which the voice keeps for it.
 */
internal class SentenceSkips<S : Any>(
    private val scope: CoroutineScope,
    /** The book's voice, while it's read aloud. */
    private val speech: () -> Speech?,
    /** The book read aloud. */
    private val book: () -> KnownSentences<S>?,
    /** Marks a sentence skipped to, and follows it. */
    private val skippedTo: (S) -> Unit,
) {
    /** Sentences skipped on, or back for less than none, not found yet. */
    private var toFind = 0

    /** The sentences skipped to being found, while they are. */
    private var finding: Job? = null

    /** Skips [sentences] on, or back for less than none. */
    fun skip(sentences: Int) {
        val speech = speech() ?: return
        val jump = speech.waitingJump
        val book = book()
        if (jump == null || book == null) {
            if (sentences < 0) speech.previous() else speech.next()
            return
        }
        toFind += sentences
        if (finding?.isActive == true) return
        finding = scope.launch {
            var at = book.sentenceOn(jump)
            toFind += speech.takeSkipsAfterJump()
            while (at != null && toFind != 0) {
                val by = toFind
                toFind = 0
                at = book.sentenceFrom(at, by)
                // Unless reading aloud stopped meanwhile, as from the notification.
                if (speech() !== speech) return@launch
                toFind += speech.takeSkipsAfterJump()
                skippedTo(at)
                speech.readOn(book.readFrom(at))
            }
            toFind = 0
        }
    }

    /** The reader jumped: sentences skipped before it aren't found any more. */
    fun forget() {
        finding?.cancel()
        toFind = 0
    }
}
