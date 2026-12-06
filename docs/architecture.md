# Architecture

How kendai is planned to be built. It changes as the iterations land; the decisions themselves are
in [CLAUDE.md](../CLAUDE.md) and what kendai does is in [spec.md](spec.md).

## Layers

UI → ViewModel → repository → data source, with one owner for each piece of data.

| Package | What it holds |
| --- | --- |
| `files/` | The file-system interface and its device, SMB and SFTP backends, as in tansu |
| `library/` | Finding books in the library's folders, their details and covers, and the views |
| `books/` | Opening each format as something a reader can show, and the converters |
| `places/` | Fingerprints, where each book was left, bookmarks and highlights |
| `ui/reader/` | The reading screens: Readium's readers, the text-guide reader, and the bars and panels they share |
| `sync/` | Keeping devices in step through the server folder |
| `jobs/` | Downloads, file changes and Clean up, in a foreground service |
| `cleanup/` | Mending pages, recognising text, and writing the new file |
| `speech/` | Read-aloud |
| `updates/` | The update check and install, as in tansu |
| `ui/` | One package per feature, and `ui/theme` |

## Opening a book

A book is known by its fingerprint, and has one or more copies: a file on the device or on a
server. A device file is opened where it is. A server file is downloaded to kendai's cache first,
with progress and Cancel, and kept there; "Keep offline" pins it.

| Format | How it's read |
| --- | --- |
| EPUB | Readium's streamer, and its Compose navigator for reflowable books (`ReflowableWebRendition`); fixed layout is next |
| FB2, MOBI, AZW, AZW3, Markdown, HTML | Converted on the device into a web publication in the cache (XHTML chapters, styles, images, contents), then read by the same EPUB reader |
| PDF | Kendai's page reader, described below, drawing pages with PDFium (PdfiumAndroidKt) |
| CBZ, CBR, CB7, CBT | Kendai's page reader. A ZIP is read where it needs to be with `java.util.zip`; RAR, 7z and tar with libarchive, without unpacking whole archives |
| TXT (guides) | Kendai's own reader, described below |

- **FB2** is XML: its sections become chapters, its binaries images, its description the details.
- **Kindle files** are written up from the format's own documentation: PalmDOC and HUFF/CDIC
  decompression, KF8's skeletons and fragments reassembled into HTML, older MOBI markup and its
  `filepos` links turned into HTML, and EXTH records for the details and cover.
- **Markdown** goes through commonmark; **HTML** is cleaned up with jsoup into a single chapter.
- **The page reader** shows a book of fixed pages, a PDF's or a comic's pictures, behind one
  interface (`PagedBook`): its pages counted from 0, each drawn to the size it's shown at, whole or
  only its part on the screen. A PDF scrolls down the screen in a lazy column of rows, one page or
  two side by side after the cover, fitted to the width or so a page fits whole; a comic, and a PDF
  in e-ink, turns a spread at a time in a pager. Zooming (1 to 5 times, by pinching or a double
  tap) stretches the page's picture at once, and once the page has been still for 150 ms its part
  on the screen is drawn again at the size it's shown, so it's sharp. A whole page's picture is at
  most 8,192 pixels on a side and about 8 megapixels, and is stretched to its size if the page is
  bigger, as a long receipt is; the zoom stops before the column passes the 60,000 pixels or so
  a Compose layout can be tall. Pictures of whole pages are kept in a 64 MB cache while the book
  is open. `PagePictures` draws them for the screen the way Coil loads pictures for the library:
  it's the UI's picture loader, handed over by the view model, so the screens reach the book's
  pages through it. Pages cast their shadows as gradients (`pageShadow`): Compose's `dropShadow`
  blurs a picture as big as the page for every size it's drawn at, and keeps them all until kendai
  goes to the background, so a page being zoomed would pile up hundreds of megabytes. A book
  closes away from the main thread, and finishes closing even if the reader that asked has gone,
  as it has when it's left while the book is opening. The place is a locator holding the page,
  the zoom and the spot on the page,
  so a PDF that scrolls opens where it was left, zoomed in on the same corner; a page that's
  turned is shown whole, so that's the place kept for it. The fit, two pages and right to left
  are kept for each book. Right to left starts as the comic's `ComicInfo.xml` says (`Manga` of
  `YesAndRightToLeft`).
