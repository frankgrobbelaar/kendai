package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContainerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray) =
        File(folder.root, name).apply { writeBytes(bytes) }

    @Test
    fun `an archive is known by its first bytes, whatever it's called`() {
        val sevenZip = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C, 0, 4)
        val tar = ByteArray(TAR_BLOCK).also { "ustar".toByteArray().copyInto(it, TAR_MAGIC_AT) }

        assertEquals(Container.Zip, Container.of(Samples.cbz(File(folder.root, "Nemo.cbr"))))
        assertEquals(
            Container.Rar,
            Container.of(file("Nemo.cbz", "Rar!\u001a\u0007\u0001".toByteArray())),
        )
        assertEquals(Container.SevenZip, Container.of(file("Nemo.cb7", sevenZip)))
        assertEquals(Container.Tar, Container.of(file("Nemo.cbt", tar)))
    }

    @Test
    fun `a PDF may have a little before its header`() {
        assertEquals(Container.Pdf, Container.of(file("Manual.pdf", "%PDF-1.7\n".toByteArray())))
        assertEquals(Container.Pdf, Container.of(file("Scan.pdf", "\r\n %PDF-1.4".toByteArray())))
    }

    @Test
    fun `anything else is none of them`() {
        assertNull(Container.of(file("Taxes.pdf", "not really a PDF".toByteArray())))
        assertNull(Container.of(file("Empty.cbz", ByteArray(0))))
    }

    private companion object {
        const val TAR_BLOCK = 512
        const val TAR_MAGIC_AT = 257
    }
}
