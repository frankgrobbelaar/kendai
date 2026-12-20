package io.github.frankgrobbelaar.kendai.library

import android.util.Log
import io.github.frankgrobbelaar.kendai.convert.DocumentConverter
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.Source
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParserException

/**
 * One of a book's authors: their [name] as the book writes it, and the name to sort them by, as
 * "Doyle, Arthur Conan", if the book gives one.
 */
data class Author(val name: String, val sortName: String = "")

/** What a book says about itself. */
data class Details(
    val title: String,
    /**
     * Its author as the library shows it: the first the book names, or the whole of a comic's or a
     * PDF's one line of them.
     */
    val author: String = "",
    val series: String = "",
    val seriesIndex: Double? = null,
    /** The book's number in its series as the book writes it: 2, 2.5 or, in a comic, 1A. */
    val seriesNumber: String = "",
    /** The first lines of a plain-text guide, to draw its cover from. */
    val excerpt: String = "",
    /** Every author the book names, each once, in its order. */
    val authors: List<Author> = authorsIn(author),
    /** What the book says it's about, as plain text, its paragraphs parted by blank lines. */
    val description: String = "",
    /** The language the book says it's written in, as it writes it: "en", "en-GB" or "eng". */
    val language: String = "",
)

/**
 * A book's [written] description as plain text, each paragraph on a line of its own with a blank
 * line between: many books write theirs in HTML, as Calibre does, which is read for its text, its
 * paragraphs and line breaks parting it; in plain text, each line is a paragraph.
 */
internal fun descriptionOf(written: String): String {
    val text =
        if ('<' in written) {
            val body = Jsoup.parseBodyFragment(written).body()
            body.select(BLOCKS).forEach { it.prependText(PARAGRAPH) }
            body.wholeText()
        } else {
            written.replace("\n", PARAGRAPH)
        }
    return text.split(PARAGRAPH).map(::tidy).filter { it.isNotEmpty() }.joinToString("\n\n")
}

/** What parts the paragraphs of a description written in HTML. */
private const val BLOCKS = "br, p, div, li, blockquote, h1, h2, h3, h4, h5, h6, tr"

/** Unicode's paragraph separator, which marks where one ends as a description's read. */
private const val PARAGRAPH = "\u2029"

/** A book's place in its series, from its [number] as the book writes it, if that's a number. */
internal fun seriesIndexOf(number: String): Double? =
    number.toDoubleOrNull()?.takeIf { it.isFinite() }

/**
 * A book's number in its series as the book writes it, but a whole number written with decimals, as
 * Calibre writes every number ("5.0"), as the whole number it is ("5"), as kendai kept numbers
 * before. "1.5" and "1A" stay as they're written.
 */
internal fun seriesNumberOf(written: String): String {
    val number = written.trim()
    return WHOLE_NUMBER.matchEntire(number)?.groupValues?.get(1) ?: number
}

private val WHOLE_NUMBER = Regex("""(-?[0-9]+)[.,]0+""")

/** ComicInfo.xml's Writer parts the comic's writers with commas. */
internal const val COMIC_AUTHORS = ','

/**
 * A PDF's Author parts its authors, by habit, with semicolons: its commas often part a surname from
 * the rest of a name, as in "Doyle, Arthur Conan". Without one, it can list them ([listedIn]).
 */
internal const val PDF_AUTHORS = ';'

/**
 * How [format] parts the authors on its one line of them: a comic's and a PDF's do; the others name
 * each author on their own.
 */
internal fun authorSeparatorOf(format: BookFormat): Char? =
    when (format) {
        BookFormat.Cbz,
        BookFormat.Cbr,
        BookFormat.Cb7,
        BookFormat.Cbt -> COMIC_AUTHORS
        BookFormat.Pdf -> PDF_AUTHORS
        else -> null
    }

/**
 * The authors named in [line], parted by [separator] where the book's format parts them so: each
 * once, however its name is spaced or cased, with its spaces tidied.
 */