- **A PDF's outline** is read through PDFium's core (`pdfiumandroid-core`), a line at a time,
  each line visited once and at most 16 deep, so a damaged outline whose lines lead back to each
  other can't hang the reader as the wrapper's own walk would.
- **Why kendai's own page reader:** Readium's PDF and image navigators are fragments, which the
  single Compose activity can't host cleanly (see below); the PDF one shows no spreads and can't
  keep the zoom and the spot on the page, and its PDFium adapter comes from JitPack. Drawing pages
  needs little more than a Compose list or pager, so kendai does it itself (decided 2026-12-06).
- **Archives:** what a comic's file really is comes from its first bytes, since a CBR is often a
  ZIP. A ZIP's pictures are read in any order. A ZIP Java can't read goes through libarchive too:
  names that aren't UTF-8 or that Android refuses, and pictures packed in ways Java can't unpack,
  such as BZip2, which Android 13 and older only find out about when reading them. RAR (4 and 5),
  7z and tar go through libarchive,
  which reads front to back: the archive stays open where it got to, the pictures within 8 of the
  one asked for are kept on the way past in `cache/pages/<run>-<n>`, and only going back to one
  that isn't kept starts again from the beginning, so a solid archive isn't unpacked for every
  page. A picture on the way that can't be kept, too big or damaged, is left until it's asked
  for, so it doesn't stop the one that was. Opening lists the archive first, and leaving the
  reader stops the listing. Each comic's folder goes when it closes, and what a run that was
  stopped left goes when kendai next starts. Commons Compress was the first plan; it can't read
  RAR, and libarchive reads every format with one reader.
- **Native code** (PDFium and libarchive) is only reached for a file whose first bytes say it's a
  PDF or an archive, which also keeps it away from the unit tests' stand-in files. libarchive's
  latest release compiles against Android 17's second minor release (37.2); the app still targets
  37 and runs from 30.
- **Text guides** are indexed once into line offsets, kept in the cache, and shown as a lazy list of
  lines in a fixed-width font sized to the guide's width. Sections come from the guide's own table
  of contents and section codes. Search streams through the file. Prose in a text file can switch
  to the reflowed reader by being converted like Markdown.
- **Books locked with DRM** don't open: Readium reads them only as far as their contents, and the
  reader says the book is locked.
- **Licences:** Readium is BSD, PDFium BSD and Apache, PdfiumAndroidKt Apache, libarchive BSD and its
  Android binding Apache (with Apache and BSD compression libraries), commonmark BSD and jsoup MIT.
  All fit kendai's MIT licence. Readium's Nimbus fonts, GPL stand-ins for Times and Helvetica in
  fixed-layout books, are left out of the app by `ignoreAssetsPattern`, and so are what kendai
  doesn't use: the older reader's comic player, OpenDyslexic and the scripts' source maps. Settings
  › Licences lists everything that ships, down to what the native libraries and Readium's scripts
  bundle (LZ4, Little CMS, Protocol Buffers and a few JavaScript helpers).
- **Why Readium's Compose navigator:** kendai has one activity and is built in Compose. Readium's
  older navigators are fragments, which a single Compose activity can only host by working around
  fragments being restored before the book is open again. The Compose navigators are experimental
  (they lack key events and resource errors, among others, which kendai doesn't need from them), so
  kendai pins Readium's version and handles page-turn keys itself. They also never destroy their
  WebViews, which can go on loading a page after the reader has gone, so an opened book's files
  (`BookFiles`) answer with an error once it's closed, where a closed ZIP would crash kendai. If the
  Compose navigators let kendai down, the fragment navigators can be hosted after all.
- **The reader's fonts** live in `assets/fonts`, where Readium serves them to books, and are
  declared by family: Literata (variable, upright and italic), Atkinson Hyperlegible and IBM Plex
  Serif (regular, italic, bold and bold italic). Their licences are in `licenses/`.
- **Readium needs Java's newer APIs** on Android 11, so the app turns on core library desugaring.
  Its library, `desugar_jdk_libs`, is part of Java's own class library, under the GPL 2 with the
  Classpath Exception, which lets an app link it while keeping its own licence.

## Where you left off

- **Fingerprints:** a hash of the file's size and samples of its contents (its start, its end and a
  few points between). A 1 GB PDF is fingerprinted in milliseconds, and the same file anywhere gets
  the same fingerprint.
