package io.github.frankgrobbelaar.kendai.ui.sync

import io.github.frankgrobbelaar.kendai.servers.Server
import org.junit.Assert.assertEquals
import org.junit.Test

/** How the screens name the folder sync goes through. */
class SyncFolderNamesTest {
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    @Test
    fun `a folder is named by its server, then the folders down from where kendai starts`() {
        val servers = listOf(nas.copy(folder = "Media"))

        assertEquals(
            SyncFolder("server:nas/Media/Books", "NAS", listOf("Books")),
            syncFolderOf("server:nas/Media/Books", servers),
        )
        assertEquals(
            SyncFolder("server:nas/Media", "NAS", emptyList()),
            syncFolderOf("server:nas/Media", servers),
        )
    }

    @Test
    fun `a folder outside where kendai starts now is named in full`() {
        val servers = listOf(nas.copy(folder = "Media"))

        assertEquals(listOf("Books"), syncFolderOf("server:nas/Books", servers).path)
    }

    @Test
    fun `a removed server's folder is named without it`() {
        val folder = syncFolderOf("server:nas/Books", emptyList())

        assertEquals(null, folder.server)
        assertEquals("nas", folder.serverId)
        assertEquals(listOf("Books"), folder.path)
    }
}
