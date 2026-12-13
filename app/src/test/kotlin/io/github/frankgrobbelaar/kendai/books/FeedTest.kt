package io.github.frankgrobbelaar.kendai.books

import android.system.OsConstants
import io.github.frankgrobbelaar.kendai.files.CountingSource
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * An archive on a server fed to libarchive: a little after a seek or skip, more as reads run on.
 */
@RunWith(RobolectricTestRunner::class)
class FeedTest {
    private val server = CountingSource(ByteArray(MB))
    private val feed = Libarchive.Feed(server)

    /** How many bytes one of libarchive's reads asks of the server. */
    private fun asked(): Long {
        val before = server.read
        feed.onRead(0, server)
        return server.read - before
    }

    @Test
    fun `reads ask for more as they run on, and for little again after a seek or skip`() {
        assertEquals(listOf(16L, 32L, 64L, 64L).map { it * KB }, List(4) { asked() })

        feed.onSkip(0, server, 100L * KB)
        assertEquals(16L * KB, asked())
        // Asking where it is isn't a seek.
        feed.onSeek(0, server, 0, OsConstants.SEEK_CUR)
        assertEquals(32L * KB, asked())
        feed.onSeek(0, server, 10, OsConstants.SEEK_SET)
        assertEquals(16L * KB, asked())
    }

    private companion object {
        const val KB = 1024
        const val MB = 1024 * KB
    }
}