- **Places:** for the Readium formats, Readium's locator (the chapter, the progression through it
  and the book, and a few words of text either side); for text guides, the line. Each place records
  when it was made and on which device.
- **Saving:** the reader's ViewModel writes the place to Room a moment after each change, when
  kendai goes into the background, and when the book is left, in the app's scope so it finishes
  even then. Room's write-ahead log makes each write survive the process ending.
- **Pages or scrolling** is kept for each book in Room beside its place; the look (theme, font,
  size, spacing, margins, justifying) is one for every book, in DataStore.
- **Back after a jump:** the reader keeps a history of places, so Back after a jump to the
  contents, a search result, a link or a bookmark returns to where it started.
- **After Clean up:** a new file inherits its original's places, bookmarks, highlights and groups.
  Pages that stay the same keep their places, and a reordered or converted book has its places
  mapped across.

## The library

- **Room** holds the books (fingerprint, details, kind, whether there's a cover, and a plain-text
  guide's first lines), their copies (path, the library folder it was found in, size and modified
  time), the library's folders, each book's place and whether it scrolls. Statuses, favourites,
  hidden books and folders, groups, bookmarks, highlights and edited details join as their
  iterations land. Each version of the schema is kept in `app/schemas`, so later ones can be
  migrated to.
- **Finding books:** `Library` walks the device's folders with `java.nio` each time kendai opens and
  when the list is pulled down, skipping hidden folders and the storage's `Android` folder. One
  look runs at a time; asking during one queues one more, so a folder added meanwhile is never
  missed. A file whose size and modified time haven't changed isn't read again, a gone one is
  dropped, and a folder that can't be read, such as an SD card taken out, keeps what was found in
  it. Server folders will be listed when they're opened and on pulling down.
- **Details and covers** are read once per fingerprint: the EPUB package, FB2's description and
  binary cover, a comic's `ComicInfo.xml` and first page in page order (in one pass through a RAR,
  7z or tar), a PDF's title and author and its first page, drawn by PDFium, a Markdown heading, an
  HTML title and a text guide's first lines, falling back to the file name. A PDF title that only
  names the file it was made from ("Microsoft Word - report.docx") gives way to the file's name.
  Kindle EXTH records come with their reader. Covers are kept as small JPEGs in kendai's files
  and shown with Coil.
- **Views** are worked out from the library's books off the main thread, never during composition:
  the folder view from the copies' paths, and the home page from Room's most recently added.
- **Folders** are chosen in the first run from the ones at the top of the storage that hold books,
  or anywhere with Android's folder picker, whose answer is turned back into a path. A folder inside
  one the library holds isn't added twice, and one the library holds inside a new one gives way to
  it.

## Screens and navigation

One activity. The first run shows until the library has folders; then the three places, each with
its own Navigation 3 back stack, saved with the state of its screens and ViewModels. A screen opened
from a place, such as Settings › Library folders, covers the bar or rail; back from a place's first
screen goes to the library. The folder view's way down is the library screen's own state, so back
goes up a folder before it leaves.

A book opens on top of the library's history and has the whole screen: Android's bars hide with
the reader's own and come back with them, and as the book is left. While it fades out, the page is
resized under it, so the reader stops reporting where it is then; the place it saves is the last
one the reader chose. A new font, size, spacing, margins or layout lays the page out again, and
Readium doesn't keep the place when it does. So the reader takes the page back to where the reader
last moved to each time it's laid out, until it settles or the reader moves on: a touch on the page,
a page key or a jump. The volume keys and an e-ink reader's page-turn buttons reach the open book
first, through the activity's key dispatch.

## Files

The file-system interface and its backends come from tansu, with their timeouts, reconnects and
errors the UI can explain. Every change to a real file (delete, rename, move, copy, or Clean up
replacing a book) goes through it. A replacement is written to a hidden file first and renamed over
the original only once it's whole.

## Sync

- **The folder:** a `kendai` folder inside the one the user picks, holding a JSON file per book,
  named by its fingerprint, and one file for the groups.
- **Items:** each place, bookmark, highlight, membership, status and edit has an id, when it
  changed and on which device. Deleting leaves a marker, so it reaches the other devices.
