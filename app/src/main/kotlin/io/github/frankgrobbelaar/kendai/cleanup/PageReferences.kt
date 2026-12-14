package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDPageLabelRange
import com.tom_roush.pdfbox.pdmodel.common.PDPageLabels
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDAction
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap

/**
 * What in [document] points at its pages, moved as [PdfRearranger] puts its [originals] in a new
 * order, as [kept], from [plan]. The outline, links and the page it opens at go where they pointed,
 * if that page is kept, or else to the top of the nearest page kept. A page shown twice, as a
 * two-page scan's halves are, gives its second showing annotations of its own. Form fields go with
 * their pages, and page labels follow theirs. What can't follow the pages is left out: named
 * destinations, once what used them points at pages instead, the structure tree and article
 * threads. So nothing points at a page left out, which then isn't saved.
 */
internal class PageReferences(
    private val document: PDDocument,
    originals: List<PDPage>,
    private val kept: List<PDPage>,
    private val plan: List<KeptPage>,
) {
    private val catalog = document.documentCatalog
    private val count = originals.size
    private val map = PageMap(plan.map { Piece(it.page) })
    private val indexOf =
        IdentityHashMap<COSDictionary, Int>().apply {
            originals.forEachIndexed { i, page -> put(page.cosObject, i) }
        }

    /** Moves them all, before the pages are put in their new order. */
    fun move() {
        kept.filterNot { indexOf.containsKey(it.cosObject) }.forEach(::ownAnnotations)
        readable { catalog.documentOutline }?.let(::moveOutline)
        for (page in kept) {
            for (link in readable { page.annotations }.orEmpty()) {
                if (link !is PDAnnotationLink) continue
                moveGoTo(
                    link.action,
                    { link.destination },
                    point = { link.destination = it },
                    drop = { link.action = null },
                )
            }
        }
        val opening = readable { catalog.openAction }
        moveGoTo(
            opening as? PDAction,
            { opening as? PDDestination },
            point = { catalog.cosObject.setItem(COSName.OPEN_ACTION, it) },
            drop = { catalog.cosObject.removeItem(COSName.OPEN_ACTION) },
        )
        leaveOutFields()
        relabel()
        leaveOutTheRest()
    }

    /**
     * Gives [copy], a page's second showing, annotations of its own, as an annotation belongs to
     * one page: copies of the page's links, notes and highlights, without their pop-ups and the
     * replies they are, which stay with the first. Form fields stay on the first, as a field's
     * widgets are its own.
     */
    private fun ownAnnotations(copy: PDPage) {
        val shared = copy.cosObject.getCOSArray(COSName.ANNOTS) ?: return
        val own = COSArray()
        for (i in 0 until shared.size()) {
            val annotation = shared.getObject(i) as? COSDictionary
            if (annotation == null || annotation.getCOSName(COSName.SUBTYPE) in FIRST_ONLY) continue
            own.add(
                COSDictionary(annotation).apply {
                    setItem(COSName.P, copy.cosObject)
                    removeItem(POPUP)
                    removeItem(REPLY_TO)
                }
            )
        }
        copy.cosObject.setItem(COSName.ANNOTS, own)
    }

    private fun moveOutline(node: PDOutlineNode) {
        for (item in node.children()) {
            // The structure tree it could point into is left out.
            item.cosObject.removeItem(STRUCTURE_ELEMENT)
            moveGoTo(
                item.action,
                { item.destination },
                point = { item.destination = it },
                drop = { item.action = null },
            )
            moveOutline(item)
        }
    }

    /**
     * Moves what goes somewhere in the PDF: its [action], if it's to go to a destination, or its
     * [destination], if it has no action. [point] gives it its destination; [drop] takes its action
     * away if where it went can't be found.
     */
    private fun moveGoTo(
        action: PDAction?,
        destination: () -> PDDestination?,
        point: (PDDestination?) -> Unit,
        drop: () -> Unit,
    ) {
        when (action) {
            is PDActionGoTo -> {
                val moved = moved(readable { action.destination })
                if (moved != null) action.destination = moved else drop()
            }
            null -> point(moved(readable(destination)))
        }
    }

    /**
     * Where [destination] goes once the pages are rearranged: where it went, if its page is kept;
     * the top of the nearest page kept, if its page is left out; null if it goes to no page here.
     */
    private fun moved(destination: PDDestination?): PDPageDestination? {
        val went = pageDestinationOf(destination) ?: return null
        val page = went.page?.cosObject
        // A destination can give its page by its number, as one in another PDF does.
        val index =
            if (page != null) indexOf[page] else went.pageNumber.takeIf { it in 0 until count }
        val target = index?.let(map::pageOf)?.let(kept::get)
        return when {
            target == null -> null
            target.cosObject === page -> went
            else -> PDPageFitDestination().apply { this.page = target }
        }
    }

    /** [destination] as a page and where on it, a named one looked up. */
    private fun pageDestinationOf(destination: PDDestination?): PDPageDestination? =
        when (destination) {
            is PDNamedDestination -> readable { catalog.findNamedDestinationPage(destination) }
            is PDPageDestination -> destination
            else -> null
        }

    /**
     * Leaves out of the form the fields whose widgets were all on pages left out, so none points at
     * a page that's gone; a form left with no fields goes.
     */
    private fun leaveOutFields() {
        val form = catalog.cosObject.getCOSDictionary(COSName.ACRO_FORM) ?: return
        val fields = form.getCOSArray(COSName.FIELDS) ?: return
        val shown = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
        for (page in kept) {
            val annotations = page.cosObject.getCOSArray(COSName.ANNOTS) ?: continue
            for (i in 0 until annotations.size()) {
                (annotations.getObject(i) as? COSDictionary)?.let(shown::add)
            }
        }
        keepShown(fields, shown)
        if (fields.size() == 0) catalog.cosObject.removeItem(COSName.ACRO_FORM)
    }

    /**
     * Leaves out of [fields] those whose widgets are none of the annotations [shown]; a field with
     * no widget, on no page, stays.
     */
    private fun keepShown(fields: COSArray, shown: Set<COSDictionary>) {
        for (i in fields.size() - 1 downTo 0) {
            val field = fields.getObject(i) as? COSDictionary
            val kids = field?.getCOSArray(COSName.KIDS)
            val keep =
                when {
                    field == null -> false
                    kids != null -> {
                        keepShown(kids, shown)
                        kids.size() > 0
                    }
                    else -> field in shown || field.getCOSName(COSName.SUBTYPE) != COSName.WIDGET
                }
            if (!keep) fields.remove(i)
        }
    }

    /** Gives each page kept its original's label, if the original's pages have labels. */
    private fun relabel() {
        // Read while the pages are as they were, as the labels count them.
        val labels = readable { catalog.pageLabels }?.labelsByPageIndices ?: return
        val relabelled = PDPageLabels(document)
        plan.forEachIndexed { i, page ->
            val label = labels.getOrNull(page.page) ?: "${page.page + 1}"
            relabelled.setLabelItem(i, PDPageLabelRange().apply { prefix = label })
        }
        catalog.pageLabels = relabelled
    }

    /** Leaves out what can't follow the pages: named destinations, structure and threads. */
    private fun leaveOutTheRest() {
        val root = catalog.cosObject
        root.removeItem(COSName.DESTS)
        root.getCOSDictionary(COSName.NAMES)?.removeItem(COSName.DESTS)
        root.removeItem(COSName.STRUCT_TREE_ROOT)
        root.removeItem(COSName.MARK_INFO)
        root.removeItem(COSName.THREADS)
        kept.forEach { it.cosObject.removeItem(COSName.B) }
    }

    private companion object {
        val POPUP: COSName = COSName.getPDFName("Popup")
        val REPLY_TO: COSName = COSName.getPDFName("IRT")
        val STRUCTURE_ELEMENT: COSName = COSName.getPDFName("SE")

        /** The annotations a page's second showing doesn't copy: a field's and pop-ups. */
        val FIRST_ONLY = setOf(COSName.WIDGET, POPUP)
    }
}

/**
 * What [read] reads, or null if PDFBox can't make sense of it: a destination it can't read goes
 * nowhere a reader could follow either, so it's left out rather than stopping the book.
 */
private inline fun <T> readable(read: () -> T?): T? =
    try {
        read()
    } catch (_: IOException) {
        null
    }
