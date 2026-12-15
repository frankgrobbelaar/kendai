package io.github.frankgrobbelaar.kendai.library

import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/**
 * A pull parser for XML from a book, which can hold anything. A book's own DTD is skipped, so it
 * can't define entities that expand without end. A [forgiving] parser also reads past the mistakes
 * of FB2 books made by hand: namespace prefixes nobody declared, HTML's names for characters, and
 * tags closed out of order.
 */
internal fun bookXmlParser(forgiving: Boolean = false): XmlPullParser =
    Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        if (forgiving) {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setFeature(RELAXED, true)
        }
    }

/**
 * The value of the current tag's attribute called [name], whatever its namespace prefix: `href` is
 * `l:href` or `xlink:href`, and `file-as` is `opf:file-as`.
 */
internal fun XmlPullParser.attribute(name: String): String? =
    (0 until attributeCount)
        .firstOrNull { local(getAttributeName(it)) == name }
        ?.let(::getAttributeValue)

/** Android's parser's own feature for reading XML that isn't quite well formed. */
private const val RELAXED = "http://xmlpull.org/v1/doc/features.html#relaxed"
