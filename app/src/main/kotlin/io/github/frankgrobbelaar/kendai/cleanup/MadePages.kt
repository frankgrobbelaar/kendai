package io.github.frankgrobbelaar.kendai.cleanup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The pages a Clean up has made so far, each kept in [folder], in the job's folder, as soon as it's
 * made, so a paused job carries on from the page it reached rather than its first: by the page's
 * index among those planned, the pieces it's kept as, each as what's said of it, written as [said]
 * writes it, and its picture's bytes. A page left out is kept as no pieces.
 */
internal class MadePages<T>(private val folder: File, private val said: KSerializer<T>) {
    /** The pieces page [index] was kept as, if an earlier run, paused or stopped, made it. */
    fun of(index: Int): List<Pair<T, ByteArray>>? {
        val file = File(folder, index.toString())
        if (!file.isFile) return null
        val most = file.length()
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val count = input.readInt()
                if (count !in 0..most) throw IOException("Not a page kept whole")
                val pieces =
                    List(count) {
                        Json.decodeFromString(said, block(input, most).decodeToString()) to
                            block(input, most)
                    }
                pieces.takeIf { input.readInt() == WHOLE }
            }
        } catch (_: IOException) {
            // Cut short, as a device that stopped as it was kept can leave it: made again.
            null
        } catch (_: SerializationException) {
            null
        }
    }

    /** Keeps the [pieces] page [index] is kept as, for a run that carries on from here. */
    fun keep(index: Int, pieces: List<Pair<T, ByteArray>>) {
        folder.mkdirs()
        val part = File(folder, "$index.part")
        DataOutputStream(part.outputStream().buffered()).use { output ->
            output.writeInt(pieces.size)
            for ((piece, bytes) in pieces) {
                val text = Json.encodeToString(said, piece).encodeToByteArray()
                output.writeInt(text.size)
                output.write(text)
                output.writeInt(bytes.size)
                output.write(bytes)
            }
            output.writeInt(WHOLE)
        }
        if (!part.renameTo(File(folder, index.toString()))) {
            throw IOException("Couldn't keep page $index")
        }
    }

    /** The block of bytes [input] has next, after its size, no more than the file's [most]. */
    private fun block(input: DataInputStream, most: Long): ByteArray {
        val size = input.readInt()
        if (size !in 0..most) throw IOException("Not a page kept whole")
        return ByteArray(size).also(input::readFully)
    }

    private companion object {
        /** What ends a page kept whole, which a file left as zeros, or cut short, hasn't. */
        const val WHOLE = 0x4b454e44
    }
}
