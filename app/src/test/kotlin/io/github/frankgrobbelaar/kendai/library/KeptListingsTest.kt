package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.FakeServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class KeptListingsTest {
    @Test
    fun `a folder's listed once, until it's among those listed longest ago past 20,000 entries`() =
        runTest {
            val nas = FakeServer()
            repeat(20_000) { nas.put("/Big/$it.epub", byteArrayOf(1)) }
            nas.put("/Small/Moby-Dick.epub", byteArrayOf(1))
            val kept = KeptListings(nas)

            assertEquals(20_000, kept.list("/Big").size)
            kept.list("/Big")
            assertEquals(listOf("/Big"), nas.listed)

            kept.list("/Small")
            kept.list("/Big")
            assertEquals(listOf("/Big", "/Small", "/Big"), nas.listed)
        }
}
