package io.github.frankgrobbelaar.kendai.ui.reader

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.net.toUri
import androidx.core.view.children
import org.readium.r2.shared.util.Url

/**
 * Whether the page on the screen among this view's is zoomed in and can pan further [toRight], or
 * else to its left, as Readium pans a page zoomed in that a finger drags.
 */
internal fun View.pagePans(toRight: Boolean): Boolean =
    pageOnScreen()?.canScrollHorizontally(if (toRight) 1 else -1) == true

/** The web view among this view's that's on the screen, showing the page. */
internal fun View.pageOnScreen(): WebView? = pagesOnScreen().firstOrNull()

/**
 * The web views among this view's that are on the screen: one, or two as a page turns from one
 * chapter to the next.
 */
internal fun View.pagesOnScreen(): Sequence<WebView> =
    webViews().filter { it.isShown && it.getLocalVisibleRect(Rect()) }

/**
 * The web view among this view's that shows the chapter at [href]. Readium keeps the chapters
 * either side of the one on the screen ready, off it.
 */
internal fun View.webViewShowing(href: Url): WebView? =
    webViews().firstOrNull {
        it.isShown && it.url.orEmpty().toUri().path?.endsWith("/${href.path}") == true
    }

/** The web views among this view's: Readium's reader shows each chapter in one. */
private fun View.webViews(): Sequence<WebView> =
    when (this) {
        is WebView -> sequenceOf(this)
        is ViewGroup -> children.flatMap { it.webViews() }
        else -> emptySequence()
    }
