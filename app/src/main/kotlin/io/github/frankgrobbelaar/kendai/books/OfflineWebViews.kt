package io.github.frankgrobbelaar.kendai.books

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps books' pages offline. Kendai reaches the internet for its updates, and a page that names a
 * picture, a font or a script online would otherwise fetch it, telling a server the book was read.
 * Every WebView in kendai is sent through a proxy that isn't there, so nothing they ask the network
 * for arrives. Readium answers for a book's own files before the network is asked, so reading is
 * untouched.
 */
class OfflineWebViews(private val goOffline: suspend () -> Unit = ::throughNowhere) {
    private val lock = Mutex()
    @Volatile private var offline = false

    /** Returns once kendai's WebViews are offline: the first call sees to it. */
    suspend fun ready() {
        if (offline) return
        lock.withLock {
            if (!offline) {
                goOffline()
                offline = true
            }
        }
    }
}

/**
 * Sends every WebView's requests to a proxy on this device that nothing listens on, with no way
 * around it, and returns once WebView says that's in place. Android 11's own WebView already
 * supports this; one too old to would be left as it is.
 */
private suspend fun throughNowhere() =
    withContext(Dispatchers.Main) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@withContext
        val nowhere =
            ProxyConfig.Builder()
                .addProxyRule(NOWHERE)
                // Not even the device's own addresses go round it.
                .removeImplicitRules()
                .build()
        suspendCancellableCoroutine { applied ->
            ProxyController.getInstance().setProxyOverride(nowhere, Runnable::run) {
                applied.resume(Unit)
            }
        }
    }

/** The discard port, which nothing on Android listens on, so every request is refused at once. */
private const val NOWHERE = "http://127.0.0.1:9"
