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
| 15 | Polish | Accessibility, performance, and the small things | In progress: smaller fixes in 0.29.1, 0.29.2, 0.30.0, 0.30.1, 0.31.1, 0.32.1, 0.34.0, 0.35.0, 0.36.0, 0.37.0, 0.38.1, 0.39.0, 0.39.1, 0.40.0 and 0.41.0, which on 2026-12-29 took out reading a server's big PDFs in pieces, as it hung a look and closed kendai; on 2026-12-20 the owner wrapped the notes up with 0.40.0, and what wasn't built stays in Left for later; from 2026-12-18 polish is the Left for later notes a reader would notice, in six batches, as the owner chose, and the rest stay as notes; the accessibility pass is done (2026-12-18: labels, headings, roles, large text and the reader's page actions, with contrast checked, see architecture's Accessibility), leaving what needs TalkBack on a device, and the Sepia theme's seal and outline darkened to pass on 2026-12-19, as the owner chose; its leftovers were built on 2026-12-19: Details' book title is a heading, a bookmark's row a button, TalkBack says how a job ended as it ends, and an SFTP server's port field is wide enough for five digits at the largest text size; the performance pass is done (2026-12-19): on 5,000 books it made the search index, the sorts and the search's rows quicker, and measured the rest as not slow: the library's queries (60 ms for every book with its place, a sixth of it the locators, so they stay), a look through unchanged folders (nine tenths of it the file system listing them), and Continue reading's page (20 ms). What it left was built on 2026-12-19 too: the search index's remaining 75 ms, its keys (`searchKeyOf`) made in one pass, five times as quick in the tests' JVM, and its rows saying a size only where they show it; `NaturalOrder` reading two names side by side as far as they differ, rather than cutting each up by a regular expression at every compare, eight times as quick for 2,000 of a comic's pages; a look saying how far it's got at most four times a second and once it's done, rather than after each file; and `Library.shelvedAt`, which Move or copy reads the books chosen with, reading only theirs, rather than every book's file. Their review's fixes, also on 2026-12-19: `NaturalOrder` putting numbers in other scripts' digits by their value, as one order a sort can keep to, which a mix of them had broken; `JobEndings` saying words the same as those it just said, as when a job stops again after Try again, with what it says and when in a plain holder (`JobEndingWords`); a look saying what it's found as it lists each folder too, not only as it finds files; `shelvedAt`'s test asking for more paths than SQLite takes in one statement; and search keys leaving out marks that show nothing, as a soft hyphen; and `alphabetical()` the same way, its numbers by value in any script and each where "0" collates, before what collates like it, as Android's collator puts "③" and "²" among the digits; then that review's nits: both read digits a code point at a time, so those outside the BMP, as mathematical bold "𝟐", count, and `alphabetical()` compares titles without the marks that show nothing (`Character.FORMAT`), which collated as nothing and put a title numbered after one before every other |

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

