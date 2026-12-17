package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.library.memberKey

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
        bookmarks = files.flatMap { it.bookmarks }.newestOfEach { it.id }.filter { it.at >= since },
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
        byId[last.id] = last.copy(parent = null, at = last.at + 1)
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

/**
 * This file with nothing in it changed later than [latest]: what's dated later, as a clock far
 * ahead dates it, or a file made to win forever, is taken as changed then, so it can't stay newest
 * for long, and nothing made after it on this device is lost to it.
 */
internal fun BookFile.notAfter(latest: Long): BookFile =
    copy(
        places = places.map { it.notAfter(latest) { at -> copy(at = at) } },
        bookmarks = bookmarks.map { it.notAfter(latest) { at -> copy(at = at) } },
        highlights = highlights.map { it.notAfter(latest) { at -> copy(at = at) } },
        status = status?.notAfter(latest) { at -> copy(at = at) },
        favourite = favourite?.notAfter(latest) { at -> copy(at = at) },
        hidden = hidden?.notAfter(latest) { at -> copy(at = at) },
        edits = edits?.notAfter(latest) { at -> copy(at = at) },
        cleared = cleared?.notAfter(latest) { at -> copy(at = at) },
    )

/** This file with nothing in it changed later than [latest], as [BookFile.notAfter] has it. */
internal fun GroupsFile.notAfter(latest: Long): GroupsFile =
    copy(
        groups = groups.map { it.notAfter(latest) { at -> copy(at = at) } },
        members = members.map { it.notAfter(latest) { at -> copy(at = at) } },
    )

/** This, or if it changed later than [latest], what [changedAt] makes of it changed then. */
private inline fun <T : Stamped> T.notAfter(latest: Long, changedAt: T.(Long) -> T): T =
    if (at > latest) changedAt(latest) else this
