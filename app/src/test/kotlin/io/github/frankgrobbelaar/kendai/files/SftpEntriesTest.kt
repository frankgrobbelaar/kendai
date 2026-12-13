package io.github.frankgrobbelaar.kendai.files

import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What an SFTP listing's files become, from their attributes, as links can't be made here. */
class SftpEntriesTest {
    private fun attributes(type: FileMode.Type, size: Long = 0, modified: Long = 0) =
        FileAttributes.Builder()
            .withType(type)
            .withSize(size)
            .withAtimeMtime(modified, modified)
            .build()

    @Test
    fun `a folder and a file are as listed, and a link to a file is the file`() {
        val folder = attributes(FileMode.Type.DIRECTORY, size = 4096, modified = 5)
        val file = attributes(FileMode.Type.REGULAR, size = 1000, modified = 7)
        val link = attributes(FileMode.Type.SYMLINK, size = 12, modified = 9)

        assertEquals(
            Entry("Books", "/Books", true, 0, 5000),
            sftpEntryOf("Books", "/Books", folder, folder),
        )
        assertEquals(
            Entry("Moby.epub", "/Moby.epub", false, 1000, 7000),
            sftpEntryOf("Moby.epub", "/Moby.epub", file, file),
        )
        assertEquals(
            Entry("Typee.epub", "/Typee.epub", false, 1000, 7000),
            sftpEntryOf("Typee.epub", "/Typee.epub", link, file),
        )
    }

    @Test
    fun `a link to a folder is left out, as it can lead back up, and so is one to nothing`() {
        val link = attributes(FileMode.Type.SYMLINK, size = 12)

        assertNull(sftpEntryOf("Up", "/Books/Up", link, attributes(FileMode.Type.DIRECTORY)))
        assertNull(sftpEntryOf("Gone.epub", "/Books/Gone.epub", link, null))
    }
}
