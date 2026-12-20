@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.util.Log
import android.util.LruCache
import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.GuideIndex
import io.github.frankgrobbelaar.kendai.books.hasWords
import io.github.frankgrobbelaar.kendai.convert.escape
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.html.cssSelector
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.ContentService
import org.readium.r2.shared.publication.services.content.DefaultContentService
import org.readium.r2.shared.publication.services.content.iterators.HtmlResourceContentIterator
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.StringResource
import org.readium.r2.shared.util.tokenizer.TextTokenizer

/**
 * A sentence of a guide being read aloud: from [column] of [line] until [endColumn] of [endLine],
 * counting lines and the letters of each from 0.
 */
data class GuideSentence(val line: Int, val column: Int, val endLine: Int, val endColumn: Int) {
    /**
     * Whether the sentence ends after [column] of [line], so it holds that letter or is past it.
     */
    fun endsAfter(line: Int, column: Int): Boolean =
        endLine > line || endLine == line && endColumn > column
}

/**
 * A plain-text guide as read-aloud reads it: a [publication] whose reading order is the guide's
 * lines, in parts of XHTML holding their sentences, each made only once it's read, as a PDF's pages
 * are. Readium's speech reader then reads the guide as it reads a book, saying where each sentence
 * is, so kendai's read-aloud reads it as it reads a book ([ReadAloud]): its voices, its controls
 * and its notification, where [title] names it. A guide doesn't say its language, so it's read in
 * the phone's.
 *
 * A guide's lines are wrapped to its width, so a sentence runs on from one line to the next, and in
 * a guide without line breaks, from one chunk of it to the next ([sentencesIn]). Lines without
 * words, as rules, blank lines and pictures drawn in symbols are, aren't read, nor are banners
 * drawn in letters and numbers ([drawnLines]); numbers and letters on their own are.
 *
 * For each word it says, the speech reader finds the part it's in by going through the parts from
 * the first, and it reads a part whole before it goes on into it, the voice waiting meanwhile, in a
 * time that grows as the square of the part's sentences. So a part holds [MOST_PART_LINES] lines or
 * [MOST_PART_BYTES] of the guide at most, ending after a blank line where there's one near its end,
 * so a paragraph isn't split between two; and as each part is first read, the next one is read in
 * the background. A sentence running over a part's edge is the part's it starts in, and one too
 * long to say at once is broken at the edge, so the parts on either side find it the same
 * ([readPart]).
 *
 * Each sentence is a paragraph of its part, as Readium's speech reader starts only at a paragraph,
 * whose id says where in the guide it starts: so reading can start at any sentence, as Back does,
 * and the reader knows the sentence it reads first, which the speech reader doesn't say it reads.
 * Each start and each jump is a turn ([newTurn]), from which the speech reader reads the guide
 * afresh, every sentence's id saying that turn: the speech reader can say where it read on to after
 * it was sent somewhere else, so a sentence from an earlier turn isn't found ([sentenceOn]).
 */
