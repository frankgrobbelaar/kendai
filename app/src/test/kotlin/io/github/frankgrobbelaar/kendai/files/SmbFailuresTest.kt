package io.github.frankgrobbelaar.kendai.files

import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import io.github.frankgrobbelaar.kendai.servers.Server
import org.junit.Assert.assertFalse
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
    fun `a server that signs every connection turns a guest away, and a login let in as one`() {
        val signing = SMB2GuestSigningRequiredException()

        assertTrue(smbFailureOf(signing, asGuest) is FileSystemException.GuestRefused)
        assertTrue(smbFailureOf(signing, nas) is FileSystemException.AuthFailed)
        assertTrue(
            smbFailureOf(SMBRuntimeException("Connection lost"), nas)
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
