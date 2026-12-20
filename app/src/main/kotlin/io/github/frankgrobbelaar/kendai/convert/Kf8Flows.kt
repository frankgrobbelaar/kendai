package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Epub
import io.github.frankgrobbelaar.kendai.library.local
import java.io.IOException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser

/**
 * The flows of a KF8 book after its text: its style sheets, each with its links to fonts, pictures
 * and other sheets made `kindle:` addresses, and the SVG pictures its pages show. Numbered from 1
 * in the order they're first linked to, each written once; [resources] holds the fonts and
 * pictures.
 */
internal class Kf8Flows(private val epub: EpubSource, private val resources: MobiImages) {
    private val numbers = mutableMapOf<String, Int?>()
    private val flows = mutableListOf<ByteArray>()

    /** The flows, in order. */
    val all: List<ByteArray>
        get() = flows

    /** The address of the style sheet at [path], or null if the book doesn't have it. */
    fun styleSheet(path: String): String? =
        flow("sheet:$path", CSS, { read(path) }) {
            css(String(it, Charsets.UTF_8), path).toByteArray()
        }

    /** The address of a page's own [styles], which the file at [path] holds. */
    fun styles(styles: String, path: String): String {
        // The same styles from the same folder link to the same places: they're one flow.
        val key = "styles:${path.substringBeforeLast('/', "")}:$styles"
        return checkNotNull(
            flow(key, CSS, { styles.toByteArray() }) { css(styles, path).toByteArray() }
        )
    }

    /** The address of the SVG picture at [path], or null if it's missing or isn't one. */
    fun svg(path: String): String? =
        flow("svg:$path", SVG, { read(path)?.takeIf(::isSvg) }) { svgOf(it, path) }

    /** The address of the picture at [path], or null if it's missing or can't be shown. */
    fun pictureOf(path: String): String? =
        resources.numberOf(path)?.let { Kf8Address.embed(it, resources.typeOf(it)) }

    /**
     * [css], which the file at [path] holds, with its links made addresses: to other sheets, which
     * become flows, and to fonts and pictures, which become resources.
     */
    fun css(css: String, path: String): String {
        val imported =
            IMPORT.replace(css) { match ->
                val href = match.groupValues[2].ifEmpty { match.groupValues[4] }
                targetOf(href, path)?.let(::styleSheet)?.let { "@import url($it)" } ?: match.value
            }
        return URL.replace(imported) { match ->
            val target = targetOf(match.groupValues[2], path)
            val font = target?.let(resources::fontNumberOf)
            when {
                // What the sheet says of a font's format goes, as a WOFF font is made TrueType.
                font != null -> "url(${Kf8Address.embed(font)})"
                else -> target?.let(::pictureOf)?.let { "url($it)${match.groupValues[FORMAT]}" }
            } ?: match.value
        }
    }

    /** Where [href], in the file at [path], leads in the book; null for nowhere in it. */
    fun targetOf(href: String, path: String): String? {
        val bare = href.trim().substringBefore('#').substringBefore('?')
        return if (bare.isEmpty() || EXTERNAL.containsMatchIn(bare)) null
        else Epub.resolve(path, bare)
    }

    /**
     * The address of the flow called [key], of media [type], made by [made] from what [read] gives
     * the first time; null if it gave nothing.
     */
    private fun flow(
        key: String,
        type: String,
        read: () -> ByteArray?,
        made: (ByteArray) -> ByteArray,
    ): String? {
        if (key !in numbers) numbers[key] = read()?.let { add(key, it, made) }
        return numbers.getValue(key)?.let { Kf8Address.flow(it, type) }
    }

    private fun add(key: String, source: ByteArray, made: (ByteArray) -> ByteArray): Int {
        flows += ByteArray(0)
        val number = flows.size
        // Numbered before it's made, so a sheet that imports itself links to itself.
        numbers[key] = number
        flows[number - 1] = made(source)
        return number
    }

    /** The SVG picture [bytes], at [path], with the pictures it shows made addresses. */
    private fun svgOf(bytes: ByteArray, path: String): ByteArray {
        val svg = Jsoup.parse(String(bytes, Charsets.UTF_8), "", Parser.xmlParser())
        svg.outputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.xml)
        for (image in svg.select("image")) {
            for (attribute in image.attributes().map { it.key }.filter { local(it) == "href" }) {
                targetOf(image.attr(attribute), path)?.let(::pictureOf)?.let {
                    image.attr(attribute, it)
                }
            }
        }
        return svg.outerHtml().toByteArray()
    }

    /** Whether [bytes] hold an `<svg>`, after however long a comment or DOCTYPE. */
    private fun isSvg(bytes: ByteArray): Boolean = String(bytes, Charsets.UTF_8).contains("<svg")

    private fun read(path: String): ByteArray? =
        try {
            epub.bytesOf(path)
        } catch (_: IOException) {
            // A file too big to read is left out, as one that's missing is.
            null
        }

    private companion object {
        const val CSS = "text/css"
        const val SVG = "image/svg+xml"
        val EXTERNAL = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
        // A link stops at a bracket, its own or the next's, so a sheet that only starts them is
        // read once, rather than again from each start.
        val IMPORT = Regex("""@import\s+(?:url\(\s*(['"]?)([^'"()]*)\1\s*\)|(['"])([^'"]*)\3)""")

        /** A link in a sheet, and what a font's source says of its format after it. */
        val URL =
            Regex("""url\(\s*(['"]?)([^'"()]*)\1\s*\)(\s*format\(\s*(['"]?)[^'"()]*\4\s*\))?""")

        /** The group of [URL] that holds what a font's source says of its format. */
        const val FORMAT = 3
    }
}

/** The `kindle:` addresses a KF8 book's links are made of, with their numbers in base 32. */
internal object Kf8Address {
    /** The resource numbered [number], counting from 1, a picture of media [type] or a font. */
    fun embed(number: Int, type: String? = null): String =
        "kindle:embed:${base32(number, NUMBER)}" + type?.let { "?mime=$it" }.orEmpty()

    /** The flow numbered [number], whose media is [type]. */
    fun flow(number: Int, type: String): String = "kindle:flow:${base32(number, NUMBER)}?mime=$type"

    /** What follows `kindle:pos:fid:` for a place [offset] bytes into the fragment [fragment]. */
    fun position(fragment: Int, offset: Int): String =
        "${base32(fragment, NUMBER)}:off:${base32(offset, OFFSET)}"

    /** [value] in base 32, the digits 0-9 and A-V, at least [digits] of them. */
    fun base32(value: Int, digits: Int = 1): String =
        value.toString(BASE).uppercase().padStart(digits, '0')

    private const val BASE = 32
    private const val NUMBER = 4
    private const val OFFSET = 10
}
