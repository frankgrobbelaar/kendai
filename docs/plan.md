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
| 4 | PDF and comics | PDFium with zoom, fit and spreads; CBZ, CBR, CB7 and CBT; fixed-layout EPUBs | Done: PDFs and comics on kendai's own page reader, and fixed-layout EPUBs on Readium's, in 0.6.0; passwords, links, highlights and notes, and quicker search, in 0.13.0 |
| 5 | Releases and updates | The `release` branch and its workflow, signing, the downloads page, and the in-app update | Done: version 0.1.0, the downloads page, updates in Settings, and books kept offline |
| 6 | Text and the converters | The text-guide reader, Markdown, HTML and FB2 | Done: FB2, in 0.2.0; the text-guide reader, in 0.10.0; Markdown and HTML, in 0.11.0 |
| 7 | Reading tools | Search, bookmarks, highlights and notes, the dictionary, read-aloud with a choice of the device's voices, keeping the screen on, Back after a jump | Done: read-aloud, in 0.5.0; bookmarks and Back after a jump, in 0.7.0; search, in 0.8.0; highlights and notes with the dictionary, keeping the screen on, the reading defaults and starting a finished book again, in 0.9.0; read-aloud for PDFs, in 0.12.0; read-aloud for guides, in 0.14.0 |
| 8 | Servers | SMB and SFTP as in tansu, server folders in the library, keeping books offline | Done: adding, editing and removing SMB and SFTP servers in Settings, their books and folders in the library, and opening their books, in 0.15.0; then keeping books offline, and a server out of reach saying why, in 0.16.0; folders left out at any depth, in 0.34.0 |
| 9 | Organise | Nested groups, folders, automatic views, status and favourites, search, filters and sorting, hiding | Done: groups, and Home's Continue reading, pinned groups and See all, in 0.22.0; statuses, favourites and hiding in 0.23.0; views by author, series and kind in 0.24.0; search in 0.25.0; filters and sorting in 0.26.0 |
| 10 | Manage books | Selection, details and editing, delete, rename, move and copy, share and open with | Done: details and editing in 0.27.0; delete, rename, and move or copy in 0.28.0; share, open with, show in folder, clear reading data, and export in 0.29.0 |
| 11 | Kindle files | MOBI, AZW and AZW3 | Done: in 0.3.0, read through the EPUBs they're converted to |
| 12 | Sync | Places, bookmarks, highlights, groups and edits kept in step through a server folder | Done: syncing through a server folder, with Settings › Sync, in 0.30.0; as you read, in 0.31.0 |
| 13 | Tablets and e-ink | Checking and polishing both on real devices | Done: tablets, in 0.32.0; e-ink, in 0.33.0 |
| 14 | Clean up | Mending scans, recognising text, shrinking, fixing details, and converting (MOBI, FB2 and PDF to EPUB, EPUB to MOBI and AZW3); saving a new file or replacing the old | In progress: converting FB2, Kindle books and PDFs to EPUB, and saving, in 0.2.0 to 0.4.0; EPUB to MOBI in 0.38.0 (slice 5 of converting), and EPUB to AZW3 in 0.39.0 (slice 4); scans and comics in 0.17.0; Shrink in 0.18.0; Recognise text in 0.19.0; Details in 0.20.0; converting comics and guides in 0.21.0 |
| 15 | Polish | Accessibility, performance, and the small things | In progress: smaller fixes in 0.29.1, 0.29.2, 0.30.0, 0.30.1, 0.31.1, 0.32.1, 0.34.0, 0.35.0, 0.36.0, 0.37.0, 0.38.1, 0.39.0 and 0.39.1; from 2026-12-18 polish is the Left for later notes a reader would notice, in six batches, as the owner chose, and the rest stay as notes; the accessibility pass is done (2026-12-18: labels, headings, roles, large text and the reader's page actions, with contrast checked, see architecture's Accessibility), leaving what needs TalkBack on a device, and the Sepia theme's seal and outline darkened to pass on 2026-12-19, as the owner chose; its leftovers were built on 2026-12-19: Details' book title is a heading, a bookmark's row a button, TalkBack says how a job ended as it ends, and an SFTP server's port field is wide enough for five digits at the largest text size; the performance pass is done (2026-12-19): on 5,000 books it made the search index, the sorts and the search's rows quicker, and measured the rest as not slow: the library's queries (60 ms for every book with its place, a sixth of it the locators, so they stay), a look through unchanged folders (nine tenths of it the file system listing them), and Continue reading's page (20 ms). What it left was built on 2026-12-19 too: the search index's remaining 75 ms, its keys (`searchKeyOf`) made in one pass, five times as quick in the tests' JVM, and its rows saying a size only where they show it; `NaturalOrder` reading two names side by side as far as they differ, rather than cutting each up by a regular expression at every compare, eight times as quick for 2,000 of a comic's pages; a look saying how far it's got at most four times a second and once it's done, rather than after each file; and `Library.shelvedAt`, which Move or copy reads the books chosen with, reading only theirs, rather than every book's file. Their review's fixes, also on 2026-12-19: `NaturalOrder` putting numbers in other scripts' digits by their value, as one order a sort can keep to, which a mix of them had broken; `JobEndings` saying words the same as those it just said, as when a job stops again after Try again, with what it says and when in a plain holder (`JobEndingWords`); a look saying what it's found as it lists each folder too, not only as it finds files; `shelvedAt`'s test asking for more paths than SQLite takes in one statement; and search keys leaving out marks that show nothing, as a soft hyphen; and `alphabetical()` the same way, its numbers by value in any script and each where "0" collates, before what collates like it, as Android's collator puts "③" and "²" among the digits; then that review's nits: both read digits a code point at a time, so those outside the BMP, as mathematical bold "𝟐", count, and `alphabetical()` compares titles without the marks that show nothing (`Character.FORMAT`), which collated as nothing and put a title numbered after one before every other |

Releases come early, at iteration 5, so kendai can go onto a tablet or an e-ink reader for testing
from then on.

