package io.github.frankgrobbelaar.kendai

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val TIMEOUT_MILLIS = 15_000

/**
 * Reads a URL over HTTPS, naming kendai to the server as [agent], as GitHub asks every client to
 * name itself: this names nothing about you. Throws an IOException for anything but a 200.
 */
internal fun httpGet(url: String, agent: String): InputStream {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = TIMEOUT_MILLIS
    connection.readTimeout = TIMEOUT_MILLIS
    connection.setRequestProperty("User-Agent", agent)
    val code = connection.responseCode
    if (code != HttpURLConnection.HTTP_OK) {
        connection.disconnect()
        throw IOException("HTTP $code from $url")
    }
    return connection.inputStream
}
