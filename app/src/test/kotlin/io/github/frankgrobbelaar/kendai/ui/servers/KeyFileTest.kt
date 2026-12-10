package io.github.frankgrobbelaar.kendai.ui.servers

import android.net.Uri
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KeyFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()

    /**
     * The file's URI with forward slashes. `Uri.fromFile` keeps Windows' backslashes, which a URI
     * doesn't split on, so on Windows its last segment would be the whole path.
     */
    private fun uriOf(file: File): Uri =
        Uri.Builder().scheme("file").path(file.invariantSeparatorsPath).build()

    @Test
    fun `a key file picked on the device is read with its name`() = runTest {
        val text =
            """
            -----BEGIN OPENSSH PRIVATE KEY-----
            AAAA
            -----END OPENSSH PRIVATE KEY-----
            """
                .trimIndent()
        val file = folder.newFile("id_ed25519").apply { writeText(text) }

        val key = readKeyFile(context, uriOf(file))

        assertEquals("id_ed25519", key?.name)
        assertEquals(text, key?.text)
    }

    @Test
    fun `a file too big to be a key isn't read whole`() = runTest {
        val file = folder.newFile("film.mkv").apply { writeBytes(ByteArray(64 * 1024 + 1)) }

        assertNull(readKeyFile(context, uriOf(file)))
    }

    @Test
    fun `a file that can't be opened is no key`() = runTest {
        assertNull(readKeyFile(context, uriOf(File(folder.root, "gone"))))
    }
}
