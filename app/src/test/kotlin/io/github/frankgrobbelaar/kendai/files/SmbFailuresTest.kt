package io.github.frankgrobbelaar.kendai.files

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What smbj's failures mean, for the ones a Samba container can't easily show. */
class SmbFailuresTest {
    private val nas =
        Server(
            id = "nas",
            name = "NAS",
            kind = Server.Kind.Smb,
            host = "nas",
            port = 445,
            share = "Media",
            username = "sam",
        )
    private val asGuest = nas.copy(username = "", signIn = Server.SignIn.Guest)

    @Test
    fun `a read that fails says whether the connection was lost, or only the file wouldn't read`() {
        val gone = NtStatus.STATUS_NETWORK_NAME_DELETED.value
        val locked = NtStatus.STATUS_FILE_LOCK_CONFLICT.value
        val lost =
            listOf(
                SMBRuntimeException("Timeout"),
                TransportException("Socket closed"),
                SMBApiException(gone, SMB2MessageCommandCode.SMB2_READ, null),
            )
        for (failure in lost) assertTrue(readFailingWith(failure) is ConnectionLost)

        val own = SMBApiException(locked, SMB2MessageCommandCode.SMB2_READ, null)
        assertFalse(readFailingWith(own) is ConnectionLost)
        // smbj tripping over itself, its failures otherwise being its own exceptions: as sshj's do.
        assertFalse(readFailingWith(IllegalStateException("Unexpected state")) is ConnectionLost)
    }

    /** What a read of a file fails with when smbj fails with [e]. */
    private fun readFailingWith(e: Exception): IOException =
        assertThrows(IOException::class.java) { smbIo { throw e } }

    @Test
    fun `a file another is deleting is gone to a read, but to a change it's in use`() {
        val pending =
            SMBApiException(
                NtStatus.STATUS_DELETE_PENDING.value,
                SMB2MessageCommandCode.SMB2_CREATE,
                null,
            )
        val missing =
            SMBApiException(
                NtStatus.STATUS_OBJECT_PATH_NOT_FOUND.value,
                SMB2MessageCommandCode.SMB2_CREATE,
                null,
            )
        val path = "/Books/kendai/a.json"

        assertTrue(
            smbRefusalOf(pending, path, nas, writing = false) is FileSystemException.NotFound
        )
        val changing = smbRefusalOf(pending, path, nas, writing = true)
        assertEquals(
            FileSystemException.Unwritable.Why.Other,
            (changing as FileSystemException.Unwritable).why,
        )
        // While what isn't there at all is gone to either.
        assertTrue(smbRefusalOf(missing, path, nas, writing = true) is FileSystemException.NotFound)
    }

    @Test
    fun `a server that signs every connection turns a guest away, and a login let in as one`() {
        val signing = SMB2GuestSigningRequiredException()

        assertTrue(smbFailureOf(signing, asGuest) is FileSystemException.GuestRefused)
        assertTrue(smbFailureOf(signing, nas) is FileSystemException.AuthFailed)
        assertTrue(
            smbFailureOf(SMBRuntimeException("Connection lost"), nas)
                is FileSystemException.Unreachable
        )
        assertTrue(
            smbFailureOf(IllegalStateException("Unexpected state"), nas)
                is FileSystemException.Unreachable
        )
    }

    @Test
    fun `a login let in only as a guest, or anonymously, wasn't the one typed`() {
        assertTrue(nas.letInAsGuest(guest = true, anonymous = false))
        assertTrue(nas.letInAsGuest(guest = false, anonymous = true))
        assertFalse(nas.letInAsGuest(guest = false, anonymous = false))
        assertFalse(asGuest.letInAsGuest(guest = true, anonymous = false))
    }
}