internal class SpokenGuide(
    private val index: GuideIndex,
    title: String,
    /** Reads the guide's lines from the first until the second, counting from 0. */
    private val read: suspend (from: Int, to: Int) -> List<String>,
) : KnownSentences<GuideSentence> {
    constructor(
        guide: Guide,
        title: String,
    ) : this(guide.index, title, { from, to -> guide.lines(from, to, tabs = true) })

    /** The first line of each part, and then the guide's line count. */
    private val partStarts = partsOf(index)

    private val parts: List<Url> =
        List(partStarts.size - 1) { checkNotNull(Url("part-${it + 1}.xhtml")) }

    /** The sentences of the parts read lately, as a part is read again to find each sentence. */
    private val spokenParts = LruCache<Int, List<Said>>(KEPT_PARTS)

    /** Reads one part at a time, so a part being read ahead isn't read twice. */
    private val reading = Mutex()

    /** Whether reading stopped: every part is empty then. */
    @Volatile private var stopped = false

    /** How many times reading started, jumped or stopped ([newTurn]). */
    @Volatile private var turn = 0

    /** Where the part after the one being read is read ahead ([Parts]). */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Held as a turn starts ([newTurn]) and as a part starts to be read ahead ([Parts]), which the
     * speech reader does on a thread of its own: so a part isn't read ahead for a turn that's over,
     * nor left reading as it starts.
     */
    private val turning = Any()

    /** The part being read ahead, if one is ([turning]). */
    private var readingAhead: Job? = null

    val publication =
        Publication(
            manifest =
                Manifest(
                    metadata = Metadata(localizedTitle = LocalizedString(title)),
                    readingOrder = parts.map { Link(it, mediaType = MediaType.XHTML) },
                ),
            container = Parts(from = null),
            servicesBuilder = Publication.ServicesBuilder(content = { Starts(it) }),
        )

    /**
     * The sentence reading starts at for [column] of [line], both counting from 0: the one holding
     * that letter, which can start on a line before, even in the part before, or the first after
     * it. Null if there's none to the guide's end, or the guide can't be read, as once it's closed.
     */
    suspend fun startAt(line: Int, column: Int = 0): GuideSentence? {
        val part = partOf(line)
        return try {
            runningOn(part, line, column)
                ?: (part until parts.size).firstNotNullOfOrNull { each ->
                    sentencesOf(each).firstOrNull { it.where.endsAfter(line, column) }?.where
                }
        } catch (e: IOException) {
            Log.w(TAG, "The guide can't be read aloud from line ${line + 1}: ${e.javaClass.name}")
            null
        }
    }

    /**
     * The last sentence of the part before [part], if it runs on into [part] as far as [column] of
     * [line]: it's looked for only if that letter comes before [part]'s first sentence, as the
     * sentence before that ends before it.
     */
    private suspend fun runningOn(part: Int, line: Int, column: Int): GuideSentence? {
        val first = sentencesOf(part).firstOrNull()?.where
        val before =
            first == null || first.line > line || first.line == line && first.column > column
        if (part == 0 || !before) return null
        return sentencesOf(part - 1).lastOrNull()?.where?.takeIf { it.endsAfter(line, column) }
    }

    /**
     * The sentence [by] sentences on from [sentence], or back for less than none, as the speech
     * reader skips them; as far as it gets, if the guide starts or ends sooner, or can't be read.
     */
    override suspend fun sentenceFrom(sentence: GuideSentence, by: Int): GuideSentence {
        var at = sentence
        try {
            repeat(abs(by)) { at = (if (by < 0) before(at) else after(at)) ?: return at }
        } catch (e: IOException) {
            Log.w(
                TAG,
                "The guide can't be read aloud from line ${at.line + 1}: ${e.javaClass.name}",
            )
        }
        return at
    }

    /** The sentence after [sentence], in its part or the first after it with any; null if none. */
    private suspend fun after(sentence: GuideSentence): GuideSentence? {
        val part = partOf(sentence.line)
        val said = sentencesOf(part)
        return said.getOrNull(said.indexOfFirst { it.where == sentence } + 1)?.where
            ?: (part + 1 until parts.size).firstNotNullOfOrNull {
                sentencesOf(it).firstOrNull()?.where
            }
    }

    /** The sentence before [sentence], in its part or the last before it with any; null if none. */
    private suspend fun before(sentence: GuideSentence): GuideSentence? {
        val part = partOf(sentence.line)
        val said = sentencesOf(part)
        return said.getOrNull(said.indexOfFirst { it.where == sentence } - 1)?.where
            ?: (part - 1 downTo 0).firstNotNullOfOrNull { sentencesOf(it).lastOrNull()?.where }
    }

    /**
     * Reading starts, or the reader jumps: a sentence the speech reader read before isn't found any
     * more ([sentenceOn]), even one being found now, and a part read ahead for it isn't any more.
     */
    fun newTurn() {
        synchronized(turning) {
            turn++
            readingAhead?.cancel()
        }
    }

    /** Where the speech reader starts to read [sentence], in this turn. */
    override fun readFrom(sentence: GuideSentence): Locator {
        stopped = false
        val id = SentenceId(turn, sentence.line, sentence.column).id
        return Locator(
            href = parts[partOf(sentence.line)],
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(otherLocations = mapOf(CSS_SELECTOR to "#$id")),
        )
    }

    /**
     * Reading stopped: every part is empty, so a speech reader still starting has nothing to read,
     * and nothing read before is found.
     */
    fun stopReading() {
        stopped = true
        newTurn()
    }

    /**
     * Where [sentence], the one Readium's speech reader is reading, is in the guide. Null if it's
     * not one of the guide's sentences, or it's from an earlier turn than the one reading is in
     * once it's found, or the guide can't be read.
     */
    override suspend fun sentenceOn(sentence: Locator): GuideSentence? {
        val id = SentenceId.of(sentence) ?: return null
        if (id.line !in 0 until index.lines) return null
        val part = partOf(id.line)
        if (parts[part] != sentence.href.removeFragment()) return null
        val found =
            try {
                sentencesOf(part).firstOrNull {
                    it.where.line == id.line && it.where.column == id.column
                }
            } catch (e: IOException) {
                Log.w(TAG, "Part ${part + 1} can't be read aloud: ${e.javaClass.name}")
                null
            }
        // Looked at last, as reading can start again or jump while the part is read.
        return found?.where?.takeIf { id.turn == turn }
    }

    /** The part line [line] is in, counting from 0. */
    private fun partOf(line: Int): Int {
        val found = partStarts.binarySearch(line)
        val part = if (found >= 0) found else -found - 2
        return part.coerceIn(0, (parts.size - 1).coerceAtLeast(0))
    }

    /**
     * [part]'s sentences, read from the guide unless they were lately, and found at once if they
     * were, even while another part is read. Throws an [IOException] if the guide can't be read.
     */
    private suspend fun sentencesOf(part: Int): List<Said> =
        spokenParts[part]
            ?: reading.withLock {
                spokenParts[part] ?: readPart(part).also { spokenParts.put(part, it) }
            }

    /**
     * [part]'s sentences, read from the guide: those that start in its lines. The lines around it
     * that its first and last sentences can run over are read too ([linesAround]), so they're found
     * as they are in the whole guide, whatever part reads them: one that runs on into the next part
     * is this one's, and one running on into this one from the part before isn't. Throws an
     * [IOException] if the guide can't be read, as once it's closed.
     */
    private suspend fun readPart(part: Int): List<Said> {
        val first = partStarts[part]
        val end = partStarts[part + 1]
        val own = read(first, end)
        val runsBack = part > 0 && hasWords(own.first())
        val runsOn = part < parts.size - 1 && hasWords(own.last())
        val before = if (runsBack) linesAround(first, ahead = false) else emptyList()
        val after = if (runsOn) linesAround(end, ahead = true) else emptyList()
        return withContext(Dispatchers.Default) {
            sentencesIn(before + own + after, first - before.size, index, ::startsPart).filter {
                it.where.line in first until end
            }
        }
    }

    /**
     * The lines before line [edge], a part's first, or from it on if [ahead], as the part before
     * ends there, that the sentences at that edge can run over: as far as a line without words,
     * where a paragraph ends, or the guide's edge, or [LOOK_LETTERS] letters and [AROUND] lines
     * more, so it's known if those lines are drawn ([drawnLines]), and how wide their paragraph is
     * ([sentencesIn]). A sentence running on past them is too long to say at once, so it's broken
     * at the edge ([SpokenText.end]), wherever it starts.
     */
    private suspend fun linesAround(edge: Int, ahead: Boolean): List<String> {
        var count = LOOK_LINES
        while (true) {
            val from = if (ahead) edge else (edge - count).coerceAtLeast(0)
            val to = if (ahead) (edge + count).coerceAtMost(index.lines) else edge
            val lines = read(from, to)
            val outward = if (ahead) lines else lines.asReversed()
            val reach = reachOf(outward) ?: outward.size.takeIf { from == 0 || to == index.lines }
            if (reach != null) return if (ahead) lines.take(reach) else lines.takeLast(reach)
            count *= 2
        }
    }

    /** Whether [line] is a part's first. */
    private fun startsPart(line: Int): Boolean = partStarts.binarySearch(line) >= 0

    /**
     * Readium's content of the publication from where the speech reader starts, or is sent: the
     * parts read for it afresh ([Parts]), in the turn it started in.
     */
    private inner class Starts(private val context: Publication.Service.Context) : ContentService {
        override fun content(start: Locator?): Content =
            DefaultContentService(
                    manifest = context.manifest,
                    container = Parts(start?.let(SentenceId::of)),
                    services = context.services,
                    resourceContentIteratorFactories =
                        listOf(HtmlResourceContentIterator.Factory()),
                )
                .content(start)
    }

    /**
     * The guide's parts as Readium's speech reader reads them [from] the sentence it starts at,
     * each made as it's read, its sentences saying the turn that start was made in, whenever
     * they're read.
     */
    private inner class Parts(from: SentenceId?) : Container<Resource> {
        private val readIn = from?.turn ?: NO_TURN

        /** The last part read ahead ([readAhead]). */
        private var readAheadTo = -1

        /** Whether reading a part ahead failed, leaving the rest to the speech reader. */
        @Volatile private var readingAheadFailed = false

        /**
         * A part that can't be read ahead is left to the speech reader, which stops if it can't
         * read it either ([spokenOf]).
         */
        private val failedReadingAhead = CoroutineExceptionHandler { _, e ->
            readingAheadFailed = true
            // Only what went wrong: what it says can hold the guide's text.
            Log.w(TAG, "Reading ahead stopped: ${e.javaClass.name}")
        }

        override val entries: Set<Url> = parts.toSet()

        override fun get(url: Url): Resource? {
            val part = parts.indexOf(url).takeIf { it >= 0 } ?: return null
            return StringResource {
                val sentences = if (stopped) emptyList() else spokenOf(part)
                readAhead(part + 1)
                Try.success(xhtmlOf(sentences, readIn))
            }
        }

        /**
         * [part]'s sentences, as the speech reader reads them. If they can't be read, the speech
         * reader is let know by what's thrown, so the voice stops, saying it has, rather than going
         * on past the part, as it does past a part it's told it can't read.
         */
        private suspend fun spokenOf(part: Int): List<Said> =
            try {
                sentencesOf(part)
            } catch (e: IOException) {
                Log.w(TAG, "Part ${part + 1} can't be read aloud: ${e.javaClass.name}")
                throw e
            }

        /**
         * Reads [part] in the background, so the speech reader finds it read as it comes to it,
         * rather than keeping the voice waiting while it's read; once for each part, while this
         * start is the turn reading is in, which it isn't once reading stops, and until reading a
         * part ahead fails.
         */
        private fun readAhead(part: Int) {
            synchronized(turning) {
                val unread = part in readAheadTo + 1 until parts.size
                if (!unread || readIn != turn || readingAheadFailed) return
                readAheadTo = part
                readingAhead?.cancel()
                readingAhead = background.launch(failedReadingAhead) { sentencesOf(part) }
            }
        }

        // The guide is the reader's to close.
        override fun close() = Unit
    }

    /** A sentence as it's read aloud, its [text], and [where] it is in the guide. */
    private class Said(val text: String, val where: GuideSentence)

    /**
     * A sentence as its paragraph's id names it: the [turn] its part was read in, and the [line]
     * and [column] it starts at, counting from 0.
     */
    private data class SentenceId(val turn: Int, val line: Int, val column: Int) {
        /** "t2l14c3", for a sentence starting at the fourth letter of line 15, in turn 2. */
        val id: String
            get() = "t${turn}l${line}c$column"

        companion object {
            private val ID = Regex("""#t(\d+)l(\d+)c(\d+)""")

            /** The sentence [locator]'s CSS selector names, if it names one of a guide's. */
            fun of(locator: Locator): SentenceId? {
                val found = locator.locations.cssSelector?.let(ID::matchEntire) ?: return null
                val (turn, line, column) = found.destructured
                return SentenceId(turn.toInt(), line.toInt(), column.toInt())
            }
        }
    }

    /**
     * A paragraph's text as Readium's speech reader reads it, and where each of its letters is in
     * the guide: without zero-width spaces or soft hyphens, and with one space for each run of
     * spaces and for each line break, but where a line was split as too long, or a word hyphenated.
     */
    private class SpokenText {
        private val text = StringBuilder()
        private var lines = IntArray(ROOM)
        private var columns = IntArray(ROOM)

        /**
         * Adds line [line] of the guide, whose [words] carry the paragraph on: after a space, as a
         * line break reads, unless the line is [split] from the one before as too long, which ends
         * with the space between them, if there was one; or the paragraph ends with a letter and a
         * hyphen, and the line starts in lower case, as the halves of a word hyphenated there,
         * which is said whole. A row of marks in it ([ROW]) is read as spaces are.
         */
        fun add(line: Int, words: String, split: Boolean) {
            val hyphen = if (split) null else hyphenBefore(words)
            when {
                split -> Unit
                hyphen != null -> text.setLength(hyphen)
                else -> space(line, 0)
            }
            val rows = BooleanArray(words.length)
            ROW.findAll(words).forEach { rows.fill(true, it.range.first, it.range.last + 1) }
            val start = if (hyphen != null) words.indexOfFirst { it !in SPACES } else 0
            for (column in start until words.length) {
                val letter = words[column]
                when {
                    letter in SPACES || rows[column] -> space(line, column)
                    letter in UNSEEN -> Unit
                    else -> append(letter, line, column)
                }
            }
        }

        /**
         * Where the hyphen the paragraph ends with is, after a letter, and before a space at most,
         * if [words], the line after it, start in lower case: so the hyphen joins the halves of a
         * word.
         */
        private fun hyphenBefore(words: String): Int? {
            val hyphen = text.length - if (text.endsWith(' ')) 2 else 1
            val joins =
                hyphen >= 1 &&
                    text[hyphen] == '-' &&
                    text[hyphen - 1].isLetter() &&
                    words.trimStart().firstOrNull()?.isLowerCase() == true
            return hyphen.takeIf { joins }
        }

        /**
         * The paragraph's sentences, as Readium's speech reader splits them with [sentences], and
         * in [pieces] if they're too long to say at once, broken first at the start of each line in
         * them a part [startsPart] with: so the parts on either side find the same pieces, each
         * reading its own, though neither may read the whole sentence. It starts again empty.
         */
        fun end(sentences: TextTokenizer, startsPart: (Int) -> Boolean): List<Said> {
            val said =
                sentences
                    .tokenize(text.toString())
                    .flatMap { broken(it, startsPart) }
                    .flatMap(::pieces)
                    .mapNotNull { piece ->
                        val words = text.substring(piece.first, piece.last + 1)
                        val where =
                            GuideSentence(
                                line = lines[piece.first],
                                column = columns[piece.first],
                                endLine = lines[piece.last],
                                endColumn = columns[piece.last] + 1,
                            )
                        Said(words, where).takeIf { hasWords(words) }
                    }
            text.clear()
            return said
        }

        /**
         * [sentence], or if it's longer than [MOST_LETTERS], its stretches between the starts of
         * the lines in it a part [startsPart] with, without the spaces at their ends.
         */
        private fun broken(sentence: IntRange, startsPart: (Int) -> Boolean): List<IntRange> {
            if (sentence.last + 1 - sentence.first <= MOST_LETTERS) return listOf(sentence)
            val starts =
                (sentence.first + 1..sentence.last).filter { at ->
                    lines[at] != lines[at - 1] && startsPart(lines[at])
                }
            return (listOf(sentence.first) + starts)
                .zip(starts + (sentence.last + 1)) { start, end -> trimmed(start until end) }
                .filterNot(IntRange::isEmpty)
        }

        /** [stretch] of the text without the spaces it starts and ends with. */
        private fun trimmed(stretch: IntRange): IntRange {
            var start = stretch.first
            var last = stretch.last
            while (start <= last && text[start] == ' ') start++
            while (last >= start && text[last] == ' ') last--
            return start..last
        }

        /**
         * [sentence] in pieces of [MOST_LETTERS] at most, so the speech engine can say each, which
         * it can't past a few thousand letters: broken at a space where there's one.
         */
        private fun pieces(sentence: IntRange): List<IntRange> = buildList {
            var start = sentence.first
            while (sentence.last + 1 - start > MOST_LETTERS) {
                val space = text.lastIndexOf(' ', start + MOST_LETTERS)
                val end =
                    when {
                        space > start -> space
                        // Not between the halves of a letter outside Unicode's first plane.
                        text[start + MOST_LETTERS - 1].isHighSurrogate() -> start + MOST_LETTERS - 1
                        else -> start + MOST_LETTERS
                    }
                add(start until end)
                start = if (end == space) end + 1 else end
            }
            add(start..sentence.last)
        }

        private fun space(line: Int, column: Int) {
            if (text.isNotEmpty() && text.last() != ' ') append(' ', line, column)
        }

        private fun append(letter: Char, line: Int, column: Int) {
            if (text.length == lines.size) {
                lines = lines.copyOf(2 * lines.size)
                columns = columns.copyOf(2 * columns.size)
            }
            lines[text.length] = line
            columns[text.length] = column
            text.append(letter)
        }
    }

    companion object {
        /**
         * The most lines a part holds, and the most of the guide's bytes: as the speech reader
         * reads a part whole before it's read, in a time that grows as the square of its sentences,
         * about 300 sentences where they're short, as a walkthrough's are, or a table's rows, which
         * are one each. Parts are planned before their text is read, so these stand for counting
         * the sentences.
         */
        const val MOST_PART_LINES = 300
        const val MOST_PART_BYTES = 8 * 1024

        /** The most letters read at once, as the speech engine says what it's given whole. */
        const val MOST_LETTERS = 500

        /** How many parts' sentences are kept: the one being read, those either side, and one. */
        private const val KEPT_PARTS = 4

        /** The turn of a sentence read from where reading didn't start, which is never found. */
        private const val NO_TURN = -1

        /** The most bytes a blank line takes, its line break. */
        private const val BLANK_BYTES = 2

        /** How many letters of a paragraph there's room for at first. */
        private const val ROOM = 256

        /** What Readium's speech reader reads as a space, and what it leaves out. */
        private const val SPACES = " \t\n\u000C\r"
        private const val UNSEEN = "​­"

        /**
         * A row of marks the speech engine would name one by one, read as a gap: the same mark
         * three times or more, as a rule beside a heading has, or an arrow drawn long, or a dot
         * four times or more, as three are an ellipsis, with single spaces between them or none,
         * and with any arrowheads at either end, as ---> has; or a table's lines, drawn in box
         * drawing. Not ! or ?, which end a sentence however many there are.
         */
        private val ROW =
            Regex(
                """[<«←◀◄]*(?:\.(?: ?\.){3,}|([^\p{L}\p{M}\p{N}\p{C}\s.!?])(?: ?\1){2,}""" +
                    """|[\u2500-\u259F]+)[>»→▶►]*"""
            )

        /**
         * A tab, or dots leading across, between the words of a line: the columns of a table, or a
         * contents line's dots to its page.
         */
        private val COLUMN_GAPS = listOf("\t", "....")

        /**
         * Spaces between the words of a line, as between a table's columns, unless the line is
         * justified ([isJustified]).
         */
        private const val SPACED = "   "

        /** The spaces between two words of a line. */
        private val GAP = Regex("""(?<=\S) +(?=\S)""")

        /** How many gaps between its words a justified line has, at least. */
        private const val JUSTIFIED_GAPS = 4

        /** What ends a sentence, after which typists left two spaces. */
        private const val ENDS = ".!?:"

        /**
         * Dots leading across spaced out, or a bar, between the words of a line, which a sentence
         * can have too, as an ellipsis or a choice: so they're gaps only in a line that looks like
         * a table's row, with two or more, or one lined up with one on the line before or after.
         * Each comes with how many columns either side of that one it can be and still line up:
         * spaced dots are a column off the next row's, as the words before them are odd or even in
         * length.
         */
        private val TABLE_GAPS = mapOf(". . ." to 1, "|" to 0)

        /** The share of its paragraph's width a full line fills, at least. */
        private const val FULL = 0.75

        /** A double quote between letters or digits, as a banner's strokes have them. */
        private val QUOTED = Regex("""[\p{L}\p{N}]"+[\p{L}\p{N}]""")

        /** A capital after a small letter at the end, as a banner's dP stroke has. */
        private val CAPITAL_LAST = Regex("""\p{Ll}\p{Lu}$""")

        /** The letters and digits most banners are drawn in, as their strokes are shaped. */
        private const val STROKES = "dPYboO8"

        /**
         * How many letters around a part are read at least, unless a paragraph ends before: twice
         * as many as a sentence said at once, so one running on past them is broken at the edge.
         */
        private const val LOOK_LETTERS = 2 * MOST_LETTERS

        /** How many lines around a part are read first, twice as many each time more are needed. */
        private const val LOOK_LINES = 8

        /** How many times an o is drawn over and over in a stroke, at least. */
        private const val REPEATS = 3

        /** How long a bar of one letter in both cases is, at least, as MMmmmmMM is. */
        private const val BAR = 4

        /** Tildes drawn between a stroke's 8s and letters, as 88~~~b. has. */
        private const val TILDES = "~~"

        /** How many lines a banner takes, at least. */
        private const val BANNER_LINES = 3

        /**
         * How many lines either side of a line are read to know it: how wide its paragraph is, and
         * whether it's one of a banner's [BANNER_LINES].
         */
        private const val AROUND = BANNER_LINES - 1

        private const val LAST_ASCII = 0x7F

        private const val TAG = "SpokenGuide"

        /**
         * The first line of each of [index]'s parts, and then its line count: each part holds as
         * many lines as it can, up to [MOST_PART_LINES] and [MOST_PART_BYTES], but ends after the
         * last blank line in its last quarter if there's one, so a paragraph isn't split between
         * two parts.
         */
        private fun partsOf(index: GuideIndex): IntArray {
            fun bytesOf(line: Int) = index.endOf(line) - index.startOf(line)
            val starts = mutableListOf(0)
            var start = 0
            while (start < index.lines) {
                var end = start + 1
                var bytes = bytesOf(start)
                while (
                    end < index.lines &&
                        end - start < MOST_PART_LINES &&
                        bytes + bytesOf(end) <= MOST_PART_BYTES
                ) {
                    bytes += bytesOf(end++)
                }
                if (end < index.lines) {
                    val lastQuarter = start + (end - start) * 3 / 4
                    val blank =
                        (end - 1 downTo lastQuarter).firstOrNull { bytesOf(it) <= BLANK_BYTES }
                    if (blank != null) end = blank + 1
                }
                starts += end
                start = end
            }
            return starts.toIntArray()
        }

        /**
         * The sentences of a guide's [lines], the first of them line [first] of the guide [index]
         * is of, as they're read aloud. The lines with words, but for banners ([drawnLines]), one
         * after another, make paragraphs: a line split from the one before as too long goes on from
         * it ([GuideIndex.continues]), and otherwise a line carries on the one before as
         * [carriesOn] says, in a paragraph as wide as the widest line within [AROUND] lines of the
         * one before, or half the guide at least: so a narrow paragraph's lines are full, and every
         * part judges a line the same, whatever lines it reads around it, as they hold those
         * ([linesAround]). Each paragraph is split into sentences as Readium's speech reader splits
         * it, and those too long to say at once where a part [startsPart] too.
         */
        private fun sentencesIn(
            lines: List<String>,
            first: Int,
            index: GuideIndex,
            startsPart: (Int) -> Boolean,
        ): List<Said> {
            val sentences = sentencesIn(language = null)
            val drawn = drawnLines(lines)
            val lengths = lines.map { it.trim().length }
            fun isText(line: Int) = hasWords(lines[line]) && !drawn[line]
            val paragraph = SpokenText()
            val said = mutableListOf<Said>()
            var start = 0
            while (start < lines.size) {
                if (!isText(start)) {
                    start++
                    continue
                }
                var end = start + 1
                while (end < lines.size && isText(end)) end++
                fun widthAround(line: Int): Int {
                    val near = maxOf(start, line - AROUND)..minOf(end - 1, line + AROUND)
                    return maxOf(index.columns / 2, near.maxOf { lengths[it] })
                }
                for (line in start until end) {
                    val split = index.continues(first + line)
                    if (line > start && !split && !carriesOn(lines, line, widthAround(line - 1))) {
                        said += paragraph.end(sentences, startsPart)
                    }
                    paragraph.add(first + line, lines[line], split)
                }
                said += paragraph.end(sentences, startsPart)
                start = end
            }
            return said
        }

        /**
         * How many of [lines], from a part's edge outward, the sentences at that edge can run over:
         * those up to one without words, or past [LOOK_LETTERS] letters and [AROUND] more; null if
         * it takes more lines to say.
         */
        private fun reachOf(lines: List<String>): Int? {
            var letters = 0
            var at = 0
            while (at < lines.size && letters < LOOK_LETTERS && hasWords(lines[at])) {
                letters += lines[at].count(Char::isLetterOrDigit)
                at++
            }
            return when {
                letters >= LOOK_LETTERS -> (at + AROUND).takeIf { it <= lines.size }
                at < lines.size -> at
                else -> null
            }
        }

        /**
         * Whether line [at] of [lines] carries on the text of the line before, in a paragraph
         * [width] letters wide: not if either has gaps between its columns ([hasColumns]), as a
         * table's rows or the contents' lines do, even in lower case; and otherwise if it starts in
         * lower case, as a sentence carries on, or if the line before is full, as wide as its
         * paragraph nearly, as a paragraph wrapped to fit its width is, rather than short as a
         * heading or a list's line is.
         */
        private fun carriesOn(lines: List<String>, at: Int, width: Int): Boolean =
            when {
                hasColumns(lines, at - 1) || hasColumns(lines, at) -> false
                lines[at].trimStart().first().isLowerCase() -> true
                else -> lines[at - 1].trim().length >= width * FULL
            }

        /**
         * Whether line [at] of [lines] has gaps between its columns, as a table's or the contents'
         * lines do: a tab or dots leading across ([COLUMN_GAPS]), three spaces ([SPACED]), unless
         * the line is justified, or spaced dots or bars where it looks like a table's row
         * ([TABLE_GAPS]).
         */
        private fun hasColumns(lines: List<String>, at: Int): Boolean {
            val line = lines[at]
            val spaced = SPACED in line.trim() && !isJustified(lines, at)
            if (spaced || COLUMN_GAPS.any { it in line.trim() }) return true
            return TABLE_GAPS.any { (gap, slack) ->
                val places = line.indices.filter { line.startsWith(gap, it) }
                // Two that don't overlap, as a leader of spaced dots holds, however long.
                val two = places.size > 1 && places.last() - places.first() >= gap.length
                two ||
                    places.any { place ->
                        (place - slack..place + slack).any { column ->
                            lines.getOrNull(at - 1)?.startsWith(gap, column) == true ||
                                lines.getOrNull(at + 1)?.startsWith(gap, column) == true
                        }
                    }
            }
        }

        /**
         * Whether line [at] of [lines] is justified, its words spread out to fill it: with
         * [JUSTIFIED_GAPS] gaps between them at least, as even as they go, none more than a space
         * wider than another, a gap after a sentence's end counting a space less, as typists left
         * two there; and not lined up with the words of the line before or after, half of them or
         * more starting where words there do, as a table's columns are, though they're spaced out
         * evenly too.
         */
        private fun isJustified(lines: List<String>, at: Int): Boolean {
            val line = lines[at]
            val gaps = GAP.findAll(line).toList()
            val widths = gaps.map { gap ->
                gap.value.length - if (line[gap.range.first - 1] in ENDS) 1 else 0
            }
            if (gaps.size < JUSTIFIED_GAPS || widths.max() - widths.min() > 1) return false
            val starts = gaps.map { it.range.last + 1 }
            fun linedUp(other: String?): Boolean =
                other != null && starts.count { other.startsWordAt(it) } * 2 >= starts.size
            return !linedUp(lines.getOrNull(at - 1)) && !linedUp(lines.getOrNull(at + 1))
        }

        /** Whether a word starts at [column] of this line, after a space. */
        private fun String.startsWordAt(column: Int): Boolean =
            getOrNull(column - 1) == ' ' && getOrNull(column)?.isWhitespace() == false

        /**
         * Which of [lines] are drawn, as a banner is, in letters and numbers: those that look drawn
         * ([looksDrawn]) in a block of [BANNER_LINES] or more in a row, as a banner is. Fewer are
         * read, as codes or a list of numbers can look drawn too, and a code lost is worse than a
         * banner read aloud.
         */
        private fun drawnLines(lines: List<String>): BooleanArray {
            val looks = BooleanArray(lines.size) { looksDrawn(lines[it]) }
            val drawn = BooleanArray(lines.size)
            var start = 0
            while (start < lines.size) {
                var end = start
                while (end < lines.size && looks[end]) end++
                if (end - start >= BANNER_LINES) drawn.fill(true, start, end)
                start = end + 1
            }
            return drawn
        }

        /**
         * Whether [line] looks drawn: half of its words, its runs of letters and digits, or more
         * are strokes; or every one is, a capital drawn over and over counting as one, as banners
         * drawn in other letters have them (HH, EEEEEEE), though a move, a rank or a numeral can be
         * one (AA, SS, III), so only where there's nothing else on the line, and two at least, as a
         * banner's line draws several.
         */
        private fun looksDrawn(line: String): Boolean {
            val words = line.split(' ', '\t').filter { word -> word.any(Char::isLetterOrDigit) }
            if (words.isEmpty()) return false
            return words.count(::isStroke) * 2 >= words.size ||
                (words.size >= 2 && words.all { isStroke(it) || isStem(it) })
        }

        /** Whether [word] is a capital drawn over and over, as a banner's stem, as HH is. */
        private fun isStem(word: String): Boolean {
            val core = word.trim { !it.isLetterOrDigit() }
            return core.length >= 2 && core.first() in 'A'..'Z' && core.all { it == core.first() }
        }

        /**
         * Whether [word] is a stroke of a banner drawn in letters and numbers rather than a word.
         * Most banners are drawn in the same few, d, P, Y, b, o, O and 8 ([STROKES]), so a word of
         * only those is a stroke with a backtick, or a double quote between its letters, as `Ybo."
         * and 88"Yb are, two tildes, as 88~~~b. has, or ending in a capital after a small letter,
         * as dP does. So is a word going from letters to 8s and back, or the other way, as d88P,
         * 8bodP and MM88MMM do, but not one with other digits, as a code or a time has; and 8s over
         * and over, even twice, as 888 is, an o, as ooooo is, or a bar of one letter in both cases,
         * as MMmmmmMM is. Anything else is read, as words, numbers, codes and moves are. Banners
         * are drawn in ASCII, so a word with other letters is written, as Japanese, which a line's
         * chunk can be all one word of, its numbers and all.
         */
        private fun isStroke(word: String): Boolean {
            if (word.any { it.isLetter() && it.code > LAST_ASCII }) return false
            val core = word.trim { !it.isLetterOrDigit() }
            val marks = core.filter(Char::isLetterOrDigit)
            val switches =
                marks.zipWithNext().count { (one, next) -> one.isDigit() != next.isDigit() }
            val shaped =
                '`' in word ||
                    TILDES in core ||
                    QUOTED.containsMatchIn(core) ||
                    CAPITAL_LAST.containsMatchIn(core)
            return when {
                shaped && marks.all { it in STROKES } -> true
                switches >= 2 -> marks.all { !it.isDigit() || it == '8' }
                core.all { it == '8' } -> core.length >= 2
                else -> isDrawnOver(core)
            }
        }

        /**
         * Whether [core] is one letter drawn over and over, as a banner draws it: an o, as ooooo
         * is, or a bar in both cases with a capital at both ends, as MMmmmmMM is, which a word
         * drawn out, as Mmmm and Zzzz are, isn't.
         */
        private fun isDrawnOver(core: String): Boolean {
            val first = core.firstOrNull() ?: return false
            if (first in "oO") return core.length >= REPEATS && core.all { it == first }
            return core.length >= BAR &&
                core.all { it.equals(first, ignoreCase = true) } &&
                first.isUpperCase() &&
                core.last().isUpperCase() &&
                core.any(Char::isLowerCase)
        }

        /**
         * The XHTML Readium's speech reader reads for a part read in [turn]: each of its
         * [sentences] a paragraph whose id says the turn and where the sentence starts
         * ([SentenceId]), so a sentence's locator says which one it is. Readium unescapes the text
         * it reads once more than an XML parser does, so ampersands are escaped twice.
         */
        private fun xhtmlOf(sentences: List<Said>, turn: Int): String = buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append(
                """<html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>"""
            )
            for (said in sentences) {
                append("""<p id="${SentenceId(turn, said.where.line, said.where.column).id}">""")
                append(escape(said.text).replace("&", "&amp;")).append("</p>")
            }
            append("</body></html>")
        }
    }
}
