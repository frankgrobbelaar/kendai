package io.github.frankgrobbelaar.kendai.books

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * How many PDFs the page reader has open. PDFium takes one call at a time across kendai, and the
 * reader needs it for every page it draws, so the library leaves a server's PDFs until none is.
 */
class OpenPdfs {
    private val open = MutableStateFlow(0)

    val count: StateFlow<Int> = open.asStateFlow()

    fun opened() = open.update { it + 1 }

    fun closed() = open.update { it - 1 }
}
