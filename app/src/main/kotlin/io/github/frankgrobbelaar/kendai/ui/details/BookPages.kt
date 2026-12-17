package io.github.frankgrobbelaar.kendai.ui.details

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.frankgrobbelaar.kendai.cleanup.PageSource
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A book's pages, for choosing one as its cover: opened as they're first wanted, drawn one at a
 * time, as PDFium and a comic's archive want, and kept small for a while once drawn.
 */
internal class BookPages(private val open: suspend () -> PageSource) {
    private val drawing = Mutex()
    private var source: PageSource? = null
    private val thumbnails =
        object : LruCache<Int, ImageBitmap>(THUMBNAIL_BYTES) {
            override fun sizeOf(key: Int, value: ImageBitmap) = value.width * value.height * PIXEL
        }

    /** How many pages there are; null if the book can't be opened, as when it's damaged. */
    suspend fun count(): Int? =
        try {
            drawing.withLock { opened().count }
        } catch (_: ConvertException) {
            null
        }

    /** The [page], small, to choose it by; null if it can't be drawn. */
    suspend fun thumbnail(page: Int): ImageBitmap? =
        thumbnails.get(page)
            ?: try {
                drawing
                    .withLock { opened().thumbnail(page, THUMBNAIL_SIDE) }
                    .asImageBitmap()
                    .also { thumbnails.put(page, it) }
            } catch (_: ConvertException) {
                null
            }

    /** The [page], as big as a cover is kept. Throws a [ConvertException] if it can't be drawn. */
    suspend fun cover(page: Int): Bitmap = drawing.withLock { opened().thumbnail(page, COVER_SIDE) }

    suspend fun close() = drawing.withLock {
        source?.close()
        source = null
    }

    private suspend fun opened(): PageSource = source ?: open().also { source = it }

    private companion object {
        const val THUMBNAIL_SIDE = 320

        /** As tall as kendai keeps a cover. */
        const val COVER_SIDE = 720
        const val THUMBNAIL_BYTES = 16 * 1024 * 1024
        const val PIXEL = 4
    }
}
