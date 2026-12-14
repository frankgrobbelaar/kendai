package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import java.io.File

/**
 * Writes a book's title and author into a PDF: into its document information, and into its XMP
 * metadata, if it has any, which says the same for readers that read that instead. A PDF has no
 * place for a series or a cover.
 */
internal object PdfDetailsWriter {
    /**
     * Writes [details] into the PDF [source] as a new PDF at [to], with scratch files in [scratch]:
     * as an update added to its end, which keeps every byte it had; or, if a password protects it
     * from changes, which an update would have to keep, saved whole without it, as the rest of
     * Clean up saves it.
     */
    fun write(source: File, details: NewDetails, to: File, scratch: File) {
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch)
        val document =
            try {
                PDDocument.load(source, memory)
            } catch (e: InvalidPasswordException) {
                throw ConvertException(ConvertFailure.Password, e)
            }
        document.use {
            if (it.isEncrypted) {
                it.isAllSecurityToBeRemoved = true
                write(it, details)
                it.save(to)
            } else {
                write(it, details).forEach { changed -> changed.isNeedToBeUpdated = true }
                to.outputStream().buffered().use(it::saveIncremental)
            }
        }
    }

    /**
     * Writes [details]' title and author into [document]: what's blank is taken away. Gives what
     * changed, and the catalog, through which an update reaches the metadata.
     */
    fun write(document: PDDocument, details: NewDetails): List<COSDictionary> {
        if (details.title == null && details.author == null) return emptyList()
        val information = document.documentInformation
        details.title?.let { information.title = it.ifBlank { null } }
        details.author?.let { information.author = it.ifBlank { null } }
        val changed = mutableListOf(information.cosObject, document.documentCatalog.cosObject)
        val metadata = document.documentCatalog.metadata ?: return changed
        val xmp = metadata.exportXMPMetadata().use { it.readBytes() }
        metadata.importXMPMetadata(xmpWith(xmp, details.title, details.author))
        changed += metadata.cosObject
        return changed
    }
}

/**
 * [xmp], a PDF's XMP metadata, with [title] and [author], if they're given, as its Dublin Core
 * title and creator, each taken away if it's blank. What it says besides is kept as it's written.
 */
internal fun xmpWith(xmp: ByteArray, title: String?, author: String?): ByteArray {
    val document = XmlDocument.parse(xmlTextOf(xmp))
    val described = descriptionsOf(document)
    title?.let { DublinCore(described, "title", "Alt").write(it) }
    author?.let { DublinCore(described, "creator", "Seq").write(it) }
    return declaredUtf8(document.toString()).toByteArray()
}

/** An RDF description, with the elements it's in, from the outermost in. */
private class Described(val element: XmlElement, val path: List<XmlElement>) {
    val scope: List<XmlElement>
        get() = path + element
}

/** The RDF descriptions in an XMP [document], wherever they are. */
private fun descriptionsOf(document: XmlDocument): List<Described> {
    val found = mutableListOf<Described>()
    fun walk(element: XmlElement, path: List<XmlElement>) {
        if (
            element.local == "Description" &&
                prefixFor(Namespaces.RDF, path + element) == element.prefix
        ) {
            found += Described(element, path)
        }
        element.elements.forEach { walk(it, path + element) }
    }
    document.nodes.filterIsInstance<XmlElement>().forEach { walk(it, emptyList()) }
    return found
}

/**
 * A Dublin Core property called [local], such as the title, in the [described] descriptions, held
 * in an RDF [container]: `Alt` for a title, in languages, or `Seq` for creators, in order.
 */
private class DublinCore(
    private val described: List<Described>,
    private val local: String,
    private val container: String,
) {
    fun write(value: String) {
        val elements = described.flatMap { description ->
            val dc = prefixFor(Namespaces.DC, description.scope)
            description.element.elements
                .filter { dc != null && it.name == dc + local }
                .map { description to it }
        }
        // As an attribute, it couldn't hold the languages a title's written in: it goes.
        for (description in described) {
            prefixFor(Namespaces.DC, description.scope)?.let {
                description.element.removeAttribute(it + local)
            }
        }
        val first = elements.firstOrNull()
        val dropped = if (value.isBlank()) elements else elements.drop(1)
        dropped.forEach { (description, element) -> description.element.remove(element) }
        when {
            value.isBlank() -> Unit
            first != null -> first.second.hold(value, first.first.scope)
            else -> described.firstOrNull()?.let { add(it, value) }
        }
    }

    /** Adds the property, holding [value], to [description]. */
    private fun add(description: Described, value: String) {
        val dc = prefixFor(Namespaces.DC, description.scope)
        val added =
            if (dc != null) XmlElement.of(dc + local)
            else XmlElement.of("dc:$local", "xmlns:dc" to Namespaces.DC)
        added.hold(value, description.scope)
        description.element.append(added)
    }

    /** Makes the property's element, inside [scope], hold [value] alone. */
    private fun XmlElement.hold(value: String, scope: List<XmlElement>) {
        setChildren(listOf(containerOf(value, scope + this)))
    }

    /** [value] in an RDF container, its prefix the one RDF has in [scope]. */
    private fun containerOf(value: String, scope: List<XmlElement>): XmlElement {
        val rdf = prefixFor(Namespaces.RDF, scope) ?: "rdf:"
        val item =
            if (container == "Alt")
                XmlElement.of(rdf + "li", "xml:lang" to "x-default", text = value)
            else XmlElement.of(rdf + "li", text = value)
        return XmlElement.of(rdf + container, children = listOf(item))
    }
}
