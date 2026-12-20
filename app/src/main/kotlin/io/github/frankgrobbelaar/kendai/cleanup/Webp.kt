package io.github.frankgrobbelaar.kendai.cleanup

import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN

/**
 * What a WebP's chunks say of its picture, read as the WebP container's specification, RFC 9649,
 * lays them out: "RIFF", the file's size and "WEBP", then chunks, each a name, a size and what it
 * holds.
 */
internal object Webp {
    /**
     * Whether [bytes] are a WebP that keeps every pixel as it was: the chunk of its picture, after
     * those an extended one has before it, is a VP8L, not a VP8.
     */
    fun isLossless(bytes: ByteArray): Boolean =
        chunksOf(bytes).map { it.name }.firstOrNull { it == LOSSLESS || it == LOSSY } == LOSSLESS

    /**
     * Whether [bytes] are an animated WebP, as its extended header's flag says, or its animation
     * chunk: Android draws only its first frame.
     */
    fun isAnimated(bytes: ByteArray): Boolean =
        chunksOf(bytes).any {
            it.name == ANIMATION ||
                it.name == EXTENDED && it.at < bytes.size && bytes[it.at].toInt() and ANIMATED != 0
        }

    /** A chunk: its [name], and where what it holds starts in its file's bytes, [at]. */
    private class Chunk(val name: String, val at: Int)

    /** The chunks of the WebP [bytes], in order, as far as they can be read. */
    private fun chunksOf(bytes: ByteArray): Sequence<Chunk> = sequence {
        var at = FIRST_CHUNK
        while (at + HEADER <= bytes.size) {
            yield(Chunk(String(bytes, at, NAME, Charsets.US_ASCII), at + HEADER))
            val size = ByteBuffer.wrap(bytes, at + NAME, Int.SIZE_BYTES).order(LITTLE_ENDIAN).int
            if (size !in 0..bytes.size - at) break
            // A chunk of an odd size is padded to an even one.
            at += HEADER + size + size % 2
        }
    }

    /** Where the first chunk starts, after "RIFF", the file's size and "WEBP". */
    private const val FIRST_CHUNK = 12

    /** A chunk's name and size, before what it holds. */
    private const val HEADER = 8
    private const val NAME = 4
    private const val LOSSLESS = "VP8L"
    private const val LOSSY = "VP8 "
    private const val EXTENDED = "VP8X"
    private const val ANIMATION = "ANIM"

    /** The extended header's flag for an animation. */
    private const val ANIMATED = 0x02
}
