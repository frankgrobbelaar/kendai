package io.github.frankgrobbelaar.kendai.files

import java.io.IOException
import java.net.SocketException
import net.schmizz.sshj.common.SSHException
import net.schmizz.sshj.connection.ConnectionException
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.TransportException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/** What sshj's failures reading a file mean, for the ones a real server can't easily show. */
class SftpFailuresTest {
    @Test
    fun `a read that fails says whether the connection was lost, or only the file wouldn't read`() {
        val lost =
            listOf(
                ConnectionException("Closed"),
                TransportException("Broken transport; encountered EOF"),
                SFTPException(Response.StatusCode.CONNECITON_LOST, "Lost"),
                SFTPException(Response.StatusCode.NO_CONNECTION, "None"),
                SFTPException("Timeout expired"),
                // A connection reset or aborted, as when the phone moves from Wi-Fi to mobile data.
                SSHException(SocketException("Connection reset")),
                SSHException("Software caused connection abort"),
            )
        for (failure in lost) {
            assertThrows(ConnectionLost::class.java) { sftpIo { throw failure } }
        }

        val own =
            listOf(
                SFTPException(Response.StatusCode.PERMISSION_DENIED, "Permission denied"),
                SFTPException(Response.StatusCode.FAILURE, "Input/output error"),
                IllegalStateException("Could not retrieve data for pending read request"),
            )
        for (failure in own) {
            val read = assertThrows(IOException::class.java) { sftpIo { throw failure } }
            assertFalse(read is ConnectionLost)
        }
    }

    @Test
    fun `a read that trips over what a lost connection left is lost with it`() {
        val tripped = ArrayIndexOutOfBoundsException("arraycopy: destination index -4")

        assertThrows(ConnectionLost::class.java) { sftpIo(lost = { true }) { throw tripped } }
    }
}
