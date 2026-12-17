package io.github.frankgrobbelaar.kendai.files

import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The device's files written, renamed and deleted, as jobs change books' files. */
class DeviceWritesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val files = DeviceFileSystem()
    private val root by lazy { temporary.root.toPath().invariantSeparatorsPathString }

    @Test
    fun `writes a new file, renames and deletes it, and never writes over another`() {
        File(temporary.root, "Kokoro.epub").writeText("Kokoro")
        runBlocking {
            files.create("$root/new.part").use { sink ->
                sink.write("Botchan".toByteArray(), 0, 7)
                sink.finish()
            }
            assertEquals(7L, files.find("$root/new.part")?.size)
            assertTrue(files.rename("$root/new.part", "$root/Botchan.epub"))
            assertNull(files.find("$root/new.part"))
        }
        assertEquals("Botchan", File(temporary.root, "Botchan.epub").readText())

        val made = refused { files.create("$root/Kokoro.epub") }
        val renamed = refused { files.rename("$root/Botchan.epub", "$root/Kokoro.epub") }
        assertEquals(FileSystemException.Unwritable.Why.NameTaken, made.why)
        assertEquals(FileSystemException.Unwritable.Why.NameTaken, renamed.why)
        assertEquals("Kokoro", File(temporary.root, "Kokoro.epub").readText())

        runBlocking { files.delete("$root/Botchan.epub") }
        assertFalse(File(temporary.root, "Botchan.epub").exists())
        assertThrows(FileSystemException.NotFound::class.java) {
            runBlocking { files.delete("$root/Botchan.epub") }
        }
    }

    @Test
    fun `storage full or read-only says so`() {
        fun whyOf(message: String) = whyNotWritten(java.io.IOException(message))

        assertEquals(
            FileSystemException.Unwritable.Why.NoSpace,
            whyOf("write failed: ENOSPC (No space left on device)"),
        )
        assertEquals(FileSystemException.Unwritable.Why.ReadOnly, whyOf("Read-only file system"))
        assertEquals(FileSystemException.Unwritable.Why.Other, whyOf("Input/output error"))
    }

    private fun refused(change: suspend () -> Unit): FileSystemException.Unwritable =
        assertThrows(FileSystemException.Unwritable::class.java) { runBlocking { change() } }
}
