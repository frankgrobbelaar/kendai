package io.github.frankgrobbelaar.kendai.convert

import android.os.ParcelFileDescriptor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Opening a PDF to see if it's locked ([PdfiumLocks]). */
@RunWith(RobolectricTestRunner::class)
class PdfLocksTest {
    @get:Rule val folder = TemporaryFolder()

    private fun descriptor(name: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(folder.newFile(name), ParcelFileDescriptor.MODE_READ_ONLY)

    @Test
    fun `a PDF that fails to open, in whatever way, closes its file, and one that opens keeps it`() {
        val failed = descriptor("Damaged.pdf")
        val opened = descriptor("Book.pdf")

        assertThrows(IllegalStateException::class.java) { openedFrom(failed) { error("Damaged") } }
        assertSame(opened, openedFrom(opened) { it })

        assertFalse(failed.fileDescriptor.valid())
        assertTrue(opened.fileDescriptor.valid())
        opened.close()
    }
}
