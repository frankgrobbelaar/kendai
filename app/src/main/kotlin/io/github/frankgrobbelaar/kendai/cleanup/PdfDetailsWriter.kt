package io.github.frankgrobbelaar.kendai.cleanup

import android.util.Log
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.library.declaredUtf8
import io.github.frankgrobbelaar.kendai.library.xmlTextOf
import java.io.File
import java.io.IOException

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
     * changed, and the catalog, through which an update reaches the metadata. XMP kendai can't read
     * is left as it is, rather than fail a job at its end: the document information still has them.
     */
    fun write(document: PDDocument, details: NewDetails): List<COSDictionary> {
        if (details.title == null && details.author == null) return emptyList()
        val information = document.documentInformation
        details.title?.let { information.title = it.ifBlank { null } }
        details.author?.let { information.author = it.ifBlank { null } }
        val changed = mutableListOf(information.cosObject, document.documentCatalog.cosObject)
        val metadata = document.documentCatalog.metadata ?: return changed
        xmpWritten(metadata.exportXMPMetadata().use { it.readBytes() }, details)?.let {
            metadata.importXMPMetadata(it)
            changed += metadata.cosObject
        }
        return changed
    }

    /** [xmp] with [details]' title and author, or null if it isn't text kendai can read. */
    private fun xmpWritten(xmp: ByteArray, details: NewDetails): ByteArray? =
        try {
            xmpWith(xmp, details.title, details.author)
        } catch (e: IOException) {
            Log.w(TAG, "The PDF's XMP metadata can't be read, so it's left as it is", e)
            null
        }

    private const val TAG = "PdfDetails"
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

/**
 * The RDF descriptions in an XMP [document] that describe the PDF: those right inside its RDF, not
 * those a pantry or a history keeps of other documents.
 */
private fun descriptionsOf(document: XmlDocument): List<Described> {
    val found = mutableListOf<Described>()
    fun walk(element: XmlElement, path: List<XmlElement>) {
        val scope = path + element
        if (element.isRdf("RDF", path)) {
            element.elements
                .filter { it.isRdf("Description", scope) }
                .forEach {
                    found += Described(it, scope)
                }
        } else {
            element.elements.forEach { walk(it, scope) }
        }
    }
    document.nodes.filterIsInstance<XmlElement>().forEach { walk(it, emptyList()) }
    return found
}

/** Whether it's RDF's element called [local], inside the elements on its [path]. */
private fun XmlElement.isRdf(local: String, path: List<XmlElement>): Boolean =
    this.local == local && prefixFor(Namespaces.RDF, path + this) == prefix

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
        // Each element's prefix is looked up where it is, as it may say what it stands for itself.
        val elements = described.flatMap { description ->
            description.element.elements
                .filter {
                    it.local == local &&
                        prefixFor(Namespaces.DC, description.scope + it) == it.prefix
                }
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

    /**
     * Adds the property, holding [value], to [description], saying there what Dublin Core's prefix
     * stands for if nothing does yet.
     */
    private fun add(description: Described, value: String) {
        val dc =
            prefixFor(Namespaces.DC, description.scope)
                ?: "dc:".also { description.element.setAttribute("xmlns:dc", Namespaces.DC) }
        val added = XmlElement.of(dc + local)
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