- **Merging:** item by item, the newest wins. A place from another device that's further on is
  offered, never just applied.
- **When:** as a book opens and closes, a while after a change, when kendai starts, and on pulling
  down the library. Changes made offline wait for the server.

## Jobs

Downloads, file changes and Clean up run in a data sync foreground service, as in tansu: progress in
the app and a notification, pause and cancel, and surviving Android closing the app.

## Read-aloud

Readium's speech reader drives Android's `TextToSpeech` for the Readium formats and highlights what
it's reading; the guide reader speaks line by line. It runs in a media playback foreground service
with a media session, for the notification and headset buttons. The voices are the device's own:
`TextToSpeech` lists the ones installed for the book's language, and the reader hears a sample of
each before choosing. Kendai brings none.

## Clean up

Pages come from the PDF through PDFium, or from the comic archive. Leptonica and OpenCV mend them
(straightening, cropping, evening out the background, black and white, specks, splitting spreads),
Tesseract recognises text and writes the invisible text layer, and PDFBox writes the new PDF:
pages, their order, details and compression. Comics are zipped again as CBZ. Each fix can be
previewed on one page before it runs on all of them as a job. Tesseract's language data comes from
its repository on GitHub when the user asks for a language. Tesseract and OpenCV are Apache,
Leptonica BSD, and PDFBox's Android port Apache.

The converters are kendai's own code, since Calibre's are GPL. A PDF becomes an EPUB from its text,
read page by page with PDFBox and joined into paragraphs and chapters; its layout is lost. EPUB to
MOBI writes KF8, the newer Kindle format (AZW3), from the same documentation as the Kindle reader.

## Tablets and e-ink

- **Size classes** pick the layouts: Material 3's adaptive navigation (a bar or a rail) and
  list-detail panes. In landscape, Readium's EPUB reader shows two columns, and PDFs and comics
  show two pages side by side unless that's turned off for the book.
- **E-ink mode** is a theme of its own (black and white, no shadows), motion set to nothing through
  a composition local, and paged lists. It's switched on for known e-ink makers (Onyx, Bigme,
  Meebook and others), with a setting to override. Page-turn buttons arrive as page and volume key
  events. The optional full refresh draws a black frame for an instant between pages.

## Updates

As in tansu. Each time kendai comes to the front, if a day has gone by since the last check and the
check is on, `updates/` reads GitHub's latest release and compares its version with the installed
one; tapping Version in Settings checks at once. The request names only kendai in its User-Agent.
A newer version shows in Settings with the changes from its release notes, and a dot marks the
Settings tab.

A version found is kept in settings, so it's still on offer after kendai closes without asking
GitHub again. Download and install fetches `kendai.apk` into the cache with its progress and
Cancel, accepting only GitHub's download address for the release, checks it against the release's
`kendai.apk.sha256`, and hands it to Android's own installer through the `FileProvider`. That needs
`REQUEST_INSTALL_PACKAGES`. The first time, Android asks the user to let kendai install apps and
comes back to kendai, where Install offers the download again. Android checks the update is signed
with kendai's key. The download isn't a job: it's one file that `Updates` owns, and the next check
clears it away. See [releasing.md](releasing.md).

## Books stay offline

The update check brings the `INTERNET` permission, so the reader keeps books to their own files
itself, three ways over:

- Readium's HTTP client is one that refuses every request (`OfflineHttpClient`), so opening a book
  never fetches what it points to online.
- Readium serves a book's pages to the reader's WebView from made-up addresses, and answers any
  other address a page names, a picture, a font, a script's fetch or a frame, with an error from
  the book instead of loading it.
- Before the reader shows its first page, every WebView in kendai is sent through a proxy that
  goes nowhere (`OfflineWebViews`, with androidx.webkit's `ProxyController`), which also stops
  what Readium never sees, such as a WebSocket or a preconnect.

On the emulator, with its network captured, a book naming online pictures, fonts, styles, scripts,
a frame, a WebSocket, preconnects and prefetches made no lookups and no connections, with or without
the proxy. A link in a book that leads online isn't followed.

## Servers and secrets

As in tansu: server details in DataStore, passwords and keys encrypted with an Android Keystore key
and kept out of backups, and SFTP host keys saved on first connect and checked after.
