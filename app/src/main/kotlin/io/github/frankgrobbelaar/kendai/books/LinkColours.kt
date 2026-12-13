package io.github.frankgrobbelaar.kendai.books

/**
 * The chapter [html] with its body saying what colour links are; or as it was if it has no body to
 * say it on, or one whose style can't take it. Each byte is read as a letter of Latin-1 and written
 * back the same, so a chapter in UTF-8, or any encoding that writes its tags in ASCII, keeps every
 * other byte as it was.
 *
 * Overriding a book's colours, as on a dark page or in e-ink, Readium 3.4.0 colours links like the
 * text and links already followed like the page, so those vanish; and a link counts as followed as
 * soon as Readium has the chapter it goes to ready, before the reader goes there. So each chapter's
 * body says that both are the link colour Readium is given, which only counts while Readium
 * overrides the colours. A style sheet would say it more plainly, but Readium leaves its own look
 * off a book whose chapters have style sheets.
 */
internal fun withLinkColours(html: ByteArray): ByteArray {
    val text = String(html, Charsets.ISO_8859_1)
    val body = BODY.find(text) ?: return html
    // Only the body's tag is searched, as a search through the chapter copies it for each match.
    val tag = body.value
    val style =
        ATTRIBUTE.findAll(tag, BODY_OPENS.length)
            .takeWhile { it.range.last < tag.lastIndex }
            .firstOrNull { it.groupValues[1].equals("style", ignoreCase = true) }
    val value = style?.groups?.get(2)
    val (at, words) =
        when {
            style == null -> body.range.first + BODY_OPENS.length to " style=\"$LINK_COLOURS\""
            value != null && value.value.first() in QUOTES ->
                body.range.first + value.range.first + 1 to LINK_COLOURS
            // A style with no quotes, or none at all, is left alone rather than spoilt.
            else -> return html
        }
    return text.replaceRange(at, at, words).toByteArray(Charsets.ISO_8859_1)
}

private const val BODY_OPENS = "<body"

/** The chapter's body tag, which may have a `>` in the quotes of an attribute. */
private val BODY = Regex("""<body(?=[\s/>])(?:"[^"]*"|'[^']*'|[^'">])*>""", RegexOption.IGNORE_CASE)

/** An attribute of a tag: its name, and its value, quoted or not, if it has one. */
private val ATTRIBUTE = Regex("""\s+([^\s=/>"']+)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s"'=<>`]+))?""")

private val QUOTES = setOf('"', '\'')

/** The links' colours, from the colour Readium is given for links. */
private const val LINK_COLOURS =
    "--USER__linkColor: var(--RS__linkColor); --USER__visitedColor: var(--RS__visitedColor); "
