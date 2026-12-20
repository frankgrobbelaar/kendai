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
     * Brings when books were read or marked, by this device's clock, at or after [now] back before
     * it, as only a clock put back since makes those: a book read or marked [now] comes first then,
     * as it should, rather than after those read while the clock was ahead. They're moved together,
     * keeping their order, to start just after the last seen before them, so a book read on another
     * device since, which sync brings, comes after them, and to end before [now]: the time between
     * them is kept, unless they'd run past [now] from there, when it's shortened to fit, as much as
     * it must be.
     */
    protected suspend fun seenBefore(now: Long) {
        val first = firstSeenFrom(now) ?: return
        val span = checkNotNull(lastSeen()) - first
        val start = lastSeenBefore(now)?.let { minOf(it + 1, now - 1) } ?: (now - 1 - span)
        val room = now - 1 - start
        // As far apart as they were, if they fit, or else closer together.
        val (times, per) = if (span <= room) 1L to 1L else room to span
        placesSeenBefore(now, first, start, times, per)
        devicePlacesSeenBefore(now, first, start, times, per)
        statusesSeenBefore(now, first, start, times, per)
    }

    @Query("SELECT MIN(seenAt) FROM $SEEN WHERE seenAt >= :now")
    protected abstract suspend fun firstSeenFrom(now: Long): Long?

    @Query("SELECT MAX(seenAt) FROM $SEEN") protected abstract suspend fun lastSeen(): Long?

    @Query("SELECT MAX(seenAt) FROM $SEEN WHERE seenAt < :now")
    protected abstract suspend fun lastSeenBefore(now: Long): Long?

    @Query("UPDATE places SET seenAt = $MOVED WHERE seenAt >= :from")
    protected abstract suspend fun placesSeenBefore(
        from: Long,
        first: Long,
        start: Long,
        times: Long,
        per: Long,
    )

    @Query("UPDATE device_places SET seenAt = $MOVED WHERE seenAt >= :from")
    protected abstract suspend fun devicePlacesSeenBefore(
        from: Long,
        first: Long,
        start: Long,
        times: Long,
        per: Long,
    )

    @Query("UPDATE statuses SET seenAt = $MOVED WHERE seenAt >= :from")
    protected abstract suspend fun statusesSeenBefore(
        from: Long,
        first: Long,
        start: Long,
        times: Long,
        per: Long,
    )
}

/**
 * When a book was seen, moved from after the [first] seen at or after a time to after [start], the
 * time since the first [times] what it was [per] that: cast back, as SQLite makes a product too big
 * for an integer a real number.
 */
private const val MOVED = ":start + CAST((seenAt - :first) * :times / :per AS INTEGER)"

/** When each place, other device's place and mark was seen by this device. */
private const val SEEN =
    "(SELECT seenAt FROM places UNION ALL SELECT seenAt FROM device_places " +
        "UNION ALL SELECT seenAt FROM statuses)"
