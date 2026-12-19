package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.library.memberKey
import io.github.frankgrobbelaar.kendai.library.momentAfter

/**
 * Which of two versions of something is newer: the one changed later, then, for two changed at
 * once, the one from the device whose id comes later, then the one that says more, by what it
 * holds. Every device picks the same, whatever order it meets them in.
 */
private val NEWEST: Comparator<Stamped> =
    compareBy<Stamped>({ it.at }, { it.device }).thenBy { it.toString() }

/** The newest of these, or null if there are none. */
internal fun <T : Stamped> List<T>.newest(): T? = maxWithOrNull(NEWEST)

/** The newest of each of these with the same [key], in order of their keys. */
private fun <T : Stamped> List<T>.newestOfEach(key: (T) -> String): List<T> =
    groupBy(key).values.map { it.maxWith(NEWEST) }.sortedBy(key)

/**
 * What [files] say of one [book] together: the newest of each thing they hold, and nothing from
 * before its reading data was last cleared, as clearing it took that away everywhere. The same
 * files make the same file, in whatever order.
 */
internal fun mergedBook(book: String, files: List<BookFile>): BookFile {
    val cleared = files.mapNotNull { it.cleared }.newest()
    val since = cleared?.at ?: Long.MIN_VALUE
    return BookFile(
        version = SYNC_VERSION,
        book = book,
        places = files.flatMap { it.places }.newestOfEach { it.device }.filter { it.at >= since },
        bookmarks =
            withoutTwins(
                files.flatMap { it.bookmarks }.newestOfEach { it.id }.filter { it.at >= since }
            ),
        highlights =
            files.flatMap { it.highlights }.newestOfEach { it.id }.filter { it.at >= since },
        status = files.mapNotNull { it.status }.newest()?.takeIf { it.at >= since },
        favourite = files.mapNotNull { it.favourite }.newest(),
        hidden = files.mapNotNull { it.hidden }.newest(),
        edits = files.mapNotNull { it.edits }.newest(),
        cleared = cleared,
    )
}

/**
 * [bookmarks] with one at each place: the same place bookmarked on two devices before they synced
 * keeps the bookmark made first, the other taken away a moment after it last changed, so that's
 * newer wherever the two meet, and every device does the same. One that doesn't say its place, as
 * none kendai makes does, is left as it is.
 */
internal fun withoutTwins(bookmarks: List<SyncedBookmark>): List<SyncedBookmark> {
    val twins =
        bookmarks
            .filter { !it.removed && it.locator.isNotEmpty() }
            .groupBy { it.locator }
            .values
            .flatMap { same -> same.sortedWith(compareBy({ it.madeAt }, { it.id })).drop(1) }
            .mapTo(HashSet()) { it.id }
    return bookmarks.map {
        if (it.id in twins) SyncedBookmark(it.id, momentAfter(it.at), it.device, removed = true)
        else it
    }
}

/**
 * What [files] say of the groups together: the newest of each group and of each book in one, but
 * none of a group's books from before it was deleted, as deleting it took them away everywhere.
 */
internal fun mergedGroups(files: List<GroupsFile>): GroupsFile {
    val groups = files.flatMap { it.groups }.newestOfEach { it.id }
    val deleted = groups.filter { it.removed }.associate { it.id to it.at }
    val members =
        files
            .flatMap { it.members }
            .newestOfEach { memberKey(it.group, it.book) }
            .filter { it.at >= (deleted[it.group] ?: Long.MIN_VALUE) }
    return GroupsFile(version = SYNC_VERSION, groups = withoutLoops(groups), members = members)
}

/** What [files] say of the devices together: the newest of what each said of itself. */
internal fun mergedDevices(files: List<DevicesFile>): DevicesFile =
    DevicesFile(
        version = SYNC_VERSION,
        devices = files.flatMap { it.devices }.newestOfEach { it.device },
    )

/**
 * [groups] with none inside itself, however deep, as two devices that each moved one group into the
 * other leave them. In each loop, the group moved last goes to the top instead, a moment after it
 * was moved, so that's newer than its move wherever the two meet, and every device does the same.
 */
internal fun withoutLoops(groups: List<SyncedGroup>): List<SyncedGroup> {
    val byId = groups.associateBy { it.id }.toMutableMap()
    var loop = loopIn(byId)
    while (loop != null) {
        val last = loop.maxWith(NEWEST)
        byId[last.id] = last.copy(parent = null, at = momentAfter(last.at))
        loop = loopIn(byId)
    }
    return groups.map { byId.getValue(it.id) }
}

/** Groups each inside the next, the last inside the first, if [groups] have any. */
private fun loopIn(groups: Map<String, SyncedGroup>): List<SyncedGroup>? {
    // Those known to lead up to the top, or to a group that isn't there.
    val open = mutableSetOf<String>()
    for (start in groups.keys.sorted()) {
        val path = LinkedHashSet<String>()
        var id: String? = start
        while (id != null && id !in open) {
            val group = groups[id]?.takeUnless { it.removed } ?: break
            if (!path.add(id)) return path.dropWhile { it != id }.map(groups::getValue)
            id = group.parent
        }
        open += path
    }
    return null
}
