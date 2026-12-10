package io.github.frankgrobbelaar.kendai.ui.servers

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun `home network addresses and names look local, Tailscale and the internet don't`() {
        val local =
            listOf(
                "192.168.1.5",
                "10.0.0.2",
                "172.20.1.1",
                "169.254.3.4",
                "nas",
                "nas.local",
                "nas.fritz.box",
                "nas.home.arpa",
                "nas.localdomain",
                "fe80::1",
            )
        val elsewhere =
            listOf(
                "100.101.102.103",
                "nas.tail1234.ts.net",
                "fd7a:115c:a1e0::1a2b",
                "[FD7A:115C:A1E0:AB12:4843:CD96:6258:B240]",
                "example.com",
                "172.32.0.1",
                "8.8.8.8",
            )

        assertEquals(local, local.filter(LocalNetwork::looksLocal))
        assertEquals(emptyList<String>(), elsewhere.filter(LocalNetwork::looksLocal))
    }

    @Test
    fun `only addresses and names that can't be anywhere else are plainly local`() {
        val plainly =
            listOf(
                "192.168.1.5",
                "10.0.2.2",
                "172.20.1.1",
                "169.254.3.4",
                "fe80::1",
                "fd12:3456::1",
                "nas.local",
            )
        // A bare name or one ending in .lan may be the home network, or a name Tailscale gives.
        val maybe =
            listOf(
                "nas",
                "nas.lan",
                "nas.fritz.box",
                "100.101.102.103",
                "fd7a:115c:a1e0::1a2b",
                "nas.tail1234.ts.net",
                "8.8.8.8",
            )

        assertEquals(plainly, plainly.filter(LocalNetwork::plainlyLocal))
        assertEquals(emptyList<String>(), maybe.filter(LocalNetwork::plainlyLocal))
    }

    @Test
    fun `the phone itself isn't the home network, as for a server in Termux`() {
        val phone = listOf("127.0.0.1", "127.1.2.3", "::1", "[::1]", "localhost", "LOCALHOST")

        assertEquals(emptyList<String>(), phone.filter(LocalNetwork::looksLocal))
        assertEquals(emptyList<String>(), phone.filter(LocalNetwork::plainlyLocal))
    }
}
