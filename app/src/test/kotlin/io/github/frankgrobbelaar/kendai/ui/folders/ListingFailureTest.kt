package io.github.frankgrobbelaar.kendai.ui.folders

import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.HostKey
import org.junit.Assert.assertEquals
import org.junit.Test

class ListingFailureTest {
    @Test
    fun `each error says what's wrong where it can be put right`() {
        val key = HostKey("ssh-ed25519", "SHA256:test")

        assertEquals(
            ListingFailure.NoAnswer,
            listingFailureOf(FileSystemException.Unreachable("nas")),
        )
        assertEquals(
            ListingFailure.Missing,
            listingFailureOf(FileSystemException.NotFound("/Books")),
        )
        assertEquals(
            ListingFailure.ShareGone("Media"),
            listingFailureOf(FileSystemException.ShareMissing("Media")),
        )
        assertEquals(
            ListingFailure.Locked,
            listingFailureOf(FileSystemException.AccessDenied("/Books")),
        )
        assertEquals(ListingFailure.SetUp, listingFailureOf(FileSystemException.AuthFailed("nas")))
        assertEquals(
            ListingFailure.SetUp,
            listingFailureOf(FileSystemException.Incompatible("nas")),
        )
        assertEquals(
            ListingFailure.SetUp,
            listingFailureOf(FileSystemException.HostKeyChanged(key, key)),
        )
    }
}
