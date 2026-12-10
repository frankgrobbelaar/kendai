package io.github.frankgrobbelaar.kendai.books

import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.map

/**
 * [resource], one of a book's files, at [url], as kendai serves it to Readium: a chapter with a
 * head, if it has none ([withHead]), and its links coloured ([withLinkColours]).
 */
internal fun asServed(url: Url, resource: Resource): Resource =
    if (url.extension?.value?.lowercase() in CHAPTERS) {
        resource.map { Try.success(withLinkColours(withHead(it))) }
    } else {
        resource
    }

/**
 * The chapter [html] with an empty head, if it has none, just after its html tag, or at its start
 * if it has none either; or as it was if it has a head. Readium 3.4.0 writes its look into a
 * chapter's head as it serves it, and gives up on a chapter without one: the page stays blank, and
 * never says where it is. A chapter needs a head to be valid, but a browser shows one without, so
 * such books are about. Each byte is read as a letter of Latin-1 and written back the same, as
 * [withLinkColours] does, so every other byte is kept.
 */
internal fun withHead(html: ByteArray): ByteArray {
    val text = String(html, Charsets.ISO_8859_1)
    if (HEAD.containsMatchIn(text)) return html
    val at = HTML.find(text)?.let { it.range.last + 1 } ?: 0
    return text.replaceRange(at, at, "<head></head>").toByteArray(Charsets.ISO_8859_1)
}

private val CHAPTERS = setOf("xhtml", "html", "htm", "xht")

/** A head's tag, which a header's isn't. */
private val HEAD = Regex("""<head(?=[\s/>])""", RegexOption.IGNORE_CASE)

/** The chapter's html tag, which may have a `>` in the quotes of an attribute. */
private val HTML = Regex("""<html(?=[\s/>])(?:"[^"]*"|'[^']*'|[^'">])*>""", RegexOption.IGNORE_CASE)
