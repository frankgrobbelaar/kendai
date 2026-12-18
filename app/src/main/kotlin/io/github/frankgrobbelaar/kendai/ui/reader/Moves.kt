package io.github.frankgrobbelaar.kendai.ui.reader

import android.os.SystemClock
import kotlin.math.abs

/** What a reader saying where it is means. */
enum class Move {
    /** Where the book is laid out, as it opens or as kendai's screen is made anew: not a move. */
    LaidOut,

    /** On the page, or line, the reader was on. */
    Stayed,

    /** On another page, or line: the reader read on, or went elsewhere. */
    Moved,
}

/**
 * Tells a reader's moves from where its book is laid out, as it says where it is, at a place [T].
 * Where the book opens is only where it's laid out; so is where it comes out as kendai's screen is
 * made anew, as when the phone turns ([turns] counts the times), at another size, where a page can
 * start elsewhere in the text. Readium can say where the book was and lay it out after, so a page
 * either side of where it was laid out, said within moments ([now]), is the layout's too, once.
 */
class Moves<T : Any>(
    private val turns: () -> Int = { 0 },
    private val now: () -> Long = SystemClock::uptimeMillis,
) {
    private var turnsSeen = turns()

    /** The page, or line, the reader was last on, once said. */
    private var last: Int? = null

    /** Until when a page either side of where the book was laid out is the layout's, in ms. */
    private var settlingUntil = Long.MIN_VALUE

    /** Where the book was laid out, while the reader is still there. */
    @Volatile private var laidOutAt: T? = null

    /** What the reader being at [place], on [page] or line, means. */
    fun on(page: Int, place: T): Move {
        val before = last
        last = page
        val turnsNow = turns()
        val turned = turnsNow != turnsSeen
        turnsSeen = turnsNow
        val move =
            when {
                before == null || turned -> {
                    settlingUntil = now() + LAYING_OUT_MILLIS
                    Move.LaidOut
                }
                page == before -> Move.Stayed
                abs(page - before) == 1 && now() < settlingUntil -> {
                    settlingUntil = Long.MIN_VALUE
                    Move.LaidOut
                }
                else -> {
                    settlingUntil = Long.MIN_VALUE
                    Move.Moved
                }
            }
        // Anywhere else on the page is the reader's doing, as a screen further down is.
        laidOutAt = if (move == Move.LaidOut || place == laidOutAt) place else null
        return move
    }

    /**
     * Whether [place] is only where the book was laid out, the reader still there: not where they
     * read on to.
     */
    fun laidOut(place: T): Boolean = place == laidOutAt

    /**
     * Kendai came back into the front, where the book wasn't laid out anew: any other page is a
     * move.
     */
    fun cameBack() {
        settlingUntil = Long.MIN_VALUE
    }

    /**
     * The reader jumped elsewhere in the book, as to a bookmark or to where another device got
     * further: where it is next is theirs, however soon after the book was laid out.
     */
    fun jumped() {
        settlingUntil = Long.MIN_VALUE
        laidOutAt = null
    }

    private companion object {
        /** How long laying a book out can take, as a long chapter can in e-ink. */
        const val LAYING_OUT_MILLIS = 3_000L
    }
}
