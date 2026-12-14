# R8 rules for kendai's release build. Libraries that need keep rules get them here, with a line on
# why. These began as tansu's, which uses the same server libraries.

# BouncyCastle's JCA provider registers its algorithms by class name, and sshj and smbj look them up
# through it, so R8 can't see which ones are used. Only the provider is kept whole: the rest of
# BouncyCastle stays as far as the provider and the libraries reach it in code.
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-dontwarn org.bouncycastle.**

# sshj looks this up by name to learn whether it can decrypt passphrase-protected PEM keys.
-keep class org.bouncycastle.openssl.PEMDecryptor

# sshj builds its ciphers, MACs, key exchanges and key formats from factories found by name.
-keep class net.schmizz.sshj.** { *; }

# smbj wires its connection with an event bus (mbassador) that finds handlers by annotation. This
# keeps sshj's own com.hierynomus.sshj classes too.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }

# Parts of smbj, sshj and mbassador kendai doesn't use: Kerberos sign-in and expression filters.
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.login.**
-dontwarn javax.el.**

# PDFBox reads JPEG 2000 pictures through jp2-android, which kendai leaves out: Clean up never has
# PDFBox decode a PDF's pictures, only read their sizes or move pages as they are.
-dontwarn com.gemalto.jp2.**

# Tesseract's native code calls this by name as it reads a page, to say how far it's got, so R8 sees
# nothing call it.
-keepclassmembers class com.googlecode.tesseract.android.TessBaseAPI {
    void onProgressValues(int, int, int, int, int, int, int, int, int);
}
