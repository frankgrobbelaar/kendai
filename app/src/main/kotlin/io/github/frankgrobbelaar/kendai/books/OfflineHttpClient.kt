package io.github.frankgrobbelaar.kendai.books

import org.readium.r2.shared.util.DebugError
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.http.HttpClient
import org.readium.r2.shared.util.http.HttpError
import org.readium.r2.shared.util.http.HttpRequest
import org.readium.r2.shared.util.http.HttpStreamResponse

/**
 * Readium's way to the internet, closed: kendai reads books from their own files, so whatever a
 * book points to online stays there, and asking for it fails as if it can't be reached.
 */
internal object OfflineHttpClient : HttpClient {
    override suspend fun stream(request: HttpRequest): Try<HttpStreamResponse, HttpError> =
        Try.failure(HttpError.Unreachable(DebugError("Kendai doesn't fetch ${request.url}")))
}
