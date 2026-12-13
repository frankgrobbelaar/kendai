package io.github.frankgrobbelaar.kendai.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmbEntriesTest {
    @Test
    fun `a folder is known by its file id, unless the server gives none, as Samba can for Macs`() {
        assertEquals("42", smbFolderIdOf(42))
        assertNull(smbFolderIdOf(0))
    }
}
