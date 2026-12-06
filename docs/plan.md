# Build plan

Kendai is built in small iterations, as tansu was. Each one goes through the same loop before it
lands on `main`:

1. **Develop** the slice, test first where it pays off.
2. **Test**: formatting, detekt, Android Lint, unit tests and a build all pass. Screens are checked
   on the emulator against the design boards, on a phone, a tablet and in e-ink mode.
3. **Review**: a fresh review of the change, looking for bugs and for drift from the principles in
   [CLAUDE.md](../CLAUDE.md). Findings are fixed.
4. **Repeat** until the slice is right, then commit and push.

| # | Iteration | What it delivers | Status |
| --- | --- | --- | --- |
| 0 | Design | Three design languages to choose from, then the chosen one and every workflow on the design canvas | Done: Washi, the kit and all twelve workflows, in [design.md](design.md) and [design/](design/README.md) |
| 1 | Foundation | The Gradle project, linting and formatting, CI, the theme, and the app shell, with phone, tablet and e-ink layouts | Done |
| 2 | The library on the device | All files access, picking folders, finding books, their details and covers, the home page, list and grid | Done: the first run, Home and Folders, Settings › Library folders, and Navigation 3 |
| 3 | Reading EPUB | Readium, the place saved as you read, contents, appearance, pages or scrolling | Done: reflowable EPUB on Readium's Compose navigator, the bars, contents and appearance sheets |
| 4 | PDF and comics | PDFium with zoom, fit and spreads; CBZ, CBR, CB7 and CBT; fixed-layout EPUBs | In progress: PDFs and comics on kendai's own page reader are done; fixed-layout EPUBs come after read-aloud |
| 5 | Releases and updates | The `release` branch and its workflow, signing, the downloads page, and the in-app update | Done: version 0.1.0, the downloads page, updates in Settings, and books kept offline |
| 6 | Text and the converters | The text-guide reader, Markdown, HTML and FB2 | |
| 7 | Reading tools | Search, bookmarks, highlights and notes, the dictionary, read-aloud with a choice of the device's voices, keeping the screen on, Back after a jump | |
| 8 | Servers | SMB and SFTP as in tansu, server folders in the library, keeping books offline | |
| 9 | Organise | Nested groups, folders, automatic views, status and favourites, search, filters and sorting, hiding | |
| 10 | Manage books | Selection, details and editing, delete, rename, move and copy, share and open with | |
| 11 | Kindle files | MOBI, AZW and AZW3 | |
| 12 | Sync | Places, bookmarks, highlights, groups and edits kept in step through a server folder | |
| 13 | Tablets and e-ink | Checking and polishing both on real devices | |
| 14 | Clean up | Mending scans, recognising text, shrinking, fixing details, and converting (MOBI, FB2 and PDF to EPUB, EPUB to MOBI); saving a new file or replacing the old | |
| 15 | Polish | Accessibility, performance, and the small things | |

Releases come early, at iteration 5, so kendai can go onto a tablet or an e-ink reader for testing
from then on.

After iteration 5 the order changes, as the owner asked on 2026-12-06 ("then work on those 2
items - file conversion (pdf, mobi, epub) - audio reading of the book, various male/female voices
to choose from"). Converting comes next: MOBI, AZW, AZW3, FB2 and PDF to EPUB and EPUB to MOBI,
with the jobs and the save sheet it needs, taken from iterations 6, 11 and 14. Read-aloud follows,
taken from iteration 7, and then the fixed-layout EPUBs that finish iteration 4.

Converting comes in slices:

1. **FB2 to EPUB**, with jobs, their notifications and the save sheet. Done: FB2 books open in the
   reader, and books chosen with a long press convert from the actions sheet.
2. **MOBI, AZW and AZW3 to EPUB**, which also lets the library and the reader open Kindle files.
   Done: Kindle books show their details and covers, open in the reader and convert from the
   actions sheet; locked ones say so.
3. **PDF to EPUB**, from the PDF's text. Done: PDFs convert from the actions sheet into an EPUB of
   their paragraphs, headings, chapters and drawings, and a saved one opens about where the PDF was
   left; scans and PDFs locked with a password say so.
4. EPUB to AZW3, the newer Kindle format.

## Left for later

- **Choosing folders inside kendai.** "Add another folder" uses Android's folder picker, which
  won't pick the Download folder itself or the top of the storage. Iteration 8 builds a folder
  chooser for servers; the device can use it too.
- **Recently added's See all**, and Home's card offering to add a server: iterations 9 and 8.
- **Undo** after removing a library folder, with the Kit's snackbar, when Manage books brings Undo
  in iteration 10. Adding the folder again brings its books back meanwhile.
- **E-ink, the rest of the way:** Material's own motion (the sheets rising, pull to refresh)
  still moves, the sheets dim the page under them in grey, and icons keep their 1.6 dp lines
  instead of 2. Iteration 13.
- **Fixed-layout EPUBs** say they can't be opened yet; they're the rest of iteration 4. Readium's
  stand-ins for Times and Helvetica in such books are GPL and left out of the app for now; that
  slice decides whether they're needed.
- **PDFs locked with a password** say so instead of asking for it. Asking can come with polish.
- **Converting PDFs, the hard parts:** tables, equations and a figure's labels come out as pieces
  of text; text set vertically, as Japanese often is, isn't read, so a PDF of only that says it
  has no text; a drop cap drawn as a picture loses its letter, and one that's a word of its own,
  as "I" is, runs into the next word, as PDFs don't say there's a space. Polish, if real books
  need it.
- **A chapter without a `<head>`** shows a blank page: Readium adds its styles there and gives up on
  a page that has none. Such a book is invalid and rare; kendai could add the missing head as it
  serves the page, with polish.
- **Search in PDFs and comics, and their bookmarks,** come with the reader's other tools in
  iteration 7.
- **A comic's double pages** are shown as one picture, as big as fits. Splitting a double page
  into its halves, or giving it a spread of its own, can come with polish.
- **PDF links and text selection** aren't followed or offered yet: pages are pictures for now.
- **The reader's other tools:** search, bookmarks and read-aloud in the bars, Back after a jump,
  Settings › Reading defaults (pages or scrolling for each kind, the volume keys, keeping the
  screen on) and the contents sheet's Bookmarks and Highlights tabs: iteration 7.
- **Time left in a chapter** is estimated from Readium's pages, about a thousand characters each,
  read at an average pace. Learning each reader's own pace can come with polish.
- **The actions sheet** only offers converting for now; adding to a group, marking finished,
  favourites, hiding, details, renaming, moving, keeping offline, sharing and deleting join it
  with their iterations, and the selecting bar's group and finished buttons with them.
- **A pull that finds a folder or book sorting before the first one on the screen** adds it above,
  out of sight, since the list keeps its first item where it was. Scrolling up shows it. Polish.
- **The chapter in the bars** is the contents line at the start of the page's file. Where a line
  that points inside a file (`#scene-2`) starts isn't known, so a file holding several chapters
  shows its first throughout. Finding those lines on the page can come with polish.
