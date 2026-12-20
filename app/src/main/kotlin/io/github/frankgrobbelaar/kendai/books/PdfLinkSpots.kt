package io.github.frankgrobbelaar.kendai.books

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitHeightDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitRectangleDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Where the links in the PDF in [file], opened with its [password] if it has one, go on the pages
 * they go to: PDFium says only which page, so PDFBox reads the place on it from the file, opened
 * once a link's asked for and kept open, as following one link is often followed by another, until
 * it's [close]d. The password is kept, in memory only, while it's open.
 */
internal class PdfLinkSpots(private val file: File, private val password: String?) : Closeable {
    private var document: PDDocument? = null
    private var unreadable = false
    private var closed = false

    /**
     * How far down page [to] the link [index] on page [from] goes, as a share of the page as it's
     * drawn, its top 0; the links counted from 0 as PDFium lists a page's, in the order the page
     * has them. Null for a link that says only the page, or once PDFBox can't read the PDF.
     */
    @Synchronized
    fun spotOf(from: Int, index: Int, to: Int): Float? =
        try {
            opened()?.let { document ->
                val link = linksOn(document.getPage(from)).getOrNull(index)
                val place = link?.let { placeOf(PDAnnotationLink(it), document) }
                place?.let { spotOn(document.getPage(to), it) }
            }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // PDFBox throws these too at what it can't make sense of, as a page that isn't there.
            null
        }

    @Synchronized
    override fun close() {
        closed = true
        document?.close()
        document = null
    }

    /** The PDF as PDFBox reads it, opened the first time; null if it can't be, or it's closed. */
    private fun opened(): PDDocument? = if (closed || unreadable) null else document ?: load()

    /** Opens the PDF, which is unreadable if that fails, so it isn't tried again. */
    private fun load(): PDDocument {
        unreadable = true
        return PDDocument.load(file, password.orEmpty()).also {
            document = it
            unreadable = false
        }
    }
}

/** [page]'s links, as PDFium lists them: each of its annotations that's a link, in order. */
private fun linksOn(page: PDPage): List<COSDictionary> {
    val annotations = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
    return (0 until (annotations?.size() ?: 0))
        .mapNotNull { annotations?.getObject(it) as? COSDictionary }
        .filter { it.getNameAsString(COSName.SUBTYPE) == LINK }
}

/** Where [link] goes, written on it or in [document]'s names for places, if it says. */
private fun placeOf(link: PDAnnotationLink, document: PDDocument): PDPageDestination? =
    when (val place = link.destination ?: (link.action as? PDActionGoTo)?.destination) {
        is PDPageDestination -> place
        is PDNamedDestination -> document.documentCatalog.findNamedDestinationPage(place)
        else -> null
    }

/**
 * How far down [page], as it's drawn, turned as it says, [place] is: where its top is, or for a
 * page drawn on its side, where its left is. Null if it doesn't say.
 */
private fun spotOn(page: PDPage, place: PDPageDestination): Float? {
    val (top, left) =
        when (place) {
            is PDPageXYZDestination -> place.top to place.left
            is PDPageFitWidthDestination -> place.top to UNSAID
            is PDPageFitRectangleDestination -> place.top to place.left
            is PDPageFitHeightDestination -> UNSAID to place.left
            else -> return null
        }
    val box = page.cropBox
    val spot =
        when (page.rotation.mod(FULL_TURN)) {
            0 -> top.said { (box.upperRightY - it) / box.height }
            QUARTER_TURN -> left.said { (it - box.lowerLeftX) / box.width }
            HALF_TURN -> top.said { (it - box.lowerLeftY) / box.height }
            THREE_QUARTER_TURN -> left.said { (box.upperRightX - it) / box.width }
            else -> null
        }
    return spot?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
}

/** [share] of this, if a place says it: PDFBox gives a side a place leaves unsaid as -1. */
private inline fun Int.said(share: (Float) -> Float): Float? = takeIf {
    it != UNSAID
}
    ?.let { share(it.toFloat()) }

/** What PDFBox gives for a side a place leaves unsaid. */
private const val UNSAID = -1

private const val LINK = "Link"
private const val FULL_TURN = 360
private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTER_TURN = 270
