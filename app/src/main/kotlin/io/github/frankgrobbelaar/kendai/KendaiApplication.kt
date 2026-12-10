package io.github.frankgrobbelaar.kendai

import android.app.Application
import io.github.frankgrobbelaar.kendai.books.FairPdfiumLock
import io.legere.pdfiumandroid.core.unlocked.PdfiumCoreU
import java.security.Security
import org.bouncycastle.jce.provider.BouncyCastleProvider

open class KendaiApplication : Application() {
    open val container: AppContainer by lazy { deviceContainer(this) }

    override fun onCreate() {
        super.onCreate()
        PdfiumCoreU.lock = FairPdfiumLock()
        // Android ships a cut-down BouncyCastle as "BC". SFTP's key exchange needs the whole one.
        Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        Security.addProvider(BouncyCastleProvider())
    }
}
