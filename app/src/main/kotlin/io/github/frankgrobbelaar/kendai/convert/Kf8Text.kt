package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.convert.IndexRecords.Row
import io.github.frankgrobbelaar.kendai.convert.IndexRecords.Tag
import java.io.ByteArrayOutputStream

/**
 * A file of a KF8 book as [Kf8Markup] makes it, its places still marked: the chapter it is, its
 * skeleton in the halves [before] and [after] where its fragments go, the fragments, the `aid` of
 * the element they go in, and its first heading.
 */
internal class Kf8File(
    val chapter: Int,
    val before: String,
    val after: String,
    val fragments: List<String>,
    val aid: String,
    val heading: String?,
)

/** A place a link points at: a chapter, and the id there, or "" for its start. */
internal class Kf8Target(val chapter: Int, val id: String)

/** A line of a KF8 book's contents: its [title] and [depth], and where it points. */
internal class Kf8Line(val title: String, val depth: Int, val target: Kf8Target)

/**
 * A KF8 book's text, every place in it known: the first flow, each file's skeleton followed by its
 * fragments, then the other [flows]; the indexes of skeletons and fragments a Kindle puts the files
 * back together by; and where its links and the lines of its [contents] point. A link's address is
 * filled in where its placeholder was, as wide, so nothing moves.
 */
internal class Kf8Text(
    files: List<Kf8File>,
    private val targets: List<Kf8Target>,
    private val anchors: Map<String, Int>,
    flows: List<ByteArray>,
    val contents: List<Kf8Line>,
) {
    /** A place: a fragment, how far into it, and where that is in the whole first flow. */
    class Place(val fragment: Int, val offset: Int, val position: Int)

    private class Skeleton(val start: Int, val length: Int, val fragments: Int)

    private class Fragment(
        val insert: Int,
        val file: Int,
        val aid: String,
        val within: Int,
        val length: Int,
    )

    private val skeletons = mutableListOf<Skeleton>()
    private val fragments = mutableListOf<Fragment>()
    private val places = mutableMapOf<String, Place>()
    private val starts = mutableMapOf<Int, Place>()

    /** The text: the first flow, then the others. */
    val text: ByteArray

    /** Where each flow ends in [text]. */
    val flowEnds: List<Int>

    init {
        val out = ByteArrayOutputStream()
        val links = mutableListOf<Pair<Int, Int>>()
        // A piece of the text, its marks resolved, written with where each link's placeholder is.
        fun piece(marked: String): MobiText {
            val resolved = MobiOffsets.resolve(marked, emptyList())
            PLACEHOLDER.findAll(String(resolved.bytes, Charsets.ISO_8859_1)).forEach {
                links += out.size() + it.range.first + PREFIX.length to it.groupValues[1].toInt()
            }
            out.write(resolved.bytes)
            return resolved
        }
        for ((number, file) in files.withIndex()) {
            val start = out.size()
            val before = piece(file.before)
            val after = piece(file.after)
            var insert = start + before.bytes.size
            // A place in the skeleton is taken to be where its fragments start.
            val opening = Place(fragments.size, 0, insert)
            starts[file.chapter] = opening
            (before.places.keys + after.places.keys).forEach { places.putIfAbsent(it, opening) }
            var within = 0
            for (marked in file.fragments) {
                val fragment = piece(marked)
                for ((key, offset) in fragment.places) {
                    places.putIfAbsent(key, Place(fragments.size, offset, insert + offset))
                }
                fragments += Fragment(insert, number, file.aid, within, fragment.bytes.size)
                insert += fragment.bytes.size
                within += fragment.bytes.size
            }
            skeletons += Skeleton(start, before.bytes.size + after.bytes.size, file.fragments.size)
        }
        val first = out.size()
        flows.forEach(out::write)
        text = out.toByteArray()
        for ((at, index) in links) {
            val place = placeOf(targets[index]) ?: starts.values.first()
            Kf8Address.position(place.fragment, place.offset).toByteArray().copyInto(text, at)
        }
        flowEnds = flows.runningFold(first) { end, flow -> end + flow.size }
    }

    /** Where [target] is: the place its id names, or else its chapter's start; null for none. */
    fun placeOf(target: Kf8Target): Place? =
        anchors[key(target.chapter, target.id)]?.let { places[it.toString()] }
            ?: starts[target.chapter]

    /**
     * The records of the index of fragments: for each, where it goes in its file, counted as the
     * whole flow has it, its file, its number, the element it goes in and how far into it.
     */
    fun fragmentRecords(): List<ByteArray> {
        val strings = IndexRecords.Strings()
        val rows = fragments.mapIndexed { i, fragment ->
            Row(
                fragment.insert.toString().padStart(DIGITS, '0'),
                mapOf(
                    SELECTOR to listOf(strings.offsetOf("P-//*[@aid='${fragment.aid}']")),
                    FILE to listOf(fragment.file),
                    NUMBER to listOf(i),
                    POSITION to listOf(fragment.within, fragment.length),
                ),
            )
        }
        return IndexRecords(FRAGMENT_TAGS).records(rows, strings)
    }

    /**
     * The records of the index of skeletons: for each file, how many fragments it has and where its
     * skeleton is, each given twice, as real books give them.
     */
    fun skeletonRecords(): List<ByteArray> =
        IndexRecords(SKELETON_TAGS)
            .records(
                skeletons.mapIndexed { i, skeleton ->
                    Row(
                        "SKEL" + i.toString().padStart(DIGITS, '0'),
                        mapOf(
                            COUNT to List(2) { skeleton.fragments },
                            POSITION to
                                List(2) { listOf(skeleton.start, skeleton.length) }.flatten(),
                        ),
                    )
                }
            )

    companion object {
        /** How a link's address is written until every place is known: its number, as wide. */
        fun placeholder(index: Int): String = PREFIX + index.toString().padStart(WIDTH, '0')

        /** The key of the place in chapter [chapter] with the id [id]. */
        fun key(chapter: Int, id: String): String = "$chapter#$id"

        private const val PREFIX = "kindle:pos:fid:"

        /** As wide as an address after `kindle:pos:fid:` is. */
        private const val WIDTH = 19
        private val PLACEHOLDER = Regex("$PREFIX(\\d{$WIDTH})")
        private const val DIGITS = 10
        private const val COUNT = 1
        private const val SELECTOR = 2
        private const val FILE = 3
        private const val NUMBER = 4
        private const val POSITION = 6
        private val FRAGMENT_TAGS =
            listOf(
                Tag(SELECTOR, perEntry = 1, mask = 0x01),
                Tag(FILE, perEntry = 1, mask = 0x02),
                Tag(NUMBER, perEntry = 1, mask = 0x04),
                Tag(POSITION, perEntry = 2, mask = 0x08),
            )
        private val SKELETON_TAGS =
            listOf(Tag(COUNT, perEntry = 1, mask = 0x03), Tag(POSITION, perEntry = 2, mask = 0x0C))
    }
}
