package io.github.frankgrobbelaar.kendai.books

import io.legere.pdfiumandroid.api.LockManager
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * PDFium's turn, given in the order it's asked for. PDFium takes one call at a time across kendai,
 * and PdfiumAndroidKt's own lock lets a thread that has just let go take it straight back, so a PDF
 * being converted, read page after page, would keep the reader from drawing a page, and the library
 * from reading a PDF's details, until it was done. It's set once as kendai starts, before any PDF
 * is opened.
 */
internal class FairPdfiumLock : LockManager {
    private val lock = ReentrantLock(true)

    // As in PdfiumAndroidKt's own, [block] only calls PDFium and doesn't suspend, so the lock is
    // let go on the thread that took it.
    override suspend fun <T> withLock(block: suspend () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    override fun <T> withLockBlocking(block: () -> T): T = lock.withLock(block)

    override fun status(): Boolean = lock.isLocked
}
