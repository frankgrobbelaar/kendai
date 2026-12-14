package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * A cleaned-up PDF, written with PDFBox, its pages drawn again: each a picture as big as the page
 * was on paper, a JPEG for a page in colour or grey and a page of bits, compressed losslessly, for
 * one in black and white. Images go to a scratch file in [scratch] as they're added.
 */
internal class PdfPagesWriter(scratch: File) : Closeable {
    private val document = PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch))
    private val pages = mutableListOf<PDPage>()

    /** Adds [page], drawn at [dpi], as the next page. */
    fun add(page: Cleaned, dpi: Float) {
        val image =
            when (page) {
                is Cleaned.Bilevel -> bitsOf(page.picture.planes[0])
                is Cleaned.Toned -> JPEGFactory.createFromByteArray(document, jpegOf(page.picture))
            }
        val width = page.picture.width * POINTS / dpi
        val height = page.picture.height * POINTS / dpi
        val pdfPage = PDPage(PDRectangle(width, height))
        document.addPage(pdfPage)
        pages += pdfPage
        PDPageContentStream(document, pdfPage).use { it.drawImage(image, 0f, 0f, width, height) }
    }

    /** The book's [outline], each line going to the page [pageOf] says its page became. */
    fun outline(outline: List<OutlineEntry>, pageOf: (Int) -> Int?) {
        if (outline.isEmpty() || pages.isEmpty()) return
        val root = PDDocumentOutline()
        val parents = mutableListOf<PDOutlineNode>(root)
        for (entry in outline) {
            val page = pageOf(entry.page)?.let(pages::getOrNull) ?: continue
            val item =
                PDOutlineItem().apply {
                    title = entry.title
                    setDestination(page)
                }
            val depth = entry.depth.coerceIn(0, parents.size - 1)
            parents[depth].addLast(item)
            while (parents.size > depth + 1) parents.removeAt(parents.size - 1)
            parents += item
        }
        document.documentCatalog.documentOutline = root
    }

    /** Gives the PDF its [title] and [author], as its original had them. */
    fun details(title: String?, author: String?) {
        val information = document.documentInformation
        if (title != null) information.title = title
        if (author != null) information.author = author
        information.producer = PRODUCER
    }

    fun save(to: File) = document.save(to)

    override fun close() = document.close()

    private fun jpegOf(picture: Picture): ByteArray {
        val bitmap = picture.toBitmap()
        try {
            return ByteArrayOutputStream()
                .also { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                .toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** [plane], black and white, as a picture of one bit a pixel, 1 for white, deflated. */
    private fun bitsOf(plane: Plane): PDImageXObject {
        val rowBytes = (plane.width + BYTE_BITS - 1) / BYTE_BITS
        val bits = ByteArray(rowBytes * plane.height)
        for (y in 0 until plane.height) {
            for (x in 0 until plane.width) {
                if (plane[x, y] >= LEVELS / 2) {
                    val at = y * rowBytes + x / BYTE_BITS
                    bits[at] = (bits[at].toInt() or (HIGH_BIT ushr (x % BYTE_BITS))).toByte()
                }
            }
        }
        return PDImageXObject(
            document,
            ByteArrayInputStream(deflated(bits)),
            COSName.FLATE_DECODE,
            plane.width,
            plane.height,
            1,
            PDDeviceGray.INSTANCE,
        )
    }

    private companion object {
        const val POINTS = 72f
        const val JPEG_QUALITY = 85
        const val BYTE_BITS = 8
        const val HIGH_BIT = 0x80
        const val PRODUCER = "kendai"
    }
}

/**
 * A page of a PDF kept as it is: the original's [page], with more quarter [turns] clockwise, and
 * the part of it to [show], in shares of the page as it's shown once it's turned.
 */
internal data class KeptPage(val page: Int, val turns: Int = 0, val show: Share = Share.Whole)

/**
 * A PDF's own pages put in a new order, turned, cropped, split and left out, without drawing them
 * again, so their text, links and outline stay, moved with them ([PageReferences]): what Clean up
 * does when no fix changes a page's pixels. A page shown twice, as a two-page scan's halves are, is
 * a second page sharing the first's content, each cropped to its half.
 */
internal object PdfRearranger {
    /** Writes [source] to [to] with [pages] in it, with scratch files in [scratch]. */
    fun rearrange(source: File, pages: List<KeptPage>, to: File, scratch: File) {
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch)
        val document =
            try {
                PDDocument.load(source, memory)
            } catch (e: InvalidPasswordException) {
                throw ConvertException(ConvertFailure.Password, e)
            }
        document.use {
            // A PDF that's only protected from changes is the user's to change.
            it.isAllSecurityToBeRemoved = true
            val originals = it.pages.toList().onEach(::settle)
            // As they were, before the first of a page's halves changes the page itself.
            val boxes = originals.map { page -> boxOf(page.cropBox) }
            val rotations = originals.map { page -> page.rotation }
            val copies = originals.map { page -> COSDictionary(page.cosObject) }
            val used = HashSet<Int>()
            val kept = pages.map { page ->
                val copy =
                    if (used.add(page.page)) originals[page.page]
                    else PDPage(COSDictionary(copies[page.page]))
                val rotation = Math.floorMod(rotations[page.page] + QUARTER * page.turns, FULL_TURN)
                copy.rotation = rotation
                copy.cropBox = rectangleOf(shownToPdf(page.show, boxes[page.page], rotation))
                copy
            }
            PageReferences(it, originals, kept, pages).move()
            val tree = it.documentCatalog.cosObject.getCOSDictionary(COSName.PAGES)
            tree.setItem(COSName.KIDS, COSArray())
            tree.setInt(COSName.COUNT, 0)
            kept.forEach(it::addPage)
            it.save(to)
        }
    }

    /** Gives [page] what it inherits from the page tree above it, so it keeps it as it moves. */
    private fun settle(page: PDPage) {
        page.mediaBox = page.mediaBox
        page.cropBox = page.cropBox
        page.rotation = page.rotation
        page.resources?.let { page.resources = it }
    }

    private fun boxOf(rectangle: PDRectangle) =
        UserBox(
            rectangle.lowerLeftX,
            rectangle.lowerLeftY,
            rectangle.upperRightX,
            rectangle.upperRightY,
        )

    private fun rectangleOf(box: UserBox) =
        PDRectangle(box.left, box.bottom, box.right - box.left, box.top - box.bottom)

    private const val QUARTER = 90
    private const val FULL_TURN = 360
}

/**
 * A box in a PDF page's own space, whose y goes up: from [left] and [bottom] to [right] and [top].
 */
internal data class UserBox(val left: Float, val bottom: Float, val right: Float, val top: Float)

/**
 * [shown], in shares of a page as it's shown, turned [rotation] degrees clockwise, as a box in the
 * page's own space, on the page's [box].
 */
internal fun shownToPdf(shown: Share, box: UserBox, rotation: Int): UserBox {
    // Shares of the page as it is unturned, from its top left corner.
    val (across, down) =
        when (Math.floorMod(rotation, FULL)) {
            QUARTER_TURN -> (shown.top to shown.bottom) to (1 - shown.right to 1 - shown.left)
            HALF_TURN -> (1 - shown.right to 1 - shown.left) to (1 - shown.bottom to 1 - shown.top)
            THREE_QUARTERS -> (1 - shown.bottom to 1 - shown.top) to (shown.left to shown.right)
            else -> (shown.left to shown.right) to (shown.top to shown.bottom)
        }
    val width = box.right - box.left
    val height = box.top - box.bottom
    return UserBox(
        left = box.left + across.first * width,
        bottom = box.top - down.second * height,
        right = box.left + across.second * width,
        top = box.top - down.first * height,
    )
}

/** [bytes], deflated as a PDF's Flate filter expects. */
private fun deflated(bytes: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.BEST_COMPRESSION)
    try {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, deflater).use { it.write(bytes) }
        return out.toByteArray()
    } finally {
        deflater.end()
    }
}

private const val FULL = 360
private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTERS = 270
