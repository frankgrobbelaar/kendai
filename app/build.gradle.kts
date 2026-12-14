import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val kendaiVersion = providers.gradleProperty("kendai.version").get()

android {
    namespace = "io.github.frankgrobbelaar.kendai"
    // 37.2: libarchive needs Android 17's second minor release to compile against. The app still
    // targets 37 and runs from 30, so nothing changes on a device.
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.frankgrobbelaar.kendai"
        // Android 11: most Android e-ink readers run 11 to 13.
        minSdk = 30
        targetSdk = 37
        versionName = kendaiVersion
        versionCode = versionCodeOf(kendaiVersion)
        // The native libraries kendai ships: 64-bit ARM for phones, 32-bit ARM for older e-ink
        // readers and x86_64 for the emulator. No device with Android 11 is 32-bit x86, and leaving
        // it out keeps a fourth copy of Tesseract's libraries out of the APK.
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    // The release key comes from the environment: the release workflow sets these from the
    // repository's secrets (docs/releasing.md). Without them a release build is left unsigned.
    val keystore = providers.environmentVariable("KENDAI_KEYSTORE").orNull
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.environmentVariable("KENDAI_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("KENDAI_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("KENDAI_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Readium's reader uses Java APIs newer than Android 11's, which desugaring brings along.
        isCoreLibraryDesugaringEnabled = true
    }

    androidResources {
        // Readium's stand-ins for Times and Helvetica are GPL, and nothing of Readium's loads them:
        // a fixed-layout book's text in either, if the book doesn't bring the font, shows in
        // Android's own. Its older reader's comic player, OpenDyslexic (a font kendai doesn't
        // offer) and its scripts' source maps go too. So do PDFBox's fonts, character maps and
        // glyph lists, 4.6 MB that only reading a PDF's text, or writing it in PDFBox's fonts,
        // needs: Clean up writes pictures of pages, or moves pages as they are, and lays text over
        // them in a font of its own. The rest is the default.
        ignoreAssetsPattern =
            "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~:" +
                "<dir>android-fonts-patch:<dir>divina:<file>OpenDyslexic-*:<file>*.map:" +
                "<dir>tom_roush"
    }

    packaging {
        resources {
            // BouncyCastle's jars each carry the same licence files; one copy is enough.
            pickFirsts += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        checkDependencies = true
        // New library versions are Dependabot's job, not a reason to fail a build.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // Timber comes with Readium, and its check would have kendai log through it too.
        disable += "LogNotTimber"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Robolectric reaches into FileDescriptor, which Java keeps closed unless asked.
            all {
                it.jvmArgs(
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
                )
            }
        }
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Room writes each version of the library's schema here, so a later one can be migrated to.
room { schemaDirectory("$projectDir/schemas") }

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    // Which way up a cover picture is; Media3 and Readium bring the same version already.
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.coil.compose)
    implementation(libs.readium.shared)
    implementation(libs.readium.streamer)
    implementation(libs.readium.navigator.web.reflowable)
    implementation(libs.readium.navigator.web.fixedlayout)
    implementation(libs.readium.navigator.media.tts)
    // The media session read-aloud plays in, with its notification (speech/ReadAloudService.kt).
    implementation(libs.androidx.media3.session)
    // Already in Readium's reader: kendai uses it to keep books' pages offline
    // (books/OfflineWebViews.kt).
    implementation(libs.androidx.webkit)
    implementation(libs.pdfium)
    // PDFium's core, for its lock and walking a PDF's outline safely (books/PdfBook.kt).
    implementation(libs.pdfium.core)
    implementation(libs.libarchive)
    implementation(libs.pdfbox.android) {
        // Kendai has BouncyCastle's jdk18on build, which the port's jdk15to18 one would clash
        // with; PDFBox only needs it for PDFs encrypted to a certificate.
        exclude(group = "org.bouncycastle")
    }
    // Tesseract, with the Leptonica, libjpeg and libpng it's built with, which reads the text in
    // scans for Clean up (recognition/TesseractRecogniser.kt).
    implementation(libs.tesseract4android)
    implementation(libs.jsoup)
    // Markdown documents read as HTML, with GitHub's tables, struck words, bare links, task lists
    // and footnotes (convert/DocumentConverter.kt).
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.commonmark.ext.task.list.items)
    implementation(libs.commonmark.ext.footnotes)
    // SMB and SFTP servers, as in tansu (files/SmbFileSystem.kt and files/SftpFileSystem.kt), with
    // the whole of BouncyCastle, which SFTP's key exchange needs (KendaiApplication.kt).
    implementation(libs.smbj)
    implementation(libs.sshj)
    implementation(libs.bouncycastle.prov)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.core)
    // For GitHub's answer about the latest release (updates/Updates.kt).
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.compose.ui.test.junit4)
    // A real SSH server in the SFTP tests, and Samba in Docker in the SMB tests.
    testImplementation(libs.sshd.core)
    testImplementation(libs.sshd.sftp)
    testImplementation(libs.testcontainers)

    detektPlugins(libs.compose.rules.detekt)
}

/** `1.2.3` becomes `10203`, so every release has a higher code than the one before. */
fun versionCodeOf(version: String): Int {
    val (major, minor, patch) = version.split(".").map(String::toInt)
    return major * 10_000 + minor * 100 + patch
}
