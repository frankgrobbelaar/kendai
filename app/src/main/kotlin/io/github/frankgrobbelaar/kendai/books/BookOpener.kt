package io.github.frankgrobbelaar.kendai.books

import android.content.Context
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.asset.ContainerAsset
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

/** Why a book didn't open, in terms the reader can put into words. */
enum class OpenFailure {
    /** The file isn't where the library last found it. */
    Missing,

    /** Kendai doesn't read this format, or this kind of book in it, yet. */
    NotYet,

    /** The file is damaged, or isn't what its name says. */
    Damaged,

    /** The book is locked with DRM, which kendai doesn't open. */
    Locked,
}

/** A book opened by Readium, or why it couldn't be. */
sealed interface Opening {
    /** The caller closes [publication] when it's done with it. */
    class Ready(val publication: Publication) : Opening

    data class Failed(val why: OpenFailure) : Opening
}

/**
 * Opens book files with Readium's streamer, which reads them as publications. Only the formats
 * kendai has a reader for open; the rest say they're not read yet.
 */
class BookOpener(context: Context, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val httpClient = DefaultHttpClient()
    private val assets = AssetRetriever(context.contentResolver, httpClient)
    private val opener =
        PublicationOpener(DefaultPublicationParser(context, httpClient, assets, pdfFactory = null))

    suspend fun open(path: String): Opening =
        withContext(io) {
            val file = File(path)
            when {
                !file.isFile -> Opening.Failed(OpenFailure.Missing)
                BookFormat.of(file.name) !in READ -> Opening.Failed(OpenFailure.NotYet)
                else -> openWithReadium(file)
            }
        }

    /**
     * Opens a file in a format Readium reads. If it can't, the file isn't what its name says, or is
     * damaged; if it's locked with DRM, Readium only reads it as far as its contents. The file is
     * closed again unless it opens, even when the opening is cancelled.
     */
    private suspend fun openWithReadium(file: File): Opening {
        val retrieved =
            assets.retrieve(file).getOrElse {
                return Opening.Failed(OpenFailure.Damaged)
            }
        // A book's files, such as an EPUB's, stay safe to ask for once it's closed.
        val asset =
            if (retrieved is ContainerAsset) {
                ContainerAsset(retrieved.format, BookFiles(retrieved.container))
            } else {
                retrieved
            }
        val opened =
            try {
                opener.open(asset, allowUserInteraction = false)
            } catch (cancelled: CancellationException) {
                asset.close()
                throw cancelled
            }
        val publication = opened.getOrElse {
            asset.close()
            return Opening.Failed(OpenFailure.Damaged)
        }
        if (publication.isRestricted) {
            publication.close()
            return Opening.Failed(OpenFailure.Locked)
        }
        return Opening.Ready(publication)
    }

    private companion object {
        /** The formats kendai reads so far. */
        val READ = setOf(BookFormat.Epub)
    }
}
