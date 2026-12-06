package io.github.frankgrobbelaar.kendai.books

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.http.HttpError
import org.readium.r2.shared.util.http.HttpRequest
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineTest {
    @Test
    fun `Readium's way to the internet is closed`() = runTest {
        val cover = checkNotNull(AbsoluteUrl("https://example.com/cover.jpg"))

        val fetched = OfflineHttpClient.stream(HttpRequest(cover))

        assertTrue(fetched.failureOrNull() is HttpError.Unreachable)
    }

    @Test
    fun `WebViews are taken offline once, however many books open`() = runTest {
        var times = 0
        val webViews = OfflineWebViews { times++ }

        webViews.ready()
        webViews.ready()

        assertEquals(1, times)
    }
}