- **Sync, left as it is,** as decided on 2026-12-20:
  - What's been taken away, and when reading data was cleared, is remembered for good, on each
    device and in the sync files. Tidying away the old once every device has it can come if they
    grow.
  - Files left alone, unreadable or from a newer kendai, are read again at every sync, with the rest
    of their book's, and one that isn't JSON kendai can read is read twice, the second time for its
    version. A book too big to sync, or dated past 2100, is noted with its file there only while it
    has one, so one that went so with two there has both read again at every sync. A note kept of
    them could spare those reads, which nobody has measured as slow.
  - A book that went TooLate stays so once the clock is put right, as every change made after one
    dated past 2100 is dated after it, Clear reading data and taking a group away too; as no stamp
    past `LATEST_STAMP` ever leaves the device, dating those now, once the clock is back before
    2100, would be safe. A file dated just before 2100, which only a clock set to the last moments
    of 2099 or a file made so makes, is taken, and a change made after it is dated past 2100, so the
    book goes TooLate on each device that changes it. Taking only what's dated a day before what's
    written wouldn't mend that: a change made after one taken from just before that day would be
    written in a file no device reads, itself included, one more at every sync, as files dated past
    2100 were. Mending it would take a change after a stamp that late tying with it, and then maybe
    losing to it. Either fix could lose changes, so neither is made.
  - Edited details sync as one, the newest edit of a book winning whole rather than field by field,
    and details edited on two devices before they first synced, all stamped as never changed, sync
    as one edit, the device whose id comes later winning whole. An edited cover stays on its device.
    They were wanted only if an older kendai reading the new files loses nothing, which can't be
    had: one that writes a book's file again drops what it doesn't know, so a stamp for each field,
    or a cover named in the file, is lost the first time it syncs; and a field's edit read without
    its stamp either undoes a newer edit from elsewhere or leaves two devices differing.
  - The sync folder's chooser doesn't make folders, as a kendai folder is made inside the one
    chosen.
  - A device reinstalled syncs under a new id, so it's listed twice, by the same name, till the old
    one's forgotten in Settings › Sync, or for 30 days, and the old one's places stay in the files
    for good. kendai doesn't tell it from a new device by itself.
  - Android 14 freezes an app soon after it goes into the background, which can cut short the sync
    that starts then. Syncing in the background would want WorkManager, which waits till something
    else needs it.
  - A foldable flips between phone and tablet, writing its entry in the devices' file again each
    time, which wants a foldable to choose and try what it should say it is.
  - The timing choices, which want e-ink to try: a device with no place of its own stamps its first
    opening after the newest place elsewhere, so opening a book there makes its place the newest
    everywhere, on the same page as the others' or one before. A page turned within three seconds
    of the book opening, or the phone turning, counts as where it's laid out, so if it's the only
    one, it isn't kept, and an offer can still come after it; a layout slower than that, as a long
    chapter's in e-ink, counts as reading on.
