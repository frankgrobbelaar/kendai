package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.convert.CountingStream
import io.github.frankgrobbelaar.kendai.library.inUtf8
import io.github.frankgrobbelaar.kendai.library.matchKeyOf
import io.github.frankgrobbelaar.kendai.library.readUpTo
import io.github.frankgrobbelaar.kendai.library.strictDecoder
import io.github.frankgrobbelaar.kendai.library.xmlCharsetOf
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.Reader
import java.io.Writer
import java.nio.charset.Charset
import java.text.Normalizer
import java.util.Base64
import java.util.Locale

/**
 * Writes a book's details into an FB2: only its title-info changes, and a new cover's picture is
 * added as a binary after the others. Everything else is written as it was, character for
 * character, in UTF-8, whatever encoding the book was in, its declaration saying so.
 */
internal object Fb2DetailsWriter {
    /** Writes [details] into the FB2 [source] as a new FB2 at [to], telling [progress] how far. */
    fun write(source: File, details: NewDetails, to: File, progress: (Float) -> Unit = {}) {
        val (charset, mark) = source.inputStream().use { xmlCharsetOf(it.readUpTo(HEAD)) }
        val cover =
            CoverPicture.of(details.cover)?.let {
                CoverBinary(freeId(it.name, idsIn(source, charset, mark)), it)
            }
        val length = source.length().coerceAtLeast(1)
        reader(source, charset, mark) { progress(minOf(1f, it.toFloat() / length)) }
            .use { input ->
                to.bufferedWriter(Charsets.UTF_8).use { out ->
                    Fb2Copy(XmlTokens(input), out, details, cover).copy()
                }
            }
        progress(1f)
    }

    /** The ids the FB2's elements have, so a new one can be given one none of them has. */
    private fun idsIn(source: File, charset: Charset, mark: Int): Set<String> =
        reader(source, charset, mark) {}
            .use { input ->
                val tokens = XmlTokens(input)
                generateSequence(tokens::next)
                    .filterIsInstance<XmlToken.Start>()
                    .mapNotNull { XmlElement(it.text, it.name).attribute("id") }
                    .toSet()
            }

    private fun freeId(name: String, taken: Set<String>): String =
        generateSequence(1) { it + 1 }
            .map { if (it == 1) name else "$name-$it" }
            .first { it !in taken }

    /**
     * [source]'s text, past its byte order mark's [mark] bytes, in [charset]: failing on bytes that
     * aren't text in it, rather than change them. Tells [read] how many bytes it's read.
     */
    private fun reader(source: File, charset: Charset, mark: Int, read: (Long) -> Unit): Reader {
        val input = source.inputStream().buffered()
        try {
            repeat(mark) { input.read() }
            return InputStreamReader(CountingStream(input, read), strictDecoder(charset))
        } catch (e: IOException) {
            input.close()
            throw e
        }
    }

    /** Enough of an FB2's start to read its encoding from. */
    private const val HEAD = 1024
}

/** A new cover's [picture], to be the FB2's binary called [id]. */
private class CoverBinary(val id: String, val picture: CoverPicture)

/**
 * An FB2 written again, token by token, from [tokens] to [out], with [details] written into its
 * description and a new [cover]'s binary, if it has one, after the others.
 */
