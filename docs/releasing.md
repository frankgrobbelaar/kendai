# Releasing

Kendai is never on a store. It's sideloaded, as tansu is: the owner shares the APK with people they
know, and the app updates itself from GitHub Releases.

## Versions

- `versionName` is semantic: `1.2.0`. It lives in `gradle.properties` as `kendai.version`.
- `versionCode` is derived from it (`major × 10000 + minor × 100 + patch`), so it always rises.
  Android refuses an update whose code isn't higher than the installed one.
- Every change someone would notice gets one plain line under "Unreleased" in `CHANGELOG.md`, in
  the same commit. A release turns that section into its notes.

## The signing key

Android installs an update only if it's signed with the same key as the app already installed.

- One release keystore of kendai's own, not tansu's, made once (6 Dec 2026) and kept outside the
  repo, with a backup somewhere safe. On the owner's PC it's in `%USERPROFILE%\kendai-release-key\`,
  with `KEEP-THIS-SAFE.txt` on keeping it.
- CI gets it as repository secrets: `KENDAI_KEYSTORE_BASE64`, `KENDAI_KEYSTORE_PASSWORD` and
  `KENDAI_KEY_PASSWORD`. The key's alias, `kendai`, isn't secret and is set in the workflow.
  `app/build.gradle.kts` signs a release build only when `KENDAI_KEYSTORE` (the keystore's path)
  and those passwords are set. The keystore is PKCS12, which keeps one password for the store and
  its key, so `KENDAI_KEY_PASSWORD` is the store's password too.
- The certificate's SHA-256 is in `.github/release-certificate.sha256`. The release workflow
  refuses to publish an APK signed by anything else.
- **Lose it and every installed copy has to be uninstalled before a new one goes on**, losing its
  library, groups and places unless they're synced. Treat it like a house key.

## Branches

- `main` is where the work happens. Every push runs CI.
- `release` is what kendai's users get, and the only source of updates. Moving it forward publishes
  a version; nothing is committed to it directly.

## Cutting a release

1. On `main`, raise the version and move "Unreleased" in `CHANGELOG.md` under it.
2. Fast-forward `release` to that commit: `git push origin main:release`.
3. The release workflow (`.github/workflows/release.yml`) checks the version is newer than every
   release so far, writes the notes from `CHANGELOG.md` (`scripts/release-notes.mjs`), runs every
   check, builds the signed APK (minified with R8), checks its signature, tags the commit
   (`v1.2.0`), and publishes a GitHub Release with the notes, `kendai.apk` and `kendai.apk.sha256`.
   Then it refreshes the downloads page.
4. The asset keeps the same name in every release, so one link always fetches the newest:
   `https://github.com/frankgrobbelaar/kendai/releases/latest/download/kendai.apk`.

## The downloads page

[frankgrobbelaar.github.io/kendai](https://frankgrobbelaar.github.io/kendai/) is the one link to
send people. It's drawn in Washi, as tansu's is in Kiri, and says, plainly:

- what kendai is, with a Download button for the newest `kendai.apk`, its version and size;
- that kendai isn't on the Play Store or any other store, on purpose: it's a personal app shared
  with people the owner knows, so Android asks before installing it;
- how to install it the first time, on a phone, a tablet or an e-ink reader (the steps below), and
  that updates then arrive in the app;
- that it's open source, signed by the owner, and has no sign-in, ads or tracking;
- what's new in each version, newest first, and that it needs Android 11 or newer.

As with tansu, `scripts/downloads-page.mjs` builds it from the GitHub releases and
`.github/workflows/downloads.yml` publishes it on GitHub Pages after every release, and by hand.
Pages has to be switched on once, with GitHub Actions as its source (done on 6 Dec 2026), or the
workflow fails and the link goes nowhere.

## First install

For the people the owner shares it with:

1. Open the link on the device and download `kendai.apk`.
2. Android asks to allow the browser to install apps. Allow it once. On an e-ink reader, the same
   switch is usually under its app or security settings.
3. On Samsung devices, Auto Blocker has to be off while installing. Play Protect may warn about an
   app it doesn't know; choose to install anyway.
4. Open kendai and give it All files access.

## Updates

- When kendai opens, at most once a day, it asks GitHub for the latest release. That request carries
  nothing about the user, and the check can be turned off in Settings › About. Tapping Version
  there checks at once.
- A newer version shows in Settings with what changed, from its notes, and a dot marks the
  Settings tab. Download and install shows its progress and can be cancelled. The file is checked
  against `kendai.apk.sha256`, then handed to Android's installer.
- The first time, Android asks the user to let kendai install apps, then returns to kendai: tap
  Install. Play Protect may offer to scan an app it doesn't know; either choice installs it. Android
  checks the update is signed with the same key and keeps every setting, the library and every
  place.
- Only a release's own `kendai.apk` on GitHub is downloaded, and nothing else in kendai reaches the
  internet: books are kept to their own files (see [architecture.md](architecture.md)).

## Android developer verification

Google announced that, from 2026, apps installed on certified Android devices must come from a
registered developer: first in a few countries, then everywhere in 2027. A free limited-distribution
account covers sharing with up to 20 devices without ID or a fee, and installs over ADB keep
working. Check the current rules and register before they apply where kendai's users live.