internal fun authorsIn(line: String, separator: Char? = null): List<Author> {
    val names =
        when {
            separator == null -> listOf(line)
            separator == PDF_AUTHORS && separator !in line -> listedIn(line) ?: listOf(line)
            else -> line.split(separator)
        }
    return tidied(names.map(::Author))
}

/**
 * The names a PDF's Author lists with commas or "and", as in "Neil Gaiman and Terry Pratchett", if
 * each is a person's whole name: two words or more, each starting with a capital, the last no
 * initial. Else null, as a comma there more often parts a surname from the rest of one name, as in
 * "Doyle, Arthur Conan" and "Le Guin, Ursula K.", and "and" joins a name as often, as in "Simon and
 * Garfunkel" and "Department of Health and Social Care". Two parted by a comma alone are one name,
 * as they're as often a surname and the rest of the name in full, as in "Le Guin, Ursula Kroeber",
 * or a name and what its person is, as in "Jane Doe, Product Manager".
 */
private fun listedIn(line: String): List<String>? {
    if (LISTED.findAll(line).singleOrNull()?.value?.trim() == ",") return null
    return line
        .split(LISTED)
        .map(::tidy)
        .filter { it.isNotEmpty() }
        .takeIf { names -> names.size > 1 && names.all(::wholeName) }
}

private fun wholeName(name: String): Boolean {
    val words = name.split(' ')
    return words.size > 1 &&
        words.all { it.first().isUpperCase() } &&
        !INITIAL.matches(words.last())
}

/** What a list of names parts them with: a comma, "and" or "&", or a comma and either. */
private val LISTED = Regex("""\s*,\s*(?:(?:and|&)\s+)?|\s+(?:and|&)\s+""", RegexOption.IGNORE_CASE)

/** An initial: a letter on its own, with or without its full stop. */
private val INITIAL = Regex("""\p{L}\.?""")

/**
 * [authors] with their spaces tidied, each once however its name is spaced or cased, leaving out
 * those without a name.
 */
internal fun tidied(authors: List<Author>): List<Author> =
    authors
        .map { Author(tidy(it.name), tidy(it.sortName)) }
        .filter { it.name.isNotEmpty() }
        .distinctBy { matchKeyOf(it.name) }

/** [name] trimmed, with each run of spaces inside it one space. */
internal fun tidy(name: String): String = name.trim().replace(SPACES, " ")

/**
 * What a name is matched by, so spellings that differ only in their spaces, their case or how their
 * accents are encoded are one name: "Ursula K. Le Guin" and "ursula k. le guin".
 */
internal fun matchKeyOf(name: String): String =
    tidy(Normalizer.normalize(name, Normalizer.Form.NFC)).lowercase(Locale.ROOT)

private val SPACES = Regex("\\s+")

/** A book's details, and its cover picture as the book holds it, if it has one. */
class Found(val details: Details, val cover: ByteArray? = null)

/**
 * Reads what a book's file says about itself: the title, author and series, and the cover. What
 * can't be read, from a damaged file or a format not read yet, falls back to the file's name, so
 * the book is still in the library.
 */
object BookDetails {
    // Books are whatever people have on their devices, damaged and odd ones included. One that a
    // reader trips over in a way nobody foresaw is still a book, named after its file; without
    // this, kendai would stop at it on every look, each time it opened.
    fun read(file: File, format: BookFormat): Found =
        try {
            FileSource(file).use { read(it, file.name, format) }
        } catch (_: IOException) {
            Found(Details(title = titleFromName(file.name)))
        }

    /**
     * The details of the book called [name] that [source] reads: a file on the device, or on a
     * server, read a part at a time.
     */
    fun read(source: Source, name: String, format: BookFormat): Found =
        readOrNull(source, name, format, cover = true) ?: Found(Details(titleFromName(name)))

