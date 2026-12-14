package io.github.frankgrobbelaar.kendai.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar

/**
 * Something kendai is built with, under its licence, and where to read both; and the [notice] its
 * licence asks to be shown with it, if any.
 */
private class Work(
    val name: String,
    val licence: String,
    val url: String,
    val notice: String? = null,
)

private const val APACHE = "Apache License 2.0"
private const val MIT = "MIT License"
private const val BSD_2 = "BSD 2-Clause License"
private const val BSD_3 = "BSD 3-Clause License"
private const val OFL = "SIL Open Font License 1.1"

/**
 * What ships inside kendai, besides kendai itself, and the models Clean up downloads to read text.
 */
private val works =
    listOf(
        Work("Kendai", MIT, "https://github.com/frankgrobbelaar/kendai"),
        Work("AndroidX and Jetpack Compose", APACHE, "https://github.com/androidx/androidx"),
        Work("AndroidX Media3", APACHE, "https://github.com/androidx/media"),
        Work("Compose Multiplatform", APACHE, "https://github.com/JetBrains/compose-multiplatform"),
        Work("Kotlin and kotlinx", APACHE, "https://github.com/JetBrains/kotlin"),
        Work("Readium Kotlin Toolkit", BSD_3, "https://github.com/readium/kotlin-toolkit"),
        Work(
            "approx-string-match, in Readium",
            MIT,
            "https://github.com/robertknight/approx-string-match-js",
        ),
        Work("es-shims, in Readium", MIT, "https://github.com/es-shims"),
        Work("PDFium", "$BSD_3 and $APACHE", "https://pdfium.googlesource.com/pdfium/"),
        Work("FreeType", "FreeType License", "https://freetype.org/license.html"),
        Work("OpenJPEG", BSD_2, "https://github.com/uclouvain/openjpeg"),
        Work("Abseil", APACHE, "https://github.com/abseil/abseil-cpp"),
        Work("Little CMS", MIT, "https://github.com/mm2/Little-CMS"),
        Work("PdfiumAndroidKt", APACHE, "https://github.com/johngray1965/PdfiumAndroidKt"),
        Work("PdfBox-Android", APACHE, "https://github.com/TomRoush/PdfBox-Android"),
        Work(
            "Apache PDFBox, in PdfBox-Android",
            APACHE,
            "https://pdfbox.apache.org",
            // As its NOTICE file says.
            notice =
                "This product includes software developed at The Apache Software Foundation " +
                    "(http://www.apache.org/).",
        ),
        Work("Tesseract", APACHE, "https://github.com/tesseract-ocr/tesseract"),
        Work("Tesseract's fast models", APACHE, "https://github.com/tesseract-ocr/tessdata_fast"),
        Work("Tesseract4Android", APACHE, "https://github.com/adaptech-cz/Tesseract4Android"),
        Work("tess-two, in Tesseract4Android", APACHE, "https://github.com/rmtheis/tess-two"),
        Work("Leptonica", BSD_2, "https://github.com/DanBloomberg/leptonica"),
        Work(
            "libjpeg",
            "IJG License",
            "https://ijg.org",
            // As its README asks of a program that ships it.
            notice = "This software is based in part on the work of the Independent JPEG Group.",
        ),
        Work(
            "libpng",
            "PNG Reference Library License version 2",
            "https://github.com/pnggroup/libpng",
        ),
        Work("libarchive", BSD_2, "https://github.com/libarchive/libarchive"),
        Work("libarchive for Android", APACHE, "https://github.com/zhanghai/libarchive-android"),
        Work("zlib", "zlib License", "https://zlib.net/zlib_license.html"),
        Work("bzip2", "bzip2 License", "https://sourceware.org/bzip2/"),
        Work("XZ Utils", "BSD Zero Clause License", "https://github.com/tukaani-project/xz"),
        Work("Zstandard", BSD_3, "https://github.com/facebook/zstd"),
        Work("LZ4", BSD_2, "https://github.com/lz4/lz4"),
        Work("Mbed TLS", APACHE, "https://github.com/Mbed-TLS/mbedtls"),
        Work(
            "Protocol Buffers, in DataStore",
            BSD_3,
            "https://github.com/protocolbuffers/protobuf",
        ),
        Work("Coil", APACHE, "https://github.com/coil-kt/coil"),
        Work("Okio", APACHE, "https://github.com/square/okio"),
        Work("jsoup", MIT, "https://jsoup.org/license"),
        Work("commonmark-java", BSD_2, "https://github.com/commonmark/commonmark-java"),
        Work("autolink-java, in commonmark-java", MIT, "https://github.com/robinst/autolink-java"),
        Work("Guava", APACHE, "https://github.com/google/guava"),
        Work("Timber", APACHE, "https://github.com/JakeWharton/timber"),
        Work("Koi", APACHE, "https://github.com/mcxiaoke/kotlin-koi"),
        Work("Accompanist", APACHE, "https://github.com/google/accompanist"),
        Work("JSpecify", APACHE, "https://github.com/jspecify/jspecify"),
        Work("smbj", APACHE, "https://github.com/hierynomus/smbj"),
        Work("sshj", APACHE, "https://github.com/hierynomus/sshj"),
        Work("ASN.One", APACHE, "https://github.com/hierynomus/asn-one"),
        Work("Bouncy Castle", "Bouncy Castle Licence", "https://www.bouncycastle.org/licence.html"),
        Work("MBassador", MIT, "https://github.com/bennidi/mbassador"),
        Work("SLF4J", MIT, "https://www.slf4j.org/license.html"),
        Work(
            "desugar_jdk_libs",
            "GNU GPL 2.0 with the Classpath Exception",
            "https://github.com/google/desugar_jdk_libs",
        ),
        Work("Literata", OFL, "https://github.com/googlefonts/literata"),
        Work("Source Sans 3", OFL, "https://github.com/adobe-fonts/source-sans"),
        Work("Atkinson Hyperlegible", OFL, "https://www.brailleinstitute.org/freefont/"),
        Work("IBM Plex Serif and IBM Plex Mono", OFL, "https://github.com/IBM/plex"),
        Work(
            "AccessibleDfA and iA Writer Duospace, in Readium",
            OFL,
            "https://github.com/readium/readium-css",
        ),
    )

/** Kendai and the open-source work it's built with, each opening in the browser. */
@Composable
fun LicencesScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier = modifier.fillMaxSize()) {
        KendaiTopBar(
            title = stringResource(R.string.licences_title),
            subtitle = stringResource(R.string.nav_settings),
            onBack = onBack,
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    text = stringResource(R.string.licences_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            items(works, key = { it.name }) { work ->
                Column(
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable(role = Role.Button) { browse(context, work.url) }
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(text = work.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = work.licence,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    work.notice?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Opens [url] in the browser: the browser goes there, not kendai. */
private fun browse(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.licences_no_browser, Toast.LENGTH_LONG).show()
    }
}