- **Banners in a guide, as decided:** the serifs some fonts draw over and under their letters, as
  Georgia11's `7MMF'` and `.JMML.`, are read aloud with a guide, as they look like codes, and a code
  lost is worse than a banner read aloud. Decided on 2026-12-20.
- **Choosing the device's folders, the rest:**
  - The top of the storage itself isn't offered, nor an SD card's, as kendai names a library
    folder by its own name, and the top's is a number, as 0: offering it means naming it after the
    device wherever a folder's named.
  - In the first run, the chooser opened again doesn't tick what the first run has ticked, and the
    first run keeps only its step through kendai being closed behind its back, so what's chosen in
    it, and left out, is chosen again, as its ticks are. Polish.
- **Covers for server PDFs over 16 MB** come once they're opened, with their titles and authors,
  which until then are their files' names. 0.40.0 read them sooner, from the pieces of a PDF that
  PDFium reads, with a filler where one wasn't read yet, and 0.41.0 took that out: PDFium mends the
  filler as damage, with no end to how much, and the first page of one 97 MB guide took 3.5 GB,
  which hung every look through its server and closed kendai (see architecture's PDFs on a
  server). Reading them sooner would take PDFium's FPDFAvail functions, through JNI of kendai's
  own, as PdfiumAndroidKt doesn't reach them, or PDFium in a process of its own, which can be
  stopped.
- **Clean up, the small things**, from slice 1, each as decided on 2026-12-20 but the last:
  - Pages are turned, moved a place at a time and removed with tools, not dragged; the crop can't
    be moved by hand, and a page's fixes can't differ from the rest. They're to come in the kit's
    own ways, a long press to drag a page in the page grid or the strip, and corner handles on the
    page's preview, each shown to the owner as new, as the boards don't draw them.
  - A PDF with text whose pages are drawn again loses its text, as Recognise text is only for
    scans. Recognise text is to start on for a PDF with text, its switch saying why, reading each
    page as it's drawn, rather than PDFium's words being carried through each page's turn, slope,
    crop and split.
  - A PDF locked with a password says it's locked. It's to ask for the password on the sheet
    converting asks on, in its words, with Clean up's own button, and the cleaned-up copy is to
    stay locked with the same password, as the sheet is to say.
  - A highlight whose words the crop cut away is kept, on the first page made from theirs, but not
    drawn, as it holds the words and note the reader gave it, which taking it away would lose.
  - JPEG 2000 pictures can't be read for a page's resolution, so it's drawn at 300 dpi. Polish, if
    real scans need it.
- **Clean up, from Shrink:**
  - A black and white picture in a PDF whose pages are kept as they are keeps its resolution, saved
    again as a fax only where that's smaller, as decided on 2026-12-20: lowering a 1-bit scan's
    resolution needs a filter that keeps both thin lines and halftones, and none tried did both.
    Taking one pixel in every few can lose a line a pixel wide; a pixel black if any it stands for
    is turns a halftone black; and runs of black kept as lines, the rest diffused, turned a dark
    halftone or dither black too.
  - Shrink measures a PDF's picture only where the pages' drawing places it: one also drawn bigger
    by a link's or a note's own look could come out under 300 dpi there. Polish, if it's seen.
  - A picture or comic page just over half as big again as Shrink keeps it is decoded whole before
    it's scaled down, as a comic's page already is when it's drawn, which a device with little
    memory may not have room for; the job then says the book's too big. Polish.
  - On a page that isn't whitened, as a comic's isn't by default, a scanned comic's spine shadow
    counts as art, so the crop keeps that edge; with Whiten on, it's paper, and cut. Polish, if
    it's seen.
- **Clean up, from Recognise text:**
  - A PDF's own language, its catalog's /Lang, is read in first, ahead of the device's, so a
    Japanese scan whose maker left a default "en-US" there is read in English first; "en_US" and
    three-letter codes aren't taken as languages; and reading /Lang loads the PDF in PDFBox a third
    time each time Clean up opens. Left for later, as decided on 2026-12-20. Polish.
  - A page drawn under 200 dpi is read scaled up to 300 only as far as the pixels a page is drawn
    with, as decided on 2026-12-20, as 300 dpi would take 35 million pixels for an A2 page and 139
    million for A0, twice over in memory: so a page bigger than A4, drawn under 200 dpi to fit
    them, is read as it's drawn, an A1 map at about 108 dpi, where its small letters read less
    well. Reading such a page in strips at 300 dpi would read them better. Polish.
  - Vertical Japanese and Chinese aren't offered: tessdata_fast's vertical models aren't among the
    25, and the layer lays words along level lines. Left as it is, as decided on 2026-12-20, as it
    can't be checked without Tesseract's Chinese and Japanese data on a device.
  - A Chinese or Japanese character is laid over the box Tesseract gives it, and tessdata_fast's
    boxes are rough: a word's first character often covers the whole word, so on the emulator's
    Japanese page a highlight could sit a character off. Search, selection and read-aloud find the
    right text; only where it's drawn is off. Measuring each character's ink in the page would
    place it exactly. Left as it is, as decided on 2026-12-20, as it can't be checked without
    Tesseract's Chinese and Japanese data on a device: unit tests can't run Tesseract.
- **Clean up, from Details:**
  - Fix the details writes into the file only; Edit details keeps details in kendai, and writes them
    into files when asked, through the same jobs. They stay apart, as decided on 2026-12-20: Fix
    the details mends the file itself, as the rest of Clean up does, and Edit details changes the
    book in kendai, on every device, so one screen for both would muddle the two.
  - A book's language, kind and description aren't offered: Edit details has them. Polish.
  - A CBR, CB7 or CBT has no Details of its own: converted to a CBZ, it has. Fix the details doesn't
    convert it on the way, as decided on 2026-12-20, as that changes the comic's file and format,
    which Convert to CBZ does when it's asked to.
  - A new author, or one renamed wholly, typed as "Gabriel Garcia Marquez" or "Linh Van Nguyen", still
    goes through the particle rule, which can't tell a two-word last name from a middle name. It
    stays as it is, as decided on 2026-12-20, as nothing in a name alone tells the two apart.
  - A comic's cover is a page marked FrontCover in ComicInfo.xml, which kendai and readers that
    read ComicInfo's pages show; others show the first page. Moving the page to the front would
    suit them too, but changes the comic's order, so it's left, as decided on 2026-12-20.
  - A book's own cover kept on its side, before covers were turned upright as their EXIF says,
    stays so, as reading details again (`ReadDetailsAgain`) leaves covers alone. Reading kept
    covers again, those whose picture EXIF turns, would mend it, but needs a change to the
    database, so it's left, as decided on 2026-12-20.
  - Fix the details writes only an EPUB's or an FB2's first author, the one the library's book rows
    show, though the library reads them all. Writing them all was built and taken back, as decided
    on 2026-12-20, as its writer damaged a book's details. Writing them all must match each author
    by name, not by place, so "Pratchett, Gaiman" typed as "Gaiman, Pratchett" keeps each one's
    file-as and roles, and in an FB2 each one's id, home page and email, and "García Márquez" isn't
    split again; write the others in the order typed; keep an empty first entry, a placeholder;
    not split a name with a comma in it, "Pratchett, Terry" or "Walter M. Miller, Jr.", in two, as
    Edit details' own write does; keep editors' roles, so an author added to an anthology of
    editors alone doesn't drop them; and, the author's field cleared, not leave the second author
    as the first.
- **Clean up, from converting guides:**
  - A line over 4 KB is split by its bytes, and UTF-8 takes more bytes than an older encoding for
    the same letters, so a place or bookmark past such a line can move by a line once the guide is
    converted. Polish, if real guides have such lines.
  - A bookmark's first words, read from the guide garbled, stay garbled in the converted guide's
    bookmarks. Left as they are, as decided on 2026-12-20: decoding them back would lose the
    Shift-JIS lead bytes Windows-1252 has no letters for.
  - The encodings are ranked from 64 KB of the guide, where its bytes beyond ASCII start, and a
    guide that's UTF-8 there is taken to be UTF-8 throughout. Polish, with real guides.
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
  - A Clean up's pages, kept in its folder so a pause carries on (`MadePages`), add about the
    book's size to the room it needs, and stay while a job that stopped waits to be tried again,
    so a big scan that fitted before can now stop with no room near its end. Nothing checks for
    room before a job starts, so there's no check to count them in. Polish.
  - A blank scanned page whose spine shadow runs wider than the edge band, 8% of the page, is
    kept. Polish.
  - A copy drawn again and saved as a new file keeps the original's title, so the library shows
    two books called "Crooked Scan", 1.2 MB and 987 KB; a copy only cropped shows its file's name,
    "Router manual (clean)". A copy saved as a new file should be titled like its file. Polish.
  - A blank page with only a three-digit page number on it, "123" at 10 pt, is kept: its digits
    cover just over a page number's worth, 191 pixels against 181 on an A4 page looked at 1,600
    pixels tall. Polish.
- **A Clean up whose book changed on its server, as decided:** Try again says so at once, without
  getting the book again, while the server's file is of another size or time than the book the job
  was chosen for, so a book put back as it was, with a new time, still counts as changed. Telling
  the two apart would mean getting the book again, which saying so at once spares, and a Clean up
  started again from the library, chosen for the book as it is now, works. So it is for Convert to
  UTF-8. Decided on 2026-12-20.
- **E-ink, the rest of the way:**
  - The library's lists turning a screen at a time, as on the E-ink library board, whose Home is a
    list of the books being read with Previous page and Next page under it, are half-built, kept
    aside as a patch (`library-einklists.patch`, made on 9f9d587c); till they're done, the lists
    scroll. Left: the top line flush with the top of the screen; the end padded; the page count and
    the next-page check exact; docs and tests.
- **E-ink, as decided:** a question's window, made still in e-ink, would stay still if e-ink were
  turned off while it's open (`StillWindow`), but e-ink is switched only in Settings, which can't
  be done while a question's window is open. The full refresh the E-ink reader board has every 6
  pages is a row in Settings › Reading defaults, shown in e-ink, choosing every 3, 6 or 12 pages,
  or never, 6 at first, as the board has it, and is a frame of black, then one of white, with no
  maker's own way of asking. Decided on 2026-12-20.
- **Fixed-layout EPUBs, as decided:** zooming in, by pinching, is Readium's and isn't kept with the
  place, as Readium's fixed-layout view says nothing of how far it's zoomed in, or where, for kendai
  to keep; and a page a book marks as reflowed among fixed ones, or fixed among reflowed ones, is
  shown as the rest of the book is, as Readium's navigators show a book either reflowed or fixed,
  never both. Decided on 2026-12-20.
- **EPUB to MOBI and AZW3, the rest:** a try on a real Kindle, which has never been done.
- **Converting PDFs, the hard parts:** a table whose cells run over two lines, or with fewer than
  two rows full, comes out as pieces of text. Decided on 2026-12-20 to mend, rather than wait for
  real books to need it, and left for later with the rest of that day's queue.
- **Conversions, as decided:** each leaves out what its format can't hold, or what the format's
  pages don't describe. Decided on 2026-12-20.
  - In a MOBI, what MOBI 6 can't show, or the format pages don't say how it would: colours, fonts,
    a picture's size, a drawing's (SVG) own markup, of which only an `image` inside is kept, and a
    table in another's cell, which runs on.
  - In a MOBI or an AZW3, what the MobileRead wiki doesn't describe: the TBS trailing entries real
    books have (their extra-data flags are 3, with an NCX), so kendai's text records have only the
    multibyte entry (flags 1), which a Kindle may not take as well; an AZW3's guide index, which
    says where the book starts and where its contents page is; audio and video; and a fixed-layout
    book's spreads, and the side of one each page goes on.
  - In an EPUB from a PDF, mathematics within a paragraph, which comes out as pieces of text, as
    only an equation set on its own is a picture of it; and a drop cap drawn as a picture, which
    is a picture of its own before its paragraph, without the letter, as only text says what a
    letter is, and reading it would take OCR.
  - In an AZW3, a WOFF 2 font, compressed with Brotli, which Android can't undo: unpacking one
    would take a Brotli decoder last released in 2017 (`org.brotli:dec`, MIT) and a few hundred
    lines rebuilding the `glyf` and `loca` tables the W3C's WOFF 2.0 transforms; no WOFF 2 font
    to test with can be made here without installing tools; EPUBs seldom carry one; and a font
    left out only falls back to the reader's own face.
- **Decided on 2026-12-20, each with what it shows for the owner to check:**
  - Open with always offers a choice, in Android's chooser, titled "Open with", even with an app
    set to open the book's kind of file; a comic's offers the apps that know it only by its older
    type too.
  - Rename names books with their series and numbers too: a third choice for several books,
    "Author – Series N – Title", shown only when one of them has a series, a book without one
    named "Author – Title"; and for one book in a series, a second link, "Name it with its series
    too", under "Name it from its details".
  - A cover picked as a picture while Also write into the files is off is kept as picked too, as
    long as Clean up would write it (2,400 pixels on its long side at most), beside the small copy
    kendai shows, and written into the file as picked once the book's written, with the rest, even
    if nothing else changed; it goes with its cover. Nothing new shows: Save is offered with
    writing on, as for details edited before. A cover from a comic's or PDF's page isn't written
    later, as the edit keeps the picture, not the page.
  - Move or copy takes one copy of each book and leaves its other copies where they are, as its
    foot says; a book with a copy in the folder already, the library's copies of a file chosen in
    Folders included, counts as there already, so two copies of one book never go into one of the
    library's folders. Delete takes every copy. The foot names where the books come from, as
    Delete names places, and its size is what goes into the folder open.
  - A book saved in its own place while a look runs, as a server's comic cleaned up, or a book
    whose details are written into it, shows as soon as the look finds it; one saved with the very
    same bytes, its fingerprint the same as the file's taken away, shows after the next look.
  - Details shows a book's description and language as built, where the board has room for them,
    read from its file each time it opens, with no change to the database. A PDF's language isn't
    read: Details reads a PDF with PDFium, which, as kendai has it, doesn't read the catalog's
    `Lang`, and kendai's PDFBox is in Clean up and the reader's links, not the library, so reading
    it would open each PDF a second time, whole, in Java, each time Details opens, for one row.
- **Saving on a server, the rest,** left for later, as decided on 2026-12-20:
  - A book saved in its original's place goes up beside it under a number, then takes its name
    once the original's deleted, and only the first name is written down before it's given: if the
    server stops answering as it takes the original's, the next try's Replace can stop, saying the
    original changed.
  - The name a book's about to take isn't kept if the phone's too full to write it down, and the
    save goes on, so kendai stopped just then can save the book twice.
  - A book left beside its original by a try that stopped is forgotten if the next try saves it
    under a name typed, in another folder or on the phone, or the job's cancelled, so it stays on
    the server.
- **Share and Open with, if it's seen:** a book on a server is fetched for Share and Open with
  while the library waits, not as a job in Jobs, as it's wanted only while the user waits, and a
  job would wait behind long ones, such as a Clean up; its copy is kept a day for the other app, so
  one that reads it later may find it gone. A job, if that's seen.
- **Delete, rename, and move or copy, the rest:**
  - Move or copy's Device tab is the main storage: an SD card isn't offered, and the S24 has none
    to try one on. Polish.
  - A name freed later in the same job, as when two books swap names, still gets a number, "(1)",
    though it wouldn't need one by then: a swap needs one of them to pass through a hidden name.
    Polish.
  - A copy made just as kendai is killed, before the journal says it was, is made again when the
    job carries on, as "Kokoro (1).epub" beside the first; a move's original is deleted all the
    same. Writing its name down before it's given it, and looking for it as the job carries on,
    would save it. Polish.
- **Details, the rest:**
  - A book's description and language are read from its file each time Details or Edit details
    opens, not kept: a book on a server out of reach shows neither, and a PDF on a server no
    description, as it would be read for it each time. Keeping them with the book, which changes
    the database, would answer both, and a PDF's language with them. Polish.
  - A reflowed book's pages show once it's ten pages in, as counting them means laying it out as
    its reader does; a PDF's on a server, or a RAR, 7z or tar comic's, once it's opened, as
    counting them would read the file whole each time. Polish.
- **Built beyond the design's boards,** which the canvas doesn't draw yet:
  - The Kinds view, a chip after Series, its rows and the authors' drawn as the series board draws
    a series; an author's, a series' or a kind's page, drawn as a group's, a series' numbering its
    books; and a list left empty by hiding its finished books, with Show finished books.
  - Sort and view on See all's, an author's, a series' and a kind's pages, in a group's menu and
    from the search's "Sorted by" line; and Settings › Library's Default sort and view, a row in
    Settings' own pattern that opens the same sheet, for the owner to check.
  - The search's empty states, before anything's typed and when nothing matches; its fifth chip,
    Favourites, set by a tap; the status filter's New, Reading and Finished; and each chip's sheet
    of its choices.
  - The actions sheet's Mark reading, Mark new and Remove from favourites, and hiding a folder from a
    long press on it in Folders.
  - Rename, a dialog, as Edit details' question is; and Delete's and Rename's row for each of a
    book's files, with its place, where the boards show one place a book.
  - Details' Kind and Language rows, which Edit details edits, and its bar's Edit details without
    a More, as the actions sheet holds what's done to a book.
  - Edit details' Kind, which the board's three books don't have; its numbered list's up and down
    buttons, and the list scrolling a few books high; and Also write into the files' note naming
    the formats it writes, where the board says "and comics".
  - Choosing the device's folders, from the first run's Add another folder and Settings › Library
    folders: the server's chooser in the device's words, "Choose folders on this phone", its path
    from Device, and its failures shown with a folder rather than a server; on a phone with an SD
    card, each of its storages first, named as Android names them, to open but not to choose.
- **Keyboard on turning,** polish: turning the phone while typing in the library's search still puts
  the keyboard away. The search keeps that it was up, but it doesn't come back on the emulator; find
  out why.
- **A PDF read aloud on the S24** should show a picture in the phone's media controls: read-aloud
  hands Media3 the cover the library keeps, or with none it can read, as for a PDF opened from
  outside the library's folders, its first page drawn small (`SentencePlayer`). The notification
  and Android's media session ask the player for it, but Media3's own controllers are told what's
  read as Readium says it, without the picture; telling them would take a stand-in for each
  listener forwarding every one of `Player.Listener`'s callbacks, as Kotlin's `by` doesn't forward
  Java's default methods. If the S24 shows none, kendai's log (`ReadAloud`,
  `MediaSessionLegacyStub`) will say why. For the phone.
- **Guides, the rest:** letters Unicode calls ambiguous, as Japanese guides' box drawing, take one
  column, though Japanese fonts draw them two wide. A guide in an encoding other than UTF-8,
  Windows-1252, code page 437, UTF-16 and Shift-JIS, as EUC-JP, Big5, GB18030 or EUC-KR, reads
  garbled, as DOS's or Windows' letters, until Convert to UTF-8, which tells what it's written in,
  converts it; reading it from a copy in UTF-8, as UTF-16 and Shift-JIS are, would end that. Board
  12.2's sections beside the guide are the Sections sheet for now. Board 6.4, a guide that's a PDF,
  is the PDF reader's, with the rest of the PDF tools.
- **Guides, as decided:** a guide in UTF-16 or Shift-JIS is read from a copy in UTF-8 that kendai
  keeps in its cache, made when the guide is first opened, rather than the reader learning encodings
  of two bytes to a letter; so the scanner, the reader, search and sections are as they were, the
  guide itself is never changed, and Convert to UTF-8 stays, to make a guide UTF-8 itself. So a line
  of a Shift-JIS guide longer than 4 KB, which lines are split at, is split where its copy in UTF-8
  reaches 4 KB rather than where it does itself, and its lines are numbered as they are once it's
  converted to UTF-8; it couldn't be read at all before. Chinese, Japanese and Korean letters take
  two columns, as Unicode's East Asian Width table says (Wide and Fullwidth), and a line whose first
  strong letter runs right to left is set against the guide's right edge, as Android's first-strong
  direction sets it. Emoji and half-width katakana can drift off the columns, as their fonts draw
  them wider or narrower than the columns counted for them; they're left so. A story or other prose
  in a .txt is read as a book when Read as a book, in the library's actions beside Convert to UTF-8,
  asks, never on its own: converted as Markdown is, from the guide's copy in UTF-8 if it has one,
  into Readium's reader. Its places there are kept under a key of their own, made from the guide's
  fingerprint and the same on every device, so they never mix with the guide reader's, and the
  library's progress follows the guide reader alone. The book made from a guide is kept by its
  fingerprint, as every book converted to be read is, so a guide changed only outside the parts its
  fingerprint reads, 64 KB in five places, and kept the same size, opens as the book it was, until
  kendai lets that book go. Decided on 2026-12-20.
- **Read-aloud starts at a paragraph:** Readium's speech reader can't start part-way through one,
  so a page that begins mid-paragraph is read from the page before. Left for later, with the two
  notes on jumps below, the way decided on 2026-12-20 (the last of them).
- **Read-aloud's first mark** can hide under the picture of the page while the page makes room for
  the bar, about a second on the emulator; the voice starts at once. Decided on 2026-12-20 to
  mend, rather than wait for it to show on a phone, and left for later.
- **Reading aloud with the screen off** carried on without a wake lock on the emulator. Decided on
  2026-12-20, and left for later: read-aloud takes a partial wake lock while it plays, letting go
  as it pauses or stops, rather than waiting for the S24 to show whether it needs one; and the
  sleep timer can stop at the end of the chapter being read ("End of chapter").
- **Read-aloud in a book written top to bottom, scrolling,** follows the voice with Readium's own
  jumps, which hide the page a moment, and making room for the bar can lose the place: kendai treats
  scrolling as up and down, and Readium scrolls such a book across. Following Readium's axis rather
  than whether it scrolls would mend both, and is half-built, in a patch kept off the repository
  (reading-readaloud-axis.patch). Left: opting in to the experimental Readium API that says the
  axis, the reader's page made short enough for detekt, the tests and docs, and a try with a
  vertical Japanese book and a voice for it.
- **A book read aloud, after a jump while paused,** keeps marking the sentence it was on until it
  plays again, as Readium's speech reader says where it is only once it speaks. A PDF's mark moves
  at once, as kendai knows the sentence it reads first there; a book's could too. Left for later,
  the way decided on 2026-12-20 (the next note).
- **A book read aloud, after a jump while it plays,** can be taken back, rarely, to the sentence
  after the one it was reading, until it has read the first sentence where it jumped: Readium's
  speech reader can say the sentence it read on to after the jump is made. A PDF tells that one
  apart by the turn in each sentence's id, which a book's own pages don't have. Readium 3.4.0's
  speech reader starts the first sentence where it's sent without taking it as its own
  (`TtsPlayer`'s `resetContext` leaves its utterance as it was), so until that sentence ends it
  says the one before, then the second sentence there; marking the first itself, here and after a
  jump while paused, would mean kendai splitting the text where it jumped as the speech reader
  does, with its own `sentencesIn` over Readium's content iterator. Decided on 2026-12-20, with
  the two notes above, and left for later: a content service of kendai's own, set as a book
  opens, starts Readium's content iterator part-way through a paragraph, at the page's first
  letter on the screen, which the page finds letter by letter, and tags each element it gives
  with a turn of that start's own; kendai splits the first sentence there with `sentencesIn` and
  marks it at once, and takes the speech reader's word for where it is only from a sentence of
  that turn. A sentence begun on the page before is then read from the page's first letter, as a
  PDF's is.
- **Read-aloud and converting PDFs, as decided:** what the review fixes for 0.40.0 leave. Decided
  on 2026-12-20.
  - A highlight or place carried from a PDF to the book it's converted into can land about a
    running head's length off within its page: a PDF's keeps only how far through the page's text
    it is, the running head included, which the book leaves out.
  - In a book, unlike a PDF or a guide, a sentence skipped to after a jump while paused is marked
    only once it plays, as kendai doesn't know the book's sentences until it splits them itself
    (the note above).
  - A sentence skipped from the notification, the lock screen or a headset after a jump while
    paused is skipped once it plays, unmarked meanwhile, unless a skip of kendai's own follows,
    which counts it, and each sentence skipped over then can start for a moment as it's passed.
  - A PDF's list of contents whose titles are short, as a book of poems' "Spring 3" and "Rain 5"
    are, stays a table, as a price list does; and a table of events whose names are long and whose
    years go up, as a timeline's, is taken for a list of contents, a line each.
- **The small things from 0.39.0's and 0.39.1's reviews.** Convert to CBZ and Clean up read a comic
  over 100 MB whose pictures aren't stored in their pages' order two or three times through. And
  Pause and Cancel on a server that has stopped answering are tried by unit tests only, as the
  emulator can't stall a connection. Polish.
- **Tests that depend on timing,** seen on 2026-12-29. Two of `SyncRetriesTest`'s tests, of a try
  made only while kendai's in front and of a folder found locked, failed once in CI, counting one
  sync more than they expect, and passed when run again; what lets the extra one through isn't
  known. `LibraryFoldersViewModelTest`'s test of Undo timed out once on a busy PC, as it put the
  folder back before it was out, and waits for that now.
- **The small things from 0.40.0's last review,** left as they are, as decided on 2026-12-20:
  - A guide's UTF-8 copy is synced through a stream that makes the file again if something outside
    kendai deleted it just then, as clearing the cache does, so an empty copy would be kept for the
    guide until it changes. Syncing through a channel that doesn't create the file would fail
    instead.
  - A guide's copy whose index couldn't be kept can be swept between being read through and being
    opened, so the guide says it's missing once.
  - Edit details writes authors through the writers Fix the details' reverted change used, so
    clearing an EPUB's author line there makes its second author the first. It waits for the same
    fix as Fix the details writing every author.
  - Shrink encodes a whole black and white picture in G4 before it knows the result is smaller, so
    a dithered picture of hundreds of megapixels can run out of memory, and the Clean up stop as too
    big, with the book untouched. Stopping once the output passes the picture's own size would end
    that.
