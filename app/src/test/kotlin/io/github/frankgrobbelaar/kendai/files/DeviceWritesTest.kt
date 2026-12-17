package io.github.frankgrobbelaar.kendai.files

import java.io.Closeable
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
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
        // A file that's gone says so, even onto a name that's taken, as a server's does.
        assertThrows(FileSystemException.NotFound::class.java) {
            runBlocking { files.rename("$root/Botchan.epub", "$root/Kokoro.epub") }
        }
    }

    @Test
    fun `makes a folder, but never where something is`() {
        File(temporary.root, "Kokoro.epub").writeText("Kokoro")
        runBlocking { files.makeFolder("$root/kendai") }
        assertTrue(File(temporary.root, "kendai").isDirectory)

        val again = refused { files.makeFolder("$root/kendai") }
        val onFile = refused { files.makeFolder("$root/Kokoro.epub") }
        assertEquals(FileSystemException.Unwritable.Why.NameTaken, again.why)
        assertEquals(FileSystemException.Unwritable.Why.NameTaken, onFile.why)
        assertThrows(FileSystemException.NotFound::class.java) {
            runBlocking { files.makeFolder("$root/gone/kendai") }
        }
    }

    @Test
    fun `what's opened as its call is cancelled is closed again`() {
        var closed = false
        runBlocking {
            launch(Dispatchers.Default) {
                    val call = coroutineContext.job
                    openOn(Dispatchers.IO) {
                        call.cancel()
                        Closeable { closed = true }
                    }
                }
                .join()
        }
        assertTrue(closed)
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
