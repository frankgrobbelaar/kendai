package io.github.frankgrobbelaar.kendai.books

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * A section of a guide: where it starts, counting lines from 0, the guide's own [code] for it, as
 * in [WLK03], if it has one, and its [title].
 */
data class GuideSection(val line: Int, val code: String?, val title: String)

/** A section's code written in a guide's text, as in "see [ITM01]", at [range] of its line. */
data class SectionLink(val range: IntRange, val section: GuideSection)

/** Where a guide's sections were found. */
enum class SectionsFrom {
    /** The codes its contents list, each found again as a heading. */
    Codes,

    /** The titles its contents list, each found again as a heading. */
    Contents,

    /** Its headings: lines of capitals, underlined. */
    Headings,

    /** It has none kendai can find. */
    None,
}

/**
 * What kendai knows of a guide's text file once it has read it through: where each of its lines
 * starts, how it's encoded, how wide it's laid out, its sections and headings, and which lines are
 * the pieces of one too long to show whole. It's kept, so the guide opens at once the next time,
 * for as long as the file is as [length] and [modified] say.
 */
class GuideIndex
internal constructor(
    val length: Long,
    val modified: Long,
    val encoding: GuideEncoding,
    /** Where each line starts in the file, and then where the last one ends. */
    private val starts: IntArray,
    /** How many columns wide the guide is laid out: its typical longest lines. */
    val columns: Int,
    /** The guide's sections, in order. */
    val sections: List<GuideSection>,
    val sectionsFrom: SectionsFrom,
    /** The lines, in order, that are headings within the sections, set in bold. */
    private val headings: IntArray,
    /**
     * The lines, in order, that go on from the one before, the pieces after the first of a line too
     * long to show whole ([scanLines]).
     */
    private val splits: IntArray = IntArray(0),
) {
    val lines: Int
        get() = starts.size - 1

    private val sectionLines = IntArray(sections.size) { sections[it].line }

    private val coded: Map<String, GuideSection> by lazy {
        sections.filter { it.code != null }.associateBy { checkNotNull(it.code) }
    }

    /** Where line [line] starts in the file. */
    fun startOf(line: Int): Int = starts[line]

    /** Where line [line] ends in the file, after its line break. */
    fun endOf(line: Int): Int = starts[line + 1]

    /** The section line [line] is in, if it's in one. */
    fun sectionAt(line: Int): GuideSection? {
        val at = sectionLines.binarySearch(line)
        val section = if (at >= 0) at else -at - 2
        return sections.getOrNull(section)
    }

    /** The section that starts on line [line], if one does. */
    fun sectionStartingAt(line: Int): GuideSection? =
        sectionLines.binarySearch(line).takeIf { it >= 0 }?.let(sections::get)

    /**
     * Whether line [line] goes on from the one before, both pieces of a line too long to show
     * whole: after the space it was split at, or between letters, mid-word.
     */
    fun continues(line: Int): Boolean = splits.binarySearch(line) >= 0

    /** Whether line [line] is a heading within a section. */
    fun isHeading(line: Int): Boolean = headings.binarySearch(line) >= 0

    /** The places in [text], a line of the guide, that name a section by its code. */
    fun linksIn(text: String): List<SectionLink> {
        if ('[' !in text || coded.isEmpty()) return emptyList()
        return SECTION_CODE.findAll(text)
            .mapNotNull { code -> coded[code.groupValues[1]]?.let { SectionLink(code.range, it) } }
            .toList()
    }

    /** Writes the index, for [read] to read back. */
    internal fun write(out: DataOutputStream) {
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeLong(length)
        out.writeLong(modified)
        out.writeByte(encoding.ordinal)
        out.writeInts(starts)
        out.writeInt(columns)
        out.writeByte(sectionsFrom.ordinal)
        out.writeInt(sections.size)
        for (section in sections) {
            out.writeInt(section.line)
            out.writeUTF(section.code.orEmpty())
            out.writeUTF(section.title)
        }
        out.writeInts(headings)
        out.writeInts(splits)
    }

    internal companion object {
        /** "KGUI": a guide's index. */
        private const val MAGIC = 0x4B475549

        /**
         * Raised when indexes are written, or guides read, differently, so ones kept from before
         * are made again.
         */
        private const val VERSION = 4

        /**
         * The index [write] wrote of a guide that's [length] bytes long and was [modified] then.
         * Throws an [IOException] if it isn't one, is from an older kendai, is of the guide before
         * it changed, or is damaged, or forged: it says no more follows than the bytes left in
         * [input] can, nor lines longer than a guide's are split into.
         */
        fun read(input: DataInputStream, length: Long, modified: Long): GuideIndex {
            if (input.readInt() != MAGIC || input.readInt() != VERSION) {
                throw IOException("Not a guide's index, or an older one")
            }
            if (input.readLong() != length || input.readLong() != modified) {
                throw IOException("The index of the guide before it changed")
            }
            val encoding = input.readOneOf(GuideEncoding.entries)
            // A file has at most a line for each of its bytes, and one more.
            val starts = input.readInts(most = length + 2)
            // Every guide has a line, if an empty one, after its byte-order mark, if it has one,
            // and where it ends, all within the file.
            intact(
                starts.size >= 2 &&
                    starts[0] <= UTF8_BOM.length &&
                    starts.isInOrder(0, length, equal = true)
            )
            // Nor is any line longer than they're split into, so none takes more to read.
            intact((1 until starts.size).all { starts[it] - starts[it - 1] <= LONGEST_LINE_BYTES })
            val lines = starts.size - 1
            val columns = input.readInt()
            intact(columns in NARROWEST..WIDEST)
            val sectionsFrom = input.readOneOf(SectionsFrom.entries)
            val sections =
                List(input.readCount(most = lines.toLong(), each = SECTION_BYTES)) {
                    GuideSection(
                        line = input.readInt(),
                        code = input.readUTF().ifEmpty { null },
                        title = input.readUTF(),
                    )
                }
            intact(IntArray(sections.size) { sections[it].line }.isInOrder(0, lines - 1L))
            val headings = input.readInts(most = lines.toLong())
            intact(headings.isInOrder(0, lines - 1L))
            // The first line goes on from none.
            val splits = input.readInts(most = lines.toLong())
            intact(splits.isInOrder(1, lines - 1L))
            return GuideIndex(
                length,
                modified,
                encoding,
                starts,
                columns,
                sections,
                sectionsFrom,
                headings,
                splits,
            )
        }
    }
}

