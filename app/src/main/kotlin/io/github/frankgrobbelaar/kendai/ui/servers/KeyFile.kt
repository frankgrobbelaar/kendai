package io.github.frankgrobbelaar.kendai.ui.servers

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A private key file picked on the device: its name, to show, and what it says. */
class KeyFile(val name: String, val text: String)

/** Reads the key file at [uri], or nothing if it can't be read or is too big to be a key. */
suspend fun readKeyFile(context: Context, uri: Uri): KeyFile? =
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name =
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: uri.lastPathSegment.orEmpty()
        try {
            resolver.openInputStream(uri)?.use { input ->
                val bytes = input.readAtMost(MAX_KEY_BYTES + 1)
                if (bytes.size > MAX_KEY_BYTES) null else KeyFile(name, bytes.decodeToString())
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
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
