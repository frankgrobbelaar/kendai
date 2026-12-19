package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.alphabetical

/** A group as the library shows it: its name, what's in it, and a few of its covers. */
@Immutable
data class GroupItem(
    val id: String,
    val name: String,
    /** The group it's in, or null at the top. */
    val parent: String? = null,
    /** Whether Home shows it, under Pinned groups. */
    val pinned: Boolean = false,
    /** How many groups are directly inside it. */
    val groups: Int = 0,
    /** Every book in it and in the groups inside it, each once. */
    val count: BookCount = BookCount(0),
    /** How many of those are being read, and how many are finished. */
    val reading: Int = 0,
    val finished: Int = 0,
    /** Its first four books, for its tile on Home. */
    val covers: List<BookItem> = emptyList(),
)

/** A group in the list of them all, [depth] groups down from the top. */
@Immutable data class GroupLine(val group: GroupItem, val depth: Int)

/**
 * A [book] in a group whose every file has gone, as on the design's board 10.5: it stays there,
 * marked missing, until a file of it turns up or it's removed. It was last seen in the folder
 * [lastSeen] names, "Device › Books", or nowhere kendai knows, if that's empty.
 */
@Immutable data class MissingBook(val book: BookItem, val lastSeen: String)

/**
 * What the groups view shows: at the top, the groups pinned to Home and the others there; inside a
 * group, the groups in it and its own books.
 */
@Immutable
data class GroupShelf(
    /** The group open, or null at the top. */
    val group: GroupItem? = null,
    /** The way down to the open group from the top, ending with it. */
    val crumbs: List<GroupItem> = emptyList(),
    /** At the top, every group pinned to Home, however deep. */
    val pinned: List<GroupItem> = emptyList(),
    /** At the top, the other groups there; inside a group, the groups in it. */
    val groups: List<GroupItem> = emptyList(),
    /** The open group's own books, by title, until the groups' Sort and view arranges them. */
    val books: List<BookItem> = emptyList(),
    /** The open group's own books that are missing, by title, after the others. */
    val missing: List<MissingBook> = emptyList(),
    /**
     * How many books of its own the open group has, those [books] leaves out too: they're without
     * those finished while the groups' Sort and view hides them.
     */
    val ownCount: Int = books.size,
    /**
     * The order [books] are in, as their Sort and view arranged them, which comes with them, after
     * the choice, as they're arranged again; null before they are.
     */
    val sortedBy: SortBy? = null,
) {
    /** Whether the open group's own books are there, but all finished, and hidden. */
    val finishedHidden: Boolean
        get() = books.isEmpty() && ownCount > 0

    /** Whether the open group lists nothing: no groups, and no books, shown or missing. */
    val bare: Boolean
        get() = groups.isEmpty() && books.isEmpty() && missing.isEmpty()
}

/**
 * The library's groups, each with what's in it. Only books in the library count, each once in a
 * group however many of the groups inside it hold it.
 */
class GroupTree
internal constructor(
    private val items: Map<String, GroupItem>,
    /** The groups in each group, by its id, and at the top under null, in order of name. */
    private val inside: Map<String?, List<GroupItem>>,
    /** Each group's own books, by its id, in order of title. */
    private val own: Map<String, List<BookItem>>,
    /** The groups each book is in, by its fingerprint. */
    private val memberships: Map<String, Set<String>>,
    /** Each group's own books that are missing, by its id, in order of title. */
    private val missing: Map<String, List<MissingBook>> = emptyMap(),
) {
    /** Every group, each after the group it's in, those in one group in order of name. */
    val lines: List<GroupLine> by lazy {
        val lines = mutableListOf<GroupLine>()
        val seen = mutableSetOf<String>()
        fun walk(parent: String?, depth: Int) {
            inside[parent].orEmpty().forEach {
                if (seen.add(it.id)) {
                    lines += GroupLine(it, depth)
                    walk(it.id, depth + 1)
                }
            }
        }
        walk(parent = null, depth = 0)
        lines
    }

    /** The groups pinned to Home, however deep, in order of name. */
    val pinned: List<GroupItem> by lazy {
        lines.map { it.group }.filter { it.pinned }.sortedWith(compareBy(NaturalOrder) { it.name })
    }

    /** What the groups view shows with the group [open], or at the top if it's null or gone. */
    fun shelfOf(open: String?): GroupShelf {
        val group = open?.let(items::get)
        if (group == null || lines.none { it.group.id == group.id }) {
            return GroupShelf(
                pinned = pinned,
                groups = inside[null].orEmpty().filterNot { it.pinned },
            )
        }
        val crumbs =
            generateSequence(group) { it.parent?.let(items::get) }.take(items.size).toList()
        return GroupShelf(
            group = group,
            crumbs = crumbs.reversed(),
            groups = inside[group.id].orEmpty(),
            books = own[group.id].orEmpty(),
            missing = missing[group.id].orEmpty(),
        )
    }

    /** The groups that hold every one of the books with these [fingerprints]. */
    fun holdingAll(fingerprints: Collection<String>): Set<String> =
        if (fingerprints.isEmpty()) emptySet()
        else
            fingerprints
                .map { memberships[it].orEmpty() }
                .reduce { all, next -> all intersect next }
}

