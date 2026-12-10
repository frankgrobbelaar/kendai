package io.github.frankgrobbelaar.kendai.ui.servers

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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

        assertEquals(KeyFile.Read("id_ed25519", text), readKeyFile(context, uriOf(file)))
    }

    @Test
    fun `a file too big to be a key isn't read whole`() = runTest {
        val file = folder.newFile("film.mkv").apply { writeBytes(ByteArray(64 * 1024 + 1)) }

        assertEquals(KeyFile.TooBig, readKeyFile(context, uriOf(file)))
    }

    @Test
    fun `a file that can't be opened can't be read`() = runTest {
        assertEquals(KeyFile.Unreadable, readKeyFile(context, uriOf(File(folder.root, "gone"))))
    }

    @Test
    fun `a file whose app fails when asked about it can't be read, rather than closing kendai`() =
        runTest {
            Robolectric.setupContentProvider(BrokenProvider::class.java, BROKEN)

            assertEquals(
                KeyFile.Unreadable,
                readKeyFile(context, Uri.parse("content://$BROKEN/key")),
            )
        }

    private companion object {
        const val BROKEN = "io.github.frankgrobbelaar.kendai.test.broken"
    }
}

/** An app sharing files that fails whatever it's asked, as one that's broken might. */
internal class BrokenProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor = throw IllegalStateException("Broken")

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0
}
