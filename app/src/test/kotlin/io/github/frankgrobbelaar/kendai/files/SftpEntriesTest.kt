package io.github.frankgrobbelaar.kendai.files

import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** What an SFTP listing's files become, from their attributes, as links can't be made here. */
class SftpEntriesTest {
    private fun attributes(type: FileMode.Type, size: Long = 0, modified: Long = 0) =
        FileAttributes.Builder()
            .withType(type)
            .withSize(size)
            .withAtimeMtime(modified, modified)
            .build()

    private val link = attributes(FileMode.Type.SYMLINK, size = 12, modified = 9)

    /** What's asked only of a link to a folder. */
    private val notAsked: (String) -> String = { error("Asked for the real path of $it") }

    @Test
    fun `a folder and a file are as listed, and a link to a file is the file`() {
        val folder = attributes(FileMode.Type.DIRECTORY, size = 4096, modified = 5)
        val file = attributes(FileMode.Type.REGULAR, size = 1000, modified = 7)
        val notLinks: (String) -> FileAttributes? = { error("Asked what $it leads to") }

        assertEquals(
            Entry("Books", "/Books", true, 0, 5000),
            sftpEntryOf("Books", "/Books", folder, notLinks, notAsked),
        )
        assertEquals(
            Entry("Moby.epub", "/Moby.epub", false, 1000, 7000),
            sftpEntryOf("Moby.epub", "/Moby.epub", file, notLinks, notAsked),
        )
        assertEquals(
            Entry("Typee.epub", "/Typee.epub", false, 1000, 7000),
            sftpEntryOf("Typee.epub", "/Typee.epub", link, { file }, notAsked),
        )
    }

    @Test
    fun `a link to a folder is followed, known by its real path, so a walk sees where it's been`() {
        val comics = attributes(FileMode.Type.DIRECTORY, modified = 3)

        assertEquals(
            Entry("Comics", "/Books/Comics", true, 0, 3000, id = "/mnt/comics"),
            sftpEntryOf("Comics", "/Books/Comics", link, { comics }, { "/mnt/comics" }),
        )
    }

    @Test
    fun `a link to nothing is left out, and so is one kendai may not follow, not its folder`() {
        val denied: (String) -> FileAttributes? = {
            throw SFTPException(Response.StatusCode.PERMISSION_DENIED, "Permission denied")
        }

        assertNull(sftpEntryOf("Gone.epub", "/Books/Gone.epub", link, { null }, notAsked))
        assertNull(sftpEntryOf("Private", "/Books/Private", link, denied, notAsked))
    }

    @Test
    fun `a link that loses the connection still fails its folder`() {
        val lost: (String) -> FileAttributes? = {
            throw SFTPException(Response.StatusCode.CONNECITON_LOST, "Lost")
        }

        assertThrows(SFTPException::class.java) {
            sftpEntryOf("Comics", "/Books/Comics", link, lost, notAsked)
        }
    }
}
