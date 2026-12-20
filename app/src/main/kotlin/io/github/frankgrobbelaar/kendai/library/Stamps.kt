package io.github.frankgrobbelaar.kendai.library

import androidx.room.Query

/**
 * The stamp of a change made [now], by this device's clock, that comes after the stamps [replaced]
 * of what it replaces, those there are. Sync keeps the latest change, so this one has to be later
 * than they are: a moment later, if this device's clock is behind them, as one set back leaves it,
 * or another device's that runs ahead.
 */
internal fun stampAfter(now: Long, vararg replaced: Long?): Long =
    replaced.fold(now) { stamp, before ->
        if (before == null) stamp else maxOf(stamp, momentAfter(before))
    }

/**
 * The moment after [at]: at the very last a [Long] holds, that moment itself, as there's none after
 * it, rather than the very first.
 */
internal fun momentAfter(at: Long): Long = if (at == Long.MAX_VALUE) at else at + 1

/** When the thing with [id], a book by its fingerprint or a group, last changed: [at] then. */
data class LastChange(val id: String, val at: Long)

/**
 * What a DAO asks to stamp a change after what it replaces ([stampAfter]): when something was taken
 * away, as a thing made again replaces its removal, and when a book's reading data was cleared, as
 * anything new in a book has to come after that, or sync would take it away again.
 */
abstract class StampsDao {
    /** When the [kind] of thing with [key] was taken away, if it was. */
    @Query("SELECT at FROM removals WHERE kind = :kind AND `key` = :key")
    protected abstract suspend fun removedAt(kind: Removed, key: String): Long?

    /** When the reading data of the book with [fingerprint] was cleared, if it was. */
    protected suspend fun clearedAt(fingerprint: String): Long? =
        removedAt(Removed.ReadingData, fingerprint)
}

/**
 * What a DAO that keeps when books were read or marked asks besides: to keep them in the order this
 * device saw them in, whatever its clock said ([seenBefore]).
 */
abstract class SeenStampsDao : StampsDao() {
    /**
     * Brings when books were read or marked, by this device's clock, that comes after [now] back to
     * just before it, as only a clock put back since makes those: a book read or marked [now] comes
     * first then, as it should, rather than after those read while the clock was ahead.
     */
    protected suspend fun seenBefore(now: Long) {
        val before = now - 1
        placesSeenBefore(before)
        devicePlacesSeenBefore(before)
        statusesSeenBefore(before)
    }

    @Query("UPDATE places SET seenAt = :at WHERE seenAt > :at")
    protected abstract suspend fun placesSeenBefore(at: Long)

    @Query("UPDATE device_places SET seenAt = :at WHERE seenAt > :at")
    protected abstract suspend fun devicePlacesSeenBefore(at: Long)

    @Query("UPDATE statuses SET seenAt = :at WHERE seenAt > :at")
    protected abstract suspend fun statusesSeenBefore(at: Long)
}
