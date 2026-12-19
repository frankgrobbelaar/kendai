# Development

## Setting up a PC

- Install Android Studio. Its bundled JDK 21 runs Gradle, and Gradle fetches everything else,
  including the Android SDK platform it needs.
- Open the repo in Android Studio, or use the commands below from the repo's root.
- Turn on the pre-commit hook once per clone: `git config core.hooksPath .githooks`. It runs
  formatting and detekt before each commit, since `main` has no pull requests to catch them.

## Commands

| To | Run |
| --- | --- |
| Run every check CI runs, and build the debug app | `./gradlew check assembleDebug` |
| Fix formatting | `./gradlew spotlessApply` |
| Run the unit tests | `./gradlew testDebugUnitTest` |
| Install on a device or the emulator | `./gradlew installDebug` |

## The checks

| Check | What it does | Where it's set |
| --- | --- | --- |
| Spotless | ktfmt (kotlinlang style) for Kotlin and Gradle scripts; trailing whitespace and final newlines elsewhere | `build.gradle.kts` |
| detekt | Code smells and complexity, plus compose-rules for Compose. Any issue fails the build | `config/detekt/detekt.yml` |
| Android Lint | Warnings are errors. Checks for newer library versions are off: Dependabot handles those | `app/build.gradle.kts` |
| Kotlin | Compiler warnings are errors | `app/build.gradle.kts` |
| Unit tests | JUnit 4, Robolectric (Android 16, the newest it runs) and Compose UI tests, at phone and tablet sizes; SFTP against Apache MINA's SSH server in the test, SMB against Samba in Docker | `app/src/test` |

detekt is on a 2.0 alpha because compose-rules needs it and the 1.x line predates Kotlin 2.4. Move
to 2.0 stable when it ships. compose-rules allows one composition local, `LocalEink`, which says
whether e-ink mode is on.

Run `spotlessApply` on its own, not in the same command as `detekt`. Gradle runs the two side by
side, as they're in different projects, so detekt reads the files while Spotless rewrites them: it
reports on the code as it was before it was formatted, or fails on a file Spotless changed with "No
receiver found in qualified expression", which isn't a fault in the code.

The Samba tests start a container with Testcontainers. CI always has Docker; on a PC without it,
those tests are skipped and the rest still run.

## The emulator

The `Pixel_8` AVD runs Android 17, at the Galaxy S24's size class. A tablet AVD shows the rail and
two-page layouts. To run one without a window:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd Pixel_8 -no-window -no-audio
```

`adb exec-out screencap -p > screen.png` takes a screenshot to compare with the design boards.
E-ink mode can be turned on in Settings to check it on any emulator, though only a real e-ink
reader shows ghosting.

## Versions

Dependabot opens one grouped pull request a week for Gradle libraries and one for GitHub Actions.
Each must pass CI before it's merged. The versions themselves live in
[gradle/libs.versions.toml](../gradle/libs.versions.toml).

Gradle checks every library against
[gradle/verification-metadata.xml](../gradle/verification-metadata.xml), which pins one:
tesseract4android, the only library from JitPack. JitPack builds a library from its source when
it's first asked for, so the same version could come back as other bytes, and Tesseract's native
code reads the models and pages. Everything else, from Google's Maven and Maven Central, is trusted
by a pattern. Dependabot opens tesseract4android's own pull request, outside the group, which fails
until its new `.aar`, `.module` and `.pom` are pinned: check the `.aar` against the SHA-256 its
`.module` gives and the `.sha1` JitPack serves beside it, then put the three files' SHA-256s in the
file, in place of the old version's.