private class Fb2Copy(
    private val tokens: XmlTokens,
    private val out: Writer,
    private val details: NewDetails,
    private val cover: CoverBinary?,
) {
    private var root: XmlElement? = null
    private var described = false
    private var covered = cover == null

    fun copy() {
        var token = tokens.next()
        // The declaration's found after any white space before it, as its encoding is.
        while (token is XmlToken.Raw && token.kind == RawKind.Text && token.text.isBlank()) {
            out.write(token.text)
            token = tokens.next()
        }
        if (token != null && isDeclaration(token)) {
            out.write(inUtf8(token.text))
            token = tokens.next()
        }
        while (token != null) {
            write(token)
            token = tokens.next()
        }
        if (!described) throw IOException("No description")
        // A book whose end is missing still gets its cover, last.
        if (!covered) writeCover()
    }

    private fun write(token: XmlToken) {
        when {
            token is XmlToken.Start && root == null -> {
                root = XmlElement(token.text, token.name)
                out.write(token.text)
            }
            token is XmlToken.Start &&
                !described &&
                token.name.substringAfter(':') == DESCRIPTION -> describe(token)
            token is XmlToken.End && !covered && token.name == root?.name -> {
                writeCover()
                out.write(token.text)
            }
            else -> out.write(token.text)
        }
    }

    /** Writes the description [start] starts, with the details written into its title-info. */
    private fun describe(start: XmlToken.Start) {
        val description = XmlDocument.of(descriptionOf(start))
        val element = description.root ?: throw IOException("No description")
        TitleInfo(element, root ?: element).write(details, cover?.id)
        out.write(description.toString())
        described = true
    }

    /** The tokens of the description that [start] starts, to its end. */
    private fun descriptionOf(start: XmlToken.Start): List<XmlToken> {
        val gathered = mutableListOf<XmlToken>(start)
        var token: XmlToken = start
        while (!start.empty && !(token is XmlToken.End && token.name == start.name)) {
            token = tokens.next() ?: throw IOException("No end to the description")
            gathered += token
        }
        return gathered
    }

    /** Writes the new cover's binary, set in as the root's elements are. */
    private fun writeCover() {
        val cover = cover ?: return
        val picture = cover.picture
        val encoded = Base64.getMimeEncoder(LINE, "\n".toByteArray()).encodeToString(picture.bytes)
        val name = (root?.prefix ?: "") + "binary"
        val binary =
            XmlElement.of(
                name,
                "id" to cover.id,
                "content-type" to picture.mediaType,
                text = encoded,
            )
        out.write("$binary\n")
        covered = true
    }

    private companion object {
        const val DESCRIPTION = "description"

        /** How long each line of a binary is, as FB2 books have them. */
        const val LINE = 76
    }
}

/**
 * An FB2's title-info, in its [description], which the book's details are written into, with its
 * book's [root] element, which declares the namespaces its links use.
 */
private class TitleInfo(private val description: XmlElement, private val root: XmlElement) {
    private val info = description.child("title-info") ?: throw IOException("No title-info")
    private val prefix = info.prefix

    fun write(details: NewDetails, coverId: String?) {
        details.title?.let(::title)
        details.author?.let(::author)
        details.others?.let(::otherAuthors)
        details.series?.let(::sequence)
        coverId?.let(::coverpage)
    }

    private fun title(title: String) {
        val element = info.child("book-title")
        if (element != null) element.setText(title)
        else insertAfterLast(XmlElement.of(prefix + "book-title", text = title), BEFORE_TITLE)
    }

    /**
     * The first author's name, the one kendai reads, as its first and last names, as FB2 has each
     * ([namesOf]). What else it says, such as a home page, is kept.
     */
    private fun author(author: String) {
        val element = info.child("author")
        val names = namesOf(author, element)
        if (element == null) {
            insertAfterLast(authorCalled(author), listOf("genre"))
            return
        }
        // Named as they were, they stay as they are, middle name and all.
        if (nameOf(element) == author.trim()) return
        val old = element.elements.filter { it.local in NAMES }
        val first = old.firstOrNull()
        if (first == null) {
            names.asReversed().forEach { name ->
                element.elements.firstOrNull()?.let { element.insertBefore(name, it) }
                    ?: element.append(name)
            }
        } else {
            element.insertBefore(names[0], first)
            element.insertAfter(names[1], names[0])
            old.forEach(element::remove)
        }
    }

    /**
     * The book's authors after its first, made [others]: one named again stays as they are, and one
     * who isn't goes; each name left is a new author, after the last of them.
     */
    private fun otherAuthors(others: List<String>) {
        val authors = info.children("author")
        val keys = others.map(::matchKeyOf).toSet()
        val gone = authors.drop(1).filter { matchKeyOf(nameOf(it)) !in keys }
        gone.forEach(info::remove)
        val named = authors.map { matchKeyOf(nameOf(it)) }.toSet()
        var last = authors.lastOrNull { it !in gone }
        for (name in others.filter { matchKeyOf(it) !in named }) {
            val added = authorCalled(name)
            last?.let { info.insertAfter(added, it) } ?: insertAfterLast(added, listOf("genre"))
            last = added
        }
    }

    /** A new author called [name]. */
    private fun authorCalled(name: String): XmlElement =
        XmlElement.of(prefix + "author").apply { namesOf(name, null).forEach { append(it) } }

    /**
     * [author]'s name as FB2 has it: the last of its words its last name, with those before it that
     * start one, as Le Guin's and van Gogh's do, and the rest its first, a word at least. Where the
     * [old] author is the same person, named again, their last name keeps its length, as García
     * Márquez's, which no rule can tell from a middle name.
     */
    private fun namesOf(author: String, old: XmlElement?): List<XmlElement> {
        val words = author.trim().split(WHITE).filter { it.isNotEmpty() }
        val kept = lastNameLength(old, words)
        var last = if (kept != null) words.size - kept else maxOf(words.size - 1, 0)
        while (kept == null && last > 1 && words[last - 1].lowercase() in PARTICLES) last--
        return listOf(
            XmlElement.of(prefix + "first-name", text = words.take(last).joinToString(" ")),
            XmlElement.of(prefix + "last-name", text = words.drop(last).joinToString(" ")),
        )
    }

