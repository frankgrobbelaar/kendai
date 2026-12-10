package io.github.frankgrobbelaar.kendai.ui.servers

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A private key file picked on the device, as far as it could be read. */
sealed interface KeyFile {
    /** The file's [name], to show, and what it says. */
    data class Read(val name: String, val text: String) : KeyFile

    /** Android couldn't read the file. */
    data object Unreadable : KeyFile

    /** The file is too big to be a key, so it isn't read whole. */
    data object TooBig : KeyFile
}

/** Reads the key file at [uri]: its name and what it says, unless it can't be or is too big. */
suspend fun readKeyFile(context: Context, uri: Uri): KeyFile =
    withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val name =
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: uri.lastPathSegment.orEmpty()
            resolver.openInputStream(uri)?.use { input ->
                val bytes = input.readAtMost(MAX_KEY_BYTES + 1)
                if (bytes.size > MAX_KEY_BYTES) KeyFile.TooBig
                else KeyFile.Read(name, bytes.decodeToString())
            } ?: KeyFile.Unreadable
        } catch (_: IOException) {
            KeyFile.Unreadable
        } catch (_: RuntimeException) {
            // The app the file is from failed, in whatever way one can, a file it no longer shares
            // among them: there's no reading it.
            KeyFile.Unreadable
        }
    }

/** Up to [limit] bytes from the start; Android 11 and 12 have no readNBytes. */
private fun InputStream.readAtMost(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(BUFFER_BYTES)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

/** Even a 16384-bit RSA key in PuTTY's format is well under this. */
private const val MAX_KEY_BYTES = 64 * 1024

private const val BUFFER_BYTES = 8 * 1024
