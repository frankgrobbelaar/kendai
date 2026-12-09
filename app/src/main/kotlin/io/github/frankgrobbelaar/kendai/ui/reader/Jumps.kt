package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList

/**
 * A jump the reader made: from [from], on page [fromPage], to the page it [landedOn] once it got
 * there.
 */
@Immutable data class Jump<out P>(val from: P, val fromPage: Int, val landedOn: Int? = null)

/**
 * The reader's jumps that Back can undo, the latest last: to a line of the contents, a link, a
 * bookmark or anywhere along the page bar. Reading on a few pages from where the latest one landed
 * forgets them all, as the reader has moved on, and a jump that lands on the page it started from
 * is forgotten too. While a jump or a Back is on its way, the pages it passes don't count as
 * reading on.
 */
@Immutable
data class Jumps<P>(
    /** The jumps made, the latest last. */
    val made: PersistentList<Jump<P>> = persistentListOf(),
    /** How many jumps and Backs are on their way. */
    private val underWay: Int = 0,
) {
    /** Where Back goes, if anywhere. */
    val latest: Jump<P>?
        get() = made.lastOrNull()

    /**
     * A jump from [from], on page [fromPage], is on its way. One made while the latest is still on
     * its way goes back to where that one started.
     */
    fun jumping(from: P, fromPage: Int): Jumps<P> {
        if (underWay > 0 && made.isNotEmpty() && latest?.landedOn == null) {
            return copy(underWay = underWay + 1)
        }
        val more = made.adding(Jump(from, fromPage))
        return Jumps(if (more.size > MOST_JUMPS) more.removingAt(0) else more, underWay + 1)
    }

    /** Back goes to where the latest jump started, and forgets it, if there's one. */
    fun back(): Jumps<P> =
        if (made.isEmpty()) this else Jumps(made.removingAt(made.lastIndex), underWay + 1)

    /**
     * A jump or a Back got to [page]. Once nothing else is on its way, the latest jump landed
     * there, unless it had already; or, if that's the page it started from, it didn't go anywhere,
     * and there's nothing to go back to.
     */
    fun arrived(page: Int): Jumps<P> {
        val left = (underWay - 1).coerceAtLeast(0)
        val jump = latest
        if (left > 0 || jump == null || jump.landedOn != null) return copy(underWay = left)
        val last = made.lastIndex
        return Jumps(
            if (page == jump.fromPage) made.removingAt(last)
            else made.replacingAt(last, jump.copy(landedOn = page)),
            underWay = 0,
        )
    }

    /** The reader is on [page]: far enough from where the latest jump landed, they've read on. */
    fun movedTo(page: Int): Jumps<P> {
        val landed = latest?.landedOn ?: return this
        if (underWay > 0 || abs(page - landed) <= READ_ON_PAGES) return this
        return Jumps()
    }

    private companion object {
        const val MOST_JUMPS = 20

        /** How many pages from where a jump landed the reader can go and still go back. */
        const val READ_ON_PAGES = 5
    }
}

/**
 * [jumps] as lines to keep while Android stops kendai in the background, each saying where its jump
 * started with [write]. A jump still on its way isn't kept: kendai opens where it was going.
 */
fun <P> keptJumps(jumps: Jumps<P>, write: (P) -> String): ArrayList<String> =
    jumps.made.mapNotNullTo(ArrayList()) { jump ->
        jump.landedOn?.let { landedOn ->
            listOf(jump.fromPage.toString(), landedOn.toString(), write(jump.from))
                .joinToString(KEPT_SEPARATOR)
        }
    }

/**
 * The jumps kept as [kept] lines, reading where each started with [read]; a line that can't be read
 * is left out.
 */
fun <P : Any> jumpsKept(kept: List<String>?, read: (String) -> P?): Jumps<P> {
    val made =
        kept.orEmpty().mapNotNull { line ->
            val parts = line.split(KEPT_SEPARATOR, limit = 3)
            val fromPage = parts.getOrNull(0)?.toIntOrNull()
            val landedOn = parts.getOrNull(1)?.toIntOrNull()
            val from = parts.getOrNull(2)?.let(read)
            if (fromPage == null || landedOn == null || from == null) null
            else Jump(from, fromPage, landedOn)
        }
    return Jumps(made.toPersistentList())
}

/** Between the parts of a kept jump; where it started goes last, so it may hold anything. */
private const val KEPT_SEPARATOR = "\n"
