package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.library.declaredUtf8
import io.github.frankgrobbelaar.kendai.library.matchKeyOf
import io.github.frankgrobbelaar.kendai.library.xmlTextOf
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Writes a book's details into an EPUB: only its package document's metadata changes, and its
 * manifest, for a new cover, and the cover pages that show the old cover's picture, which show the
 * new one. Every other file is copied as it's stored, byte for byte, with the `mimetype` first and
 * stored, and a new cover is added beside the package document.
 */
internal object EpubDetailsWriter {
    /**
     * Writes [details] into the EPUB [source] as a new EPUB at [to], its last change dated [now],
     * telling [progress] how far it's got.
     */
    fun write(
        source: File,
        details: NewDetails,
        to: File,
        now: Instant = Instant.now(),
        progress: (Float) -> Unit = {},
    ) {
        val picture = CoverPicture.of(details.cover)
        ZipRewrite(source).use { zip ->
            val opfPath = opfPathOf(zip)
            val opf = XmlDocument.parse(xmlTextOf(bytesOf(zip, opfPath)))
            val folder = opfPath.substringBeforeLast('/', "")
            val cover = picture?.let {
                val name = freeName(zip.names, folder, it.name, it.extension)
                name to NewEntry(pathIn(folder, name), it.bytes, deflated = false)
            }
            val written = Package(opf)
            details.title?.let { written.title(it) }
            details.author?.let { written.creator(it) }
            details.others?.let { written.otherCreators(it) }
            details.series?.let { written.series(it) }
            val pages =
                if (cover == null) emptyList()
                else coverPagesShowing(zip, written, folder, pathIn(folder, cover.first))
            if (picture != null && cover != null) written.cover(cover.first, picture.mediaType)
            written.modified(now)
            val packaged = NewEntry(opfPath, declaredUtf8(opf.toString()).toByteArray())
            zip.writeTo(
                to,
                changed = listOfNotNull(packaged, cover?.second) + pages,
                mimetype = zip.bytesOf(ZipRewrite.MIMETYPE) ?: MIMETYPE.toByteArray(),
                progress = progress,
            )
        }
    }

    /**
     * The cover pages of the EPUB [zip], an XHTML page some EPUBs open with, [written] says, with
     * their old cover's picture changed to the new one at [newPath]. [folder] is the package
     * document's.
     */
    private fun coverPagesShowing(
        zip: ZipRewrite,
        written: Package,
        folder: String,
        newPath: String,
    ): List<NewEntry> {
        val old = written.coverHref()?.let { resolve(folder, it) } ?: return emptyList()
        return written.coverPages().mapNotNull { href ->
            val path = resolve(folder, href)
            val bytes = zip.bytesOf(path) ?: return@mapNotNull null
            val page =
                try {
                    XmlDocument.parse(xmlTextOf(bytes))
                } catch (_: IOException) {
                    // A page that isn't readable as markup keeps showing what it showed.
                    return@mapNotNull null
                }
            val pageFolder = path.substringBeforeLast('/', "")
            val pictures = page.all().filter { it.local == "img" || it.local == "image" }
            val changed = pictures.count { relink(it, pageFolder, old, newPath) } > 0
            if (changed) NewEntry(path, declaredUtf8(page.toString()).toByteArray()) else null
        }
    }

    /**
     * Points every link of [picture], on a page in [folder], that shows [old], such as an `img`'s
     * `src` or an SVG `image`'s `href` and `xlink:href`, at [new]; whether any did.
     */
    private fun relink(picture: XmlElement, folder: String, old: String, new: String): Boolean {
        val links =
            picture.attributes.filter {
                it.first.substringAfter(':') in LINKS && resolve(folder, it.second) == old
            }
        links.forEach { picture.setAttribute(it.first, relative(folder, new)) }
        return links.isNotEmpty()
    }

