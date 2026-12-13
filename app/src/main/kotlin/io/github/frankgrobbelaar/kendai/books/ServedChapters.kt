package io.github.frankgrobbelaar.kendai.books

import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.map

/**
 * [resource], one of a book's files, at [url], as kendai serves it to Readium: a chapter with a
 * head Readium can write into ([withHead]), and its links coloured ([withLinkColours]). It's a
 * chapter if the book says it's HTML, its [mediaType], as Readium tells which files to write into;
 * or, if the book doesn't say what it is, if its name does.
 */
internal fun asServed(url: Url, mediaType: MediaType?, resource: Resource): Resource =
    if (mediaType?.isHtml ?: (url.extension?.value?.lowercase() in CHAPTERS)) {
        resource.map { Try.success(withLinkColours(withHead(it))) }
    } else {
        resource
    }

/**
 * The chapter [html] with an empty head just after its html tag, if it has no [HEAD_END]; or as it
 * was if it has one, or has no html tag. Readium 3.4.0 writes its look into a chapter as it serves
 * it, just before the first [HEAD_END], and gives up on a chapter without one: the page stays
 * blank, and never says where it is. A chapter needs a head to be valid, but a browser shows one
 * without, or with a head closed in its own tag, with a space before its `>`, or, in HTML, never
 * closed, so such books are about; an empty head before a chapter's own changes nothing it shows.
 * Readium needs the html tag too, and a head before an XML declaration would spoil the chapter, so
 * one without stays as it is. Each byte is read as a letter of Latin-1 and written back the same,
 * as [withLinkColours] does, so every other byte is kept.
 */
internal fun withHead(html: ByteArray): ByteArray {
    val text = String(html, Charsets.ISO_8859_1)
    if (text.contains(HEAD_END, ignoreCase = true)) return html
    val at = HTML.find(text)?.range?.last?.plus(1) ?: return html
    return text.replaceRange(at, at, "<head></head>").toByteArray(Charsets.ISO_8859_1)
}

private val CHAPTERS = setOf("xhtml", "html", "htm", "xht")

/** The end of a head as Readium looks for it, just as it's written here, in any case. */
private const val HEAD_END = "</head>"

/** The chapter's html tag, which may have a `>` in the quotes of an attribute. */
private val HTML = Regex("""<html(?=[\s/>])(?:"[^"]*"|'[^']*'|[^'">])*>""", RegexOption.IGNORE_CASE)
