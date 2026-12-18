package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.books.comicPagesOf
import io.github.frankgrobbelaar.kendai.books.isComicInfo
import java.io.File
import java.io.IOException

/**
 * Writes a book's details into a CBZ's ComicInfo.xml, made if it hasn't one: its other files, every
 * page among them, are copied as they're stored, byte for byte.
 *
 * A comic's cover is one of its pages, marked as the front cover in ComicInfo.xml's list of pages,
 * as its schema has it, rather than moved to the front: every page stays where it is, and a reader
 * that doesn't read the mark shows the first page, as it did before.
 */
internal object CbzDetailsWriter {
    /** Writes [details] into the CBZ [source] as a new CBZ at [to], telling [progress] how far. */
    fun write(source: File, details: NewDetails, to: File, progress: (Float) -> Unit = {}) {
        ZipRewrite(source).use { zip ->
            val name = zip.names.find(::isComicInfo) ?: COMIC_INFO
            val old = zip.bytesOf(name)?.let(::comicInfoTextOf)
            val pages = comicPagesOf(zip.names).size
            val cover = (details.cover as? NewCover.Page)?.index?.takeIf { it in 0 until pages }
            val xml = comicInfoWith(old, details, cover)
            zip.writeTo(to, listOf(NewEntry(name, xml.toByteArray())), progress = progress)
        }
    }

    private const val COMIC_INFO = "ComicInfo.xml"

    /** [bytes], a ComicInfo.xml, as text, or null if they aren't text in the encoding it says. */
    private fun comicInfoTextOf(bytes: ByteArray): String? =
        try {
            xmlTextOf(bytes)
        } catch (_: IOException) {
            null
        }
}

/**
 * [xml], a comic's ComicInfo.xml, or a new one if it's null, blank or no ComicInfo.xml at all, as
 * one a tool left broken, with [details] written into it: the title, the writer, the series and the
 * comic's number in it, and the page at [cover], counting from 0, its front cover, if it's given.
 * What it says besides is kept as it's written.
 */
internal fun comicInfoWith(xml: String?, details: NewDetails, cover: Int?): String {
    // One that's blank or isn't a ComicInfo.xml is started afresh, rather than fail the job.
    val document =
        xml?.let(XmlDocument::parse)?.takeIf { it.root?.local == "ComicInfo" }
            ?: XmlDocument.parse(NEW_COMIC_INFO)
    val root = checkNotNull(document.root)
    val info = ComicInfo(root)
    details.title?.let { info.field("Title", it) }
    details.author?.let { info.field("Writer", it) }
    details.series?.let { series ->
        series.name?.let { info.field("Series", it) }
        // A blank series takes its number with it; a number alone goes into the series there is.
        val number = if (series.name?.isBlank() == true) "" else series.number
        if (number != null && (number.isBlank() || info.has("Series"))) {
            info.field("Number", number)
        }
    }
    cover?.let(info::frontCover)
    return declaredUtf8(document.toString())
}

/**
 * [xml], a comic's ComicInfo.xml, for the comic once it has [pages] pages: the page count said
 * again, and the list of its pages left out, as they've moved, been split or been left out; and
 * said to be in UTF-8, as it's written. Everything else, such as its series or whether it's read
 * right to left, stays.
 */
internal fun comicInfoFor(xml: String, pages: Int): String =
    declaredUtf8(xml.replace(PAGE_LIST, "").replace(PAGE_COUNT, "<PageCount>$pages</PageCount>"))

private val PAGE_LIST =
    Regex("""\s*<Pages\s*/>|\s*<Pages>.*?</Pages>""", RegexOption.DOT_MATCHES_ALL)
private val PAGE_COUNT = Regex("""<PageCount>\s*\d*\s*</PageCount>""")

/**
 * A ComicInfo.xml's [root], whose fields are written in place, or in their place if they're new.
 */
private class ComicInfo(private val root: XmlElement) {
    /** Whether it has a field called [name]. */
    fun has(name: String): Boolean = root.child(name) != null

    /** Makes the field called [name] hold [value]; a blank one takes the field away. */
    fun field(name: String, value: String) {
        val element = root.child(name)
        when {
            value.isBlank() -> element?.let(root::remove)
            element != null -> element.setText(value)
            else -> insert(XmlElement.of(name, text = value))
        }
    }

    /**
     * Marks the page at [index] as the front cover, and no other: the page's own entry in the list
     * of pages, if it has one, or one of its own, in the order the pages come.
     */
    fun frontCover(index: Int) {
        val pages = root.child("Pages") ?: XmlElement.of("Pages").also(::insert)
        var marked = false
        for (page in pages.children("Page")) {
            val types = page.attribute("Type")?.split(SPACE)?.filter { it.isNotEmpty() }.orEmpty()
            if (page.attribute("Image")?.trim()?.toIntOrNull() == index) {
                // A page is a story page unless it says otherwise, as a cover now does.
                page.setAttribute(
                    "Type",
                    (listOf(FRONT_COVER) + (types - FRONT_COVER - STORY)).joinToString(" "),
                )
                marked = true
            } else if (FRONT_COVER in types) {
                val kept = types - FRONT_COVER
                if (kept.isEmpty()) page.removeAttribute("Type")
                else page.setAttribute("Type", kept.joinToString(" "))
            }
        }
        if (marked) return
        val page = XmlElement.of("Page", "Image" to index.toString(), "Type" to FRONT_COVER)
        val after =
            pages.children("Page").firstOrNull {
                (it.attribute("Image")?.trim()?.toIntOrNull() ?: -1) > index
            }
        if (after != null) pages.insertBefore(page, after) else pages.append(page)
    }

    /** Puts [element], a field, where ComicInfo's schema has it, among those there are. */
    private fun insert(element: XmlElement) {
        val at = ORDER.indexOf(element.name)
        val fields = root.elements
        val before = fields.lastOrNull { ORDER.indexOf(it.name) in 0 until at }
        val after = fields.firstOrNull { ORDER.indexOf(it.name) > at }
        when {
            before != null -> root.insertAfter(element, before)
            after != null -> root.insertBefore(element, after)
            else -> root.append(element)
        }
    }

    private companion object {
        const val FRONT_COVER = "FrontCover"
        const val STORY = "Story"
        val SPACE = Regex("\\s+")

        /** ComicInfo.xml's fields, in the order its schema has them. */
        val ORDER =
            listOf(
                "Title",
                "Series",
                "Number",
                "Count",
                "Volume",
                "AlternateSeries",
                "AlternateNumber",
                "AlternateCount",
                "Summary",
                "Notes",
                "Year",
                "Month",
                "Day",
                "Writer",
                "Penciller",
                "Inker",
                "Colorist",
                "Letterer",
                "CoverArtist",
                "Editor",
                "Translator",
                "Publisher",
                "Imprint",
                "Genre",
                "Tags",
                "Web",
                "PageCount",
                "LanguageISO",
                "Format",
                "BlackAndWhite",
                "Manga",
                "Characters",
                "Teams",
                "Locations",
                "ScanInformation",
                "StoryArc",
                "StoryArcNumber",
                "SeriesGroup",
                "AgeRating",
                "Pages",
                "CommunityRating",
                "MainCharacterOrTeam",
                "Review",
                "GTIN",
            )
    }
}

/** A ComicInfo.xml with nothing in it yet, as ComicInfo's schema has them start. */
private val NEW_COMIC_INFO =
    """
    <?xml version="1.0" encoding="UTF-8"?>
    <ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
    </ComicInfo>
    """
        .trimIndent() + "\n"