/**
 * The [groups], each with the books in it by [members], out of the library's [books] by their
 * fingerprints, each with its status by [statusOf], and those [missing], which are listed but not
 * counted. A group whose own group is gone is at the top.
 */
internal fun groupTreeOf(
    groups: List<GroupEntity>,
    members: List<GroupBookEntity>,
    books: Map<String, BookItem>,
    statusOf: (fingerprint: String) -> ReadingStatus? = { null },
    missing: Map<String, MissingBook> = emptyMap(),
): GroupTree {
    val ids = groups.mapTo(mutableSetOf()) { it.id }
    val parentOf = groups.associate { it.id to it.parent?.takeIf(ids::contains) }
    val children = groups.groupBy({ parentOf[it.id] }, { it.id })
    val byTitle = compareBy<BookItem, String>(alphabetical()) { it.title }
    val own =
        members.groupBy({ it.groupId }, { books[it.fingerprint] }).mapValues { (_, books) ->
            books.filterNotNull().sortedWith(byTitle)
        }
    // A book the library has isn't missing, whatever's left of it from before.
    val gone =
        members
            .filter { it.fingerprint !in books }
            .groupBy({ it.groupId }, { missing[it.fingerprint] })
            .mapValues { (_, gone) ->
                gone.filterNotNull().sortedWith(compareBy(alphabetical()) { it.book.title })
            }
    // Each group's books and the books of the groups in it, at any depth. A loop, which kendai
    // never makes, is followed only once round.
    val deep = mutableMapOf<String, Set<BookItem>>()
    fun deepOf(id: String, trail: Set<String>): Set<BookItem> =
        deep.getOrPut(id) {
            own[id].orEmpty().toMutableSet().apply {
                children[id]
                    .orEmpty()
                    .filter { it !in trail }
                    .forEach { addAll(deepOf(it, trail + it)) }
            }
        }
    val items = groups.associate { group ->
        val held = deepOf(group.id, setOf(group.id))
        val statuses = held.groupingBy { statusOf(it.fingerprint) }.eachCount()
        group.id to
            GroupItem(
                id = group.id,
                name = group.name,
                parent = parentOf[group.id],
                pinned = group.pinned,
                groups = children[group.id].orEmpty().size,
                count = bookCountOf(held),
                reading = statuses[ReadingStatus.Reading] ?: 0,
                finished = statuses[ReadingStatus.Finished] ?: 0,
                covers = held.sortedWith(byTitle).take(COVERS),
            )
    }
    val byName = compareBy<GroupItem, String>(NaturalOrder) { it.name }
    return GroupTree(
        items = items,
        inside = children.mapValues { (_, ids) -> ids.map(items::getValue).sortedWith(byName) },
        own = own,
        memberships =
            members.groupBy({ it.fingerprint }, { it.groupId }).mapValues { it.value.toSet() },
        missing = gone,
    )
}

/** The groups inside the group with [id], at any depth: those after it here, deeper than it. */
internal fun List<GroupLine>.inside(id: String): List<GroupLine> {
    val at = indexOfFirst { it.group.id == id }
    if (at < 0) return emptyList()
    val depth = this[at].depth
    return drop(at + 1).takeWhile { it.depth > depth }
}

/** How many covers a group's tile shows. */
private const val COVERS = 4