    /** [href], relative to [folder] of the EPUB, as a path in it, with its percent codes read. */
    private fun resolve(folder: String, href: String): String {
        val parts = ArrayDeque<String>()
        val raw = href.substringBefore('#')
        // A stray % isn't a code: the name is as written.
        val path =
            try {
                URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
            } catch (_: IllegalArgumentException) {
                raw
            }
        for (part in (if (folder.isEmpty()) path else "$folder/$path").split('/')) {
            when (part) {
                "",
                "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    /** The path [to] in the EPUB, as a link from a page in [folder], its names percent-coded. */
    private fun relative(folder: String, to: String): String {
        val from = folder.split('/').filter { it.isNotEmpty() }
        val target = to.split('/')
        val shared = from.zip(target.dropLast(1)).takeWhile { (a, b) -> a == b }.size
        return (List(from.size - shared) { ".." } + target.drop(shared)).joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
    }

    /** Where the EPUB's package document is, as its container says. */
    private fun opfPathOf(zip: ZipRewrite): String =
        XmlDocument.parse(xmlTextOf(bytesOf(zip, CONTAINER)))
            .all()
            .firstOrNull { it.local == "rootfile" }
            ?.attribute("full-path") ?: throw IOException("No package document")

    private fun bytesOf(zip: ZipRewrite, name: String): ByteArray =
        zip.bytesOf(name) ?: throw IOException("No $name")

    private fun pathIn(folder: String, name: String) =
        if (folder.isEmpty()) name else "$folder/$name"

    /**
     * A name for a file [base] with [extension] in [folder] of the EPUB, whose [names] are taken,
     * as a ZIP's names are compared, ignoring case, on some readers.
     */
    private fun freeName(
        names: List<String>,
        folder: String,
        base: String,
        extension: String,
    ): String {
        val taken = names.map { it.lowercase() }.toSet()
        return generateSequence(1) { it + 1 }
            .map { if (it == 1) "$base.$extension" else "$base-$it.$extension" }
            .first { pathIn(folder, it).lowercase() !in taken }
    }

    private const val CONTAINER = "META-INF/container.xml"
    private val LINKS = setOf("src", "href")
    private const val MIMETYPE = "application/epub+zip"
}

/**
 * An EPUB's package document, its metadata changed in place: what's changed is rewritten, and
 * what's no longer true with it, such as the old author's name to sort by, goes.
 */
private class Package(private val opf: XmlDocument) {
    private val root =
        opf.root?.takeIf { it.local == "package" } ?: throw IOException("Not a package document")
    private val metadata = root.child("metadata") ?: throw IOException("No metadata")
    private val manifest = root.child("manifest") ?: throw IOException("No manifest")
    private val epub3 = root.attribute("version")?.trim()?.startsWith("3") == true

    /** The prefix Dublin Core's elements have where the metadata is, if it's declared. */
    private val dc = prefixFor(Namespaces.DC, listOf(root, metadata))

    private val metas: List<XmlElement>
        get() = metadata.children("meta")

    fun title(title: String) {
        val element = metadata.child("title")
        if (element == null) {
            val first = metadata.elements.firstOrNull()
            val added = dcElement("title", title)
            if (first != null) metadata.insertBefore(added, first) else metadata.append(added)
        } else {
            element.setText(title)
            dropStale(element)
        }
    }

    /**
     * The first of the creators kendai reads as the book's authors ([authorCreators]), the author
     * it shows: none if [author] is blank. One named as they were stays as they are.
     */
    fun creator(author: String) {
        val element = authorCreators().firstOrNull()
        when {
            author.isBlank() ->
                element?.let {
                    refinementsOf(it).forEach(metadata::remove)
                    metadata.remove(it)
                }
            element?.text?.trim() == author -> Unit
            element != null -> {
                element.setText(author)
                dropStale(element)
            }
            else -> {
                val added = dcElement("creator", author)
                val title = metadata.child("title")
                if (title != null) metadata.insertAfter(added, title) else metadata.append(added)
            }
        }
    }

    /**
     * The book's authors after its first ([authorCreators]), made [others]: one named again stays
     * as they are, with what refines them, and one who isn't goes, with it; each name left is a new
     * creator, after the last of them.
     */
    fun otherCreators(others: List<String>) {
        val authors = authorCreators()
        val keys = others.map(::matchKeyOf).toSet()
        val gone = authors.drop(1).filter { matchKeyOf(it.text) !in keys }
        gone.forEach {
            refinementsOf(it).forEach(metadata::remove)
            metadata.remove(it)
        }
        val named = authors.map { matchKeyOf(it.text) }.toSet()
        var last = authors.lastOrNull { it !in gone } ?: metadata.child("title")
        for (name in others.filter { matchKeyOf(it) !in named }) {
            val added = dcElement("creator", name)
            last?.let { metadata.insertAfter(added, it) } ?: metadata.append(added)
            last = added
        }
    }

    /**
     * The creators kendai reads as the book's authors ([Epub]): those whose role is author, or who
     * have none, or every creator, if none of them did.
     */
    private fun authorCreators(): List<XmlElement> {
        val creators = metadata.children("creator")
        return creators.filter(::wrote).ifEmpty { creators }
    }

    private fun wrote(creator: XmlElement): Boolean {
        val roles =
            listOfNotNull(creator.attributeNamed("role")?.second) +
                refinementsOf(creator).filter { propertyOf(it) == "role" }.map { it.text }
        return roles.isEmpty() || roles.any { it.trim().equals(AUTHOR, ignoreCase = true) }
    }

    /**
     * The series: EPUB 3's collection, of the type series, with the book's place in it; and
     * Calibre's two metas, which EPUB 2 books use, and which an EPUB 3 book that has them keeps in
     * step with its collection.
     */
    fun series(series: NewSeries) {
        if (epub3) collection(series)
        calibreSeries(series)
    }

    private fun collection(series: NewSeries) {
        val collections = metas.filter { propertyOf(it) == COLLECTION }
        // The one kendai reads: of the type series, or else with no type.
        val target =
            collections.firstOrNull { typeOf(it) == SERIES }
                ?: collections.firstOrNull { typeOf(it) == null }
        if (series.name?.isBlank() == true) {
            target?.let {
                refinementsOf(it).forEach(metadata::remove)
                metadata.remove(it)
            }
            return
        }
        // A number alone goes into the series the book has, if it has one.
        val collection =
            if (series.name == null) target ?: return else collectionCalled(target, series.name)
        val id =
            collection.attribute("id")
                ?: freeId("series").also { collection.setAttribute("id", it) }
        if (typeOf(collection) == null) {
            metadata.insertAfter(meta("collection-type", SERIES, refines = id), lastOf(collection))
        }
        val number = series.number ?: return
        val position = refinementsOf(collection).find { propertyOf(it) == POSITION }
        when {
            number.isBlank() -> position?.let(metadata::remove)
            position != null -> position.setText(number)
            else -> metadata.insertAfter(meta(POSITION, number, refines = id), lastOf(collection))
        }
    }

    /** [target], the series' collection, if there's one, called [name], or a new one. */
    private fun collectionCalled(target: XmlElement?, name: String): XmlElement {
        val collection =
            target?.apply { setText(name) } ?: meta(COLLECTION, name).also(metadata::append)
        dropStale(collection)
        return collection
    }

    private fun calibreSeries(series: NewSeries) {
        val name = named(CALIBRE_SERIES)
        val index = named(CALIBRE_INDEX)
        if (series.name?.isBlank() == true) {
            listOfNotNull(name, index).forEach(metadata::remove)
            return
        }
        // An EPUB 3 book's series is its collection: Calibre's metas are only kept in step.
        if (epub3 && name == null) return
        val named =
            when {
                series.name == null -> name ?: return
                else ->
                    name?.apply { setAttribute("content", series.name) }
                        ?: namedMeta(CALIBRE_SERIES, series.name).also(metadata::append)
            }
        val number = series.number ?: return
        when {
            number.isBlank() -> index?.let(metadata::remove)
            index != null -> index.setAttribute("content", number)
            else -> metadata.insertAfter(namedMeta(CALIBRE_INDEX, number), named)
        }
    }

    /**
     * Makes the picture [href], a [mediaType], beside the package document, the cover: EPUB 3's
     * `cover-image`, which no other picture keeps, and EPUB 2's `cover` meta, which EPUB 3 books
     * often have too. An EPUB 2's old cover can have a stray `cover-image` too, which goes, as
     * readers that know EPUB 3, kendai among them, would show the old cover still.
     */
    fun cover(href: String, mediaType: String) {
        val id = freeId("cover")
        manifest.children("item").forEach(::dropCoverImage)
        val attributes =
            listOfNotNull(
                "id" to id,
                "href" to href,
                "media-type" to mediaType,
                if (epub3) "properties" to COVER_IMAGE else null,
            )
        manifest.append(XmlElement.of(manifest.prefix + "item", *attributes.toTypedArray()))
        named("cover")?.setAttribute("content", id) ?: metadata.append(namedMeta("cover", id))
    }

    /** The old cover picture's href: EPUB 3's `cover-image`, else EPUB 2's `cover` meta's. */
    fun coverHref(): String? {
        val items = manifest.children("item")
        val image =
            items.find { COVER_IMAGE in it.attribute("properties")?.split(' ').orEmpty() }
                ?: named("cover")?.attribute("content")?.let { id ->
                    items.find { it.attribute("id") == id }
                }
        return image?.attribute("href")
    }

    /**
     * The pages that stand for the cover: the guide's cover, and the first in the spine, which some
     * EPUBs open with a page that holds only the picture.
     */
    fun coverPages(): List<String> {
        val items = manifest.children("item").associateBy { it.attribute("id") }
        val first =
            root
                .child("spine")
                ?.child("itemref")
                ?.attribute("idref")
                ?.let { items[it] }
                ?.attribute("href")
        val guided =
            root
                .child("guide")
                ?.children("reference")
                ?.find { it.attribute("type") == "cover" }
                ?.attribute("href")
        return listOfNotNull(guided, first).distinctBy { it.substringBefore('#') }
    }

    /** Takes the old cover's `cover-image` property from [item], if it has it. */
    private fun dropCoverImage(item: XmlElement) {
        val properties = item.attribute("properties")?.split(' ').orEmpty()
        if (COVER_IMAGE !in properties) return
        val kept = properties.filter { it.isNotEmpty() && it != COVER_IMAGE }
        if (kept.isEmpty()) item.removeAttribute("properties")
        else item.setAttribute("properties", kept.joinToString(" "))
    }

    /** Dates an EPUB 3 book's last change, which its specification asks to be kept up to date. */
    fun modified(now: Instant) {
        if (!epub3) return
        metas
            .find { propertyOf(it) == "dcterms:modified" && it.attribute("refines") == null }
            ?.setText(now.truncatedTo(ChronoUnit.SECONDS).toString())
    }

    /**
     * Takes away what [element]'s old value said that its new one doesn't: its name to sort by and
     * how it's written in another script.
     */
    private fun dropStale(element: XmlElement) {
        element.attributeNamed("file-as")?.let { element.removeAttribute(it.first) }
        refinementsOf(element).filter { propertyOf(it) in STALE }.forEach(metadata::remove)
    }

    /** The metas that refine [element], by its id. */
    private fun refinementsOf(element: XmlElement): List<XmlElement> {
        val id = element.attribute("id")?.trim() ?: return emptyList()
        return metas.filter { it.attribute("refines")?.trim() == "#$id" }
    }

    /** [element]'s last refinement, or it, if it has none: where another refinement goes. */
    private fun lastOf(element: XmlElement): XmlElement =
        refinementsOf(element).lastOrNull() ?: element

    /** A collection's type, as its refinement says, if one does. */
    private fun typeOf(collection: XmlElement): String? =
        refinementsOf(collection).find { propertyOf(it) == "collection-type" }?.text?.trim()

    private fun propertyOf(meta: XmlElement): String? = meta.attribute("property")?.trim()

    /** The EPUB 2 meta called [name]. */
    private fun named(name: String): XmlElement? = metas.find { it.attribute("name") == name }

    /** An EPUB 3 meta of [property] holding [value], refining the element with id [refines]. */
    private fun meta(property: String, value: String, refines: String? = null): XmlElement {
        val attributes = listOfNotNull(refines?.let { "refines" to "#$it" }, "property" to property)
        return XmlElement.of(metadata.prefix + "meta", *attributes.toTypedArray(), text = value)
    }

    /** An EPUB 2 meta called [name] with [content]. */
    private fun namedMeta(name: String, content: String): XmlElement =
        XmlElement.of(metadata.prefix + "meta", "name" to name, "content" to content)

    /** A Dublin Core element [local] holding [text], declaring its namespace if it has to. */
    private fun dcElement(local: String, text: String): XmlElement =
        if (dc != null) XmlElement.of(dc + local, text = text)
        else XmlElement.of("dc:$local", "xmlns:dc" to Namespaces.DC, text = text)

    /** An id starting `kendai-[name]` that nothing in the package document has. */
    private fun freeId(name: String): String {
        val taken = opf.ids()
        return generateSequence(1) { it + 1 }
            .map { if (it == 1) "kendai-$name" else "kendai-$name-$it" }
            .first { it !in taken }
    }

    private companion object {
        const val COLLECTION = "belongs-to-collection"
        const val POSITION = "group-position"
        const val SERIES = "series"
        const val COVER_IMAGE = "cover-image"
        const val CALIBRE_SERIES = "calibre:series"
        const val CALIBRE_INDEX = "calibre:series_index"
        const val AUTHOR = "aut"

        /** What a title's, an author's or a series' refinements say that a new one makes untrue. */
        val STALE = setOf("file-as", "alternate-script")
    }
}