    /**
     * How many of [words] the [old] author's last name was, if [words] name them again: with their
     * last word, or with their first and the whole of the old last name among them, and more words
     * than it. Words match without their case or accents, as a name is most often typed again to
     * mend those. None if [words] are none.
     */
    private fun lastNameLength(old: XmlElement?, words: List<String>): Int? {
        fun wordsOf(local: String) =
            old?.child(local)?.text?.trim()?.split(WHITE).orEmpty().filter { it.isNotEmpty() }
        val last = wordsOf("last-name").map(::folded)
        val first = wordsOf("first-name").map(::folded)
        if (words.isEmpty()) return null
        val typed = words.map(::folded)
        val again =
            typed.last() == last.lastOrNull() ||
                (typed.first() == first.firstOrNull() && typed.containsAll(last))
        return last.size.takeIf { last.isNotEmpty() && again && it < words.size }
    }

    /**
     * A word as a name is matched again: without its case or accents, so "Marquez" is "Márquez".
     */
    private fun folded(word: String): String =
        Normalizer.normalize(word, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

    /**
     * An author's name as kendai reads it ([Fb2]): their first, middle and last names, or else the
     * nickname they write under.
     */
    private fun nameOf(author: XmlElement): String {
        fun part(local: String) = author.child(local)?.text?.trim().orEmpty()
        val name =
            listOf(part("first-name"), part("middle-name"), part("last-name"))
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        return name.ifEmpty { part("nickname") }
    }

    /**
     * The first sequence, the series kendai reads, which a blank name takes away; a number alone
     * goes into the one the book has, if it has one.
     */
    private fun sequence(series: NewSeries) {
        val name = series.name
        if (name?.isBlank() == true) return info.child("sequence")?.let(info::remove) ?: Unit
        val element =
            info.child("sequence")
                ?: name?.let { XmlElement.of(prefix + "sequence").also(info::append) }
                ?: return
        name?.let { element.setAttribute("name", it) }
        val number = series.number ?: return
        if (number.isBlank()) element.removeAttribute("number")
        else element.setAttribute("number", number)
    }

    /** The cover: the picture in the binary called [id], all the coverpage shows. */
    private fun coverpage(id: String) {
        val declared = prefixFor(Namespaces.XLINK, listOf(root, description, info))
        val image =
            if (declared != null) {
                XmlElement.of(prefix + "image", "${declared}href" to "#$id")
            } else {
                XmlElement.of(prefix + "image", "xmlns:l" to Namespaces.XLINK, "l:href" to "#$id")
            }
        val element = info.child("coverpage")
        if (element != null) {
            element.setChildren(listOf(image))
            return
        }
        val coverpage = XmlElement.of(prefix + "coverpage", children = listOf(image))
        val lang = info.child("lang")
        if (lang != null) info.insertBefore(coverpage, lang)
        else insertAfterLast(coverpage, BEFORE_COVER)
    }

    /**
     * Puts [element] after the last of title-info's elements called any of [before], which come
     * before it, as FB2's schema has them; first, if there's none of them.
     */
    private fun insertAfterLast(element: XmlElement, before: List<String>) {
        val last = info.elements.lastOrNull { it.local in before }
        val first = info.elements.firstOrNull()
        when {
            last != null -> info.insertAfter(element, last)
            first != null -> info.insertBefore(element, first)
            else -> info.append(element)
        }
    }

    private companion object {
        /** What an author's name is written in, all of which a new name takes the place of. */
        val NAMES = setOf("first-name", "middle-name", "last-name", "nickname")

        /** Words that start a last name, as in Le Guin, van Gogh or de la Mare, in lower case. */
        val PARTICLES =
            setOf(
                "da",
                "das",
                "de",
                "del",
                "della",
                "den",
                "der",
                "des",
                "di",
                "do",
                "dos",
                "du",
                "la",
                "le",
                "ten",
                "ter",
                "van",
                "von",
                "zu",
            )
        val WHITE = Regex("\\s+")
        val MARKS = Regex("\\p{Mn}+")
        val BEFORE_TITLE = listOf("genre", "author")
        val BEFORE_COVER = BEFORE_TITLE + listOf("book-title", "annotation", "keywords", "date")
    }
}