    /**
     * The details alone of the book called [name] that [source] reads, never its cover, as a book
     * kendai knows is read again: null where they can't be read, as from a damaged file, where
     * [read] falls back to the file's name.
     */
    fun readAgain(source: Source, name: String, format: BookFormat): Details? =
        readOrNull(source, name, format, cover = false)?.details

    /**
     * What the book called [name] that [source] reads says of itself beyond what the library keeps
     * ([About]): its description and language, and a PDF's or a comic's pages, counted as its
     * reader counts them, unless that takes reading a server's file whole, or unpacking an archive
     * whole ([ComicDetails.pagesOf]). A PDF's description is its Subject, as XMP's description is
     * written to it. A comic's pages that can't be counted leave the rest. [checkWanted] throws
     * once they're no longer wanted, as when Details closes: it's checked before the pages are
     * counted, and between an archive's entries. Null where nothing can be read, as from a damaged
     * file.
     */
    fun aboutOf(
        source: Source,
        name: String,
        format: BookFormat,
        checkWanted: () -> Unit = {},
    ): About? {
        if (format == BookFormat.Pdf) return guarded(name) { PdfDetails.aboutOf(source) }
        val fallback = Details(title = titleFromName(name))
        val details =
            guarded(name) { readAs(format, source, name, fallback, cover = false, checkWanted) }
        val pages =
            if (format.kind != BookKind.Comic) null
            else
                guarded(name) {
                    checkWanted()
                    ComicDetails.pagesOf(source)
                }
        if (details == null && pages == null) return null
        val said = details?.details
        return About(said?.description.orEmpty(), said?.language.orEmpty(), pages)
    }

    private fun readOrNull(source: Source, name: String, format: BookFormat, cover: Boolean) =
        guarded(name) { readAs(format, source, name, Details(title = titleFromName(name)), cover) }

    /** What [read] reads of the book called [name], or null where it can't be read. */
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> guarded(name: String, read: () -> T): T? =
        try {
            read()
        } catch (e: CancellationException) {
            // No longer wanted: not a failure to read them.
            throw e
        } catch (_: IOException) {
            null
        } catch (_: XmlPullParserException) {
            null
        } catch (_: IllegalArgumentException) {
            // A cover that isn't valid Base64.
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't read the details of $name", e)
            null
        } catch (e: OutOfMemoryError) {
            // What reading them took is let go of as this returns, as a conversion's is.
            Log.w(TAG, "Not enough memory to read the details of $name", e)
            null
        }

    private fun readAs(
        format: BookFormat,
        source: Source,
        name: String,
        fallback: Details,
        cover: Boolean,
        checkWanted: () -> Unit = {},
    ): Found =
        when (format) {
            BookFormat.Epub -> Zip.of(source).use { Epub.read(it, fallback, cover) }
            BookFormat.Fb2 -> Fb2.read(source, fallback, cover)
            BookFormat.Pdf -> PdfDetails.read(source, fallback, cover)
            BookFormat.Cbz,
            BookFormat.Cbr,
            BookFormat.Cb7,
            BookFormat.Cbt -> ComicDetails.read(source, fallback, cover, checkWanted)
            BookFormat.Txt -> Found(fallback.copy(excerpt = PlainText.excerptOf(source)))
            // A document's title as its book has it, read from its start.
            BookFormat.Markdown ->
                Found(
                    fallback.copy(
                        title = DocumentConverter.markdownTitleOf(source) ?: fallback.title
                    )
                )
            BookFormat.Html ->
                Found(
                    fallback.copy(
                        title = DocumentConverter.htmlTitleOf(source, name) ?: fallback.title
                    )
                )
            BookFormat.Mobi,
            BookFormat.Azw,
            BookFormat.Azw3 -> KindleDetails.read(source, fallback, cover)
        }

    /** A title from a file's name: without its extension, with underscores as spaces. */
    internal fun titleFromName(name: String): String =
        tidy(name.substringBeforeLast('.').replace('_', ' ')).ifEmpty { name }

    private const val TAG = "BookDetails"
}
