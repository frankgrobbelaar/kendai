package io.github.frankgrobbelaar.kendai

import android.app.Application
import io.github.frankgrobbelaar.kendai.books.FairPdfiumLock
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU

open class KendaiApplication : Application() {
    open val container: AppContainer by lazy { deviceContainer(this) }

    override fun onCreate() {
        super.onCreate()
        PdfiumCoreU.lock = FairPdfiumLock()
    }
}