/** A section's line, and how long its code and title are, before them. */
private const val SECTION_BYTES = Int.SIZE_BYTES + 2 * Short.SIZE_BYTES

private fun DataOutputStream.writeInts(ints: IntArray) {
    writeInt(ints.size)
    for (int in ints) writeInt(int)
}

/** Ints [writeInts] wrote: no more than [most], or the index is damaged. */
private fun DataInputStream.readInts(most: Long): IntArray =
    IntArray(readCount(most, each = Int.SIZE_BYTES)) { readInt() }

/**
 * How many of something follow, each in [each] bytes at least: no more than [most], nor than the
 * bytes left can say, or the index is damaged.
 */
private fun DataInputStream.readCount(most: Long, each: Int): Int {
    val count = readInt()
    intact(count in 0..minOf(most, available().toLong() / each))
    return count
}

/** Throws an [IOException], saying the index is damaged, unless it's [intact]. */
private fun intact(intact: Boolean) {
    if (!intact) throw IOException("A damaged guide's index")
}

/**
 * Whether these are in order, from [first] to [last], each greater than the one before it, or
 * [equal] to it if that's allowed.
 */
private fun IntArray.isInOrder(first: Long, last: Long, equal: Boolean = false): Boolean =
    all { it in first..last } &&
        (1 until size).all { this[it] > this[it - 1] || equal && this[it] == this[it - 1] }

/** One of [entries], by its place among them, or else the index is damaged. */
private fun <T> DataInputStream.readOneOf(entries: List<T>): T =
    entries.getOrNull(readUnsignedByte()) ?: throw IOException("A damaged guide's index")