After iteration 5 the order changes, as the owner asked on 2026-12-06 ("then work on those 2
items - file conversion (pdf, mobi, epub) - audio reading of the book, various male/female voices
to choose from"). Converting comes first: MOBI, AZW, AZW3, FB2 and PDF to EPUB and EPUB to MOBI,
with the jobs and the save sheet it needs, taken from iterations 6, 11 and 14. Read-aloud follows,
taken from iteration 7, and then the fixed-layout EPUBs that finish iteration 4. EPUB to AZW3
was on hold (slice 4 below), so read-aloud came before it, and the fixed-layout EPUBs after.

Converting comes in slices:

1. **FB2 to EPUB**, with jobs, their notifications and the save sheet. Done: FB2 books open in the
   reader, and books chosen with a long press convert from the actions sheet.
2. **MOBI, AZW and AZW3 to EPUB**, which also lets the library and the reader open Kindle files.
   Done: Kindle books show their details and covers, open in the reader and convert from the
   actions sheet; locked ones say so.
3. **PDF to EPUB**, from the PDF's text. Done: PDFs convert from the actions sheet into an EPUB of
   their paragraphs, headings, chapters and drawings, and a saved one opens about where the PDF was
   left; scans and PDFs locked with a password say so.
4. **EPUB to AZW3**, the newer Kindle format. It was on hold, as the documentation the Kindle reader
   follows leaves out parts a Kindle needs (the FDST record, the SKEL and FRAG indexes, KF8's NCX
   tags, `kindle:` links, font and resource records), there's no Kindle to try it on, and the owner
   chose not to install Kindle Previewer or Calibre to check it (2026-12-07). The owner asked for
   it on 2026-12-19, those parts written as real books have them. Done: Convert to AZW3, beside
   Convert to MOBI, writes KF8 alone, with the book's own styles, fonts, pictures, links, cover and
   nested contents; it's checked by reading the AZW3s back through kendai's own KF8 reader, so a
   try on a real Kindle is still due.
5. **EPUB to MOBI**, the older Kindle format, MOBI 6, which every Kindle reads when sideloaded and
   which the documentation describes completely enough to write. Done: Convert to MOBI, in the
   actions for an EPUB on the device, writes the details, cover, chapters, pictures, links and a
   contents page; it's checked by reading the MOBIs back through kendai's own Kindle reader, since
   neither a Kindle nor another reader is at hand, so a try on a real Kindle is still due. The
   contents are also an NCX index, the INDX records that give a Kindle its Go to menu's chapters,
   nested as the book's are, and what the book's CSS says that MOBI 6 can show is written as its
   tags and attributes, with tables as tables and an ordered list's start and style
   (2026-12-19).

Read-aloud, from iteration 7, is done in 0.5.0: EPUB, FB2 and Kindle books are read aloud in the
phone's own voices from the page on the screen, with the sentence marked and the page following,
controls under the page and in a notification, a voice sheet with samples, speeds and a sleep
timer.

Fixed-layout EPUBs, the rest of iteration 4, are done in 0.6.0: picture books and comics made as
EPUBs show their pages whole on the desk, one at a time or two side by side, right to left as the
book says, and are read aloud with the book turning to follow the voice.

## Everything else

On 2026-12-09 the owner asked for everything kendai still lacks ("All of these need to be done for
kendai"), starting with the reading tools. On 2026-12-13 they asked whether kendai could improve a
poor file's quality yet, then to build that now ("Yes do what we need"), so Clean up moved ahead of
Organise, once the server fixes have gone back to tansu. The order from there:

1. **Reading tools**, the rest of iteration 7, in slices:
   1. Bookmarks, and Back after a jump.
   2. Search in a book.
   3. Highlights and notes, with the dictionary, copying and sharing.
   4. Keeping the screen on, the reading defaults in Settings, and starting a finished book again.
2. **Text guides, Markdown and HTML**, the rest of iteration 6, with read-aloud for guides and
   PDFs. Done: the guide reader, in 0.10.0; Markdown and HTML, in 0.11.0; read-aloud for PDFs, in
   0.12.0, and for guides, in 0.14.0.
3. **PDFs, the rest**: links, selecting text and highlights, asking for a password, fast search.
   Done, in 0.13.0: a PDF locked with a password asks for it, its links are followed, its words can
   be selected, highlighted and noted, its bookmarks have their page's first words, and a search
   after the first doesn't wait for PDFium.
4. **Servers**, iteration 8, in slices:
   1. Adding, editing and removing SMB and SFTP servers, in Settings.
   2. A server's books in the library and the reader.
   3. Server folders everywhere: the Folders view, Settings › Library folders, and kendai's own
      folder chooser.
   4. Keeping books offline, and a server out of reach.

   Done: the first three in 0.15.0, then the fourth: Keep offline in the actions sheet, for one
   book or many, downloading them as jobs that carry on where they stopped, and a server out of
   reach saying why on its tab, over its books kept offline, in 0.16.0. In 0.34.0, as the owner
   asked, any folder on a server, at any depth, can be ticked or unticked in the chooser: one
   unticked inside a folder chosen or held is left out, and the library's looks don't go into it,
   and Settings › Library folders lists those left out, each with Put back. The library's own
   folders could only be taken out in Settings until the owner found unticking them didn't work
   (2026-12-19); since then unticking one in the chooser takes it out as it's saved.
5. **Copying the server fixes over to tansu**, whose SMB and SFTP code kendai's came from: work done
   in tansu's own repository.
6. **Clean up**, the rest of iteration 14, in the slices below.
7. **Organise**, iteration 9, with Continue reading on Home, in the slices below.
8. **Manage books**, iteration 10, in the slices below.
9. **Sync**, iteration 12, in the slices below.
10. **Tablets and e-ink**, iteration 13, in the slices below.
11. **Polish**, iteration 15.

EPUB to MOBI and EPUB to AZW3 are done, as slices 5 and 4 say.

Clean up comes in slices, each released on its own, the fixes the owner asked about first:

1. **Scans and comics.** The fixes a scanned PDF's or a comic's pages need: straighten, crop borders
   and margins, whiten the paper and take out shadows, sharpen and take out specks, black and white,
   rotate, reorder and remove pages, leave out blank pages, and split two-page scans. Any page can
   be previewed before and after, as the design's board draws it. It runs as a job and is saved
   with the save sheet, as a new file or in place of the original: a PDF written with PDFBox, a
   comic zipped again as a CBZ. The new file keeps the place, bookmarks and highlights, each on the
   page it went to. The fixes are kendai's own Kotlin, from textbook methods (Otsu's threshold,
   projection-profile deskew, unsharp masking), as OpenCV's Android library would add 137 MB to a
   42 MB APK; see [architecture.md](architecture.md#clean-up).
2. **Shrink:** oversized scans recompressed at a sensible resolution. Built: pages drawn again at
   no more than 300 dpi, grey pages as grey JPEGs and black and white as CCITT Group 4; a PDF's
   oversized pictures shrunk in place where nothing draws its pages again; a comic's pages kept to
   2,400 pixels across; no page or picture saved bigger; in 0.18.0; see
   [architecture.md](architecture.md#clean-up).
3. **Recognise text:** Tesseract adds an invisible text layer to a scan, so search, selection,
   highlights and read-aloud work on it. A language's data comes from the tesseract-ocr repository
   on GitHub only when the user picks it, saying how big it is and how far it's got, and stays in
   kendai's own files until it's removed in Settings › Text recognition. Done in 0.19.0:
   Tesseract 5.5 from tesseract4android, for three ABIs; 25 of tessdata_fast's models,
   each pinned to one commit with its size and SHA-256; the layer in Tesseract's glyphless font,
   checked against PDFium's reading; the job reading each page as it's drawn, at up to 400 dpi, or
   300 with Shrink or kept as it is, paused or cancelled partway through one; and the switch in
   Clean up, offering a language when there's none; see [architecture.md](architecture.md#clean-up).
4. **Details:** the title, author, series and cover written into the file, for EPUB, PDF, FB2 and
   CBZ, the formats where that's sound. Done in 0.20.0: a form after Text and size, filled in from
   the book, that writes only what's changed; an EPUB's OPF metadata, every other entry copied byte
   for byte; an FB2's title-info, saved as UTF-8; a CBZ's ComicInfo.xml, its cover a page marked
   FrontCover; a PDF's Info and XMP, added to its end when nothing else changes; and Fix the
   details, in the actions for one EPUB, FB2, PDF or CBZ on the device, for the details alone; see
   [architecture.md](architecture.md#clean-up).
5. **The rest of converting:** CBR to CBZ, and garbled text guides to UTF-8. Done in 0.21.0: Convert
   to CBZ, in the actions for CBR, CB7 and CBT comics on the device, each page's picture copied as
   it is, in kendai's own order, and every other file it holds kept, so the place, bookmarks and
   page layout carry over one for one; and Convert to UTF-8, in the actions for a text guide on the
   device and on the message for one in UTF-16, with the encodings it could be written in listed
   likeliest first and a preview in the one chosen, written again with its lines as they were, so
   the place and bookmarks carry over by line; see [architecture.md](architecture.md#clean-up).

A book on a server is cleaned up once a job can write to a server, under Left for later. A saved
book keeps its original's groups since Organise's first slice, and its status and star since the
second.

Done: the first slice, scans and comics, in 0.17.0. Clean up is in the actions sheet for one PDF or
comic on the device; the steps the design has no board for, turning, moving and removing pages, are
a grid of the pages with a bar of tools under it. Fix the details opens it for one EPUB, FB2, PDF or
CBZ on the device, for the details alone, and the board-less Details section and a comic's cover
step follow the form and the pages grid.

Organise comes in slices, each released on its own:

1. **Groups, and Home's Continue reading.** Done in 0.22.0: groups made anywhere and inside one
   another, as deep as you like, from the Groups view; books from the device or a server put in
   them, moved between them and taken out, from the actions sheet and the selecting bar, their files
   never moving; a group pinned to Home, renamed, moved or deleted, which asks once whether the
   groups inside it go too and never deletes a book; a book saved by Clean up or a conversion kept
   in its original's groups; and Home's Continue reading, with how far through each book is, then
   the pinned groups, then Recently added, both lists with See all. The groups are Room's version 8,
   migrated to from 0.21.0's; see [architecture.md](architecture.md#the-library).
2. **Statuses and favourites, and hiding.** Done in 0.23.0: new, reading and finished, set by
   reading or by hand, many at once from the actions sheet and Mark finished in the selecting bar, a
   status marked by hand holding until the book is read on, which opening it isn't; Continue reading
   as the books being read, marked or not; each group's reading and finished counts in the Groups
   view; favourites, starred and unstarred from the actions sheet; and hiding books, or a whole
   folder from a long press on it in Folders, on the device or a server, the hidden ones listed in
   Settings › Library folders with Unhide and counted in Settings. A book saved by Clean up or a
   conversion keeps its original's status and star, and Save as new settles Continue reading by a
   rule: while both are being read, and the library shows the new file, the original is marked
   finished, a mark the books saved from it later don't take, so the new file shows there alone
   until the original is read again. They're Room's version 9, migrated to from 0.22.0's; see
   [architecture.md](architecture.md#the-library).
3. **The automatic views.** Done in 0.24.0: Authors, Series and Kinds, chips after Folders, each a
   row for every author, series or kind with three of its covers, how many books it has and how far
   through them the reader is, as on the design's series board, that opens a page of its books,
   chosen and acted on as in any list. A book with several authors is under each, names matched
   however they're spaced or cased, in order of the names books give to sort them by, or else of
   their names, then the books that name none; each series in reading order, by its books' numbers
   as they write them, "1A" and "2.5" included; and the kinds kendai guesses from the formats. Every
   author of each book and its series number as it writes it are Room's version 10, migrated to from
   0.23.0's, the books that may say more read again once by the next look; see
   [architecture.md](architecture.md#the-library).
4. **Search.** Done in 0.25.0: Search in the library's bar opens a field over the view showing that
   finds books as you type, once the typing pauses, by any part of their titles, any of their
   authors or their series, every word typed somewhere among them, accents and capitals aside, never
   a hidden book. What's found is counted and listed by title, then chosen and acted on as in any
   list, Select all choosing it all, and Back goes back to the view under it; what's typed, what's
   found and what's chosen outlive a turn of the screen or kendai being closed behind its back. See
   [architecture.md](architecture.md#the-library).
5. **Filters and sorting,** with covers or a list wherever books are listed.
   Done in 0.26.0: every list of books, a folder, a group's, an author's, a series' or a kind's
   page, See all's pages and the search, keeps its own Sort and view in settings, as on the design's
   board: by title, author, last read, date added or progress, a series' pages in its reading order
   too, which they start in; as covers or a list; and with its finished books shown or hidden,
   Select all choosing only what's listed. The search has filters for kind, status, place and
   format, and the favourites, which combine, say how many match and outlive kendai being closed
   behind its back; with no words typed, they list every book that passes, so a filter and Select
   all make a bulk action. See [architecture.md](architecture.md#the-library).

Manage books comes in slices, each released on its own:

1. **Details and editing.** Done in 0.27.0: the actions sheet split as on the design's Every action
   board, In kendai and Files, with Details first for one book and Edit details last under In
   kendai. Details shows one book as on its board, with where each of its files is. Edit details
   edits one book, or up to 500: what several differ in stays as each has it unless something's
   typed, and a series given to several numbers them in the order shown, each moved up or down. One
   book's cover can be one of its pages, a PDF's or a comic's on the device, or a picture. What's
   edited is kept in kendai by the book's fingerprint, so it follows the book wherever its files are
   and works for every format and on servers: laid over the file's own wherever the library shows
   it, and never overwritten by reading the file again. It's Room's version 11, migrated to from
   0.26.0's. Also write into the files writes the title, author, series, number and a new cover into
   EPUB, PDF, FB2 and CBZ files on the device, through Clean up's jobs, after asking once, each
   saved in its book's place once the reader hasn't it open; the book written keeps the date it was
   added, and the edits its file now says are let go. See
   [architecture.md](architecture.md#the-library).
2. **Delete, rename, and move or copy.** Done in 0.28.0: the actions sheet's Files start with Rename
   and Move or copy to… and end with Delete, in the seal's colour with how much it frees, each for
   up to 500 books: a book is all its files, but in Folders, where it's the file in that folder.
   Delete asks once, as on its board, how many, how much and where, then deletes the books' files
   for good; a book's reading data and edits stay by its fingerprint, and a book kept offline frees
   its room once its last file on a server goes. Rename asks once: a name typed for one book, each
   file keeping its extension, or names from several books' details, as "Author – Title" or the
   title alone, made fit for SD cards and servers. Move or copy is a screen as on its board, a tab
   for the device and each server, each folder with its books counted, taking one file of each book.
   All of them are jobs, on the device and servers alike, cancelled but not paused, through the
   files' new writing side: no file is written over, as a name that's taken gets a number; a move
   within one file system is a rename; anything else is copied under a hidden name, checked, named,
   and only then deleted where it was, and a copy cut short is deleted at once or as kendai starts
   again. A book open in the reader waits until it's closed, but for a copy. See
   [architecture.md](architecture.md#jobs).
3. **Share, open with, show in folder, clear reading data, and export highlights and notes.** Done
   in 0.29.0: the actions sheet's Files offer Share, for up to 500 books, and for one book Open
   with… and Show in folder, after keeping offline; In kendai ends with Export highlights and notes,
   and Clear reading data in the seal's colour, each offered while the books have something of it.
   Share and Open with hand other apps a file of each book through kendai's FileProvider, nothing
   about its server with it: one on the device, else its copy kept offline or fetched before, else
   one fetched from its server, as the reader fetches one, with its progress and Cancel. Open with
   asks Android to open the file, and says so if no app can. Show in folder opens the folder view at
   the file's folder, on its tab, the book chosen and scrolled into sight, and Details' Where links
   each of the book's files to it. Clear reading data asks once, counting what goes, then forgets
   the books' places, the statuses they were marked by hand, their bookmarks and their highlights
   with their notes, so they're new everywhere; groups, stars and edits stay. Export writes the
   books' highlights as plain text, a part for each, saved where the user chooses or shared, naming
   the books left out with none. See [architecture.md](architecture.md#the-library).

Sync comes in slices, each released on its own:

1. **Syncing through a server folder.** Done in 0.30.0: Settings › Sync, after Servers, as on its
   board, lists what's kept in step and the servers; a server opens its folders a level at a time,
   as Move or copy does, from where kendai starts on it, saying when kendai syncs through the folder
   open already, and Sync here syncs through it from then on. Then it shows the folder, to change,
   when it last synced or what went wrong, in words, and Sync now; More has Stop syncing, which
   leaves what's on the device and in the folder. It syncs as kendai starts, on pulling down the
   library and on Sync now, quietly, not as a job: places, bookmarks, highlights and notes, groups
   and the books in them, statuses, favourites, hidden books and edited details but the cover, each
   change with when and on which device, the newest winning thing by thing, with what's taken away
   and Clear reading data remembered so they reach every device; changes made offline wait for the
   next sync. A file for each book and one for the groups, in a kendai folder there, named by what
   they hold, so a sync with nothing changed only lists the folder, and two devices syncing at once
   lose nothing. Room's version 12, migrated to from 0.29.0's. See
   [architecture.md](architecture.md#sync).
2. **As you read.** Done in 0.31.0: syncing as a book opens and closes, two minutes after its place
   last changed, and as kendai goes to the background, read-aloud out of sight waiting until it
   stops; a place another device got further to offered as the book opens or kendai comes back to
   it, "Your tablet got further", as on its board, nothing moving until it's chosen; each device's
   name, and how many sync, in Settings › Sync, as on its board. A move within a page stays on the
   device, so opening and closing a book never moves its place. Room's version 13. See
   [architecture.md](architecture.md#sync).

Tablets and e-ink come in slices, each released on its own:

1. **Tablets.** Done in 0.32.0: Home's pinned groups beside Recently added, as on the Tablet library
   board, in a window 600 dp wide or more; "this tablet" or "this e-reader" where kendai said "this
   phone", by the kind of device Sync names; and in a split screen, where Android keeps its bars,
   books, PDFs and comics kept clear of them, the read-aloud bar's room counting the navigation bar
   under it; the read-aloud bar compact in a window on its side or one less than 480 dp high, in one
   row where it fits; a book's pages in two columns on a tablet on its side; and the contents,
   sections, bookmarks, highlights and search in a panel beside the page in a window 840 dp wide or
   more, as on the Tablet guide board, staying open until hidden and keeping the reader's place as
   it opens and closes. See [architecture.md](architecture.md#tablets-and-e-ink).
2. **E-ink.** Done in 0.33.0, as on the E-ink library and reader boards: sheets, menus and switches
   at once, as kendai's theme snaps Material's motion, and pull to refresh's indicator a still ring
   of kendai's own; sheets and questions edged in a black rule rather than dimming the page in grey;
   icons in 2 dp lines; a PDF's page thumbnails edged in black; a button that can't be used yet ink
   on paper inside a dotted rule; and where to tap to turn pages shown the first time a book is read
   in e-ink. What's left is under Left for later. See
   [architecture.md](architecture.md#tablets-and-e-ink).

## Left for later

- **A folder chosen inside one left out** is one of the library's folders of its own, so the Folders
  view and Settings › Library folders show its books under it, and under the folder it's in too,
  inside the one left out between them.

- **Sync's leftovers:** what's been taken away, and when reading data was cleared, is remembered for
  good, on each device and in the sync files; tidying away the old once every device has it can come
  if they grow. Edited details sync as one, the newest edit of a book winning whole rather than
  field by field, and an edited cover stays on its device. A sync that fails waits for the next one
  to be asked for, as kendai starts, on a pull or Sync now, rather than trying again by itself. The
  sync folder's chooser doesn't make folders, as a kendai folder is made inside the one chosen.
  Details edited on two devices before they first
  synced, all stamped as never changed, sync as one edit, the device whose id comes later winning
  whole; a field-by-field union could keep both. A device reinstalled syncs under a new id, the
  places of its old one staying in the files for good. The same page bookmarked on two devices is
  two bookmarks. Files left alone,
  unreadable or from a newer kendai, are read again at every sync, with the rest of their book's,
  and one that isn't JSON kendai can read is read twice, the second time for its version; a note
  kept of them could spare that. A book too big to sync, or dated past 2100, is noted with its file
  there only while it has one, so one that went so with two there has both read again at every sync.
  Settings › Sync counts a groups file too big as a book. Continue reading and Sort by Last read
  order books by their places' and marks' stamps, so one a clock far ahead stamped stays first until
  real time passes it, whatever's read after; treating a stamp past now as now wouldn't help, as
  that still sorts above all read before now: what would is when each was read by this device's
  clock, kept apart from its stamp (Room 13). A book that went TooLate stays so once the clock is
  put right, as every change made after one dated past 2100 is dated after it, Clear reading data
  and taking a group away too; as no stamp past `LATEST_STAMP` ever leaves the device, dating those
  now, once the clock is back before 2100, would be safe. A file dated just before 2100, which only
  a clock set to the last moments of 2099 or a file made so makes, is taken, and a change made after
  it is dated past 2100, so the book goes TooLate on each device that changes it. Taking only what's
  dated a day before what's written wouldn't mend that: a change made after one taken from just
  before that day would be written in a file no device reads, itself included, one more at every
  sync, as files dated past 2100 were. Mending it would take a change after a stamp that late tying
  with it, and then maybe losing to it.
- **Syncing as you read, the small things**, from the review of Sync's second slice. Android 14
  freezes an app soon after it goes into the background, which can cut short the sync that starts
  then; kendai has no WorkManager, so that waits till something else needs one. A device
  reinstalled syncs under a new id, so it's listed twice, by the same name, for 30 days; and a
  foldable flips between phone and tablet, writing its entry in the devices' file again each time. A
  device with no place of its own stamps its first opening after the newest place elsewhere, so
  opening a book there makes its place the newest everywhere, on the same page as the others' or one
  before. Board 10.2's "On the %s" reads oddly with a possessive name, as "On the Alex's Pixel". A
  page turned within three seconds of the book opening, or the phone turning, counts as where it's
  laid out, so if it's the only one, it isn't kept, and an offer can still come after it; a layout
  slower than that, as a long chapter's in e-ink, counts as reading on.
- **The panel beside the page, the small things**, from the review of the Tablets slice. Back hides
  it at once, with no predictive back gesture showing it going, as the sheets over the page have; it
  would want the panel's look as it goes, which no board has. A PDF scrolled in rows of two pages
  says the row's first page as where the reader is, so the panel opening or closing, which can turn
  rows of two into one page each, can move the place a page; turned pages keep it. On the tablet
  emulator, a page-down pressed two seconds after the panel opened beside a fixed-layout book, as
  two pages became one, didn't turn it, though a second one did: it may land while `LayOutPages`
  lays the pages out, and be undone as that goes back to the reader's page.
- **Banners in a guide drawn in other letters** are read aloud: only those drawn in d, P, Y, b, o,
  O and 8, as most are, are known for banners, so a code or a move that looks like one isn't lost.
  Polish, if real guides need it.
- **Choosing folders inside kendai.** "Add another folder" uses Android's folder picker, which won't
  pick the Download folder itself or the top of the storage. Iteration 8 built a folder chooser for
  servers, but it's a server's throughout: it takes a server's id, name and top folder, says a
  server's failures, builds its crumbs from a server's path, and looks through that server alone
  once folders are added. The device would need words of its own on a screen the boards drew for
  servers, and the first run's Add another folder feeds its suggestions, so it's more than polish.
- **Fetching a server's book, the small things**, from the review of 0.15.0: CBR, CB7 and CBT
  comics reopen their copy by name, which Android may have cleared; a file rewritten on the server
  with the same size and date keeps opening as it was; and twins byte for byte with different
  extensions open in the reader the newest name points to.
- **Covers for server PDFs over 16 MB** come once they're opened, with their titles and authors,
  which until then are their files' names; FPDFAvail-style progressive loading could give them
  sooner, reading only what PDFium says it needs.
- **Keeping books offline, the small things**, from the review of slice 4: a job keeps one
  `Job.downloaded`, for the book on its way; the journal saves its enums by name, so renaming one
  loses the jobs that use it; and the books kept offline from a server's old share wait in memory
  for a look at its new one, so if Android ends kendai first, those the new share doesn't have stay
  on the device, out of sight. Keeping that wait in the database would need a migration.
- **Converting and cleaning up a server's books.** Iteration 8 hides converting for books on a
  server, and Clean up is offered only for books on the device too: a server's book would need
  fetching first, and the save sheet can't save next to it or in its place. Jobs read from and write
  to servers now, as Move or copy's do, so they can build on that; saving a server's book cleaned
  up to the device could come sooner.
- **Clean up, the small things**, from slice 1. A paused job starts again from its first page.
  Pages are turned, moved a place at a time and removed with tools, not dragged; the crop can't be
  moved by hand, and a page's fixes can't differ from the rest. A PDF with text whose pages are
  drawn again loses its text, as Recognise text is only for scans. A PDF locked with a password
  says it's locked, as converting does. A highlight whose words the crop cut away is kept, but not
  drawn. JPEG 2000 pictures can't be read for a page's resolution, so it's drawn at 300 dpi.
  Polish, if real scans need it.
- **Clean up, from Shrink:**
  - A comic's WebP page drawn again becomes a JPEG at 90. Polish.
  - Shrink measures a PDF's picture only where the pages' drawing places it: one also drawn bigger
    by a link's or a note's own look could come out under 300 dpi there. Polish, if it's seen.
  - A picture or comic page just over half as big again as Shrink keeps it is decoded whole before
    it's scaled down, as a comic's page already is when it's drawn, which a device with little
    memory may not have room for; the job then says the book's too big. Polish.
  - A black and white picture Shrink scales down in place is decoded by PDFBox taking one pixel in
    every few, so a line a pixel wide in a 600 dpi fax can vanish. Decoding it whole, or keeping a
    pixel black if any it stands for is, would keep it. Polish.
  - CleanerTest's test of a 600 dpi scan drawn again halves the page in its own FakePdfPages, so
    it doesn't test that PdfPageSource draws at no more than 300 dpi. Polish.
  - On a page that isn't whitened, as a comic's isn't by default, a scanned comic's spine shadow
    counts as art, so the crop keeps that edge; with Whiten on, it's paper, and cut. Polish, if
    it's seen.
- **Clean up, from Recognise text:**
  - Vertical Japanese and Chinese aren't offered: tessdata_fast's vertical models aren't among the
    25, and the layer lays words along level lines. Polish, or a slice if vertical scans matter.
  - A page scanned at under 200 dpi is read as it is, though Tesseract reads such a page better
    scaled up to 300 dpi. Polish.
  - The device's language goes first among those a job reads in, as Tesseract lays a page out in
    the first, but the book's own would suit it better, once kendai reads a PDF's. Polish.
  - Words are laid along level boxes, so on a page kept as it is that's skewed, a highlight sits a
    little off its slanting line; Straighten draws the page level first. Polish.
  - A paused Clean up draws its book's pages again from the first, though the text Recognise text
    read is kept in the job's folder and isn't read again. And Android 15 lets data-sync work run 6
    hours a day, so a job longer than that, starting again from its first page each time, can never
    finish. Polish.
  - A Chinese or Japanese character is laid over the box Tesseract gives it, and tessdata_fast's
    boxes are rough: a word's first character often covers the whole word, so on the emulator's
    Japanese page a highlight could sit a character off. Search, selection and read-aloud find the
    right text; only where it's drawn is off. Measuring each character's ink in the page would
    place it exactly. Polish.
- **Clean up, from Details:**
  - Fix the details writes into the file only; Edit details keeps details in kendai, and writes them
    into files when asked, through the same jobs. The two could become one with polish.
  - A book's language, kind and description aren't offered: Edit details has them. Polish.
  - A book on a server can't have its details written until a job can write to a server, as with
    the rest of Clean up.
  - A CBR, CB7 or CBT has no Details of its own: converted to a CBZ, it has. Fix the details could
    offer to convert it on the way. Polish.
  - A new author, or one renamed wholly, typed as "Gabriel Garcia Marquez" or "Linh Van Nguyen", still
    goes through the particle rule, which can't tell a two-word last name from a middle name.
    Polish.
  - A comic's cover is a page marked FrontCover in ComicInfo.xml, which kendai and readers that
    read ComicInfo's pages show; others show the first page. Moving the page to the front would
    suit them too, but changes the comic's order. Polish, if it's seen.
  - A book's own cover kept on its side, before covers were turned upright as their EXIF says,
    stays so, as reading details again (`ReadDetailsAgain`) leaves covers alone. Reading kept
    covers again, those whose picture EXIF turns, would mend it. Polish.
  - Only the first author is written in an EPUB or an FB2, the one the library's book rows show;
    the library reads them all since Organise's third slice. Polish.
- **Clean up, from converting guides:**
  - A line over 4 KB is split by its bytes, and UTF-8 takes more bytes than an older encoding for
    the same letters, so a place or bookmark past such a line can move by a line once the guide is
    converted. Polish, if real guides have such lines.
  - A bookmark's first words, read from the guide garbled, stay garbled in the converted guide's
    bookmarks. Polish.
  - The encodings are ranked from 64 KB of the guide, where its bytes beyond ASCII start, and a
    guide that's UTF-8 there is taken to be UTF-8 throughout. Polish, with real guides.
  - A guide in UTF-16 without a byte-order mark has nul bytes, so the reader says it isn't text
    rather than offering Convert to UTF-8; the library's action converts it, UTF-16 listed first.
    Polish.
  - Convert to UTF-8's screen has no board: it's laid out as Clean up is, a preview over the
    encodings and the button in the footer. For the design.
- **Clean up, from converting's review:**
  - Code page 437's pictures for control codes (☺♥►◄↑↓, 0x01 to 0x1F) stay control characters, as
    Unicode's mapping has them. Mapping them is a choice, minding 0x1A at a DOS file's end. Polish.
  - The preview leaves nul bytes out, as the reader does. Polish.
  - A comic's page over 64 MB fails Convert to CBZ as damaged. Polish.
- **Clean up, from slice 1's review:**
  - A two-page scan's halves overlap by a pixel where it's split. Polish.
  - PDFBox needs about three times a PDF's size free while it writes one. Polish.
  - A blank scanned page whose spine shadow runs wider than the edge band, 8% of the page, is
    kept. Polish.
  - A copy drawn again and saved as a new file keeps the original's title, so the library shows
    two books called "Crooked Scan", 1.2 MB and 987 KB; a copy only cropped shows its file's name,
    "Router manual (clean)". A copy saved as a new file should be titled like its file. Polish.
  - A paused clean-up draws its pages again from the first when it's resumed: Router manual, drawn
    again, was paused at page 4 of 24 and resumed at page 2. Fine for 24 pages, slow for a
    500-page scan, though text it read isn't read again. Polish.
  - A blank page with only a three-digit page number on it, "123" at 10 pt, is kept: its digits
    cover just over a page number's worth, 191 pixels against 181 on an A4 page looked at 1,600
    pixels tall. Polish.
- **Undo** after removing a library folder, with the Kit's snackbar: it would put back the folder
  and the hidden folders inside it, and look at it again. Adding the folder again brings its books
  back meanwhile.
- **E-ink, the rest of the way:**
  - The library's lists scroll, rather than turning a screen at a time as on the E-ink library
    board, whose Home is a list of the books being read with Previous page and Next page under it.
    Large.
  - There's no full refresh: the E-ink reader board's "full refresh every 6 pages" needs a setting,
    whose place and choices aren't on the boards. A design.
  - A swipe slides a reflowed book's page across, as it does a fixed-layout book's (below), as
    Readium 3.4.0's pager follows the finger, though taps and the keys turn at once.
  - Under predictive back, a sheet's rule stays put while the sheet shrinks.
  - A question's window, made still in e-ink, stays still if e-ink is turned off while it's open
    (`StillWindow`); moot while the switch is only in Settings.
- **Fixed-layout EPUBs, the rest:** zooming in, by pinching, is Readium's and isn't kept with the
  place; in e-ink a swipe slides the page across, though taps and the keys turn at once; a page a
  book marks as reflowed among fixed ones, or fixed among reflowed ones, is shown as the rest of
  the book is; and a lone page shows on its own side of the spine, where a comic's is centred.
  Polish, if real books need it.
- **EPUB to MOBI, the rest:** CSS that MOBI 6 can't show, such as small caps, colours and
  `display`, and selectors beyond element names, classes and ids, such as `p + p` and
  `:first-child`; a table in another's cell, which runs on; a picture's size and a drawing's
  (SVG) own markup, of which only an `image` inside is kept; fonts; the TBS trailing entries that
  real books with an NCX have (their extra-data flags are 3), which the wiki doesn't describe, so
  kendai's text records have only the multibyte entry (flags 1), though they have an NCX, which a
  Kindle may not take well; a server's EPUBs, as for every conversion; and a try on a real Kindle,
  which has never been done.
- **EPUB to AZW3, the rest:** the guide index that says where the book starts and where its
  contents page is; the TBS trailing entries real books have, which the wiki doesn't describe; a
  fixed-layout book's layout; WOFF fonts, which a Kindle doesn't show, as TrueType; audio and video;
  a server's EPUBs, as for every conversion; and a try on a real Kindle, which has never been
  done.
- **Converting a PDF locked with a password** says it's locked, as the reader asked for the
  password only to open it and didn't keep it, and a job can start again after a restart with no
  one there to ask. Asking as the job starts, and keeping the password only in memory while it
  runs, can come with polish, if locked PDFs need converting.
- **Converting PDFs, the hard parts:** tables, equations and a figure's labels come out as pieces
  of text; text set vertically, as Japanese often is, isn't read, so a PDF of only that says it
  has no text; a drop cap drawn as a picture loses its letter, and one that's a word of its own,
  as "I" is, runs into the next word, as PDFs don't say there's a space. Polish, if real books
  need it.
- **A comic's double pages** are shown as one picture, as big as fits. Splitting a double page
  into its halves, or giving it a spread of its own, can come with polish.
- **A PDF's highlights in its EPUB:** converting a PDF carries its highlights over, but they're
  on the PDF's pages, which the EPUB doesn't have, so they don't show there. Finding their words
  in the EPUB's chapters can come with polish, if they're wanted there.
- **Selecting a PDF's text with TalkBack** selects the page's text whole, as there are no handles
  to drag. Choosing words a line or a sentence at a time can come with iteration 13.
- **A PDF's link to a place on a page** goes to the top of that page, as PDFium says only which
  page a link goes to. Polish, if real guides need it.
- **Reading defaults, the rest:** the look, tap zones and the read-aloud voice, which the board
  has on the page too, aren't there yet; the Appearance sheet sets the look for every book
  meanwhile, and the voice is chosen as a book is read. Guides keep the screen on unless that's
  changed there; they always scroll, so there's no choice of pages or scrolling for them. A PDF
  can't be set to pages or scrolling on its own, as a reflowed book can, and comics only turn
  pages. Iteration 7.
- **Swiping to a book's very first or last screen** can leave the page between two screens when
  the drag goes past the middle of the screen, until the next swipe. Readium 3.4 only lets the
  first chapter turn back while it's more than half a screen from its start, and the last chapter
  on while it's more than half a screen from its end. Books that open with a one-screen cover
  aren't affected at the start. A fix belongs in Readium; kendai could settle the page itself
  with polish.
- **Time left in a chapter** is estimated from Readium's pages, about a thousand characters each,
  read at an average pace. Learning each reader's own pace can come with polish.
- **Share, open with, show in folder, clear reading data and export, beyond the spec:**
  - A book on a server is fetched for Share and Open with while the library waits, with its
    progress and Cancel, as the reader fetches one, not as a job in Jobs: it's wanted only while
    the user waits, and a job would wait behind long ones, such as a Clean up. Its copy stays in
    the cache with the books opened from servers, kept a day for the app, over the cache's 1 GB if
    it must; after that the oldest give up their room for new ones, so an app that reads it more
    than a day later may find it gone. A job, if that's seen.
  - Open with asks Android to open the file, so the app set to open its kind of file opens it
    without asking, and Android offers a choice only when none is set. Polish, if a choice every
    time suits better.
  - Export says where each highlight is by its page in a PDF or a comic, and else how far through
    the book, as "12% through", not by its chapter, as the reader's Export does: the library doesn't
    open books, which their chapters' names need. It writes plain text, as the reader's does.
  - Clear reading data is offered while the books have highlights, bookmarks or a place; a book
    only marked by hand is made new with Mark new. It forgets the status marked by hand too, so the
    books are new everywhere. Its highlights stay as taken away, as the reader's do, for sync,
    without their words or notes.
  - Show in folder isn't offered in the folder view, but in its search, as the book's folder is the
    one open. For a book with several files it shows the one chosen, the first; Details links each.
  - Several books shared go as one share, typed by what they have in common, as "application/*".
  - Show in folder from Details leaves Details and the search, so Back goes up the folders and then
    out. Kept so.
  - Open with asks for a CBZ or CBR by its older type, `application/x-cbz` or `x-cbr`, only when no
    app opens it by its own, so an app that takes any file, `*/*`, or any `application/*`, as a
    file manager may, answers first, and a comic reader that knows only the older type isn't
    offered. Polish, if it's seen.
- **Delete, rename, and move or copy, beyond the design's boards:**
  - Rename has no board: it's a dialog, as Edit details' question is. A name that's taken, by
    another file or by another book renamed alike, gets its number as the job runs, so the dialog
    doesn't show it. Several books are named "Author – Title" or by title; series and numbers in
    names can come with polish.
  - A book chosen is the whole book, all its files, in every view but Folders, where a row is the
    file in that folder: Delete and Rename take every file, each listed with its place, and Move or
    copy one, the one already in the folder or on its file system, or else the device's, or else
    the first, the others staying where they are, as its foot says. The board shows one place a
    book; a book with several files shows a row for each. To revisit once it's been lived with:
    choosing which of a book's files, or moving them all, may suit better. A job's progress counts
    a book's files one by one, as "Book 2 of 3".
  - A book open in the reader isn't asked about again: its job waits until the reader closes it.
  - Move or copy's Device tab is the main storage: an SD card isn't offered. Polish.
  - Its folders' books are counted as Choose folders counts them, one folder after another, though
    four of the folders inside each are listed at once. A folder of many small folders, opened for
    the first time, could count a few of them at once too; the folders after one that finds the
    server's stopped answering would then be asked about all the same. Polish.
  - Moving books out of the library's folders takes them out of the library, as the screen's foot
    says; their reading data stays, should the folder be added.
  - A copy is checked by its size and fingerprint, which samples five places in it; comparing every
    byte could come with polish.
  - A name freed later in the same job, as when two books swap names, still gets a number, "(1)",
    though it wouldn't need one by then. Polish.
  - A copy made just as kendai is killed, before the journal says it was, is made again when the
    job carries on, as "Kokoro (1).epub" beside the first; a move's original is deleted all the
    same. Writing it down first and checking for it would save it. Polish.
  - An SFTP rename between two disks of one server fails, as OpenSSH can't move a file across
    them, and isn't tried as a copy, which it would need. Polish, if a server's set up so.
- **Details, beyond the design's board:**
  - Its bar has Edit details but no More: what's done to the book is in the actions sheet.
  - Kind and Language rows are added, as Edit details edits them.
  - Pages show once the book's been opened, counted from where its reader left it: exactly for a
    PDF or a comic, and about, for a reflowed book, once it's ten pages in. Counting them from the
    file can come with polish.
  - A book's description and language are read from its file each time Details or Edit details
    opens, not kept: a book on a server out of reach shows neither, and kendai reads neither from
    a PDF. Polish.
- **Edit details, beyond the design's board:**
  - Title, number, description and cover are one book's; several books share author, series,
    language and kind. The board's three books have no Kind, which the spec asks for.
  - The numbered list moves each book with up and down buttons, as the board shows none, and they
    suit TalkBack.
  - Emptying a field takes it back to what the file says, but a series, which is taken away in
    kendai with its number; a file's own series isn't emptied, so writing into the files leaves it.
  - The languages offered are the device's first, then every language Android names, without
    regions.
  - Also write into the files writes into EPUB, PDF, FB2 and CBZ files on the device, as Fix the
    details does, so its note says so rather than the board's "and comics": a file on a server waits
    until a job can write to a server, and a CBR, CB7, CBT, Kindle book or document can't be
    written. Their edits stay in kendai, as the screen says. Language, kind and description stay in
    kendai too, as do a number a format can't take, such as 1A in an EPUB or 2.5 in an FB2, and a
    PDF's or a CBR's cover.
  - A cover kept in kendai is written into a file only when it's picked, not later. Polish.
  - A kendai cover named by the old fingerprint's carried row is never deleted, so each written
    book with a kendai cover leaves one small JPEG behind. Polish.
  - Author edits every author at once, parted by commas, as a comic's are, and an edited book's row
    names them all; written into an EPUB or an FB2, the first is the author kendai shows, the
    creators named again stay as they were, with the names they're sorted by, those left out go,
    and new ones come after them.
  - The numbered list scrolls on its own, a few books high, so 500 books don't make a page that
    long.
- **Marking beyond the boards:** the design's actions sheet has Mark finished and Favourite; kendai
  also offers Mark reading, Mark new and Remove from favourites there, each only when it would
  change a book chosen, and hides a folder from a long press on it in Folders, which no board
  shows. The canvas can catch up with polish.
- **Favourites show only in the actions sheet,** as Remove from favourites, and in the search,
  whose Favourites filter finds them, as the boards show no star elsewhere.
- **The views by author, series and kind,** beyond the design's series board:
  - Kinds is a view of its own, a chip after Series, as no board draws one; its rows, and the
    authors', are drawn as the board draws a series, as they're shelves of the same sort, and a
    group's folder would misname them.
  - An author's, a series' or a kind's page is drawn as a group's: Back, its name, the view's name
    under it, then its books, as no board draws one. A series' page numbers its books, "5. The
    Hound of the Baskervilles", as the board's rows number the book being read.
  - The rows are in order of their names, accents and case aside: authors by the names their
    books give to sort them by, or else their names, so an author no book gives one for sorts by
    their first name; series by their names, not as the board happens to list them; and kinds in
    kendai's order. Sort and view sorts the books on a page, not the rows, as no board sorts them.
  - A book's kind is kendai's guess from its format, until Edit details changes it.
  - Names are matched however they're spaced or capitalised, but not otherwise: "A. C. Doyle" and
    "Arthur Conan Doyle" are two authors, until Edit details gives their books one name.
  - A PDF's authors are parted by semicolons only, as its commas often part a surname from the
    rest of a name; one that parts them with commas or "and" names one author. Polish.
  - A series number in words ("Annual"), or in digits other than 0 to 9, comes after its numbered
    books, in the order of their words.
  - An EPUB's creators whose role isn't author, such as its translators and illustrators, aren't
    among its authors; an EPUB that names none as its author has every creator as one.
  - A book on a server known from before the update shows its first author only, and its number
    only if it was one, until kendai next looks through its server: a pull, or opening one of its
    folders.
- **Sort and view, beyond the design's Sort and view board:**
  - The board opens its sheet from the library bar's More over the groups view, whose top lists
    groups, as the tops of Authors, Series and Kinds list rows: none of them lists books to sort.
    It opens where books are listed: the bar's More in the folder view, as before, and on See all's,
    an author's, a series' and a kind's pages, which had none; on a group's page, from the group's
    menu, first in it, as that bar's More opens the menu (board 3.2); and in the search, from its
    "Sorted by title" line, a tap away.
  - Each view keeps one choice for all its pages: every group's page has the groups', every
    author's page the authors'.
  - A series' pages also sort in Series order, the series' reading order, which they start in, as
    a series is read in its order; no other list offers it.
  - Home's own rows aren't sorted: Continue reading is by last read, Recently added by date added,
    as the Home board draws them. Their See all pages start as before, as covers in those orders.
  - Last read is when a book was read, but on Continue reading's page it's when it was read or
    marked, as Home's row goes, so a book marked being read by hand, never opened, comes first.
  - Continue reading's page has no Show finished books, as it never lists a finished book, and
    nor has the search, whose status filter does that.
  - A list left empty by hiding its finished books says so, with Show finished books, as no board
    draws it.
  - Covers on See all's pages keep their cards, with how far through each is, as the Home board
    draws them; elsewhere a cover has only its title under it, as the board's grid has. A server's
    books kept offline while it's out of reach stay rows, and all show, finished or not, as the
    card says they still open.
  - Settings has no default view and sort, though the spec names one: each list keeps its own,
    set from its own sheet, and the design's Settings board (11.1) has no row for it.
  - A book just read moves in a list by last read or progress as you leave its reader, which saves
    its place as it closes (`onCleared`): it moves while the reader covers the list, and you come
    back expecting it on top. The list stays scrolled where it was. Decided with the owner on
    2026-12-18.
- **Filters, beyond the design's search board:**
  - A fifth chip, Favourites, comes after the board's four, as the filters were to find the
    favourites; a tap sets it, as it has no choices to open.
  - The status filter offers New, Reading and Finished as well as the board's Not finished, and
    each chip opens a sheet of its choices, as no board draws one.
  - The kinds and formats offered are those the library's books are, and a filter the library has
    only one choice for, such as the place while every book is on the device, has no chip until
    it's set.
  - With no words typed, the filters list every book that passes, as the board doesn't say, so a
    filter and Select all make a bulk action. Each search starts with none set, as it starts with
    nothing typed.
  - A book with files on more than one place is listed, while a place is set, with its file there;
    with none set, with its file on the device first, as everywhere.
- **Search, beyond the design's search board:**
  - Search is on the library's own bar, in every view, as the boards draw it, and searches the
    whole library wherever it's opened; a group's, an author's, a series' or a kind's page, and
    See all's, have none. It hides while the library can't show books: before its folders are
    chosen, or without All files access.
  - Before anything's typed, and when nothing matches, it shows empty states of its own, as no
    board draws them. Its rows have no More, as A book row's More button, below, says.
  - It finds any part of a word, each word typed anywhere among a book's title, authors and
    series, as the spec doesn't say how.
  - **Keyboard on turning,** polish: turning the phone while typing still puts the keyboard away.
    The search keeps that it was up, but it doesn't come back on the emulator; find out why.
- **Reading on after a book is laid out again:** the first place a reader saves after a book opens
  never counts as reading on, but a book laid out again while it's open can land a page away and
  count, ending a status marked by hand: a reflowed book turned the other way up or given another
  font size, a PDF or comic shown as spreads or not, or a guide whose lines wrap anew. A sturdier
  rule: a status marked by hand holds while the place saved before is still on the screen, each
  place saved with where its screen ends too (Readium's `viewport.progressions`, the pages
  reader's `shown`, the guide's `Moved.last`). Polish.
- **A book row's More button**, on the design's boards, isn't there yet: a long press chooses a
  book, and More in the selecting bar acts on it. Manage books, iteration 10.
- **A missing book,** one whose every file has gone, stays in its groups, by its fingerprint, but
  isn't shown or counted there until a file of it turns up again. The design's Missing rows and
  sheet, with Find it and Remove from library, come with Manage books, iteration 10, when a book
  can be removed from the library.
- **The chapter in the bars** is the contents line at the start of the page's file. Where a line
  that points inside a file (`#scene-2`) starts isn't known, so a file holding several chapters
  shows its first throughout. Finding those lines on the page can come with polish.
- **A PDF read aloud shows no cover on the phone.** Read-aloud hands Media3 the cover the library
  keeps, the first page drawn small, as a picture on what's read (`SentencePlayer`), yet none
  reaches the media session, though an EPUB's does. Whether the cover's file is there, and kendai's
  log (`ReadAloud`, `MediaSessionLegacyStub`), will say why. If it's the file, read-aloud can draw
  the PDF's first page small itself, as the picture. Polish.
- **Read-aloud in guides** says the symbols in a line of words as the speech engine says them, as a
  row of dots or arrows beside a table's words, and joins a guide's lines into paragraphs by how
  full they are and breaks them at gaps of three spaces, which a guide laid out in its own way can
  fool, as one justified with runs of spaces between its words is. Polish, with real guides. In a
  window half the screen's height, Back's chip can cover the sentence being read: keeping it off
  the sentence is for the design.
- **Guides, the rest:** guides in UTF-16 say kendai can't read them yet, and offer Convert to
  UTF-8. Chinese, Japanese and Korean letters are twice as wide as others but count as one column,
  so such guides' tables don't line up; Japanese guides in Shift-JIS read as Windows-1252, garbled,
  as the boxes DOS guides draw in code page 437 read as Windows-1252's accented letters, until
  they're converted to UTF-8. The reader could read each as it was written, if guides kendai's
  readers have need it. A short line in a right-to-left script, as a Hebrew guide's
  heading, is set at the guide's left, as each line is set on its own, left to right but for its
  letters; a right-to-left guide's could be set to its right edge. A story or other prose in a .txt
  file opens in the guide reader too, where it could switch to the reflowed reader by being
  converted as Markdown is. Board 12.2's sections beside the guide are the Sections sheet for now.
  Board 6.4, a guide that's a PDF, is the PDF reader's, with the rest of the PDF
  tools.
- **Read-aloud starts at a paragraph:** Readium's speech reader can't start part-way through one,
  so a page that begins mid-paragraph is read from the page before. Starting at the page's first
  sentence needs a change to Readium's speech reader. Polish.
- **Read-aloud's sentences** are Readium's, but for those it ends after a title such as "Mr." or
  "Dr.", which `sentencesIn` joins to the next. Other abbreviations, as "etc." or "St.", still end
  one, as do other languages' titles: French "M." and "Mme", Portuguese "Sr.", German "Hr.".
  Polish, if it's heard.
- **Read-aloud's first mark** can hide under the picture of the page while the page makes room for
  the bar, about a second on the emulator; the voice starts at once. Polish, if it shows on a
  phone.
- **Reading aloud with the screen off** carried on without a wake lock on the emulator; the S24
  decides whether one is needed. A sleep timer that stops at the end of a chapter can come with
  polish.
- **Read-aloud in a book written top to bottom, scrolling,** follows the voice with Readium's own
  jumps, which hide the page a moment, and making room for the bar can lose the place: kendai
  treats scrolling as up and down. Readium scrolls such a book sideways; following its axis rather
  than whether it scrolls would mend both. Polish, with a vertical Japanese book and a voice for it
  to try.
- **A book read aloud, after a jump while paused,** keeps marking the sentence it was on until it
  plays again, as Readium's speech reader says where it is only once it speaks. A PDF's mark moves
  at once, as kendai knows the sentence it reads first there; a book's could too. Polish.
- **A book read aloud, after a jump while it plays,** can be taken back, rarely, to the sentence
  after the one it was reading, until it has read the first sentence where it jumped: Readium's
  speech reader can say the sentence it read on to after the jump is made. A PDF tells that one
  apart by the turn in each sentence's id, which a book's own pages don't have. Polish.
- **A jump made while paused, after the voice failed on the last sentence,** still shows that the
  voice stopped until Play, as Readium's speech reader says nothing of a jump made while paused
  until it plays. Polish.
- **Play pressed while Readium's speech reader is still parsing a jump's target** can start its
  first sentence twice. Polish.
- **The small things from 0.39.0's and 0.39.1's reviews.** Choose folders lists the folder that's
  open, and asks what identifies it, besides the four things at once it asks a server while it
  counts, so a server can be asked up to six things at once. Two jobs that end within 0.2 s of each
  other are said as one, the later: the words wait 200 ms, and words that come meanwhile take their
  place. Convert to CBZ and Clean up read a comic over 100 MB whose pictures aren't stored in their
  pages' order two or three times through. A comic's page or a folder whose name starts with a mark
  that shows nothing, as a direction mark, sorts after the letters, as `NaturalOrder` compares the
  mark itself, where titles now leave such marks out. And Pause and Cancel on a server that has
  stopped answering are tried by unit tests only, as the emulator can't stall a connection. Polish.
