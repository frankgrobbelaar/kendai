package io.github.frankgrobbelaar.kendai.convert

/**
 * PalmDOC's compression, the other way from [PalmDoc.unpack]: LZ77 with copies of three to ten
 * bytes from up to 2,047 bytes back, a space folded into the letter after it, and the bytes that
 * can't stand for themselves written out in runs of up to eight. Written from the format's
 * documentation.
 */
internal object PalmDocPacker {
    /** [data], one text record's worth, compressed. */
    fun pack(data: ByteArray): ByteArray {
        val out = Bytes(data.size)
        val raw = Bytes(MAX_RAW)
        val recent = RecentThrees(data)
        var at = 0
        while (at < data.size) {
            val copy = recent.longestAt(at)
            val byte = data[at].toInt() and BYTE
            val folded =
                byte == SPACE && at + 1 < data.size && data[at + 1].toInt() and BYTE in FOLDS
            when {
                copy != null -> {
                    flush(raw, out)
                    val pair =
                        BACK_MARK or (copy.distance shl LENGTH_BITS) or (copy.length - MIN_COPY)
                    out.add(pair shr Byte.SIZE_BITS)
                    out.add(pair and BYTE)
                    at += copy.length
                }
                folded -> {
                    flush(raw, out)
                    out.add((data[at + 1].toInt() and BYTE) or HIGH_BIT)
                    at += 2
                }
                byte == 0 || byte in LITERALS -> {
                    flush(raw, out)
                    out.add(byte)
                    at++
                }
                else -> {
                    raw.add(byte)
                    if (raw.size == MAX_RAW) flush(raw, out)
                    at++
                }
            }
            recent.seen(at)
        }
        flush(raw, out)
        return out.toByteArray()
    }

    /** Writes the bytes waiting in [raw] to [out], after the number of them, and empties it. */
    private fun flush(raw: Bytes, out: Bytes) {
        if (raw.size == 0) return
        out.add(raw.size)
        out.add(raw.toByteArray())
        raw.clear()
    }

    /** A copy of [length] bytes from [distance] bytes back. */
    private class Copy(val distance: Int, val length: Int)

    /**
     * Where each run of three bytes was last seen in [data], to find what to copy from. Only the
     * latest few places for each are tried, so packing stays quick on text that repeats.
     */
    private class RecentThrees(private val data: ByteArray) {
        private val head = IntArray(BUCKETS) { NONE }
        private val previous = IntArray(data.size) { NONE }
        private var indexed = 0

        /** Notes every place before [upTo] that a copy could start from. */
        fun seen(upTo: Int) {
            while (indexed < upTo && indexed + MIN_COPY <= data.size) {
                val bucket = bucketAt(indexed)
                previous[indexed] = head[bucket]
                head[bucket] = indexed
                indexed++
            }
            indexed = maxOf(indexed, upTo.coerceAtMost(data.size))
        }

        /** The longest copy that can stand for the bytes at [at], or null if none has three. */
        fun longestAt(at: Int): Copy? {
            if (at + MIN_COPY > data.size) return null
            var best: Copy? = null
            var candidate = head[bucketAt(at)]
            var tries = 0
            while (candidate != NONE && at - candidate <= MAX_DISTANCE && tries++ < MAX_TRIES) {
                val length = matchLength(candidate, at)
                if (length >= MIN_COPY && (best == null || length > best.length)) {
                    best = Copy(at - candidate, length)
                    if (length == MAX_COPY) break
                }
                candidate = previous[candidate]
            }
            return best
        }

        private fun matchLength(from: Int, at: Int): Int {
            var length = 0
            while (
                length < MAX_COPY &&
                    at + length < data.size &&
                    data[from + length] == data[at + length]
            ) {
                length++
            }
            return length
        }

        private fun bucketAt(at: Int): Int {
            val three =
                ((data[at].toInt() and BYTE) shl TWO_BYTES) or
                    ((data[at + 1].toInt() and BYTE) shl Byte.SIZE_BITS) or
                    (data[at + 2].toInt() and BYTE)
            return (three * HASH) ushr (Int.SIZE_BITS - BUCKET_BITS)
        }
    }

    private const val SPACE = 0x20
    private const val BYTE = 0xFF
    private const val HIGH_BIT = 0x80
    private const val BACK_MARK = 0x8000
    private const val LENGTH_BITS = 3
    private const val MIN_COPY = 3
    private const val MAX_COPY = 10
    private const val MAX_DISTANCE = 2047
    private const val MAX_RAW = 8
    private const val MAX_TRIES = 32
    private const val TWO_BYTES = 16
    private const val BUCKET_BITS = 12
    private const val BUCKETS = 1 shl BUCKET_BITS
    private const val HASH = -1640531535
    private const val NONE = -1
    private val FOLDS = 0x40..0x7F
    private val LITERALS = 0x09..0x7F
}
