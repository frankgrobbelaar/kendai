# Architecture

How kendai is planned to be built. It changes as the iterations land; the decisions themselves are
in [CLAUDE.md](../CLAUDE.md) and what kendai does is in [spec.md](spec.md).

## Layers

UI → ViewModel → repository → data source, with one owner for each piece of data.

| Package | What it holds |
| --- | --- |
| `files/` | The file-system interface and its device, SMB and SFTP backends, as in tansu |
| `servers/` | The servers added, their passwords and keys, and the check that a server works |
| `library/` | Finding books in the library's folders, their details and covers, and the views |
| `books/` | Opening each format as something a reader can show |
| `convert/` | Kendai's own converters, and the EPUBs kept for reading converted books |
| `places/` | Fingerprints, where each book was left, bookmarks and highlights |
| `ui/reader/` | The reading screens: Readium's readers, the text-guide reader, and the bars and panels they share |
| `sync/` | Keeping devices in step through the server folder |
| `jobs/` | Converting books, cleaning them up and keeping them offline, and later file changes, in a foreground service |
| `cleanup/` | Mending pages, and later recognising text, and writing the new file |
| `speech/` | Read-aloud |
| `updates/` | The update check and install, as in tansu |
| `ui/` | One package per feature, and `ui/theme` |

Work that outlives a screen runs in the app's scope, whose handler reports a failure as a last
resort: a release build logs it rather than being taken down, and a debug build rethrows it, so a
bug crashes where it's seen. What keeps going for as long as kendai does, the library's looks, the
jobs and letting go of a server that's changed, runs in a scope of its own out of the handler's
reach, so it can't stop without a word: the library catches a look's own failures and says so, and
anything else that fails there takes kendai down.

## Opening a book

A book is known by its fingerprint, and has one or more copies: a file on the device or on a
server. A device file is opened where it is. A server's file is fetched first, into a copy of its
own (`FetchedBooks`), unless it's kept offline: a copy kept for good, in a store of its own (a
second `FetchedBooks`), until the user frees its room.

- **Where the copies are:** in kendai's cache folder, out of other apps' reach but for the copies
  Share and Open with hand them (see The library), one folder for each fingerprint, holding the
  copy under its file's own name, which the readers go by, cut if need be to the 255 bytes a name
  can take on Android, keeping its extension, between characters as they're seen (`cutToBytes`).
  The cache, as every copy can be fetched again: Android takes the space back when the phone runs
  short, clearing kendai's cache in Android's settings empties it, and it's never backed up. Books
  kept offline are in kendai's own files instead, which Android leaves alone and kendai doesn't
  back up, with no cap: each stays until its room is freed.
- **Never half a file:** a copy is written to a partial file, named after the file's location, or
  after this run of kendai while another fetch of the same file is under way, as long as the file
  from the start, synced to the disk and moved into its fingerprint's folder only once it's whole,
  so a partial file never opens. A fetch called off deletes its partial file, and is stopped before
  it makes room, sets any aside or connects again; one that fails keeps it, with its record, for Try
  again to carry on from, if it has a record (see below), and deletes it if not. A fetch syncs its
  partial file every 16 MB, as a download does, and keeps a record beside it of how much is safely
  written, with the server's file's size and time: if Android ends kendai mid-fetch, the next fetch
  of the file carries on from there, if the file's still as long and changed at the same time, or
  else starts again (decided with the owner on 2026-12-18). The server's asked for the file's size
  and time only by a fetch with a record to carry on from, and by one 16 MB in, as its first record
  is kept, as most books come sooner, and never as a fetch stops, as on a link that's gone the
  answer would be long coming.
  One carried on whose copy doesn't end as the book the library knows began as another file,
  changed since at the same size and time, as SFTP's times are whole seconds and a FAT share's two,
  so it starts once more from the start, as a download does. Before either carries on, the 64 KB
  before where it does, or as much as it had, are read again from the file and compared with what
  it had (`Fetch.endsAlike`): a file rewritten at the same size and time, as `cp -p` and `rsync -t`
  leave one, mostly differs there even where no fingerprint looks, so it starts again rather than
  making a book of two.
  Anything else a run Android stopped left is cleared at the next start, which leaves what's under
  way alone, and what's left to carry on from goes first when room's needed.
- **Fast:** the file is read through as a stream (`Source.inputStream`), each of its bytes asked
  for once. From an SFTP server, sshj keeps sixteen 32 KB requests in flight ahead of what's read,
  to the file's end: asked for a stretch that ends sooner, its last requests run past the end, and
  asked for more at once than a server sends, it drops the requests in flight, so it's asked for
  32 KB at a time, which every server sends whole. From an SMB server, smbj asks for a megabyte at
  once, as much as it reads at a time by default.
- **A download to keep** writes to a partial file its job owns, syncing it every 16 MB and as it
  stops, and carries on from the last byte synced, if the server's file is still as long and
  changed at the same time as when those bytes came, as a record kept beside it as they're synced
  says, as a fetch's does (`FetchedBooks.carriedOn`): a download paused, broken off or stopped with
  kendai picks up where it was, and one whose file changed starts again, as the bytes of a file
  rewritten at the same size, where no fingerprint looks, would make a book of two. A server out of
  reach fails it as it is, record and all, for Try again, unless the book comes whole from the
  cache's copy meanwhile. One carried on whose copy doesn't end as the book the library knows began
  as the file before it changed at the same size and time: that copy goes, with its record, and it
  starts once more from the start. A fetch or download is done, its partial deleted and its copy
  kept and opened, before whatever asked hears of it, so a copy kept is always handed over to be
  closed, even if the reader's left just then. A book fetched to be read already, whose copy the
  cache still has for the fingerprint the library knows, is copied from the cache instead, rather
  than downloaded again, its copy there held open meanwhile, so it isn't dropped to make room
  (`cached`). The server's asked for the file first: the cache's copy is used while the file's still
  the one the library last found, of the same size and changed at the same time
  (`JobBook.modified`), and while the server's out of reach, as it's as good as it gets; one changed
  since is downloaded as it is now. A server that's gone, or any other trouble asking, fails the
  download as it would without the cache's copy, so nothing is kept from it.
- **A dropped connection** is made again, and the fetch carries on from the byte it got to, for as
  long as each new connection gets somewhere: two in a row that get nowhere fail it. So it is as
  what a fetch carried on had is read back. Every call
  has the backends' timeouts (see Files).
- **The cap:** the copies stay within 1 GB, about ten comics or hundreds of EPUBs, counting those
  on their way. The least recently opened go first to make room for a new one, never one that's
  open, nor one handed to another app in the last day, which the app may read a while later
  (`FetchedBooks.handedOver`, a `.handed` stamp in the copy's folder): with only those left, the
  copies go over the cap for a while. When a copy was last opened is the date of an `.opened` stamp
  in its folder, not its own, which stays as it was fetched, so what's kept by it, as a guide's
  index and its copy in UTF-8, holds from one open to the next. A fetch sets the
  book's room aside first with Android's `StorageManager.allocateBytes`, which clears other apps'
  caches if it must, or says there's no room.
- **Opening one:** the reader's route sends a book on a server through `ServerBookViewModel` first.
  The copy kept offline, or kept from before, for the fingerprint the library knows opens at once,
  without asking the server, so a book opened lately opens even when its server is out of reach: the
  library reads a file's fingerprint again whenever its size or date changes, so that copy is the
  file as it was when the library last looked, and a file changed since then opens as it was until
  the next look. A copy is one with the file's own extension (`FetchedBooks.kept` with its name), as
  twins byte for byte, such as a ZIP and a CBZ, each open as what their names say they are. Once it's
  open, the server's asked whether the file was written again at the same size, as a tool that keeps
  a file's date may write it, which a look going by size and date doesn't notice: its fingerprint's
  samples are read (`FetchedBooks.rewritten`), and one that differs is forgotten by the library
  (`Library.filesChanged`), so the look it's then told to take reads it again, and it opens as it is
  now next time. The book open meanwhile is the copy. Otherwise the book's fetched. Its screen shows only the book's title and Back for a
  second, so a book that comes quickly shows nothing more, then that it's getting the book from the
  server, said by a screen reader, how far it's got in bytes and as a share, and Cancel, which
  leaves as Back does and stops the fetch. The fetch is the reader's, as the book's only wanted
  while it waits for it, and it doesn't wait behind jobs; but while it runs, `JobService` keeps
  kendai going, with the book's progress in a notification that goes back to it, so switching away
  doesn't stall it. The notification's Cancel calls the fetch off (`FetchedBooks.cancel`), even as
  the book comes, when its copy is kept but isn't handed over, and the screen waiting for it does as
  its own Cancel would: the reader goes back, still showing how far the book got until it's gone,
  and Share and Open with stop (`FetchedBooks.CalledOff`). Decided with the owner on 2026-12-18.
  It's in the reading look, or a comic's dark one, as the reader that takes over is, so the page
  doesn't flash. A copy whose fingerprint isn't the one the library knows is a file changed since
  the library looked: it opens as the new book it is, as a changed file on the device would, and the
  library looks through the server soon. A fetch that fails on a server removed meanwhile says the
  server's gone. The copy is read as a book on the device is, under the same name, by its
  fingerprint, so a book's place, bookmarks, highlights, read-aloud and search are the same wherever
  its copy is, and a book converted to read is converted from the copy. It stays open until the
  reader is left, so it isn't dropped to make room. A book the library knows only in part, as there
  was too much of it to read on its server, is completed from the copy before the reader has it
  (`Library.complete`): a PDF over 16 MB gets its title, author and cover then.
- **When it can't come:** a server out of reach, or a connection that kept dropping, says so in the
  words of the design's board 10.3, with Try again and Edit server, which opens the server's form in
  Settings; a server that turns kendai away says why in Settings' words, with Edit server; a file
  the server says isn't there is gone from it, never that the book isn't where it was; a server
  removed meanwhile says so; and a phone without room says that, with Try again (`FetchFailure`).
  Anything that fails on the phone's own storage, writing the copy, reading it back or moving it
  into place, is said so, as it's out of room as good as always, never the server's trouble or the
  file's (`onPhone`); so is anything that fails copying a book kept offline from the cache's copy,
  as no server's asked then.

| Format | How it's read |
| --- | --- |
| EPUB | Readium's streamer, and its Compose navigators: `ReflowableWebRendition` for reflowable books, `FixedWebRendition` for fixed-layout ones, described below |
| FB2, MOBI, AZW, AZW3, Markdown, HTML | Converted on the device into an EPUB, kept in the cache, and read by the same EPUB reader |
| PDF | Kendai's page reader, described below, drawing pages with PDFium (PdfiumAndroidKt); converted into an EPUB of its text only when asked |
| CBZ, CBR, CB7, CBT | Kendai's page reader. A ZIP is read where it needs to be with `java.util.zip`; RAR, 7z and tar with libarchive, without unpacking whole archives |
| TXT (guides) | Kendai's own reader, described below; or, chosen in the library's actions, read as a book: converted as Markdown is, and read by the EPUB reader |

- **FB2** is XML: its sections become chapters, its notes chapters of their own, its binaries
  pictures and its description the details. `Fb2Converter` writes it up as a `WebBook` (XHTML
  chapters, pictures, contents and details), which `EpubPacker` packs as an EPUB 3 with an EPUB 2
  table of contents for older readers. `ConvertedBooks` keeps the EPUBs of the five books read
  last, by fingerprint, so a book opens at once the next time. The converter names chapters and
  sections the same way each time, so a place in the kept EPUB holds in one saved from the same
  book.
- **FB2 files are often sloppy,** so they're read forgivingly: HTML's character names such as
  `&nbsp;` are looked up in jsoup's table, prefixes nobody declared are let be, a picture is known
  by its bytes rather than the type it claims, and loose text between blocks makes paragraphs of
  its own. A section of more than 100,000 characters that holds sections is split, its sections
  becoming chapters of their own, so no chapter is too long to page through quickly; changing that
  limit would move places in converted books. Only links within the book and to the web or email
  are kept, and a book nested more than 200 levels deep is refused. Anything a converter trips
  over that nobody foresaw counts as a damaged book, and one too big for the memory Android gives
  kendai says so, instead of stopping kendai.
- **Kindle files** are written up from the format's own documentation, never from Calibre's or
  KindleUnpack's code, which are GPL. A MOBI, AZW or AZW3 is a Palm database of records, which
  `KindleFile` reads one at a time; the first holds the headers, and a book made for older and
  newer Kindles alike holds a second set after a boundary record. The text records are unpacked
  with PalmDOC or HUFF/CDIC once the trailing entries each one carries are cut off.
  - **A KF8 book** (AZW3, or the newer part of a book for both) is converted from that part, as it
    keeps the book's own styles: its files are put back together from their skeletons and
    fragments, its `kindle:pos`, `kindle:embed` and `kindle:flow` links made paths, its styles and
    SVG pictures taken from its flows and its fonts unpacked. Fragments are put in from the front
    of their file, so a big book is put together in one pass. An element a link points at gets an
    id named by its fragment and the offset into it (`kindle-12-5120`), so it's the same each time,
    and characters XML refuses go, even written as references, as a reader shows nothing of a page
    that holds one.
  - **An older MOBI book** is one long page of Mobipocket's HTML: an anchor (`filepos5120`) goes
    into the text at each byte a link or the contents point at, its page breaks divide it into
    chapters, and its own markup becomes the web's: a `recindex` picture an image, a paragraph's
    `height` and `width` its space above and indent. Such books are often written as XML, with
    `<a name="x"/>`, `<mbp:pagebreak/>` and `<br></br>`, which jsoup would read as a browser does,
    nesting everything after an unknown tag inside it, so that's made HTML first (`Xhtml.asHtml`).
    An element that wraps page breaks, as an unclosed `<font>` can wrap the whole book, is cut
    into copies of itself around them, and so is one holding more than 100,000 characters, so a
    chapter longer than that is split, as FB2's are.
  - The contents come from the book's NCX index, at most 16 levels deep, and its details and cover
    from its EXTH records; the library reads those from the headers without converting the book.
    A book they call fixed-layout, as Kindle comics are, becomes a fixed-layout EPUB without a
    cover page of kendai's, a KF8 book's pages keeping the size their `viewport` gives them, so the
    fixed-layout reader shows it as it was made.
    Version 4 of the library's database forgets the Kindle books it knew, so they're found again
    with their details. A book locked with DRM says so, as does a KFX book in Amazon's locked
    wrapper (`DRMION`) saved with a Kindle book's name.
- **A PDF** is converted only when asked, as a job, since its pages read best as they are; the EPUB
  has its text without its layout (`PdfConverter`). PDFium reads each page's text a line at a time,
  with where its letters are and how big they say they are; letters running up or down a page
  written across, as a chart's labels do, aren't the text. A page mostly written top to bottom, as
  Chinese and Japanese often are, has its columns turned a quarter to run across, so they're read
  as lines are, right to left, a tier at a time when the page is set in tiers (`laidOut`), and what
  runs across it, as its page numbers do, isn't the text. PdfiumAndroidKt doesn't take PDFium's lock for everything
  that reads text, so the converter holds it while it reads a page, and kendai gives the lock out in
  the order it's asked for (`FairPdfiumLock`): PdfiumAndroidKt's own lets the converter take it
  straight back, page after page, so the reader and the library would wait until it was done. A size
  is the one the PDF sets its font at, and InDesign and Distiller set theirs at a point and stretch
  the letters, so a line whose letters say they're smaller than 2 points is measured by how tall an
  "h", a capital or an "x" is drawn, and a measured size within a fifth of the text's counts as the
  text's.
  - **`PdfParagraphs`** joins lines into a paragraph while they're the text's size (the most common
    one), as close together as its lines usually are, and the one before ran on to the end; a
    paragraph carries on over a page or into the next column unless the next starts a new one (read
    aloud, it's split where its page ends). A page's columns are found from where its lines start
    and end, on pages of up to 500 lines. Words broken at the end of a line are made whole, and
    Chinese, Japanese and Thai lines join without spaces, their own stops ending sentences and a
    line starting in letters without capitals carrying one on, unless the one before ended a
    sentence: their stops end sentences, as Hindi's danda, Urdu's full stop and Arabic's question
    mark do, and a paragraph in such a script carries on over a page or column only if its
    sentence does, as its letters can't say a new one starts. Drop caps go back to the start of
    their paragraphs, with a space after one that's a word of its own, as "I" is, which a PDF
    doesn't say: when the text has the letter as a word, hasn't the word it would make with the
    paragraph's first, and has that first word elsewhere, as "was" but not "nother" for "A".
    Headings are told by their size, three levels
    deep, a heading within a few percent of a bigger one's size being at its level. Running heads
    and feet go: a page number in smaller print, wherever it is, and a line among a page's top or
    bottom two, no bigger than the text, that's a page number or comes back on three pages or more,
    if it's smaller or set apart from the text by its own height. Roman page numbers count only in
    lower case and written as numerals are ("xii", not "did"), so a section numbered "II" stays.
    Print under half the text's size goes too, as a chart's labels say little without their chart.
    A line drawn in pieces, as a table's row is, has PDFium say where each of its words is, and
    words further apart than 1.2 times their size are in cells of their own. Two or more such lines
    one under the other, no more than two lines' heights apart, are a table when their cells keep
    to columns (`tablesIn`): each in the column of the full rows' it's centred in, at most one a
    column, and every column's cells ending before the next column's start, which a paragraph's
    wide spaces don't do. The book has it as a table, a cell left empty where a row has nothing in
    its column, and read-aloud reads it a row at a time. A list, its markers in a column of their
    own as a word processor sets them (a bullet, a symbol font's that says nothing, a number or
    letter with its stop, or an outline's numbers, "1.1" then "1.2" or "1.2.1"), and a list of
    contents without leaders, aren't tables but text (`isListMarker`, `contentsAmong`): each item,
    and each line of contents, is a paragraph of its own. A list of contents is three lines or more
    of titles and page numbers, the numbers going up from 1, past the PDF's own pages too, as an
    article's in a journal, a volume's carrying on from the one before or a scan's of two pages
    to a sheet do, and the titles eight columns wide on average (`columnsIn`), a wide letter, as
    Chinese, Japanese and Korean are written in, taking two, as chapters' are and a price list's,
    a table of levels', which starts at 0, or a timetable's aren't; a first line may head its page
    numbers ("Page"), and it may be in parts, a heading or two between them.
  - **`PdfLayout`** starts chapters where the outline's top lines point, and the lines under them
    too when there are fewer than four, as when a book's title is at the top; without an outline, or
    with one that points at one place at most, at the biggest headings that come more than once. A
    chapter longer than 100,000 characters is split, as FB2's are. The contents are the outline,
    each line pointing at the heading it names on its page, or else at the page's first paragraph;
    without one, the headings. Where each page's text starts is marked as EPUB 3 and ARIA mark a
    printed book's page breaks (`pagebreak`, `doc-pagebreak`), with the page's number, which shows
    nothing: before its first paragraph, table or picture, or in the middle of a paragraph carried
    over from the page before, where the page's lines start (`PdfPart.Text.later`), a word broken
    over the pages marked at its start. `ChapterText` reads the marks back, so the PDF's
    highlights find their words on their page.
  - A page without text that shows something, as a drawing does, is a picture in the book, and the
    first page is the cover. The PDF's title and authors are the book's details, its authors those
    the library lists it under (`authorsIn`). A PDF without any text, as a scan is, stops at once,
    saying it has nothing to convert.
  - **A PDF locked with a password** has it asked for as its conversion starts (`Converting`, in
    the library): Convert to EPUB opens each PDF on the phone chosen through PDFium first
    (`PdfLocks`), and asks for the password of each locked one, a book at a time, in the reader's
    sheet, its words saying it's to convert the PDF and its button Convert (`PasswordFor`). Each
    password is tried before the next is asked for, and one that isn't it says so, as in the
    reader; Back leaves that PDF out, and a conversion left with no books doesn't start. Another
    conversion asked for meanwhile waits its turn, and conversions are asked about in the order
    they were asked for; while PDFs are being opened for it, once that's taken half a second, the
    library says how many of them are open, in a dialog with Cancel, unless a password's asked for
    (`Converting.opening`): Cancel leaves out the conversions whose PDFs are being opened, and
    those asked about before them go on (`stopOpening`). A conversion whose PDFs
    fail to open, as they shouldn't, goes, and what failed is reported, so those after it don't
    wait for it; a password whose trying fails is asked for again. `Converting` is kendai's
    (`AppContainer`), on the main thread, so a conversion asking for a password outlives the
    library's screen, and is asked about again when it's back. The job is handed the passwords by
    their books' paths, and `Jobs` keeps them in memory only (`JobPasswords`), never in its
    journal: each goes once its book is converted, and the rest as the job ends, unless it stopped,
    as only a stopped job offers Try again, which they're kept for until the job is forgotten.
  - **A job asks** for the password of a PDF it has none for, once the PDF is on the phone: a
    server's, which only its copy, fetched by the job, says is locked, or one in a job carried on
    after kendai was closed, which forgot the passwords given. The job waits, stepping aside so the
    next job in its lane runs meanwhile (see `Jobs`, below), its card and its notification saying
    it waits for the PDF's password (`Progress.locked`), the time it waits left
    out of the pace its time left is guessed from (`ProgressClock.waiting`), and the Jobs screen
    asks in the same sheet, with the same words; a password is tried on the copy before the job
    carries on with it, and is then kept as one given is. Back leaves the PDF unconverted, saying
    it's locked with a password, and the job goes on with the rest; a pause stops the asking, and
    the job asks again as it carries on, or is tried again, the sheet saying nothing of a password
    tried before. The password opens the PDF and its outline, as in the
    reader, and isn't logged.
  - **Figures and equations** are pictures in the book. Each page with text is drawn small, a cell
    to 3 points, or bigger on a page more than 600 cells across, as a poster's is, and ink that
    isn't its lines' letters, in groups of marks at most two cells apart, their boxes made one
    where they overlap until none do, and then at least 48 points across and down, is a figure
    (`figuresOn`), as a chart, a diagram or a photo is, its small parts, as a legend's swatches,
    with it: grown to take in its labels, the lines on and around it in smaller print than the
    page's text or shorter than half the figure is wide, which then aren't the text. Ink with more
    than labels in it, as a frame round a note, a ruled table (its rows a table, or three lines as
    long as half of it) or a tinted page has, isn't a figure, nor is a rule or an ornament, and a
    page written top to bottom isn't looked at. PDFium's turn is taken only to read the page and
    draw it; finding its lines' order and its figures is done after, so the reader isn't kept
    waiting. A figure goes before the first paragraph below it and beside it, and after a
    paragraph carried on from the page before. Lines of mathematics, a relation such as "=" or
    "≤", or a sign only mathematics has, such as "∑", among letters that are names more than words
    and with letters or numbers for it to be about (`isMathematics`), set in from both edges of
    the paragraph beside them, or ending in their number, are a displayed equation, its lines
    together, as a fraction's are; sums alone, as "HP +10" is, a scene break's "+ + +" and a line
    of code, as `x = x + 1;` is, aren't. It's a picture of them, described by their words, which
    read-aloud says. Figures are drawn 2.5 pixels to a point, 1,600 pixels wide and three times
    that tall at most (`figureScale`), as pages are drawn no taller, so a chart filling a page as
    long as a scroll is a picture a phone holds.
  - A table whose cells run over two lines, or with fewer than two rows full, comes out as pieces
    of text, as does mathematics within a paragraph, and a drop cap drawn as a picture is a
    picture of its own before its paragraph, which lacks the letter.
- **Markdown** becomes HTML through commonmark as GitHub writes it, with its tables, struck words,
  bare links, task lists and footnotes, and **HTML** is parsed by jsoup as the HTML standard says,
  as a browser with scripts turned off would (`DocumentConverter`). XHTML is too, once the elements
  it writes empty the XML way, as `<title/>`, are written as HTML's, their attributes' quoted
  values taken whole, so one can hold `/>`, and its CDATA as the words it holds, but in a style
  sheet or a script, where CSS's comments hide its marks (`Xhtml.asHtml`, as for Kindle books).
  The page is then written up as a book (`DocumentWriter`). The language is the root's `lang` or
  `xml:lang`, else the body's, where Word puts it: the first written as a language tag of at most
  the 35 characters BCP 47 asks readers to take, else unknown (`und`). One written with
  underscores, as Java writes `en_US`, is read with hyphens, as Readium read it before.
  - Front matter at the top of a Markdown document, YAML between `---` lines or TOML between `+++`
    lines, as Jekyll, Hugo and Obsidian write it, is left out, and a plain one-line `title` in it is
    the book's title (`PlainText.markdownOf`). It starts with a key, and each of its lines has to
    read as its language's: YAML's keys, list items, indented lines a value goes on on, comments
    and blank lines; TOML's keys, tables, comments and blank lines. Otherwise it's no front matter,
    and a document that starts with a rule keeps it, and what follows it.
  - Without a title of its own, a document's is an HTML page's `<title>`, else its first top heading
    that the book's contents have, not one inside another or in a template, cut at a word to about
    200 characters, else the file's name (`titleOf`). The library reads it the same way, from the
    whole file if it's 256 KB or less, so it's decoded as the book is and a saved page written on
    one line keeps its `<title>`; from a bigger one's first 256 KB, cut back to whole characters of
    UTF-8, and a Markdown document's to whole lines, ended in a line feed, a carriage return or
    both, as commonmark ends them. A bigger one's encoding is decided from those 256 KB, so one that
    only shows further on that it isn't UTF-8 can have its title read differently than in the book,
    which is rare enough to leave. Front matter still open where they end is read to its end, from
    the whole file, as the book reads it, so a `---` that never closes is a rule to both. Only the
    start of a document is made into a page for its title, as far as 20,000 of Markdown's nodes, a
    megabyte of HTML and 20,000 elements, so 264 KB of list items or a long link used again and
    again, which took 200 MB, can't take more than a few megabytes, and running out of memory
    reading any book's details gives the file's name, as a damaged book does. The link reference
    definitions further on, lines that start `[label]:`, as many as make 20,000 more nodes, come
    after that start, so a heading such as `# [Kendai][k]` with its `[k]:` at the end of the
    document still has the title it has in the book.
  - An HTML page is read in the encoding its byte order mark, `<meta>` tag or XML declaration says,
    if it's one of the WHATWG Encoding standard's labels, read as browsers read them: `gb2312` and
    `gbk` as GB18030, `euc-kr` as Windows-949, `shift_jis` as Windows-31J, `big5` as Big5-HKSCS,
    `iso-8859-9` as Windows-1254, `tis-620` as Windows-874, Latin-1 and ASCII as Windows-1252, and
    UTF-16 as UTF-8, as a page that says so in ASCII isn't UTF-16. Any other label, such as
    `utf-32` or `ibm037`, or the replacement encoding's, is passed over, and the bytes say. One
    that doesn't say, and Markdown, is read as UTF-8 if it is, or if nearly all of it is, by the
    guides' rule (`isMostlyUtf8`), so a stray byte shows as one replacement character rather than
    garbling every accent; else as Windows-1252, as older files written on Windows are.
  - A document is read whole, so how much there can be of it is bounded before each step that would
    take more memory than Android gives kendai, and one past a bound is too big to convert: a file
    of more than 16 MB, as much as kendai reads of any one file of a book; Markdown that could make
    more than 500,000 nodes, counted from its marks and its tables' cells before it's parsed, or a
    page twice as long as the longest file, as links given once and used again and again can make;
    and a page of more than 250,000 elements, counted as it's parsed, so a page that opens a dozen
    styles again in every paragraph stops early. A 16 MB page written as Word writes them, with
    177,000 elements, took 123 MB to read and write up on the JVM.
  - Only what can't run or fetch anything comes into the book. The page's body is copied element by
    element (`BodyCopy`), keeping only kendai's own lists of elements and their attributes
    (`Markup`): HTML's for text, lists, tables, figures and the like, SVG's shapes, text, paint and
    filters, and MathML's, with attributes named as XHTML spells them. Old elements take their new
    names: `<tt>` is `<code>`, `<strike>` is `<s>`, `<center>` is a `<div>` kendai's style centres,
    and `<xmp>`, `<listing>` and `<plaintext>` are `<pre>`, an `<xmp>` or `<plaintext>` showing the
    markup in it as it's written, as browsers do. Any other element, including one whose name has a
    namespace prefix, gives way to what's in it, leaving its id on an empty span for links to find,
    so a form's words, an object's fallback and what a page shows without scripts stay; scripts,
    styles, templates, frames, embeds, form fields, image maps, SVG's animations and foreign
    objects, and MathML's annotations go with what's in them, but a checkbox, as a task list has,
    shows as a box kendai's style draws with the page's colour, ticked if it's done, and says "Done"
    or "Not done" (`role="img"` and an `aria-label`), so every reader shows the same and read-aloud
    doesn't say "ballot box". A list item whose first shown thing is a box shows it in place of its
    bullet, as GitHub does, and a loose Markdown list's box is put in the paragraph after it, beside
    its words, rather than on a line of its own. A footnote's link back, as commonmark, GitHub,
    pandoc and kramdown mark one, shows ↑ for its ↩, which Android's fonts draw as an emoji even
    with U+FE0E after it, and keeps its `aria-label`. An author's own characters stay as they are.
    Comments go, and so does a `dir` but `ltr`, `rtl` or `auto`, or a `lang` that isn't a language
    tag. SVG and MathML, and HTML inside them, say their namespace, so XHTML draws them.
  - A link to the web or an email address stays one, though kendai doesn't follow it (see
    [Books stay offline](#books-stay-offline)). One to a place in the document, by its id, escaped
    or not, or through the document's own name, points at that place in its chapter, with the id
    %-escaped as UTF-8 where a URL needs it, as for `%`, `#` and letters past ASCII. Any other,
    and an anchor or a link to a place that isn't there, becomes a span, or a div if it holds
    blocks, with its id and what's in it: Readium takes a tap on any `<a>` for a link's, so it
    wouldn't turn the page. In a drawing, only a part that points at another part, as a gradient
    can, keeps its link, and a link becomes a group, or a `tspan` in the drawing's words. A link is
    read as a browser's URL parser reads it, without the spaces and control characters around it or
    the tabs and line breaks in it, so `javascript:` can't hide behind them. A known limit: a
    drawing's part that points at another drawing's, as an icon's `<use>` can at a `<symbol>` in a
    sprite elsewhere in the page, finds it only in the same chapter, and only if its id stayed.
  - A picture comes into the book only from the document's own folder or one in it, found by its
    real path, as a path could point anywhere on the device, and only if it's 16 MB or less, both
    when it's found and when the book is packed. It's read only then, so the pictures aren't all in
    memory at once, and one that can't come in is looked at only once. An SVG file comes in as the
    drawing it holds, parsed as a page is but with no more than 25,000 elements, copied through the
    same lists as a page's drawings, without pictures from files, with its own styles kept as a
    page's are, and written as XML a reader's parser reads, of 16 MB at most, whose sheets, as that
    parser reads them, fetch nothing. It's made once, as it's found, and kept until it's packed, up
    to 32 MB of drawings in all, each written no bigger than what's left of those, so one past them
    isn't made in full only to be left out. One that draws nothing, as one whose `<svg>` is only in
    a comment, or is bigger, or past those 32 MB, leaves its words. A `data:` picture stays if it's
    a PNG, JPEG, GIF, WebP or BMP, which only show themselves, but not an SVG one, which could fetch
    others. Any other, as one on the web or one that can't be found, leaves its words.
  - Kendai's own style colours links in the seal's colour, as on the light themes, where Readium
    colours links only while it overrides a book's colours, on dark pages and in e-ink. It's a touch
    darker, `#A43D29`, so it keeps 4.5:1 on Sepia's page (4.7:1) as well as Paper's (5.6:1), where
    the seal is 4.49:1.
  - The page's style sheets, apart from one for print alone, one in another language or one in a
    template, each go into a file of their own, which every chapter links after kendai's style sheet
    (`DocumentStyles`), so a page's own link colours still win. One for other media is kept for
    them, in `@media`. A linked style sheet stays unread. The `@charset` rules a sheet starts with
    go, which CSS drops anyway, as one at the start of a file of its own would have the WebView read
    the file, which is UTF-8, in the encoding it names. `@import` rules go, and each `url()` but one
    of those `data:` pictures or a place in the page becomes `none`, as a `data:` font does. A sheet
    or a style attribute that would still fetch something goes whole, read as CSS reads it, its
    escapes as `\75 rl(` is `url(` and its line breaks, so an escape before a CRLF can't hide one.
    Every `url(` in it is judged on its own, in a string or a comment too, where it could start a
    string that hides the next, and its target is read after CSS's own spaces only, not a vertical
    tab. An attribute's value, a style's or any of a drawing's, is read as XML will read it first,
    its tabs and line breaks as spaces, and what the book holds is what was checked. A sheet is read
    without the control characters XML refuses, as a drawing is written without them, so `u`,
    U+0001, `rl(` can't become `url(` once it's written. A drawing's sheet is its text and CDATA, as
    XML reads it, without its comments.
  - Each sheet being a file of its own, or a `<style>` of its own in a drawing, none can run into
    the next, so pieces that each pass can't make `url(` together, as `\75` at the end of one and
    `rl(` at the start of the next would, and an unclosed comment, string or block, or a `url(`
    in a name, as `#url(`, can't take in the sheets after it. Each sheet is checked on its own,
    and a drawing's again in the drawing as it's written.
  - Each pass of a regular expression over a sheet, a page, a chapter or a drawing, and over a
    Kindle book's or a PDF page's text, is one Matcher that finds each match after the last
    (`replaceIn`, `forEachIn`). Kotlin's `replace` with a function and `findAll` start a Matcher for
    each match, and on Android each start copies the whole text, as ART's matcher reads a copy of
    its own, so a pass over a big text with many matches took time in the square of its length: a
    page whose 8 MB sheet had 200,000 `url(#g)` was still getting ready after minutes, and kept a
    core busy after Back. As the matcher never reads the text through kendai, a pass over a
    document's sheet, page, chapter or drawing, or an older Kindle book's text, tells how far it's
    got between matches, every thousand of them or every 64K characters, and Cancel stops it there.
    The passes over a newer Kindle book's chapters don't, so Cancel stops it once they're done, as
    it's packed, and nor do those over a PDF page's text, so Cancel stops after the page. No
    pattern looks on past where what it looks for has to end, so a damaged book starting many tags,
    comments or links it never ends isn't read again from each start, which took time in the
    square of its length too: a tag is read only up to the next `<`, what's in an element only up
    to a tag of its own name (`inside`), a link in a sheet only up to the next bracket, and a newer
    Kindle book's body only if it ends, up to its last end tag (`findClosed`); a sheet converted
    for a MOBI loses its comments in one scan, one left open taking the rest, as CSS has it.
  - Each id is made one XHTML can have, on one element: an empty one goes, spaces become hyphens,
    and of ids alike the first keeps its name and the others are numbered after it, as `n-1`, each
    id's numbers carrying on where they got to, so thousands alike take no longer than thousands
    different. A link finds the first, as a browser's does, and a drawing's references to its own
    parts follow them, read so a run of `url(#` with no end can't take long.
  - The document is split into chapters at its top headings that come more than once, rather than
    those inside its layout, so the bars can name the chapter. The headings can be in plain
    wrappers, a `div`, `section`, `article`, `main` or `header`, as Word, Notion, pandoc, Quarto,
    Sphinx, Obsidian and Typora put around a document or each of its sections, and each chapter
    has copies of the wrappers it was split from, with their attributes, so their styles hold,
    until the copies come to about a megabyte, as a long attribute copied into hundreds of
    chapters would; the chapters after that keep what's in them, and the page's direction and
    language, without the wrappers. A heading with nothing shown before the next, as a title is,
    starts the chapter after it, and so does what shows nothing, as an anchor or the page's
    navigation does. Every chapter keeps the body's direction and language, else the root's
    direction, so a right-to-left page stays one, and its book turns its pages right to left.
  - A heading inside another isn't one. Its words are read once, and cut at a word to about 200
    characters for a title or a line of the contents. The headings to the third level make the
    contents, with the ids GitHub gives them, letters, marks and numbers of any script kept, cut to
    200 characters, so links written for GitHub land.
  - Reading a document tells how far it's got before it reads the file, once it has, and once it's
    decoded it, as commonmark reads Markdown, every 64K characters of paragraphs as it reads their
    words, and as it writes it as HTML, every thousand elements as jsoup parses the page, as it's
    copied and as its ids are made, every thousand steps as its headings, leaves and links are gone
    through, every ten thousand parts of each chapter as it's checked as XML, every 64K characters
    of a style sheet, a drawing, a chapter or the attributes being copied, and every megabyte as the
    book is packed, so a long one shows its progress, and Cancel stops it within a second or so:
    each report is a moment it can stop at. A 12 MB drawing of 20,000 paths, a page with a 9 MB
    style sheet, 12 MB of Markdown in paragraphs of a thousand characters, a page of 110,000 links
    to a place in it and one of 25,000 sections whose links lead nowhere each do at most about 100
    ms of work between reports on the JVM the first time, where the last three did up to 300 ms
    before their walks reported, and a cancelled conversion lets go of the converted books' lock as
    soon. A big sheet is read a character at a time, and looked through for what fetches with
    `indexOf`, as a regular expression that finds nothing in megabytes takes a while and can't tell
    how far it's got. The tests count the converting thread's own time, so a busy machine or the JVM
    collecting garbage doesn't fail them.
- **The page reader** shows a book of fixed pages, a PDF's or a comic's pictures, behind one
  interface (`PagedBook`): its pages counted from 0, each drawn to the size it's shown at, whole or
  only its part on the screen. A PDF scrolls down the screen in a lazy column of rows, one page or
  two side by side after the cover, fitted to the width or so a page fits whole; a comic, a PDF in
  e-ink, and every PDF while Settings › Reading defaults has PDFs turn pages, turns a spread at a
  time in a pager. Where pages go two by two, a page wider than it's tall, as a comic's double page
  is, has a spread or row of its own, the screen's width, and the pages after it pair up from the
  next (`Spreads`). Every page's shape is known as the book opens, a PDF's as it says them and a
  comic's from its pictures' headers, so the spreads don't depend on which pages have been drawn.
  Spreads laid out anew, as when two pages is turned on or off, leave a zoom as it is while the
  pages shown are the same, as a double page's alone are; when they change, though the first stays,
  as two pages become the first alone, the zoom starts afresh and the reader's told the pages shown,
  which the bookmark button goes by (`FollowSpreads`). Of two pages shown together, the reader is
  on the first, unless they were on the other as the pages were laid out anew, or a jump went to it
  (`reading`). Where pages turn one by one, a wide page
  can show a half at a time, as the page bar's Split double pages has it for every comic and PDF
  (`ReadingDefaults.splitWide`, in DataStore, as no book keeps it): each half is a spread of its
  own, read first the left one, or the right in a book read right to left, its page drawn twice as
  wide and cut to the half (`Half`). The halves are one page for places, bookmarks and the page
  count, so turning between them isn't a move; the voice and a search's find go to the half their
  words are on. Turning the phone comes back to a page's first half, as only the page is kept. Only
  a last page's second half is the end: its first counts the page half read, so a comic left there
  isn't read through and doesn't offer to start again, unless it opened there read through. A
  comic only turns pages, as on the comic board. Zooming (1 to 5 times, by pinching or a double tap)
  stretches the page's picture at once, and once the page has been still for 150 ms its part on the
  screen is drawn again at the size it's shown, so it's sharp. A whole page's picture is at most
  8,192 pixels on a side and about 8 megapixels, and is stretched to its size if the page is bigger,
  as a long receipt is; the zoom stops before the column passes the 60,000 pixels or so a Compose
  layout can be tall. Pictures of whole pages are kept in a 64 MB cache while the book is open.
  `PagePictures` draws them for the screen the way Coil loads pictures for the library: it's the
  UI's picture loader, handed over by the view model, so the screens reach the book's pages through
  it. Pages cast their shadows as gradients (`pageShadow`): Compose's `dropShadow` blurs a picture
  as big as the page for every size it's drawn at, and keeps them all until kendai goes to the
  background, so a page being zoomed would pile up hundreds of megabytes. A book closes away from
  the main thread, and finishes closing even if the reader that asked has gone, as it has when it's
  left while the book is opening. The place is a locator holding the page, the zoom and the spot on
  the page, so a PDF that scrolls opens where it was left, zoomed in on the same corner; a page
  that's turned is shown whole, so that's the place kept for it. The pages lie left to right
  whatever language the phone is in; only a book read right to left turns them the other way. The
  fit, two pages and right to left are kept for each book. Right to left starts as the comic's
  `ComicInfo.xml` says (`Manga` of `YesAndRightToLeft`), read as the library reads it
  (`comicInfoOf`).
- **A PDF's outline** is read through PDFium's core (`pdfiumandroid-core`), a line at a time,
  each line visited once and at most 16 deep, so a damaged outline whose lines lead back to each
  other can't hang the reader as the wrapper's own walk would.
- **A PDF's links** are read from each page as it's shown (`PageLinks`), where PDFium says they're
  drawn, and kept for the last 64 pages; PDFium only reads a page's text when something asks for
  it, so reading its links alone is quick. Each link lies over the page as an invisible area that
  zooms with it, in pages and scrolling, so a tap there is the link's and doesn't turn the page or
  bring the bars, and TalkBack names it: "Link to page 12", or for a link out of the PDF, the site
  it goes to. A link to a page is a jump, which Back undoes; a link out of the PDF goes nowhere, as
  in a book, as kendai never goes online. PDFium says only which page a link goes to, so PDFBox reads
  where on it, as the link's tapped (`PdfLinkSpots`): the link is found by its place among its
  page's links, which PDFBox lists in the order PDFium does, and its place, written on it, in its
  action, or named in the PDF's names, says how far down the page it is and how far across, as the
  page is drawn, turned as it says. The pages go there as they go to a search's find, a third of the
  way down the screen, and across to it, on a zoomed page or to its half of a wide one split in two;
  a place that doesn't say how far across is at the page's start, its left, or its right in a book
  read right to left. They go to the page's top if the place says only the page, or PDFBox hasn't
  said within a second: it's read apart from the jump, as PDFBox can't be stopped, one link at a
  time, and a place read later is let go. A link tapped while another waits is let be, as it's most
  often the same one tapped again. PDFBox reads every object the PDF's catalog leads to as it opens
  it, which takes a while for a big PDF, so it opens the PDF in the background as soon as a page
  with links to other pages is shown (`readyLinks`), one opening at a time, and keeps it open for
  the next until five minutes pass without one shown or followed, or kendai goes into the
  background (`releaseLinks`). A PDF over 32 MB isn't opened ahead, as PDFBox reads all of it, and
  copies its streams, each time it opens it: it's opened as a link's first followed, which goes to
  its page's top if that takes over a second, and the links after it land. The streams PDFBox
  reads are kept in a file rather than in memory, in `cache/pdf-links`, in a folder for each run of
  kendai, so what a run stopped as it read left is deleted as the next starts. A PDF locked with a
  password stays open with the book instead, as the password, in memory only, is let go once it's
  open. Whatever stops PDFBox as it opens the PDF, the PDF's file
  and the file of streams are let go, which PDFBox does itself only for an `IOException`. The PDF's
  names for places are looked up by kendai itself, as PDFBox follows a tree of them
  that loops back on itself until the stack runs out: each of its nodes is walked once, and none 32
  or more below the top. Whatever else stops PDFBox, as a tree of pages that loops, or a PDF too big
  for the memory, the PDF is let go, and its links go to their pages' tops.
- **A PDF locked with a password** asks for it as it opens, in a sheet over its desk
  (`PasswordSheet`), and says so if the one typed isn't it. That goes as the next is tried, and
  comes back if it's wrong too, so TalkBack says it again. While the password is hidden,
  accessibility services get a dot for each letter, as from Android's own password fields, and only
  the eye shows them the password; the keyboard is asked for a password's keys, so it doesn't learn
  the password or correct it. The password goes from the field straight to PDFium to open the PDF,
  and with it the outline, which is read from a second opening of the file; it isn't kept anywhere,
  not in the reader's state, its saved state or the database, nor logged, and the field isn't saved
  either, so it's empty again whenever the screen is made anew, as when the phone turns or Android
  stops kendai. Once the PDF is open nothing needs the password again: its pages, text, thumbnails,
  search and read-aloud all come from the document PDFium has open, so reopening the PDF asks again.
  Converting a locked PDF asks for its password too, before its job starts (see A PDF, above).
- **Why kendai's own page reader:** Readium's PDF and image navigators are fragments, which the
  single Compose activity can't host cleanly (see below); the PDF one shows no spreads and can't
  keep the zoom and the spot on the page, and its PDFium adapter comes from JitPack. Drawing pages
  needs little more than a Compose list or pager, so kendai does it itself (decided 2026-12-06).
- **Fixed-layout EPUBs**, as picture books and comics made as EPUBs are, say so in their details
  (`rendition:layout` of `pre-paginated`), and Readium's fixed-layout Compose navigator shows them
  (`FixedReading.kt`): each page whole, as it was made, on the theme's desk, one at a time or two
  side by side. Two show in landscape unless that's turned off for the book, and pages turn right
  to left as the book says unless that's changed; both are kept for the book, as a comic's are, and
  the book opens laid out for the way the screen is turned, so it isn't laid out twice. A
  book that mixes reflowed and fixed pages says it's reflowed, and the reflowed reader shows it.
  The pages keep their own fonts and colours, so there's no Appearance sheet and no Night button:
  the theme reaches the desk and the bars, and a sentence read aloud is marked as on a light page.
  The place is the page shown, the first of two; the footer counts it as read, and the last page
  as the whole book, which Readium's progression never reaches. The slider's knob sits in the
  middle of the page, as a comic's does, so letting it go where it is stays on that page. Readium
  is worked around six times:
  - It centres the pages in all the room it has, whatever room it's asked to keep clear, so the
    room for the footer, the read-aloud bar and the camera is left out of its view instead.
  - Its page for two pages side by side (`fixed-double-index.html`) sets the box around each page
    white, and a comment its style can't hold leaves the box as wide as half the screen, so the
    white filled the screen around the pages. Kendai's own copy of that page, in
    `assets/readium/navigator/web/internals/generated`, takes the place of Readium's with the box
    see-through. It's compared with Readium's own whenever Readium is updated.
  - Changed between one page and two, or turned the other way, it leaves the pages it already
    shows where they were, so they're shown afresh when either changes. It also keeps to the left
    of two pages, the later one when they turn right to left, so it's taken back to the page that
    was shown.
  - A link on either of two pages side by side comes as the address the page it points to is
    served at, which is turned back into the page (`pageServedAt`).
  - It keeps a page alone where two show, as a cover on the right often is, on its own side of the
    spine, an empty page beside it, though it shows a page the book puts in the centre alone in the
    middle. So the book's reading order is handed to it with each page that's alone, as kendai pairs
    them for the way the book turns as it opens, put in the centre (`centringAlone`), and it's shown
    in the middle, as a comic's page alone is. The pairs stay as they were, as a page alone ends the
    pair before it either way; a book turned the other way while it's open keeps those pages in the
    centre until it opens again.
  - Its pager follows a finger across, which an e-ink screen can't show smoothly, so in e-ink a
    swipe turns the page at once, as a comic's does: once a finger alone has gone further than the
    touch slop, its touch is kendai's, so the page under it lets go, and if it went mostly across,
    40 dp or more, the page turns as the finger lifts (`swipesTurnAtOnce`). A drag mostly up or
    down, or a nudge, turns nothing, and is kendai's all the same, so the pager doesn't slide by
    however far a finger drifts across.
    A page zoomed in pans as before while it can go the way the finger heads, across or up and down,
    as its web view says (`pagePans`), and a finger held first is choosing words.
- **Archives:** what a comic's file really is comes from its first bytes, since a CBR is often a
  ZIP. A ZIP's pictures are read in any order. A ZIP Java can't read goes through libarchive too:
  names that aren't UTF-8 or that Android refuses, and pictures packed in ways Java can't unpack,
  such as BZip2, which Android 13 and older only find out about when reading them. RAR (4 and 5), 7z
  and tar go through libarchive, which reads front to back: the archive stays open where it got to,
  the pictures within 8 of the one asked for are kept on the way past in `cache/pages/<run>-<n>`,
  and only going back to one that isn't kept starts again from the beginning, so a solid archive
  isn't unpacked for every page. In an archive whose pictures aren't stored in their pages' order,
  as when they're numbered without zeros in front (page1, page10, page100, page11…), the pages near
  one can be anywhere, so every picture on the way past is kept, until they take 100 MB, when those
  farthest from the one asked for go first: a smaller comic is read through once however its pages
  are turned, and a bigger one from its start again only for a page that's gone. Convert to CBZ and
  Clean up read the pages the same way, in order, so they may read a bigger one through two or three
  times, more if its pages are stored back to front. A picture on the way that can't be kept, too
  big or damaged, is left until it's asked for, so it doesn't stop the one that was. Each picture's
  shape is read from its header as the comic opens (`Pictures.shapeOf`, which reads no further):
  straight from a ZIP's entries, and from each picture libarchive passes as it lists an archive; a
  picture too damaged for libarchive to go on past has the archive listed again without them. One
  whose shape can't be read is taken to be 2 wide to 3 tall, a page's usual shape. Opening lists the
  archive first, saying how far it's got by where libarchive's reads of the file have got to
  (`ArchiveEntries.position`), from the second entry on, as a 7z's list of its entries is at its
  end, and the reader shows it as a book getting ready does; leaving the reader stops the listing.
  The comic holds its file open while it's open, and libarchive opens it again through that
  (`/proc/self/fd`), so a copy fetched from a server that Android clears from the cache meanwhile
  still reads; by its name only should that fail. Each comic's folder goes when it closes, and what
  a run that was stopped left goes when kendai next starts. Commons Compress was the first plan; it
  can't read RAR, and libarchive reads every format with one reader.
- **Native code** (PDFium and libarchive) is only reached for a file whose first bytes say it's a
  PDF or an archive, which also keeps it away from the unit tests' stand-in files. libarchive can't
  be handed an exception through its callbacks, so a read that fails any way, not only as I/O, is
  its own failure (`Libarchive.Feed`); PDFium is handed no callbacks at all, only a file on the
  device or a PDF read whole (`PdfInput`), as it isn't made for a read that fails. libarchive's
  latest release compiles against Android 17's second minor release (37.2); the app still targets 37
  and runs from 30.
- **Text guides** (`Guides`) are read through once, 64 KB at a time, into where each line starts
  (`scanLines`): lines end at LF, CR or CR LF, and one longer than 4 KB is split: after its last
  space or tab, if that's in its last 256 bytes, so its words stay whole, and otherwise between
  letters if it can be, and three bytes on whatever the bytes are; each piece after the first is
  marked as going on from the one before (`GuideIndex.continues`), so read-aloud reads on across
  them as one line. A guide is UTF-8 if it starts with UTF-8's byte-order mark, or if its letters
  read as UTF-8 outnumber the bytes that can't be four to one (`isMostlyUtf8`), as in a guide in
  UTF-8 that a Windows-1252 letter or two got into, which show as "�"; it's Windows-1252 otherwise,
  as older guides are, or DOS's code page 437, as the oldest are, if it has what only DOS's writes
  and where its bytes go beyond ASCII reads better that way, as Convert to UTF-8 judges it too
  (`readsAsDos`): its lines and boxes, three or more of their bytes in a row (`drawsBoxes`), which
  Windows-1252 reads as accented letters, "ÍÍÍ" for "═══"; a byte Windows-1252 has no letter for, as
  DOS's ü, É and ¥ are, which it reads as control characters, as Android does, shown as nothing; or
  one of DOS's í, ó, ú and ñ between two of ASCII's letters, which it reads as a sign, "Espa¤ol" for
  "Español", but not its á, which is Windows-1252's no-break space, as a guide pasted from a web
  page has between words. A guide's signs alone, as © and £, which code page 437 reads as letters,
  "⌐" and "ú", don't make it DOS's, nor do leaders of middle dots or arrows of » and «, which it
  reads as a box's edges and corners. Bytes are counted as Android's decoder reads them
  (`Utf8Count`): a letter spelled the long way, half of a UTF-16 pair, or one past Unicode's last,
  shows a "�" for each of
  its bytes, and each counts as a byte that can't be UTF-8. Nul bytes near the start say it isn't
  text. A guide in UTF-16 or Shift-JIS is read from a copy in UTF-8 instead (`copiedFrom`), so the
  scanner, the reader, search and sections only ever read encodings that keep ASCII's bytes as
  they are: UTF-16 as its byte-order mark says, or else, if it has zero bytes, in the byte order
  that reads its first 8 KB without a mistake or a nul, as a file that isn't text has: the one that
  reads a line break, which the other reads as a letter no guide has, or else, as when its first
  line is longer, the one in which its zero bytes are its letters' high bytes, as ASCII's letters
  have, if three in four of them at least are on that side and a quarter of its letters have one;
  control characters, as ANSI art's escapes, are let be (`utf16Of`); Shift-JIS where it reads best
  of the encodings Convert to UTF-8 ranks (`rankedEncodings`, see Clean up), which takes a letter
  Shift-JIS writes in two bytes, as Japanese has, not only its half-width kana, a byte each, which
  Windows-1252's leaders of middle dots and arrows of » and « read as in it. Convert to UTF-8's
  `TextRecoder` writes the copy into `cache/guides` when the guide is first opened, in the first
  half of the time it's read through for, and written to the disk before it's renamed, so a phone
  reset then can't leave part of one; the copy says it was last changed when the guide was before it
  was copied, so it's used while that's still so, but not if the guide's size or date changed as it
  was copied, as a download still under way changes them, so it's copied again the next time; it's
  deleted with its index, or, without one, as when its guide was left as it was read through, as the
  next guide's index is kept. The guide itself is never changed, and one there's no room to copy
  says so. Tabs become spaces to the next of every eighth column, and control characters go. The
  index (`GuideIndex`) also holds the guide's working width, the width its widest lines reach but
  for a stray few (the third widest line's, or in a long guide the width one line in five hundred
  reaches), counted in columns as its encoding reads its letters, a wide letter, as Chinese,
  Japanese and Korean are written, taking two, as Unicode's East Asian Width table says (Wide and
  Fullwidth, `isWide`), and a mark that combines with the letter before it, as kana's voiced sound
  marks, which the table calls wide, or a format character, as a joiner is, none, as wcwidth counts
  them, but for the soft hyphen, which it counts as one (`columnsOf`), tabs counted so too, between
  20 and 100 columns; and its sections and headings. It's kept in `cache/guides`, by fingerprint,
  for the twenty guides read last, and used while the file's size and modified time are the same,
  which are read first; one that's damaged, doesn't fit the file, or was made by a kendai that read
  guides otherwise, as before long lines were split between words, or before wide letters took two
  columns and encodings were told as they are now, is deleted and made again, and no count in it is
  believed past the bytes left to hold what it counts, nor a line in it longer than lines are split
  at, so a forged one can't make a guide one line that takes all the memory. An index that can't be
  kept, as when there's no room left, doesn't stop the guide opening; it's read through again the
  next time, and only the kind of failure is logged, not the guide's name. A known limit: a guide
  changed without changing its size or modified time, as by a tool that puts the time back, keeps
  its old index, so its lines start in the wrong places until it's changed again or the index is let
  go.
- **Reading a guide through** happens the first time it's opened, and takes a moment if it's long:
  the reader shows the guide's title and the way back, after a moment says it's opening, and once
  the reading through says how far it's got, says that, and that it's only this once, if its index
  can be kept, as far as can be told before (`canKeep`: there's a folder for it, and the last index
  read through was kept, as one isn't once there's no room left); a guide whose index is kept just
  opens. Leaving stops it, and keeps nothing: it checks it's still wanted each time it says how far
  it's got, every 4,096 lines or megabyte of the guide, whichever comes first, so a guide of long
  lines stops as soon. Only making the `Guide` once it's read carries on regardless, so what it
  opens is closed. Each guide is read on its own; only keeping an index, and dropping the oldest,
  takes turns. Its lines are read as bytes, and made into text only where they could be a heading or
  a contents line. The index takes 4 bytes a line, so a guide can have a line for every 64 bytes of
  the memory kendai can have (`linesFor`): that keeps the index to a sixteenth of it, about two
  sixteenths for the moment it grows, over 4 million lines in 256 MB, where a long guide has a few
  hundred thousand. A guide with more lines, or of 2 GB or more, says it's too big, and that a guide
  has to be under 2 GB, with no more lines than the device's memory allows.
- **The guide reader** (`ui/reader/guide`) reads its lines from the file as they come onto the
  screen, 256 at a time, keeping the last few megabytes of such blocks, counted in letters, so a
  block of long lines takes the room of many short ones (`GuideLines`): of a long guide, only where
  each line starts is ever all in memory. There's always room for three blocks as long as the
  longest of the three read or shown last, so the block read ahead never lets go of the one on the
  screen, nor does a block too long for the room let go of itself, as in a guide with no line
  breaks, split every 4 KB, or one of lines of tabs; once the reader has read on past such blocks,
  the room is the few megabytes again. A bookmark is marked at once, so it's kept even if the guide
  is left straight after, and its words follow, read again if the lines have been let go. The lines
  are a lazy list, keyed by number, in IBM Plex Mono sized in pixels so the working width fills the
  screen whatever the phone's font size, up to 15 sp, as large as the design's tablet board sets it;
  a longer line wraps. Plex Mono has no wide letters, and the phone's font draws them narrower than
  two of its columns, so each is drawn wider, to fill its two, by as much as a Han letter is drawn
  narrower at the guide's size (`wideScale`), so text after them lines up. They're stretched rather
  than spaced, as Android trims a run's letter spacing at its ends, by how much depending on its
  version. It's sized again as the window changes, as in split screen. Every row of text
  is as tall as the others, so a screen turned with a tap at the side or a key brings the first row
  that isn't all on the screen to the top, and one turned back the top row to the foot
  (`GuideScroll`). The line the screen is on, as the bar names it and a bookmark marks it, is the
  first with half a row of it or more on the screen, so a sliver of the one over it doesn't count.
  While the list stays where it was put, the place is the one it was put at, so pixels rounding
  don't drift it as the window keeps changing size, as while split screen's divider is dragged. In
  e-ink the list doesn't scroll: taps, swipes and keys turn a screen at once.
- **Zooming a guide** (`GuideZoom`): a pinch zooms in from the size that fits the width up to 20 sp,
  and the size is kept with the guide's place. Zoomed in, the lines don't wrap, and the guide pans
  sideways as one block. That's because a guide's maps and tables are drawn in symbols over many
  lines: wrapping them breaks them apart, and panning each line on its own puts them out of line,
  where a block keeps them as drawn, as a zoomed picture of the page would. Taps at the sides still
  turn a screen, the middle still shows the bar and codes are still links. In e-ink a swipe pans
  most of a screen at once, as sliding would smear. A pinch zooms by however much its fingers have
  spread since it started, however slowly, and only once it's over does a size within 1% of the one
  that fits fit again; a pinch that doesn't change the size leaves the place as the screen has it.
  How far across the guide is panned is kept with its place, in columns, so it's the same at any
  size, and the guide opens panned as it was left: it's panned there each time it's set, until the
  reader pans or zooms, so a first layout before the window's edges are known doesn't cut it short,
  and the place says no more than the guide pans, as the window widens too. As the phone turns, it's
  how far across it's going that's kept, so turned to a wider window, which pans less far, and back
  again, it's as far across as it was. The guide, and its panning, are set left to right whatever
  the app's language, so its tables keep their columns in a right-to-left one; a line in a
  right-to-left script still runs that way (`TextDirection.ContentOrLtr`), each line on its own, so
  one that starts with a Hebrew or Arabic letter runs right to left in a guide that's otherwise left
  to right, and is set against the guide's right edge, where its columns end, as the first of its
  letters that has a direction says, as Android finds it (`startsRightToLeft`): its box is as wide
  as the columns, where the others' are as wide as their words. A line that holds box drawing, or
  two or more "|", as a table's rows do, or that's mostly ASCII's rules, three or more of "=-~*#_"
  in a row making up three quarters of what isn't space, as a rule with a title in it is, runs left
  to right from the guide's left whatever its letters, as the table's borders do (`drawsLines`); a
  heading between short rules, as "*** End ***", and words with a "|" among them run as their
  letters do. The
  bars and sheets follow the app, but what they quote from the guide runs as the guide
  does: a find's lines as on the page, and sections' titles and bookmarks' words as their letters
  run (`TextDirection.Content`). A bookmark's words run so in every reader: as the first of their
  letters that has a direction says, which suits a book in a language other than the app's, as most
  are. A known limit: a Hebrew or Arabic book whose bookmarked page starts with a word in Latin
  letters has the bookmark's words run left to right.
- **A guide's sections** (`SectionFinder`) come from the codes in its contents, as "[WLK03]",
  where each code heads its section further on, as long as at least half of the codes' titles
  there agree with the contents' (one has the other's words, or there's no title), so a log or
  notes with codes in brackets aren't taken for sections; or else from a contents of titles found
  again further on, as headings (in capitals, or with a rule over or under them) if they can be,
  and as short lines if not; or else from headings underlined with "=", the ones underlined with
  "-" within them, but for titles said more than once, as a table's are; or there are none, and
  the Sections sheet says so. A guide has a thousand sections at most, found among at most 2,000
  codes, each in eight places, and 5,000 headings, so a guide of nothing else can't fill the
  memory; only a line's first code can be alone at its start, and only its last at its end, so a
  line full of codes takes no longer to read than another. A section's code written in the text,
  as "see [ITM01]", is a link to it.
- **A guide read as a book** (`BookOpener.openAsBook`), when Read as a book in the library's
  actions asks, never on its own, as for a story or other prose in a .txt file, is converted as a
  Markdown document is, into an EPUB kept with the converted books (`ConvertedBooks.bookOf`), and
  read by the EPUB reader, its paragraphs flowing to fit the screen. Its words are read as the
  guide reader reads them: from the guide itself, in the encoding it finds, or from the guide's
  copy in UTF-8, made first if there's none yet, by the guide reader's own `Guides`, which the
  opener holds, so a guide's index and copy are kept by one at a time. The book kept opens without
  the guide being read at all (`ConvertedBooks.keptBookOf`); one too big to read as a book, over
  16 MB, as a document is, or twice that in UTF-16, whose copy is half as long, says so before
  it's read through; and the guide's first read through takes the first third of the progress
  shown, the conversion the rest. The book takes its title as a Markdown document does, from its
  first heading, or else the guide's name. Where it's left is
  kept apart from the guide reader's place; see Where you left off.
- **Books locked with DRM** don't open: Readium reads them only as far as their contents, and the
  reader says the book is locked.
- **Licences:** Readium is BSD, PDFium BSD and Apache, PdfiumAndroidKt Apache, libarchive BSD and its
  Android binding Apache (with Apache and BSD compression libraries), commonmark BSD (with
  autolink-java, MIT) and jsoup MIT.
  All fit kendai's MIT licence, and kendai's copy of Readium's page for two fixed-layout pages
  keeps Readium's BSD licence, in `licenses/`. Readium's Nimbus fonts, GPL stand-ins for Times and
  Helvetica, are left out of the app by `ignoreAssetsPattern`: nothing of Readium's loads them, so
  a fixed-layout book's text in either shows in Android's own fonts if the book doesn't bring them.
  So are what kendai doesn't use: the older reader's comic player, OpenDyslexic and the scripts'
  source maps. Settings
  › Licences lists everything that ships, down to what the native libraries and Readium's scripts
  bundle (LZ4, Little CMS, Protocol Buffers and a few JavaScript helpers), with the notice a
  licence asks to be shown, as Apache PDFBox's does.
- **While a book opens,** the reader shows its title, as the library has it, and Back at once
  (`OpeningBook`), over the page being made ready, until Readium has the page on the screen, as its
  controller says. The title stays the library's once the book is open, rather than the one the book
  gives itself, in the page reader too, and on the screen that says why a book can't be opened,
  whose words name its file. The page underneath is hidden from screen readers until then, as well
  as from taps. If it's still opening after 300 ms, it says it's getting ready, which a screen
  reader says politely, with a line as far as converting it has got, to a hundredth, or a tenth in
  e-ink mode so the screen redraws less, while it's being converted. Back stops the conversion.
  Readium's reader says nothing of a page it can't load, so the start of the page the book opens at
  is read first: a book saved at a page that's missing or can't be read opens at the nearest page
  after it that can, or else before it, and one none of whose pages can be read says it's damaged.
  Its saved place isn't saved over until the reader moves from the start of the page standing in for
  it, so a page that fails once, as a huge one can on a phone short of memory, doesn't lose it for
  good. One whose page fails further in as Readium loads it, as its files tell (`BookFiles`), does
  too, if that's before Readium has said where it is. A garbled chapter can still leave Readium
  silent, as when the WebView shows an XML error page in place of running Readium's scripts, so if
  Readium hasn't the page on the screen after making it for 30 s while the reader is on the screen,
  the reader says it's taking longer than it should and the book may be damaged, with Back, and goes
  on waiting: if the page comes, it shows as usual. The reader's view model keeps the wait, counted
  a second at a time while the screen is started (`LifecycleStartEffect`), so turning the phone
  doesn't start it again and time in the background doesn't count. A big page can take ten seconds
  to lay out on a slow phone, so that's no sooner. If the WebView's renderer dies, kendai goes with
  it: Readium doesn't handle that. A converted book kept from before opens in Readium in tens of
  milliseconds, and its positions take tens more, counted off the main thread, as they read every
  chapter's size; the contents look each line's chapter up rather than searching the reading order,
  as a document's hundreds of chapters made that slow. The rest is the WebView starting and Readium
  laying out the chapter.
- **Why Readium's Compose navigator:** kendai has one activity and is built in Compose. Readium's
  older navigators are fragments, which a single Compose activity can only host by working around
  fragments being restored before the book is open again. The Compose navigators are experimental
  (they lack key events and resource errors, among others), so kendai pins Readium's version,
  handles page-turn keys itself and learns of a page that can't be loaded from the book's files
  (`BookFiles`), which tell each one they don't have or can't read while the book is open. They
  also never destroy their WebViews, which can go on loading a page after the reader has gone, so
  the book's files answer with an error once it's closed, where a closed ZIP would crash kendai. If
  the Compose navigators let kendai down, the fragment navigators can be hosted after all.
- **Chapters as Readium needs them:** each chapter is changed a little as it's served to Readium, in
  one pass (`asServed`). A chapter is a file the book's manifest says is HTML, as Readium's reader
  tells which files to write into, or, if the manifest doesn't say what it is, one whose name does,
  so the changes wrap the container the publication is built with (`onCreatePublication`), where the
  manifest is at hand. Its files' types are gathered from it once, as Readium's reader gathers its
  own, and looked up by each file's address: Readium asks for every chapter as it counts the pages,
  and again as it shows, searches and reads them aloud, and looking each one up in the manifest took
  3.6 s for 2,000 chapters. Each byte is read as a letter of Latin-1 and written back the same, so a
  chapter in UTF-8, or any encoding that writes its tags in ASCII, keeps every other byte.
- **Chapters without a head:** Readium 3.4.0 writes its look into a chapter's head as it serves
  it, and gives up on a chapter without one, so its page stays blank and never says where it is. A
  chapter needs a head to be valid, but browsers show one without, so such books are about.
  Readium looks for exactly `</head>`, in any case, so a chapter without one, as one with
  `<head/>`, `</head >` or, in HTML, a head never closed, is given an empty head just after its
  html tag, which changes nothing it shows (`withHead`); a header isn't a head. Readium also needs
  the html and body tags, for its settings and the text's direction, so a chapter without an html
  tag stays as it is, as a head at its start would come before an XML declaration and spoil it, and
  still doesn't show, and the reader says after 30 s that the book may be damaged.
- **Links on dark pages and in e-ink:** overriding a book's colours, Readium 3.4.0 gives links the
  text's colour and links already followed the page's, so they vanish; and a link counts as
  followed once Readium has the chapter it goes to ready. Each chapter's body is given the link
  colour for both as it's served (`withLinkColours`), which only counts while Readium overrides
  the colours. A style sheet would say it more plainly, but Readium leaves its own look
  off books whose chapters have style sheets.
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
  and the book, and a few words of text either side); for text guides, the line at the top of the
  screen and how far down it the screen starts, in rows, the size it's zoomed to, if it is, and how
  far across it's panned, in columns (`GuidePlace`), kept as a locator of its own, so it's saved,
  synced and bookmarked as the others are. A guide that's got shorter since opens at its last line.
  A PDF's or comic's place in the page reader is the page at the top of the screen, or a spread's
  first, with the zoom and the spot on it (`PagePlace`); how far through the book it says counts
  the book read through once its last page shows, as the other readers count their last screen
  (`readThrough`).
  Each place records when it was made and on which device.
- **A guide read as a book** keeps its places, its bookmarks and highlights, and its choice of
  pages or scrolling under a key of its own (`asBookKeyOf`), so Readium's places in the book made
  from it never mix with the guide reader's lines: a hash of the guide's fingerprint, as long as
  one, so it's the same on every device and sync carries it as a book's. The library's progress, by
  the guide's fingerprint, follows the guide reader alone. Export highlights and notes, Clear
  reading data and Convert to UTF-8 take what reading it as a book left with the guide
  (`readingKeysOf`).
- **Saving:** the reader's ViewModel writes the place to Room a moment after each change, when
  kendai goes into the background, and when the book is left, in the app's scope so it finishes
  even then. Room's write-ahead log makes each write survive the process ending. While the book is
  read aloud, each sentence is the place too, as the page doesn't follow the voice while kendai is
  out of sight; its locator holds the sentence's text, so the book opens on its page. A PDF's place
  is the sentence's page, unless it's on that page already.
- **Pages or scrolling** is kept for each book in Room beside its place, and so are a fixed-layout
  book's two pages and right to left; the look (theme, font, size, spacing, margins, justifying) is
  one for every book, in DataStore, set in the reader's Appearance sheet or in Settings › Reading
  defaults, which share its controls (`ThemeTiles`, `SpacingChoice`, `MarginsChoice`, `Justify`) and
  what they do (`LookChoices`); Settings lays them out as its board does, the font a menu beside the
  size. Such a choice is saved in the app's scope, one save at a time and each with the latest
  choice (`LatestSave`), so two made in quick succession can't be saved out of order. A book without
  a choice of its own starts as Settings › Reading defaults has its kind (`ReadingDefaults`, in
  DataStore): books turn pages and PDFs scroll unless that's changed there, and guides keep the
  screen on. A guide always scrolls, a screen at a time in e-ink, so it has no choice of pages or
  scrolling. A PDF's is its own too, set by a toggle in its page bar beside fit to width and two
  pages, as no appearance sheet of its own holds its choices; in e-ink every page turns, so the
  toggle goes. The page bar's choices are made and saved beside the page reader's view model
  (`PageChoices`), as the look's are beside the book reader's. A tap at each side of the page does
  what Settings › Reading defaults says, in every reader (`TapSides`): each side turns the page its
  way, as the board has it, the other way, both go on, for one hand, or neither turns, and a tap
  anywhere shows the bars; a book read right to left swaps the sides. Readium's books take taps
  through kendai's own listener for it (`SideTaps`), which keeps Readium's least of 80 dp for a
  side; the e-ink tap zones show the sides as they are. Settings › Reading defaults also chooses the
  voice books in the device's language are read aloud in, with read-aloud's own picker
  (`VoiceChooser`), and keeps it as read-aloud keeps a voice chosen as a book is read, one for each
  language; it opens the device's voices while the page is open, to name the voice as the picker
  numbers it, and closes them after. Its sheet opens at once, saying the voices are being looked
  for till they're found, as a slow speech engine can take seconds; and they're looked for again
  each time the page comes back, as voices, or a speech engine where there was none, can have been
  installed in Android's settings meanwhile (`checkVoices`).
- **Bookmarks** are kept in Room by the book's fingerprint (`Marks`), each with an id of its own
  for sync to go by, the locator, how far through the book it is (to list them in reading order),
  the first words on its page (read off the page Readium shows; a fixed-layout book's from its
  page's text, read from the book, as the page can't be asked (`Bookmarking.describePage`); or a
  PDF's from PDFium's text of its page; a comic's pages, and a fixed-layout page that's a picture,
  have none) and a name if the reader gives it one. How far through is placed finer than
  Readium's page, which a big font can make two screens (`Pages.progressionOf`). The ribbon marks
  the page at once, and the words follow when they've been read, a fixed-layout page's off the
  main thread and in the reader's scope, so the screen turning doesn't lose them (`withTextAt`);
  the changes are made in the app's scope, one at a time
  and in order (`Bookmarking`), and a place is only marked once, so a quick second tap can't mark
  it twice. A page is bookmarked if a bookmark falls between where the screen starts and where
  the next one would (`onScreen`; Readium counts a right-to-left chapter's screens backwards), or
  on either of two pages side by side: Readium only says the first, so kendai pairs a
  fixed-layout book's pages as Readium does (`spreadsOf`). The screen starts where Readium's
  location says, and is as long as its viewport says: in a right-to-left book the viewport can
  stay where a page turned back passed through. A bookmark a pixel or so off where a screen
  starts, as pixels round, is on that screen.
- **Back after a jump:** the reader keeps the jumps Back can undo (`Jumps`): to a line of the
  contents, a bookmark, a link in the book or along the page bar, and a search result. "Back to page
  N" at the foot of the page, and the system Back, go to where the latest started. Reading on more
  than five pages from where it landed forgets them all, so Back leaves the book again, and a jump
  that lands on the page it left is forgotten at once. While a jump or a Back is on its way, the
  pages it passes don't count: it's on its way until the page stays put a moment, as Readium says
  where the page is a moment after it gets there, and it counts as there however it ends, even if
  Readium never gets there. A PDF's jumps keep where on the page they left, zoomed in, so Back goes
  back to it. The guide reader's jumps are to a section, a code linked in the text, a search result,
  a bookmark or along the page bar: "Back to WLK03 · line 1,482". Each says where the top of the
  screen lands (`GuideScroll.topWith`): from the lines on the screen as they're laid out, no further
  down than brings the guide's last line to the foot, and a row for each line off it, as a find's
  line comes a third of the way down. Less than a row up or down, the top stays where it is, though
  that's just over or under the line it's on, as for a find about a third of the way down already;
  one that leaves the top on the line it was on, less than a row up or down it and a column across,
  goes nowhere, as a find tapped again where it already is does, and isn't kept. A find on a line
  that's on the screen is jumped to as its words land, where the line has them, so where it lands
  is known. Reading on is counted in lines rather than pages: five screens of lines, as many as the
  screen showed when the jump was made, so the phone turning or the window being split after it
  doesn't change how far that is. The jumps are kept in the view model's saved state, so Back still
  works after Android stops kendai in the background.
- **A finished book** offers to start again: if the first place the reader reports as a book opens
  is its end, "Start again" shows where "Back to page N" would, until the reader is anywhere else.
  The end is the last screen of a reflowed book (Readium can't move on from it), the last page of a
  fixed-layout one, or, in the page reader, the last page shown without the first. Readium counts
  a reflowed book's last screen as far through the book as the screen's start, so kendai counts
  it as the whole book (`readToTheEnd`) and its last page, as it does a fixed-layout book's last
  page; the footer says so, 100%, and the place is saved so. Readium doesn't say when a screen
  becomes the last, or stops being it, as the page is laid out again, so kendai asks again each
  time it is, and says the reader's place again once a new look has settled back at it. A PDF
  scrolling down the screen reads the row across its middle, except at the top, where it reads
  the first, and scrolled as far as it goes with the first out of sight, where it reads the last,
  as a short last page, such as a slide's, never reaches the middle (`PageColumn.rowBeingRead`).
  A guide's end is its last screen, its last line on it but not its first. A book marked finished,
  which it is by hand until the reader moves on in it, offers to start again wherever it opens,
  but at its start (`Places.markedFinished`), until the reader moves on from there, to another page
  or line, as takes the mark away. The mark Save leaves on a book's original, as the book saved
  from it carries the reading on (`StatusEntity.retiredFor`), doesn't: nobody marked it. Starting
  again is a jump, so Back returns to where it was, and it isn't offered again until the book is
  opened again. While where another device got further is offered (below), which comes first,
  Start again waits, and shows after Stay here if it still applies (`startAgainOffer`).
- **Further on another device:** while sync is on, a book that another of the user's devices got
  further in offers to go there as it opens, as on board 10.2: "Your tablet got further. On the
  Galaxy Tab you're on page 214. Here you're on page 180.", then Stay here and Go to page 214
  (`FurtherOffer`, `FurtherDialog`). It's the newest of the other devices' places
  (`Sync.elsewhere`), offered if it's newer than this device's own place and on a later page, or
  line of a guide; a book with no place of its own here opens at theirs anyway. Only reading on here
  makes this device's place newer: opening, closing, staying or moving within its page keeps it as
  it was (`PlacesDao.keep`), so the newest place is always where the book was read last. Pages are
  Readium's, which every device counts alike, or a PDF's or comic's own; a sentence read aloud,
  which Readium doesn't give a page, is kept on the page as far through its chapter
  (`Pages.pageOf`), and a place whose page can't be told isn't offered. What's synced already is
  offered once the book is on the page, and what the sync its opening starts brings in, as it comes.
  Kendai coming back into the front with a book open opens it again (`Front.cameBack`), not as the
  phone turns, though a screen made anew as it comes back, as the phone turned while kendai was
  away, which Android makes only then, is both: it syncs, reads this device's place again and offers
  anew, from the page on the screen, which may not be kept yet, but never a place the reader has
  answered while the book's been open. Where the book is laid out, as it opens or the phone turns,
  isn't reading on (`Moves`): Readium can say where the reader was and lay the page out after, so a
  page either side, said within three seconds, is the layout's too, once; but never after a jump,
  the offer's own Go among them, which is always the reader's. The device is named as it last said
  in the devices' file: "your other tablet" if it's the same kind as this one, and "another device"
  if it hasn't said. Going there is a jump, so Back returns to where this device left off; Stay
  here, Back or a tap outside keeps it. Either, or reading on here before answering, ends the offer
  till the book opens again, or kendai comes back, so one that comes late never stops the reader
  mid-page; opened again, it's offered again till this device reads on, which keeps a place newer
  than theirs.
- **After converting:** a converted book that's saved takes its original's place, bookmarks,
  highlights, groups, status marked by hand and star with it, so the new file opens where the old
  one was left, on the same shelves (`Places.carryOver`, `Marks.carryOver`, `Groups.carryOver`,
  `BookStates.carryOver`); a new book with a status of its own keeps it. The library finds it as
  the book it was, added when that was, and not a new one: its row starts as a copy of the
  original's, known only in part (`Library.carryOver`), which the next look completes from its file
  (`CompletedBook`). The original keeps them too, as a copy of it can still be somewhere else, but with both being read, and the new one
  where the library shows it, in one of its folders and neither hidden, the original is marked
  finished, so Continue reading shows the new one alone until the old one is read again. That mark
  is the new book's doing, not the user's (`StatusEntity.retiredFor`), so a book saved from the
  original later doesn't take it; a file the same as its original changes nothing. A PDF's place
  is a page, which its EPUB doesn't have, so the EPUB opens as far through the book as the top of
  the screen was
  (`Locator.startProgression`), and its bookmarks are placed the same way; its highlights go to
  their words in the EPUB's chapters (`WordMoves`). A comic converted to a
  CBZ has the same pages, one for one, so it keeps its page layout too, as a book whose details
  alone were written does (`samePages`), and a guide converted to UTF-8 has the same lines, so its
  place and bookmarks keep their lines; what reading it as a book left goes with it, under its new
  key as a book (`carryAsBookOver`), as the book made from its words is the same.
- **After Clean up:** a cleaned-up book that's saved takes its original's place, bookmarks,
  highlights and page layout with it, each place moved to the page its page became (`PageMoves`,
  from the pages the job made): a page split in two to its first half, and a place or bookmark on a
  page left out to the nearest page kept, the later of two as near; bookmarks that land on one
  place are one, keeping a name if one has it. Each page the job makes says how it was cut from
  its page (`Cut`): turned, its half, the slope it was levelled by and the box the crop kept. On a
  page kept whole, as it was, the place keeps its zoom; on any other it's the page's top. A
  highlight goes with its words to the first page made from theirs that has them, drawn where they
  went, its boxes turned, levelled and cropped as the page was; one whose words the crop cut away
  keeps its words and note, on the first page made from theirs, but isn't drawn. A highlight on a
  page left out stays behind with the original. The book goes into its original's groups and
  takes its status and star too, as a converted book does, whether it's saved as new or replaces
  the original.

## The library

- **Room** holds the books (fingerprint, details, kind, whether there's a cover, and a plain-text
  guide's first lines), their copies (path, the library folder it was found in, size and modified
  time), the library's folders, each book's place and whether it scrolls, its bookmarks and
  highlights, the user's groups with the books in each, by fingerprint (`Groups.kt`), and what the
  user says of their books (`BookStates.kt`): the status each is marked by hand and when, the
  favourites, the books hidden, by fingerprint, and the folders hidden, by location. Version 9
  brought the last four, migrated to from 0.22.0's version 8 by Room's automatic migration, which
  adds their tables. Version 10 brought every author of each book, in its order, with the name the
  book gives to sort them by (`Authors.kt`), and each book's number in its series as it writes it,
  migrated to from 0.23.0's version 9 (see Reading details again, below). Version 11 brought the
  details the user edits in kendai (`Edits.kt`, see Edited details, below), migrated to from
  0.26.0's version 10 by Room's automatic migration, which adds their table. Version 12 brought what
  sync needs (see [Sync](#sync)): when each bookmark, highlight, status, favourite, hidden book,
  group, book in a group and edit last changed and on which device, what's been taken away
  (`Removals.kt`), where other devices left each book, and what the last sync made of each file,
  migrated to from 0.29.0's version 11 by Room's automatic migration, which adds the columns and
  tables, and says each bookmark changed when it was made. Version 13 brought where on its page this
  device left each book (`PlaceEntity.spot`, see [Sync](#sync)), migrated to from 0.30.0's version
  12 by Room's automatic migration, which adds the column. Version 14 brought the folders left out
  of the library's folders (`LeftOutFolderEntity`, see Folders, below), migrated to from 0.33.0's
  version 13 by Room's automatic migration, which adds their table. Version 15 brought the books
  missing, with where each was last seen (`MissingEntity`, see Groups, below), migrated to from
  0.39.1's version 14 by Room's automatic migration, which adds their table, with none missing: a
  book whose files went before it can't be told from one kendai let go. The migration also parts
  each PDF's authors listed with commas or "and" (`PartPdfAuthors`), as a PDF read now is. A
  migration that parts authors does so by a fixed copy of how kendai parted them when it was made
  (`MigratedAuthors`), so a database migrates the same however kendai comes to part them later. Each
  version of the schema is kept in `app/schemas`, so later ones can be migrated to; the migrations
  from 0.21.0's, 0.22.0's, 0.23.0's, 0.26.0's, 0.29.0's, 0.30.0's, 0.33.0's and 0.39.1's are tested
  on databases made as they were (`LibraryDatabaseTest`).
- **Finding books:** `Library` walks the device's folders with `java.nio` each time kendai opens and
  when the list is pulled down, skipping hidden folders, the storage's `Android` folder and the
  folders left out of the library's (`Library.goesInto`), and going at most 32 folders deep. A link
  can lead back up to a folder it's in, so a walk keeps the folders it's inside, from its top down
  to where it is (`Trail`), each by what identifies it
  however it's reached (`FileSystem.idOf`, `Entry.id`), and doesn't go into one of them again: an
  SMB server's file id, as Samba lists a link to a folder as the folder, or an SFTP server's real
  path, asked only of the walk's top folder and of links, the folders in each known by their path
  from it. A loop a server doesn't show as a link, as a Windows junction or a bind mount, has a new
  path and no id each time round, so on a server a folder holding exactly what one the walk is
  inside holds, each entry's name, size and date alike, may be that folder reached again. It is if
  one level down is alike too, the folder in it named as the next one down the trail holding what
  that one does, as round a loop the same folders come again; nested folders that only look alike,
  as ones of one name with a `Thumbs.db` or Synology's `@eaDir` made in the same second, hold
  something else. One holding a single entry isn't compared: nested folders of one name, each
  holding only the next, are alike, and hold no books. Nothing on the device loops without being a
  link, so its folders aren't compared. A folder passed over as a loop, or past 32 deep, keeps the
  books found in it before, should it be a folder of its own after all, as three nested folders
  alike, each holding the next and the same files, still look like a loop one level down. A
  folder reached two ways that aren't a loop, as through a link beside it, is walked both ways, and
  its books are in both places. SFTP follows a link to a folder, and leaves out one that leads
  nowhere or that kendai may not follow, rather than failing its folder (`sftpEntryOf`); a link to a
  file is the file. One look runs at a time; asking during one queues one more, so a folder added
  meanwhile is never missed. An ask and its signal are made together, and the loop takes the asks
  with the signals they sent (`LookAsks`), so asks that come together bring one look, not a second
  that finds nothing. A look reads the files found and the library's folders together
  (`FoldersDao.copiesAndTree`): read apart, a folder of the library's giving way between them, as
  one does when a folder it's in is put back or added, would leave its files naming a folder that's
  gone, and the look would drop them, even from a server out of reach. A file whose size and
  modified time haven't changed isn't read again, a gone one is dropped, and a folder that can't be
  read, such as an SD card taken out, keeps what was found in it. Folders on a server are looked
  through when the list is pulled down, when one is opened in the folder view (at most every five
  minutes, but at once after a look found the server out of reach) and once a new server's folders
  are chosen, and when a book fails to open because its server is out of reach
  (`ServerBookViewModel.failFetching`), so the library finds it so too; the look when kendai opens
  walks only the device, and leaves every server's books as they were. A server that can't be
  reached keeps its books, and so does one that stops answering part-way, when a book won't open or
  the connection's lost reading one twice: the first time, the book is read again from its start, on
  a new connection, as a read that fails keeps nothing of it
  (`Library.read`; `ConnectionLost`, which a server's file
  throws only for the connection dropping, being reset or timing out, as `smbIo` and `sftpIo` sort
  them; once it's lost, `ReadAhead` asks nothing more of the server, each later read failing the
  same way, and it notes one lost as the file closes too): its other folders and books aren't tried
  in the same look, as each would wait out the timeout. A file that won't read, as a locked or
  damaged one, or one sshj loses track of, is only that file's failure: nothing read of it is kept,
  the books after it are read, and it's tried again next look. A look that fails any other way, as a
  bug would make it, or that something cuts short from within, is logged, and Home's snackbar says
  kendai couldn't finish looking through the server, or for books, with Try again, until a look
  through the servers it was looking at finishes; it still answers those waiting for it, and the
  next one runs. One that leaves a server out of reach says so the same way, "Can't
  reach NAS", as the design's board 10.3 words it, until a look reaches it. The library keeps why
  for each server (`Looks.outOfReach`): it didn't answer, turned kendai away, or its key changed,
  in the reader's words. Its tab in the folder view has a dot, and the tab shows board 10.3's card
  with Try again (a look through it, shown under way as a pull's is, Try again waiting meanwhile)
  and Edit server, whose save looks through it again, so a reason put right goes, over the books
  kept offline from it, which still open, rather than folders whose
  books can't be fetched. Those are the books the view shows, which are chosen and Select all
  chooses, and the snackbar doesn't say it again over the card. Back from one of the server's
  folders goes to the tab's top at once, rather than up the folders the card hides. Neither is said of a
  server once the library holds none of its folders, as there's nothing on it to look through. A
  look's progress and how the looks went are one state (`Library.looks`), which changes as one, so
  Home never shows a look done with what went wrong before it; a look is under way from when it's
  picked up, before the database is read. A look says how far it's got at most four times a second
  (`tellHowFar`), its first file at once and every file once it's done, as it finds files far
  quicker than a count is read, and each change has Home work out what it shows again. It says so
  as it lists each folder too, so what it found just after it last said doesn't wait for the next
  file while a slow server lists folders with none in them. The snackbar is said for ten seconds from when it first
  shows, longer if the phone's accessibility settings ask, timed by the screen's ViewModel, so the
  screen turning doesn't add to it, and a look starting cuts it short. Once it's gone, it isn't said
  again until what went wrong changes (a server renamed is the same thing), or the list is pulled
  down or Try again is tapped, which hide it until their look is done.
- **Books on a server** are read where they are, through `Source`, a file read from anywhere in it:
  a `FileSource` on the device, and a server's file through `ReadAhead`, which keeps what's read in
  whole 16 KB pages and reads a page at a miss, then twice as much each time reads run on, so a
  book's details take a few requests. A fingerprint reads its five samples, an EPUB or CBZ its
  directory, package and cover (with Readium's ZIP reader, not Android's), a RAR, 7z or tar goes
  through libarchive's callbacks (`Libarchive.Feed`, 16 KB after each seek or skip, as its headers
  are small and far apart, up to 64 KB as reads run on), and a Kindle book its headers. Past 16 MB
  asked of the server (`ReadAhead.TooMuch`), reading stops: the details read so far are kept, often
  all but the cover, and the book is marked partial (`BookEntity.partial`). The first copy of it
  read whole completes it, keeping when it was found: one on the device, or the copy a book on a
  server opens from (`Library.complete`). A server that stopped answering part-way leaves the book
  to be read next time.
- **PDFs on a server:** PDFium is only ever handed a whole PDF (`PdfInput`), as nothing less is
  safe with it, and it can't be stopped once it's reading. A PDF on the device is read where it is,
  and one on a server is read whole into memory first (`ReadAhead.whole`), within the 16 MB its
  details may ask of the server, so PDFium, which serves one call at a time across kendai, never
  waits on the network either. A bigger one isn't handed to PDFium at all: it's known by its file's
  name, without a cover, cut short (`ReadAhead.TooMuch`), until a copy of it is read whole, as the
  one it first opens from is. While the page reader has a PDF open (`OpenPdfs`), the look leaves
  server PDFs alone, and one waiter looks at their servers again once it's closed, however many
  looks they waited through. Handing PDFium part of a big PDF, for its cover before it's opened, was
  tried twice, and closed kendai both times; it would take PDFium's FPDFAvail functions, which ask
  whether a part is there before reading it and which PdfiumAndroidKt doesn't reach, or PDFium in a
  process of its own, which can be stopped:
  - **Reads that fail** where the PDF isn't read yet, to be read from the server and tried again
    (until 0.33.1). PDFium isn't made for them: on some PDFs it stops kendai over one, trapping on
    purpose in `FPDF_LoadPage`, which can't be caught.
  - **The pieces read so far, with a filler (`>`) where one wasn't,** read again with the piece
    each reading was first short of, until one was short of nothing (0.40.0). PDFium takes the
    filler for damage and mends it, with no end to how much. A table of objects it can't read it
    builds again by reading the file through. A stream whose end isn't read yet it reads on from
    to the next `endstream`, whatever the stream says its length is: a 24 KB stream of one 97 MB
    guide became 97 MB, read in one go. And it unpacks the filler after a compressed stream cut
    short as more of it, as zlib reads any bytes inside a block as copies of what came before, up
    to PDFium's limit of 1 GB: that guide's first page, of 11,000 objects, was 2.4 million in
    3.5 GB of memory in its twelfth reading, on desktop PDFium as on a phone, where each look
    through the server took kendai to 3 or 4 GB until Android closed it. Zeros for the filler
    unpack on as well, and no filler stops every block. Of the 65 PDFs over 16 MB on that server,
    read so by desktop PDFium, 3 took over 2 GB, 13 more were still being read after 100 seconds,
    and 37 of the 48 that were read had PDFium ask for more than half the file in one read.
- **Details and covers** are read once per fingerprint: the EPUB package, FB2's description and
  binary cover, a comic's `ComicInfo.xml`, in the encoding it declares, or else, if it isn't text in
  that or Android doesn't know it, in UTF-8 if it's text in that, or else as Windows writes Western
  letters, as a tool that didn't say, or said wrongly, most likely wrote it (`xmlTextOrWindows`, as
  Clean up and Fix the details read it too), and first page in page order (in one pass through a
  RAR, 7z or tar), or in a ZIP the page its `ComicInfo.xml` marks as the front cover, a PDF's title
  and author and its first page, drawn by PDFium, a Markdown document's front matter title or first
  heading, an HTML title and a text guide's first lines, falling back to the file name. A PDF title
  that only names the file it was made from ("Microsoft Word - report.docx") gives way to the file's
  name. A series' number is kept as the book writes it ("1A", "2.5"), and as a number to sort by if
  it's one; an EPUB's series is its collection of type series, or else one with no type, or else
  Calibre's. Kindle EXTH records come with their reader. Covers are kept as small JPEGs in kendai's
  files, turned or mirrored upright as a picture's EXIF says (`Covers`), and shown with Coil. A
  book's description and language (`Details.description`, `Details.language`) are read with the
  rest, but not kept: Details and Edit details read them again from the file when they open
  (`aboutBookAt`, on a server a part at a time): an EPUB's `dc:description` and `dc:language`,
  an FB2's annotation and `lang`, a comic's `Summary` and `LanguageISO`, a Kindle book's EXTH
  description and language, and a PDF's Subject, as XMP's `dc:description` is written to it, with no
  language, as PDFium as kendai has it doesn't read the catalog's `Lang`; with a PDF's and a comic's
  pages, counted as their reader counts them, PDFium's pages and a comic's pictures (`About.pages`,
  `ComicDetails.pagesOf`): a ZIP's from its list of files, wherever it is, but a PDF's on the device
  alone, as on a server it'd be read whole for them each time Details opens, and a RAR, 7z or tar
  comic's only once its reader has counted them (`pageCountOf`), as going through one for them
  would unpack a solid one whole each time. Pages that can't be counted leave the description and
  language, and the reading stops once Details closes (`checkWanted`: before the pages, and at each
  of an archive's entries). A description written in HTML, as Calibre writes them, is read for its
  text, its paragraphs and line breaks each starting a paragraph (`descriptionOf`), and one with
  HTML's elements in it, which an EPUB's package shouldn't have, is read whole rather than failing
  the book.
- **Authors:** every author a book names is kept, in its order (`Details.authors`): an EPUB's
  creators who wrote it, those whose role (EPUB 2's `opf:role`, EPUB 3's `role` refinements) is
  `aut` or who have none, not its translators, illustrators and the rest, or every creator if none
  wrote it, as an anthology may name its editors alone, each with EPUB 2's `opf:file-as` or EPUB
  3's `file-as` refinement as the name to sort it by; an FB2's authors, sorted by their last names
  ("Doyle, Arthur Conan") where they have one, or known by their nickname if that's all they have;
  a Kindle book's EXTH author records; a comic's `ComicInfo.xml` writers, parted by commas, as
  ComicInfo parts them; and a PDF's author, parted by semicolons, as its commas often part a
  surname from the rest of a name, or without any, by its commas and "and" (or "&") where each
  name they part is a person's whole name, two words or more, each starting with a capital, the
  last no initial, and they aren't two parted by a comma alone, which are as often a surname and
  the rest of a name in full, or a name and what its person is: "Neil Gaiman and Terry Pratchett"
  are two, "Le Guin, Ursula K.", "Le Guin, Ursula Kroeber", "Jane Doe, Product Manager", "Simon and
  Garfunkel" and "Department of Health and Social Care" one each. Each is kept once, however it's
  spaced or cased, with its spaces tidied. The author a book's line shows stays the first it names, or a comic's or PDF's whole
  line, as Fix the details edits it. A series number is kept as the book writes it, "1A" or "1.5",
  but a whole number written with decimals, as Calibre writes every number ("5.0"), is kept as the
  whole number it is ("5"), as the numbers kept before were (`seriesNumberOf`).
- **Edited details** (`Edits.kt`) are the user's, kept in kendai by the book's fingerprint, as
  statuses are, so they follow it wherever its files are and work for every format and on servers
  kendai can't write to. Each field (`EditEntity`: title, author line, series, number, language,
  kind, description and cover) is null while the book keeps its file's own, but a series taken away,
  which is `""` with its number; a book with none edited has no row. Reading a file again never
  touches them: they're a table of their own, and the library's queries lay them over the books' own
  details (`EDITED_BOOK`, with `EDITED`'s left join), so every list, Home, search, sort, filters and
  the views by series and kind take them, with no copy to keep up to date. An edited author line
  names every one of the book's authors, parted by commas, as a comic's are, and takes the place of
  the line its row shows; `Library.authors` lays its names over all the authors read
  (`authorsWith`), one name one author, each keeping the name to sort it by that the book gave, if
  it's a name it had, so the view by author, its sort keys and search follow too. Edit details reads
  each book's own authors, all of them, to start from (`Library.ownAuthorsOf`). An edited number is
  the number it's written as, alone, as nothing shown sorts by the number it is. A cover is kept in
  kendai's covers, made small as a book's own is, under a name of its own each time
  (`<fingerprint>-<when>`, so Coil never shows one from before), which the book's edits name and its
  row then shows in place of its own (`ShelvedBook.editedCover`); a cover no book's edits name any
  more is deleted as they're saved. A book saved from another, by Convert or Clean up, takes its
  edits with the rest (`Edits.carryOver`), sharing its cover until both let it go, less those
  written into its file (`NewDetails.leftOf`), as kept they'd hide what a later Fix the details
  writes. Saved in place of the file it was, over it, as Fix the details and Edit details save, or
  by another name, as a CBR cleaned up into a CBZ is (`SavedBook.replaced`), the book it was lets
  its kept cover go, unless another file of it is in the library, as there's no book of it left to
  show it, so a cover written into the file isn't left behind (`EditsDao.carryOver`); its other
  edits stay, for sync.
- **Details and Edit details** (`ui/details`) each have a view model of their own. Details reads the
  one book as the library lists it (`LibraryDao.book`, hidden or not), each of its files in the
  library's folders (`copiesOf`), its groups and its edits, and its description and language from
  its file once as it opens (`aboutBookAt`). How many pages it has comes from where its reader
  left it (`pageCountOf`): a PDF's or comic's place is a page, read to its end, so its position over
  how far through says exactly; a reflowed book's place is somewhere on one of Readium's pages, so
  that says only about, once it's ten in. A PDF or comic never opened has the pages its file counts,
  where it's read for them. Its bar has Edit details but no More, as what's done to the book is in
  the actions sheet, and it has Kind and Language rows, which the design's board doesn't, as Edit
  details edits them. Once no file in the library is the book's, as when its details were written
  into it, Details shows the book whose file is at its path now (`fingerprintAt`). Edit details is
  opened with the paths of the books chosen (`EditBooks`), and reads them as their files have them
  (`ownBooksAt`) with their edits (`EditedBook`); the form (`EditForm`) keeps the fields as they
  started and as they're typed (`EditFields`, in the saved state as JSON), and works out each book's
  edits after saving (`editsAfter`): a field changed changes every book, to what's typed or,
  emptied, back to its file's own (a series emptied is taken away, with its number: kept as `""`,
  never written into a file), and one typed as the file has it is no edit. Title, number,
  description and cover are one book's, so they're offered for one book alone; several share author,
  series, language and kind, the spec's Kind, which the board's three books don't have. Author edits
  every author at once, parted by commas, as a comic's are, and an edited book's row names them all;
  written into an EPUB or an FB2, the first is the author kendai shows, the creators named again
  stay as they were, with the names they're sorted by, those left out go, and new ones come after
  them. Language offers the device's languages first, then every language Android names, without
  regions. Several books in a series are numbered in a list that scrolls on its own, a few books
  high, so 500 books don't make the page that long, each moved with up and down buttons, as they
  suit TalkBack. One book's form shows at once and takes the description and language its file has
  when they're read, into the fields not typed in yet. Its cover can be a page, drawn by Clean up's
  `PageSource` for a PDF or comic on the device (`BookPages`, which keeps a few small pages, and
  what a comic's archive needs in a folder of the screen's own, gone as it closes, or, left by a run
  of kendai stopped meanwhile, as the next opens), or a picture, kept as Clean up keeps one
  (`CoverPictures`); saving keeps it with the book's covers (`Edits.keepCover`), a picture as
  picked too, as long as Clean up writes one (`fittedCover`, `Covers.pickedOf`), so a cover picked
  while not writing into the files is written as picked once they're written, not as small as
  kendai shows it (`EditedBook.picked`, `Edits.pickedCovers`); it goes with its cover. It's synced
  before it takes its name, and one that doesn't decode whole isn't written
  (`Covers.hasWholePicked`, by `ImageDecoder`, which fails on a picture cut short, where
  `BitmapFactory` fills in the rest); what's written aside of one
  that can't be kept goes, and any left half-written goes as covers are forgotten
  (`Covers.forget`), as does a cover kept for edits that couldn't be saved
  (`Edits.forgetUnnamed`). A cover from a page is written only as it's picked, as the edit keeps
  no page. Writing into the
  files (`EditForm.written`) gives each book on the device in a format Fix the details writes the
  details it will show where they differ from its file's, as far as the format has room
  (`DetailsOffer`): an EPUB's or FB2's first author, as the one kendai shows, and the rest as its
  others (`NewDetails.others`). A file on a server waits until a job can write to one, and a CBR,
  CB7, CBT, Kindle book or document can't be written, so their edits stay in kendai, as the screen's
  note says, naming the formats it writes where the board says "and comics". Language, kind and
  description stay in kendai too, as do a number a format can't take, as 1A in an EPUB or 2.5 in an
  FB2, and a PDF's or CBR's cover. Saving asks once, then keeps the edits and adds a Clean up job
  for each file with only details to write (`Cleanup.detailsAlone`, its pages unplanned), in place
  of any such job for the file not done yet, in kendai's own scope, so the screen can close at once;
  if keeping them fails, as when the device is full, the screen says so, to save again or leave.
  Such a job replaces its book once it's ready (`Job.replaces`), as the user said so already, but
  not while the reader has the book open (`OpenBooks`), as the reader keeps its place, bookmarks and
  highlights by the old file's fingerprint until it closes: a watcher of the jobs and the books open
  saves it as soon as both allow, off the jobs' loop, as the reader closes the book or kendai starts
  again. A save that fails, as when the file changed, moved or went meanwhile (`SavedFiles.plan`),
  leaves it ready in Jobs to be saved by hand; one that fails in a way nobody foresaw stops it,
  saying the book wasn't saved (`ConvertFailure.NotSaved`), for Try again. The new file's book takes
  the edits with the rest, as any book saved from another does.
- **Reading details again:** 0.23.0 kept a book's first author only, or a comic's or PDF's one
  line of them, and its series number only as the number it was. Its database's migration
  (`LibraryDatabase.ReadDetailsAgain`) writes each book's number as the number it was ("2", "2.5")
  and its authors as that line names them, parted as their format parts them, so the views have
  every book at once, without reading a file. It marks to be read again (`RereadEntity`) only the
  books that may say more: the EPUB, FB2 and Kindle books with an author, which can name others and
  the names to sort them by, an EPUB's first creator perhaps not its author; the FB2 books without
  one, which can be by a nickname; and the EPUB and FB2 books and comics in a series whose number
  wasn't a number, such as "1A". A PDF says nothing more, and a book known only in part is read
  whole anyway. The next look that finds one of their files unchanged reads its details again,
  once, without its cover (`BookDetails.readAgain`): an EPUB's package, an FB2 as far as its
  title-info, a comic's archive only as far as its `ComicInfo.xml`, and a Kindle book's headers.
  It reads only that: the book is known by its copy's fingerprint, so the file isn't fingerprinted
  again, which on a server would be five more reads of it, and its copy isn't written again. The
  book's author line, number and authors take the place of those it had. Looks run in the
  background, so this never holds up kendai opening; a server's books are read again on its next
  look, as a pull or opening its folder asks. A read that fails, on a server as when its
  connection's lost, fails the read of that book as a new book's would, before anything's
  forgotten, so it's read again by the next look that reaches it; details that can't be read, such
  as a damaged file's, or that are cut short, keep what was known of it, for good.
- **Views** are worked out from the library's books off the main thread, never during composition:
  the folder view from the copies' paths, and Home, the groups view and the views by author, series
  and kind from every book in the library with its place (`LibraryDao.books`) and the groups, read
  once for them all (`Organised`), and for the view by author the books' authors too
  (`LibraryViewModel.categoryShelf`). Names are sorted with `alphabetical()`, a new one for each
  sort, which cuts each name into its chunks and works out the keys its letters are collated by once
  and keeps them for the sort: at 5,000 books that is what makes a sort take tens of milliseconds
  rather than hundreds, so sort names with it, not with a comparator that works them out at each of
  the thousands of compares. Its numbers go by value, whichever script their digits are in, and
  every number goes where "0" collates, before anything that collates as "0" does: Android's
  collator puts circled and superscript numbers, as "③" and "²", among the digits, so with numbers
  put by their own digits, "③" came before "4", which is before "21", which came before "③", an
  order a sort throws on. The tests check it with a collator that does as Android's.
  `alphabetical()` compares names without the characters that show nothing but format the rest
  (`Character.FORMAT`), as the direction mark or byte-order mark some books' details start with:
  collated as nothing, one put a title numbered after it before every other. `NaturalOrder`, for a
  comic's pages and the names of folders and groups, keeps nothing, so it's shared. It compares
  names without the characters that show nothing (`Character.FORMAT`), as `alphabetical()` does, so
  a page or folder named with a direction mark first goes among the rest, not after the letters,
  names alike without them going by them as they're written, so each has one place; and it reads two
  names side by side, a run of digits or of anything else at a time, only as far as the first runs
  that differ, where cutting each up whole by a regular expression at every compare took most of a
  sort's time. A number goes by its value, whichever script its digits are in, and where "0" to "9"
  do among other characters, which nothing else comes between. Put by its own characters, an
  Arabic-Indic "٢" or a fullwidth "２" would be less than "10" but after "cover", which is after
  "10": no order a sort could keep to, and Java's sort throws on finding that. Names alike to the
  end, as "2" and "02" are, go the shorter first, then by character, so each has one place. Both
  orders read names a code point at a time, as a digit outside the BMP, as mathematical bold "𝟐", is
  two chars, neither of which is a digit on its own. The folder view has a tab for each place the
  library has folders on (`Place`): the device, then each server in the order it was added, named as
  it is now. Each holds only its own folders and counts only their books, each once however many
  copies of it there are, as every count of books does, and a server's top folder in the library is
  its tab's top. A library folder chosen inside one left out of another holds its own books, as the
  look finds them: they show under it alone, not under the other too, inside the folder left out,
  and each counts only its own, there and in Settings › Library folders (`libraryFoldersOn`,
  `shelfOf`). Settings › Library folders has a section for each place the same way. Home's offer to
  add a server comes in above its first book: a home page at its top moves up to show it, and one
  scrolled down stays put. Once a server's folders are chosen, a snackbar counts its books as
  they're found, each book once however many folders it's in, and stays until ten seconds after the
  look ends. A screen reader hears it twice: that books are being found, as it comes into sight (its
  pane title, as a live region says only how it changes), then how many were.
- **Home**, as on the design's board: Continue reading, the books whose place is short of the end,
  the one read last first; the groups pinned there, two to a row; and Recently added. The first ten
  being read and the twenty found last show, and See all opens a page with every one, as covers
  until its Sort and view says otherwise.
  Each card's rule and words say how far through a book is, as its reader says it: pages, comics
  and EPUBs to the nearest percent and the guide reader down to it, with the page, from the place's
  locator, for those that count pages (`progressOf`); only a finished book, read to its end, says
  100% (`LibraryBook.finished`). Continue reading has the books whose status is being read, as
  reading set it or marked so by hand, the one read or marked last first; one marked before it's
  ever opened says its format, as it has no progress. When a book lands first, a row at its start
  stays there to show it: it asks once the book is in, before the row's measure would keep the
  card that was first in place (`LazyListState.requestScrollToItem`, from a `SideEffect`).
  Recently added's page
  says how far through each book is, or its format if it's never been opened, and where it is. The
  selecting line names the list Select all chooses: on Home, Recently added. Home 600 dp wide or
  more, a tablet's, has the pinned groups in a column beside Recently added's, as on the Tablet
  library board; its twenty books are laid out with the groups, in one of the list's items.
- **Groups** are kendai's own shelves (`Groups`): each has a name, the group it's in, if any, and
  whether it's pinned to Home, and holds books by their fingerprints, so their files never move,
  and a book stays in its groups while its files are out of the library, there again when they're
  back. A group can go inside any other but itself or one inside it, which the move checks in its
  transaction. Deleting one asks, when it holds groups, whether they go too or move up into the
  group it was in; its books are never deleted. Each group counts the books in it and in the groups
  inside it, each once and only those in the library, with how many of them are being read and
  how many are finished, which only the groups view's rows say, as on the boards, and shows its
  first four by title on its tile (`groupTreeOf`); a group
  whose own group is gone, which kendai never leaves, is at the top.
  Books chosen go into groups from the selecting bar or the actions sheet, ticked into as many as
  you like, a group ticked when it holds them all; in a group, the sheet also moves them out of it
  into another, or takes them out of it. The sheets that list every group set each under the group
  it's in, 33 dp further in, with a hairline down from that group's tile, as the Add to group board
  draws them; groups nested too deep for that go in less at each step, the same at every one, so
  the deepest keeps 200 dp of its row for its name (`treeIndent`). A group's books say where they
  are, the device or their server, where Home's say their folder. A request a sheet left open over
  an older tree could make, a name of only spaces or a group moved inside itself, does nothing.
  A book is **missing** when a look finds its last file gone from a folder the library still looks
  in, as when it was deleted or moved away outside kendai (`LibraryDao.dropGone`, with the file's
  path): not when kendai let it go, deleting or moving it, replacing it with a cleaned-up or
  converted copy, even one of another name, as in another format (the job tells the library the
  original's gone, `FileShelf.deleted`, before anything of the new book, so neither the look that
  follows nor a failure taking note of the new book, as with the device full, leaves the original
  to be found gone), or with its folder taken or left out of the library, nor
  while its server is out of reach, as a look keeps a server's files then. A look takes the files it
  found gone out, and marks their books, in one transaction, by the library as it is then, not as it
  was when the look started: a file kendai deleted, moved or renamed meanwhile was taken care of
  then, and one in a folder the look didn't go through, put back meanwhile, as by Undo, waits for
  the next look. A book whose file kendai takes away isn't missing, though a look found it gone just
  before (`replaceCopy`), nor once a look read the file as kendai took it away, through what still
  had it open: a look keeps no file kendai took away while it ran (`Look.takeAway`, noted by its
  path and its book's fingerprint, and checked as the look keeps a file, `Look.keep`, under the
  look's one lock), as kept, it'd be back, and the next look would find it gone. Another book found
  at that path, as one cleaned up and saved in its own place, is kept if the file's still there, so
  it shows as soon as the look finds it, rather than after the next, while one kendai took away by
  the book it knew there before, as one replaced outside a look, isn't; one saved with the very
  same bytes has the same fingerprint, so it shows after the next look. A file of it put in the
  library again, by a look or by kendai, finds it (`putCopy`). One last seen where the library
  doesn't look any more, its folder taken out or left out, as with its server, isn't missing, as it
  isn't looked for there (`FoldersDao.forgetMissingOutside`); one last seen in a hidden folder is
  hidden with it. A group
  lists its own books missing after its others, by title, dimmed with a Missing badge and not
  counted, as on the design's board 10.5 (`MissingBooks.kt`); in e-ink they aren't dimmed, as a grey
  ghosts, and the badge has a rule round it. A row keeps the badge's room, so a long title ends
  before it, though the badge is drawn over the row, as it isn't dimmed. A tap, which TalkBack says
  finds it or removes it, opens its sheet: where it was last seen, named as Details names a place
  (`foldersOf`); Find it, which looks through the device and every server as a pull does, saying so
  on its button, then, by the books missing as they are once the look's done, read afresh, as the
  group may not have caught up with it, that it found the book, whose sheet closes as its group
  shows it found, or that it isn't in the folders kendai could look in, naming the server it
  couldn't reach, where the book may be, or saying the look couldn't finish (`MissingFinder`,
  `Sought`), in words TalkBack reads out as they show; and Remove from library, which stops showing
  it as missing on this device alone, if it still is (`LibraryDao.removeMissing`): nothing else of
  it goes, not even from its groups, which sync shares with the user's other devices, where its file
  may still be, so it's back in them, with its reading data, if a file of it turns up. Missing books
  show nowhere else: every other view shows the library's files.
- **Statuses:** a book is new, being read or finished (`ReadingStatus`). Reading sets it: a book
  with no place is new, one whose reader counted its last screen or page is finished, any other is
  being read (`readingStatusOf`). A status marked by hand comes first, kept with when it was marked,
  until the reader moves on in the book: `PlacesDao.keep`, in the transaction that saves a place,
  drops it when the place is on another page than the one saved before it, unless the screen there
  still shows that one: a book laid out anew, in another size or font, turned, shown as spreads or
  not, or a guide whose lines wrap anew, can start a page from it. So each reader keeps a place with
  whether a place is on its screen: Readium's viewport for a reflowed book (`PlaceKeeper`), the
  spread for a fixed-layout one (`FixedPlace.screenOf`), the pages shown for a PDF or comic, and the
  lines shown for a guide. Pages are Readium's, a PDF's or comic's, or a guide's top line, compared
  only between places of one kind, the end of the book counting apart from the page it starts on
  (`samePageAs`); places with no page, as an EPUB's sentences read aloud were kept by earlier
  versions, are the same only at the same place; and a page against a sentence, or a PDF's page
  against its EPUB's, can't be told apart, so it never counts. A place on the page this device's
  place is on isn't kept again, so it keeps when it was kept: it's only where on that page the
  reader is (`PlaceEntity.spot`), which the book opens at again here; nor is where the book is laid
  out, as it opens or the phone turns, while the reader is still there (`Moves`, `PlacesDao.keep`'s
  `opening`), as the book, laid out anew, can come out a page either side of where it was left. Only
  the first place a book ever has here is kept as it opens. A place carried over to a saved book is
  put as it is (`PlacesDao.put`), as nothing's been read.
- **Marking:** the books chosen are marked a status, starred or unstarred, or hidden from the
  actions sheet, many at once, and marked finished from the selecting bar; each is offered only
  when it would change one of them (`ChosenMarks`), a status is marked only on the books it
  changes, so the others keep when they were marked (`BookStatesDao.mark`), and each stops
  choosing. A long press on a
  folder in the folder view offers to hide it (`FolderMenu`); a sheet left open over an older view
  hides nothing. These are the view model's `Marking`, apart from its other actions.
- **Reading data** (`ReadingData.kt`) is what reading leaves of a book, by its fingerprint: its
  place, the status it was marked by hand, its bookmarks, and its highlights with their notes. While
  books are chosen, the library watches how much each book has, in one query over the highlights not
  taken away, the bookmarks and the places (`ReadingDataDao.tallies`), a note counting only if it's
  more than spaces, so the actions sheet offers Export highlights and notes while one of them has
  highlights, and Clear reading data while one has any of it, each book counted once however many of
  its files are chosen (`ChosenReading`), a guide with what reading it as a book left, under its
  key as a book (`readingKeysOf`): a book only marked by hand is made new with Mark new.
  Clear reading data asks once, with those counts, then waits for a reader still saving a book's
  last place (`OpenBooks`), and in one transaction, 500 books at a time, deletes their places,
  statuses marked by hand and bookmarks, and marks their highlights taken away, as the reader does,
  for sync, keeping nothing of their words or notes: each note is blanked, and each locator, which
  holds the words and the text either side, emptied (`FORGOTTEN`). All that says a book's been read
  comes from its place and its mark, so it's new everywhere at once: out of Continue reading,
  without progress on its cover, and new to the search's status filter. Groups, favourites, hidden
  books, edits and layouts stay. Export (`ExportDialog`) reads the highlights once, as it opens, as
  they're kept, each book's in reading order, those on one page of a PDF or a comic, which all start
  as far through the book, by where on the page they start, and the books in the view's order: so
  what it says is what it writes, naming the books it leaves out, those without highlights and those
  whose highlights can't be read back. Until they're read, the library's counts stand in. It writes
  them as plain text, off the main thread, a part for each book, as the reader's Export writes one
  (`exportText`): where each is, by its page in a PDF or a comic, or how far through the book, as
  the library doesn't open books to name their chapters, then its words and note. Save writes it
  through Android's file picker, as the reader's does (`saveText`), and Share sends it as the
  reader's does (`shareText`).
- **Handing books to other apps** (`OtherApps.kt`): Share and Open with hand over a file of each
  book (`handedOf`): the first on the device that's still there, as one may have gone since the
  library looked, else one on a server, whose copy kept offline or fetched before is taken if
  there's one, or else it's fetched, a book at a time, by `OtherAppsViewModel`, as the reader
  fetches one: while the library waits, saying how far it's got, with Cancel, and why it couldn't
  be, as the reader says it, with Try again where that might help, or Edit server where the
  server's details might. A book with no file left is left out, and said to be
  (`Handing.Ready.gone`); with none left, that's said, and nothing's handed over (`Handing.Gone`).
  The copies are held open until they're all here; those in the cache are then stamped as handed
  over, so they stay a day for the other app, which may read them a while later, as one sent
  several files reads them one at a time (see Opening a book). The files go through kendai's
  FileProvider, which isn't exported and lets an app read only the files handed to it: the
  device's storage (a `root-path` at `storage/`, for SD cards too), the books kept offline
  (`files/offline`) and the copies fetched (`cache/fetched`); their links are made off the main
  thread, as there can be 500. Nothing about a book's server goes with it. Share is one
  `ACTION_SEND`, or `ACTION_SEND_MULTIPLE`, with every file in its clip for the grant, typed by
  what the files have in common (`typeOfAll`, from `BookFormat.mediaType`), through Android's
  share sheet; Open with is `ACTION_VIEW` through Android's chooser, so the user picks the app
  every time, even with one set for the type, and a CBZ's or CBR's offers the apps that open it as
  `application/x-cbz` or `x-cbr` too, the older types many comic readers know comics by
  (`EXTRA_ALTERNATE_INTENTS`). Kendai asks Android first which apps open each type, as the
  manifest's `queries` lets it see any app that opens content of any type. A toast says when no
  app can, or when Android turns the files away, as a share too big for it to pass on.
- **Show in folder** (`LibraryViewModel.InFolder`) opens the folder view on the file's tab, at its
  folder, with the file chosen, and points at it (`Choosing.point`, shown as
  `LibraryUiState.pointed`) until another choice is made: once it's listed, the folder's grid
  scrolls to it, past the folders and, as covers, the room above them (`indexIn`), unless it's in
  sight, and lets it go. Details' Where links each file to it, through the way from Details back to
  the library (`Crossings.onShowInFolder`), leaving Details and the search, so Back goes up the
  folders and then out. It isn't offered in the folder view, as the book's folder is the one open,
  but in its search, and for a book with several files it shows the one chosen, the first.
- **Authors, Series and Kinds** (`Categories.kt`, `CategoryViews.kt`) are chips after Folders, each
  worked out only while it shows, as the books change, or for Authors their authors
  (`categoryShelfOf`). An author is a name as its books write it, matched however it's spaced or
  capitalised (`matchKeyOf`: Unicode's composed form, its spaces tidied, in small letters), and
  shown as most of its books spell it, one in mixed case before one in capitals only. A book with
  several authors is under each, and those that name none are under No author, last. Authors are in
  order of the name most of their books give to sort them by, or else of their names, as people look
  a name up: in their language's order of letters (`Collator`), accents and case aside, so "Émile"
  is with the E's, numbers by their value. A series is matched as an author is, its books in reading
  order (`SeriesPlace`): those with a number first, by its value, whichever script its digits are
  in, "1" before "1A" before "1.5", a decimal comma read as a point and "½" a half; then those
  numbered in words, such as "Annual", in the order of their words; then those with none; each,
  alike so, by title; series are in order of their names, as authors are. Kinds are kendai's four,
  guessed from the formats until Edit details changes a book's, in that order. Names are matched no
  further than that: "A. C. Doyle" and "Arthur Conan Doyle" are two authors, until Edit details
  gives their books one name. Each row, as the design's series board draws a series, has its first
  three books' covers, the first in front, how many books it has (a series' volumes if they're
  comics, its parts if they're guides or documents, after the author most of its books name first, a
  comic's writer without its artists, or else their kind), how many are finished, then the book
  being read, the one read or marked last, or else how many aren't started, and a rule as far as its
  books are read, a finished book counting whole. A tap opens its page, drawn as a group's, its
  books by title, a series' in reading order with their numbers, until the view's Sort and view says
  otherwise, chosen and acted on as in any list, the selecting bar counting them as the row does
  ("20 comics"). Each view keeps its own page open, by its key, in the saved state
  (`Categories.open`, which opens a page only in the view showing, so a tap on a row of a view gone
  opens nothing), so it outlives a turn of the screen or kendai being closed behind its back; Back
  goes to the view's top. A page whose books have all gone, hidden or moved away, shows the view's
  top, and is closed, so it doesn't open again by itself when they're back. A row or page shows only
  in its own view, so one worked out for the view before never shows in the next.
- **Search** (`Search.kt`, `SearchViews.kt`) opens from the library's bar over the view showing, in
  every view, as the design's search board draws it, and searches the whole library wherever it's
  opened; a group's, an author's, a series' or a kind's page, and See all's, have none. The view
  model's `Search` keeps what's typed in the saved
  state, so it outlives a turn of the screen or kendai being closed behind its back. It's worked
  out only while it's open, off the main thread, from the books Home and the groups have and every
  book's authors: `SearchIndex` keeps each book's title, series, the author its line shows and
  every author it names, in the library's order of titles, with each book's row (`BookItem`) made as
  the index is, so a search makes none, made again whenever anything Home and
  the groups are worked out from changes (the books, the groups or the servers), or the authors
  do, once for a burst of changes (`conflate`). Each is kept as it's searched (`searchKeyOf`), as
  the words typed are: in Unicode's compatibility decomposition, so "№" is "No", then in small
  letters, those Unicode writes whole spelled out as a keyboard without them types them ("ø" as
  "o", "ł" as "l", "ß" as "ss", "æ" as "ae"), a final "ς" as "σ", without its combining accents
  (U+0300 to U+036F, so kana keep their marks), apostrophes, typed or printed, or marks that show
  nothing (a soft hyphen, a zero-width space, a word joiner or a byte order mark), its other
  punctuation as spaces and its spaces tidied, every kind of space one, so "soseki" finds
  "Sōseki", "lodz" "Łódź", "ender's" "Ender’s" and "doyle, arthur" Arthur Conan Doyle. It's made
  in one pass over each name, decomposing only one that isn't already, as a regular expression for
  each step took most of the index's time; and a row says a book's size only where it shows it, as
  saying one is slow next to the rest of the row, and the search's rows say where each book is. A
  book
  is found when every word typed is somewhere among them, any part of a word, once the typing has
  paused for 300 ms; at once for words cleared, and for those it opens with. The field takes 100
  characters at most, which the saved state keeps twice, the view model's and the field's. The
  library's queries leave hidden books out, so it never finds one. While it's open, what it found is the books shown (`LibraryUiState.books`):
  long presses choose among them, Select all chooses them all, the actions sheet acts on them, never
  taking them out of a group open under it, and Back stops choosing, then closes it, back on the
  view under it, which keeps where it was scrolled to, as the views' saved state is kept above
  them (`Shelves`). Showing another view closes it too, and it isn't shown while the library
  can't show books, without All files access or folders. A line under its bar says how many match,
  and how they're sorted, a tap opening their Sort and view,
  or shows the empty state for nothing typed or nothing found, one polite live region for them
  all, so TalkBack hears each change after what's typed, as it doesn't hear a region come: how
  many match alone, and that none do without the words, so it isn't said again for each word.
  The keyboard comes up with the field while it's empty; Back from a book shows what was found,
  without it. A filter's sheet and Sort and view's take the field's focus before they open, so it
  doesn't bring the keyboard back as they close: only opening the search, tapping the field or
  Clear does. Turning the phone while typing still puts it away, which the plan leaves for later.
  What's found is kept clear of the keyboard by reading `WindowInsets.ime` as the results are laid
  out, not in composition, which would recompose them at each step of the keyboard's motion; and
  the rows are given only what they show (`FoundBooks` takes the books chosen, not the whole state),
  so a look's progress behind the search doesn't lay them out again. Read insets as a layout needs
  them, in `layout` or `offset`, never in a composable body.
- **Filters** (`SearchFilters`, `FilterChips.kt`) are the search's chips, as the design's search
  board draws them, each set to one choice or to any: the kind; the status (`StatusFilter`: not
  finished, new, being read or finished, as `LibraryBook.status` says); the place, the device or a
  server; the format; and the favourites alone. Each chip opens a sheet of its choices, but
  Favourites, after the board's four, which has none and is set by a tap. They combine, with each other and with the words
  (`SearchIndex.find`), and with no words, every book that passes is found, so a filter and Select
  all make a bulk action; with neither, none is. A book is on a place if any of its files is
  there, as the index knows every file (`LibraryDao.shelved`), and while a place is set it's listed
  with its file there, so its line names that place and it opens from there; or, while the place is
  a server out of reach (`Looks.outOfReach`), with its file on the device, if it has one, as that
  one opens; with none set, with its file on the device first, as everywhere. The kinds and formats offered are those of the library's books, the places those of the
  folder view's tabs, and a filter with only one choice has no chip until it's set. The view model's
  `Search` keeps them in the saved state with what's typed (`savedOf`, `filtersOf`), a place by its
  server's id, named as the server is now, or any place once the server's gone; each search starts
  with none set. They apply at once, without the typing's pause: the chips show them as they're set,
  ahead of the books found with them, and `SearchShelf.looked` says whether those books were looked
  for, with words typed or a filter set, so the start shows only while neither is. With no words
  typed, the selecting line names the list Search; it counts the books as the line under the bar
  does, "18 comics" when they're all comics.
- **Sort and view** (`SortOrder.kt`, `SortSheet.kt`, `BookGrid.kt`): each list of books
  (`BookList`) keeps its own order, its covers or list, and whether its finished books show, as the
  design's Sort and view board draws its sheet: the folder view; the groups', the authors', the
  series' and the kinds' pages, one choice for all of a view's pages; Continue reading's and
  Recently added's See all pages; and the search. `KendaiSettings` keeps them in DataStore, the
  folder view's under the keys it had before, so they outlive kendai; a sort a list doesn't offer,
  or a finished book hidden where its sheet has no such choice, is never kept. Lists start as the
  default sort and view, set from Settings › Library in the same sheet (`BookList.Default`, kept as
  a list is), by title and as a list until it's changed; a series' pages in its reading order
  (`SortBy.SeriesOrder`, which only they offer), laid out as the default says; and See all's pages
  as covers, as Home shows them: Continue reading's by last read, Recently added's by date added.
  The default changes only what a list hasn't been given of its own (`BookList.startFrom`). Titles
  and authors go in the order people look them up, in their language's order of letters, accents
  and case aside, so "Éloge" is with the E's, and numbers by their value
  (`alphabetical`), as the views by author and series order theirs. Author is by the name a book's
  first author is sorted by, "Doyle, Arthur Conan", as the view by author orders them, so an
  author's books keep together (`authorKeysOf`), those naming no one last. Last read is when a book
  was last read, the latest first, those never read after them: when it was marked doesn't count,
  except that Home's Continue reading row and its page, which a book marked being read joins, go by
  either (`lastReadOf`), so every other list orders by read time only. A book just read moves in a
  list by last read or progress as its reader closes, which saves its place as it goes
  (`ReaderViewModel.onCleared`), so it's moved by the time the list shows again, scrolled where it
  was (decided with the owner on 2026-12-18). Progress
  is how far through, the furthest first, a finished book counting whole and a new one, however far
  it was read before it was marked new, nothing; and every order then goes by title, then by file
  (`orderOf`). A list is arranged as it's worked out, off the main thread, never during composition
  (`arranged`), which leaves out its finished books if it hides them, so Select all, choosing
  what's listed, leaves them out too, and a list they leave empty says so, with a button that shows
  them, as a group does of its own books under the groups in it (`GroupShelf.ownCount`); Recently
  added's page, which lists every book, says so only when it's hiding some
  (`LibraryUiState.finishedHidden`), and is otherwise the empty library's. A server out of reach's
  card lists every book kept offline from it, finished or not, as it says they still open. Which
  list shows, and so which sheet the bar opens, is
  `LibraryUiState.bookList`: none on Home and at the views' tops, which list groups, authors,
  series or kinds, not books. Home's own rows keep their orders, as the Home board draws them. The
  sheet opens from the bar's More in the folder view and on See all's, an author's, a series' and a
  kind's pages, from the open group's menu, and from the search's "Sorted by …" line. Covers are a
  lazy grid of covers at least 96 dp wide, three to a line on a phone, each with its title, See
  all's as Home's cards; TalkBack passes over a cover, its own or drawn, as a picture, and hears a
  tile's title then its line, as a row's, and a card's title, author and label, the title's
  description saying what follows it, as Android's accessibility leaves out a part that takes no
  room. List is the rows, a line each in the same grid, so either keeps the same
  keys, and switching keeps the book first in view, as the library's changes and coming back from
  a book do. A list sorted again shows from its top, as the grid would otherwise keep that book in
  view wherever the new order puts it: each list's books come with the order they were arranged in
  (`sortedBy`), a moment after the choice, and `BookGrid` asks for its top as they come, before
  the measure that brings them in (`requestScrollToItem`). A folder or book that comes in before
  the first in view, as a look finds one that sorts first, goes in above it, out of sight, so a
  list at its top moves up to show it, as soon as it's laid out, and one scrolled down stays put
  (`keepAtTop`), as does the list of authors, series or kinds. The search has no Show finished
  books, as its status filter does that, nor has Continue reading's page, which never lists a
  finished book.
- **Hiding:** a book hidden is hidden wherever its files are; a folder hidden, by its location as
  the library knows its folders and files (a device path, or `server:<id>/path`), hides every file
  in it at any depth, matched on the path and a slash, so `Comics 2` isn't in `Comics`. The
  library's own queries leave them out (`LibraryDao.books`, `shelved`, `recentlyAdded`), so every
  view, list and count built on them does too, and the folder view leaves out a library folder
  that's hidden or inside one, and a tab left with none; finding books still finds and keeps them,
  and a book in a hidden folder that has a file elsewhere shows with that one. Settings › Library
  folders lists the folders hidden, then the books, each with Unhide, says which of the library's
  folders are hidden, as they show no books, and Settings counts them in a Hidden row while there
  are any. A library folder taken out, or a server removed, takes the folders hidden in it with it,
  but for those in another of the library's folders inside it (`FoldersDao.removeFolder`). With
  every library folder hidden, the library says so, rather than that it has none, with Unhide
  folders, which opens Library folders, and no search (`LibraryUiState.foldersHidden`).
- **Folders** are chosen in the first run from the ones at the top of the storage that hold books,
  or in kendai's own chooser (`ChooseFoldersScreen`), as the device's and each server's are from
  Settings › Library folders. A folder inside one the library holds isn't added twice, and one the
  library holds inside a new one gives way to it, its books found through the new one at once, so
  they stay, even with the server out of reach (`FoldersDao.arrange`). On the device the chooser
  starts at the top of the storage, leaving out its Android folder, as the library doesn't look
  there, and the top's own books, as kendai names a folder by its own name and the top's is a
  number, as 0; it says a folder's gone, kept from kendai or unreadable in the device's words
  (`ChooseFoldersUiState.onDevice`). A device with more storage than its own, as an SD card, starts
  above them, with each storage to open, named as Android names it (`deviceVolumes`, from
  `StorageManager`), counted but not chosen whole, as for the main storage's top; Up from one's top
  goes back to them, and each one's Android folder is left out, and a folder kept open on a card
  taken out since opens the top instead. The first run's Add another folder opens it in the first
  run's place, its ViewModel kept in a store of its own that goes as it closes
  (`rememberViewModelStoreOwner`), and saving hands what's chosen to the first run
  (`ChooseFoldersViewModel.arrange`), which ticks each among its folders, counted without the
  folders left out inside it, and leaves those out as it adds them (`Library.addFolders`), those
  left out of a folder chosen again giving way to what's left out of it now. The
  chooser shows the folders
  where you are, each counted as it's listed, and, when the folder holds books itself, a first row
  to choose it with everything in it. Counting goes as deep as the library looks, so a folder shows
  the book files the library would find, each once however it's reached and never round a loop, as a
  walk goes (`Trail`), a folder's own books before the folders in it. It counts files, without
  reading them, while the library counts a book once however many copies of it there are, by its
  fingerprint, so the library can find fewer. What identifies each folder shown comes from its
  listing, or from what identifies the folder it's in, which the server is asked once for each
  listing rather than once for each folder. Inside a folder counted, the next four of its folders
  are listed while one is counted, so a server's answers don't wait on each other, though counting
  asks the server no more than four things at once, what identifies a folder too, as it answers them
  one after another anyway, the folder opened listed afresh, and what identifies it asked, each in
  its turn among them (`KeptListings.listAfresh`), as the last folder's counts may still be asked
  for as another opens. A listing asked for is waited for even once the count that wanted it has
  stopped, as the server answers all the same, and what a server lists is kept while the screen's
  open, the 20,000 entries
  listed last, two counts wanting one folder at once sharing its listing, so going back up, or
  counting a folder again once a tick's changed what's left out in it, doesn't ask again
  (`KeptListings`). On a server it stops past 999 books or 200 folders listed, those listed by then
  all counted, showing "999+ books", or "Too many folders to count" with none found yet; the
  device's folders, quick to list, are all counted. The folders shown are counted four at once,
  each shown as it's known (`countEach`), so a folder of many small folders doesn't wait for each
  answer in turn; once one finds the server's stopped answering, those still counting say their
  books are unknown, and the rest aren't asked about, as each would wait out the timeout. One that can't be looked in says so rather than that it has no
  books, and a folder that can't be listed says why (`ListingFailure`): the server didn't answer,
  the folder's gone or locked, the share it's on is gone, or the server turned kendai away as it's
  set up, which Settings can show. Those the library holds already are ticked, and TalkBack says
  why; their ticks show before their books are counted, so they can be unticked at once on a big
  server. Unticking one takes it out of the library as it's saved, as Remove in Settings does, its
  books, what's left out of it and what's hidden in it going with it, and ticking it again before
  then undoes that; one inside a folder chosen is left out of that too. Until 0.38.1 they couldn't
  be unticked there, which the owner found didn't work (2026-12-19). Any folder, at any depth, can
  be ticked or unticked (`ChooseFoldersUiState.ticking`, `unticking`). Ticking one chooses it with
  everything in it but what's left out inside it, and ticking one left out puts it back with what's
  left out inside it; ticking one unticked just now undoes that, leaving what's inside it as it was.
  Unticking one inside a folder chosen, or
  one the library holds, leaves it out, with everything in it: the library doesn't look in it, so
  its books don't join, nor are they fetched or read. A folder inside one left out can be ticked to
  choose it on its own, and becomes one of the library's folders. TalkBack says why a tick is as it
  is: in the library, in the library with the folder it's in, chosen with the folder it's in, left
  out, or left out with the folder it's in
  (`TickWhy`). Which folders the library looks through is one rule over its folders and those left
  out (`FolderTree`): the nearest of a folder and the folders it's in that's either decides, and
  what makes no difference, a folder of the library's inside one it looks through or one left out of
  a folder it doesn't, is dropped as the changes are saved. A folder's count leaves out the folders
  left out inside it, but for the library's folders in those, and is counted again as ticking or
  unticking it, or the folder open, changes them, keeping the count it had meanwhile; counting waits
  for the library's folders to be known. A folder with no books to count but something chosen or
  left out inside opens, so it can be changed. The button adds the folders chosen, "Add 3 folders",
  or says Save changes once any are left out, put back or taken out. What's chosen, left out, put
  back and taken out is
  kept in the `SavedStateHandle`, so it survives kendai being closed behind the user's back. Saving
  (`Library.arrange`) drops at once the files found where the library doesn't look any more, as
  taking out their folder would, keeping the books' reading data, and nothing on the server is
  deleted; a book kept offline that's on no server the library looks through any more frees its
  room, as it would be out of sight (`Library.freeKept`), and comes back, put back, just not kept
  offline; then the server is looked through, bringing back the books put back. A folder chosen
  inside one left out gives way as that's put back, as one inside a folder added does. A look under
  way when the changes are made may still find books in a folder just left out, so the look that
  follows clears them out. A folder taken out of the library takes the folders left out of it with
  it, but for those another of the library's folders still needs (`FoldersDao.removeFolder`), and
  folders are left out on each device, as the library's folders are. Remove in Settings › Library
  folders says so in the Kit's snackbar, "Books removed", with Undo, for ten seconds, or as long as
  the phone's accessibility settings ask for (`RemovedSnackbar`), each removal for its own while,
  even the same folder's, added back between (`RemovedItem.id`); Undo puts the folder back as it
  was, with the folders hidden in it and left out of it, the files found in it, so its books are
  back at once, even with its server out of reach, and the look that follows checks them, and the
  books missing from it (`RemovedFolder`, `FoldersDao.putBack`). One put back inside a folder added
  meanwhile gives way to it, as one added would. Its books kept offline that are on no other server
  keep their room until it's let go, so Undo puts them back still kept: once Undo isn't offered, as
  another folder's taken out, or the screen closes, they free it (`Library.letGo`, in the library's
  own scope, as the screen may be closing), but those found on a server the library looks through
  again by then, those with a file where it looks again, as in the folder added back meanwhile, or a
  folder inside it, as its next look finds them there, but not in a folder left out of it; and
  those another folder taken out keeps for its Undo, as the same folder taken out again. Until then
  they're written down, each taking out on its own (`RemovedFolder.id`), with where each book's
  files were (`TakenOutFolders`, `folders-taken-out.json`, as `KeptFromOldShares` writes its own),
  so those of a folder kendai ended before letting go, as when it's swiped away while Undo is
  offered, free their room as it next starts, but for those the library looks at again by then
  (`Library.clearLeftovers`, `TakenOutFolders.letGoLeftovers`). A folder is taken out and written
  down at once (`TakenOutFolders.takeOut`), so one let go meanwhile knows what Undo may still put
  back. Undo's time running out lets go only
  the folder it was for (`forgetRemoved` with its `RemovedItem.id`), not one taken out a moment
  later. Taking the folder out, and Undo putting it back, run in the library's own scope too
  (`removeFolderSoon`, `putBackSoon`), so a screen closed straight after still has them done, and
  letting a folder go never waits on one that was never taken out. Removing another folder offers to
  undo only that one. Settings › Library folders lists the folders left out of each of the library's
  under it, saying which folder each is left out of, with Put back. It opens after a new server is
  saved, or one moves to a new share, from Choose folders on a server's edit screen, which asks to
  save what's typed first if it would reach the server another way, as the chooser looks at the
  server as saved, and from Settings › Library folders, whose folders are grouped by place, as on
  the design's board, with one Add a folder after them all, a full-width button: it asks where the
  folder is, on the device or on any server, with folders or not, and goes straight to the device's
  folders while there's no server (`ChooseDeviceFolders`). A new server's ends on Home, which says
  how its books are coming in; any other goes back to where it was opened from, the edit screen
  keeping what's typed (`ChooseServerFolders.justAdded`).
- **Locations:** a path on the device is kept as it is, and one on a server as
  `server:<id>/path/on/it`, the server's top folder being `server:<id>`, which is never shown: it's
  named after the server. `Locations` is the file system over both: it sends a path to the device or
  to the server's own file system, connected on first use and let go when the server is changed or
  removed, then closed once no listing or file open on it needs it.

## Screens and navigation

One activity. The first run shows until the library has folders; then the three places, each with
its own Navigation 3 back stack, saved with the state of its screens and ViewModels. A screen opened
from a place, such as Settings › Reading defaults, covers the bar or rail; back from a place's first
screen goes to the library. The folder view's tab and way down are the library screen's own state,
so back goes up a folder before it leaves. So are the group open and Home's page after See all: back
goes up a group, or home from a page of Home's, and from a pinned group opened on Home, home again,
until you go up past it. A long press on a book starts choosing books, held in the library's view
model (`Choosing`), each by what it's known by (`keyOf`): a book that's the whole book, in every
view but Folders and in the search, by its fingerprint, so it stays chosen as a look finds another
file of it that it's then listed by, as a book is by its first file by path; in Folders, a file by
its path. The choice is in the view model's saved state as far as Android takes it, as it keeps
only a megabyte or so, which the paths of a few thousand books pass: every book listed as a mark,
which chooses what's listed again however many there are, so Select all always outlives kendai
being closed behind its back; another choice of up to 500 by their keys; a bigger one not at all.
A question about the books chosen holds them as they are as it's asked (`holdChosen`), kept by
their keys, never as a mark, so it's about those books, those of them still listed, if kendai
comes back to it, not every book listed by then; more than 500 aren't kept, and the question goes
with them. While choosing, Back stops choosing first. While not, each book row in the library ends
with More, as on the design's boards (`LibraryRow`), which chooses that book alone and opens the
actions sheet for it (`Opened.actAlone`). Closing the sheet without an action, or a question it
asked, ends that choosing too, a moment later, so a question answered acts on the book first; an
action goes on as it does from the selecting bar. The sheets and dialogs about groups are the
library screen's saved state (`Opened`, `Asking`), as are the actions sheet, Sort and view and the
questions their actions ask, so they stay as the screen turns, and as kendai's closed behind its back: it
comes back before the library's loaded (`LibraryUiState.loaded`), with no books chosen and no list
showing until it is, its folders read with the rest, so the sheets wait for it rather than closing.
The actions sheet offers what suits the books chosen, as on the design's Every action board, under
In kendai and Files: for one book, Details; Add to group, and in a group, Move to group and taking
them out of it; Mark finished, reading or new, Favourite or Remove from favourites, and Hide, as
they'd change them; Edit details, for up to 500, as their paths go with its screen (`BookScreens`);
and last Export highlights and notes and, in the seal's colour, Clear reading data, while the books
have something of either (`ChosenReading`), each asking once (`ReadingQuestion`, see The library);
Keep offline for those on servers that aren't kept or on their way yet, a job for each server;
Remove the offline copy for those kept, at once, as the server keeps the book, though a copy open,
as for a moment as it's shared or its download ends, is deleted only once it's closed, in the
background, as it may be closed on the main thread, or as kendai next starts, if Android ends it
first (a `.removed` stamp in the copy's folder), which a copy stamped so doesn't open meanwhile, and
which leaves a copy that's open, as a reader opened as kendai started may have; Share, for up to
500, and for one book Open
with… and Show in folder, which the folder view doesn't offer, but in its search, as it shows the
book's folder already (`OutsideActions`, see The library); converting;
and for one book, Clean up, for a PDF or a comic, Fix the details, for an EPUB, FB2, PDF or CBZ,
and Convert to UTF-8 and Read as a book, for a guide, each a screen that opens over the library
(`OneBookAction`). A server's book, converted, cleaned up or written again, is fetched first (see
Jobs), and the screen says so as it comes, as the reader does, in kendai's own look
(`WithServerCopy`).
Under Files too, for up to 500, each book by its files (`LibraryUiState.chosenFiles`, see Jobs):
Rename, which asks once (`RenameBooksDialog`), a name typed for one book given to each of its
files, each keeping its extension, which typed as well isn't doubled (`typedName`), and what no
card or server takes refused, or names from several books' details, as "Author – Title", or
"Author – Series N – Title", offered only when a book chosen has a series, a book's without one
named as it would be without (`Naming`, `nameFromDetails`), with one book's link to its series
name beside its link to "Author – Title", made fit (`cleanName`, `fittedName`, cut short between
characters as they're seen, so a letter keeps its accent and a flag its two halves); Move or copy
to…, a screen of its own (`MoveBooks`, with each book's paths); and last Delete, in the seal's
colour, with how much all their files free, which asks once what, how much and where
(`DeleteBooksDialog`), a row for each file with its place, and its folders too where a book has
several. Each starts a job (`FileChange`). The question open is saved with the actions for the books
chosen (`FileQuestion`, and `ReadingQuestion` for Export and Clear reading data), so it goes once
they're no longer chosen, as when kendai comes back without them, as it does to more than it keeps
or to books on a server out of reach: it's never asked of the next books chosen. Each of the sheet's
rows is at least 48 dp tall. Move or copy (`ui/move`) reads the books as the library shows them
(`Library.shelvedAt`, only the files chosen, a batch at a time, rather than every book's) and opens
where the first is, with a tab for the device and each server, as the Folders view has them, from
the top of the device's storage, or where kendai starts on a server: each folder in the one open
with the books it holds, counted as Choose folders counts them, the folder opened listed in its
turn among the counts (`FolderSuggestions.listAfresh`), and the way back up, each step at least 48
dp. Its foot says what goes into the folder open, and from where, as Delete names places
(`placesNamed`), with how much it holds; that the books with a copy there already, among their
files chosen or those the library knows, stay as they are, as do the other copies of those going;
and that the library doesn't look there, if it doesn't, as outside its folders or in one left out
of them (`Library.tree`). Copy here and Move here start one job for them all, a file of each book
going, or nothing if they're all there already. The folder open is its saved state, and the paths
go with its key, as Edit details' do. Convert to UTF-8 opened from the guide reader takes the
reader's place, as there's nothing to go back to there.

The keyboard resizes the window rather than panning it (`adjustResize`), so a screen with a text
field makes room for it: the server forms pad for the keyboard, and the reader's search keeps to the
safe drawing area. Sheets and dialogs have windows of their own, which do the same. A text field
brings back only its cursor, so a form's field (`KendaiField`) brings itself into sight whole,
label to hint, once the keyboard has stopped moving.

A job's notification opens the Jobs place, through an activity alias that isn't exported
(`ShowJob`), so no other app can ask for it; a converted job's opens its save sheet.

A book opens on top of the library's history and has the whole screen: Android's bars hide with
the reader's own and come back with them, and as the book is left. They come and go over the page,
which keeps no room for them, so it isn't laid out again as they do. In a split screen or a window
of its own, Android keeps its bars on the screen whatever kendai asks (`isInMultiWindowMode`,
followed as the window goes into one or out, which needn't make the activity anew), so there the
page, its footer, the read-aloud bar and the way back keep clear of them (`keptBars`):
the read-aloud bar's room counts the navigation bar under it. While it fades out, the page is
resized under it, so the reader stops reporting where it is then; the place it saves is the last
one the reader chose. A new font, size, spacing, margins or layout lays the page out again, and
Readium doesn't keep the place when it does. So the reader takes the page back to where the reader
last moved to each time it's laid out, until it settles or the reader moves on: a touch on the page,
a page key or a jump. The volume keys and an e-ink reader's page-turn buttons reach the open book
first, through the activity's key dispatch; the volume keys only turn pages while Settings ›
Reading defaults lets them. Android spends the first page key or arrow pressed after a touch on
giving focus to the first thing on the screen that takes it, if anything does, so the way back at
the foot of the page, as Start again, takes none, and the key turns the page (`BackChip`). While a
book of a kind Settings keeps the screen on for is open, the reader's view keeps the screen on
(`KeepScreenOn`), and the page bar says so. Readium 3.4 lets the first chapter turn back only while
it's more than half a screen from its start, and the last chapter turn on only while it's more than
half a screen from its end, so a swipe there past the middle of the screen would leave the page
between two screens. So once the finger is up and the page has stayed put a moment, a page of turned
pages resting between two screens slides to the nearer (`PageSettling`), or goes there at once in
e-ink; the next touch stops it, waiting or sliding, as the page is the finger's again
(`PageSettler`).

A reflowed book's page bar says how long the rest of the chapter takes to read: Readium's pages
left, which it counts a kilobyte of each chapter's share of the book's zip to, some 400 words, at
the reader's own pace (`Pace`). That starts as an average reader's 96 s a page, and each page they
read on from moves it a tenth of the way to the time that page took, from the turn that brought them
to it (`PageTimer`), shared by the pages of a screen that holds several. A page counts as taking at
most half as long again as the pace, and at least half of it, so one read slowly, or skimmed, moves
the pace a twentieth at most. It's kept in DataStore, one for every book: each page is learned into
the pace kept, in one step, so two books open at once both teach it, and each follows it. A page
read in under 16 s was skimmed and one that took over ten minutes was put down, so neither counts;
nor does a move back or a jump, the book laid out again, time out of sight, a page the voice reading
aloud turned, as it does while it plays or as it's skipped, or a fixed-layout book's page, which
isn't one of Readium's kilobytes.

The bars name the chapter the page is in, from the book's contents: the file's last line that points
at its start, else its first. Where a line pointing inside a file (`#scene-2`) starts is the page's
to say, so once a page has turned, or scrolling has stopped, and it stays put a moment, the page in
a file with such lines is asked (`ChapterOnScreen`). It counts the letters before the first text on
the screen, as a bookmark's words are found, and to the end of the last, those before each place the
lines point to, by its id or an anchor's name, and all of the file's (`textOnScreen`); once text is
past the screen, it only counts. The reader's view model keeps that with the pace
(`WhereaboutsGauge`), and with how far through the file Readium said the screen was: until the page
says where a screen the reader has moved to is, or if it has no text to say of, as a picture's page,
the screen is that much further on through the file's letters. The chapter is then the last line the
screen has reached, the deepest of those that start together. A screen that has reached none is in
the one before the file, as the end of a chapter split across files by size is, unless it's the
file's first and the file's first line starts on it, as when a chapter's number comes before the
place its heading is. The time left runs to where the next line in the file starts, that far through
the file's pages as its letters are, or else to the file's end. Until the page says, or if it has
none of the places, the file is in its first chapter to its end. The Bookmarks and Highlights tabs
and the search name a mark's chapter the same way, from the file read through once for all the marks
in it (`MarkChapters`): where its words are, as a find quotes them, a bookmark's by the first words
on its screen, or else as far through the file as it is, counted in letters, a find's as a mark's,
so both name the same chapter for the same words (`ChapterText.lettersBefore`). Words don't know
their screen, so the file's first screen is taken to reach as far as the page last said a screen
does that didn't reach its file's end, as a short file's, or a chapter's short last screen, says
less: to its end, if it's a file's first, or else as far as it holds, as screens hold about as
many; or, before the page has said, 800 letters, a little under a phone's at the size books open
at (`firstScreenBy`). Words before the file's first line, as a chapter's number before its
heading, are in that line's chapter within it, and the end of the chapter before further from it
(`wordsIn`). A
highlight just made is named by its own words at once, where the screen's text places the lines,
rather than by the chapter the bars name, which may be another on the same screen.

The guide reader is read beside a game, so it keeps its bar over the guide and Android's bars, as
the design's guide boards show, with a strip at the foot saying how far through it is and that the
screen is staying on. How far through counts from the line at the top, so the first screen is 0%,
and it's 100% once the end is on the screen. A tap in the middle swaps the strip for the page bar.
In a window shorter than 480 dp, as half a phone's screen in split screen, the strip goes, leaving
the guide the height. TalkBack reads the lines with words in them, a letter or digit at least, as a
bookmark's words are chosen, and passes over rules and pictures drawn in symbols; as it can't tap
the middle of the guide, each line offers to show or hide the page bar.

## Files

The file-system interface and its backends come from tansu, with their timeouts, reconnects and
errors the UI can explain. The SMB backend (smbj) and the SFTP backend (sshj) list a folder and open
a file to read from anywhere in it (sshj reading ahead for longer reads). Each keeps one connection,
opened on first use: one that fails at once is tried again for ten seconds, a little later each
time, and a call that finds it dropped is tried once more on a new one (`Reconnecting`). Anything
sshj or smbj throws that isn't the server answering counts as finding it dropped, as when an SFTP
request trips over one that broke as it was sent, which sshj leaves half-written; while a file is
read, it's that file's failure instead. An SFTP connection a file's request lost isn't used again,
as sshj says it's connected until it reads its end, and a request on it that trips over what it
left is lost with it. Connecting
has 20 seconds and each answer 30, for a server waking up or reached through Tailscale. Only the
network's failures are tried again. A login turned down, or let in only as a guest as Samba lets in
a name it doesn't know, a damaged private key or one kept on a security key, a guest turned away by
a server that signs every connection, and a server with no way of connecting in common are each
said at once. The server's form says what anything nobody foresaw was, rather than closing kendai.

Every change to a real file (delete, rename, move, copy, Clean up replacing a book, or sync) goes
through it. Each backend also finds one file, makes a new one to write from its start (`Sink`),
makes a folder, renames a file within its file system and deletes one; `Locations` routes them as it
does the reading side. None ever replaces what's there: making or renaming over a name that's taken
fails, saying so. Making and renaming aren't tried again on a new connection, as one that went
through before the connection dropped would then be found as a name taken; deleting is, as a file
deleted already is deleted enough. A file another has deleted but still has open, as an SMB server
says, is gone to a read or a delete, but to anything else it's a file in use. A write fails with
`Unwritable`, saying why: the name taken, the device or server full, storage that can only be read
(an SD card locked, an SMB share the login can only read, as the server says when it's opened, or a
server saying so), either of those, as OpenSSH says no more of them than that it failed, or
something else. A rename says when its target is on another volume, as the SD card is from the
device's own storage, or another server, which only a copy reaches, and says a file that isn't there
is gone, whatever's at its new name. Another of a server's disks is one too: SMB says so
(`STATUS_NOT_SAME_DEVICE`), but OpenSSH says no more than that the move failed, so an SFTP rename
into another folder that fails so is taken for one. A copy to a folder that can't be written in
then fails as it's made, as the rename would have. On the device a rename is `java.nio`'s move in one step, looked
for first, as java.nio does for a move that mustn't replace; SMB renames with the server told not to
replace; SFTP makes and renames without replacing, and as OpenSSH says no more than that it failed
for a name taken too, a name either fails on is looked up to tell it from the rest. SFTP sends a
file's writes without waiting for each to be answered, and finishing waits for them all, then has
the server put the file on its disk (`fsync@openssh.com`) where it can, as OpenSSH can; SMB's writes
are smbj's, each with the answer's 30 seconds. A file made as its job is cancelled is closed again,
so it can be deleted. A Clean up replacement is written to a hidden file first and renamed over the
original only once it's whole.

## Sync

Sync keeps the user's devices in step through a folder they pick on one of their servers, in
Settings › Sync (`sync/`, and `ui/sync/` for its screens).

- **The folder:** kendai keeps its files in a `kendai` folder inside the one picked, made by the
  first sync: one for each book there's something to sync of, one for the groups and one for the
  devices, each named `<key>.<hash>.json`, its key the book's fingerprint, `groups` or `devices`,
  and its hash the first 16 hex digits of the SHA-256 of what it holds. As a name says what its file
  holds, a listing alone shows what's changed since the last sync, a file is never written over, and
  two devices that make the same of a book write the same file. A file is written under a hidden
  name of its own first, `.<name>.<try>.<device>.part`, its try a number made afresh each time, and
  renamed once it's whole; finding its name taken by then, by the same file from another device, it
  deletes its part. A part a sync cut short left is deleted by that device's next sync, or one
  after, as a server can hold one a dropped connection left open for hours, as an SMB server can;
  each try having a name of its own, it's never in the way.
- **The files:** JSON, with a `version`, now 1, and each thing in them with when it changed (`at`,
  in milliseconds by that device's clock) and on which device (`device`, its sync id, made at random
  the first time it's needed and kept in DataStore, which isn't backed up, so no other device has
  it). A book's file has where each device left it, its bookmarks and highlights, each by its id,
  the status it was marked by hand, whether it's a favourite or hidden, its edited details but the
  cover, and when its reading data was last cleared. The groups' file has each group, by its id,
  with its name, the group it's in and whether it's pinned, and each book in a group. The devices'
  file has each device, by its sync id, with what it's called and what kind of device it is
  (`phone`, `tablet` or `ereader`), as it last said them. What's been taken away stays, marked
  `removed`, so it's taken away everywhere. They hold reading data and each device's name and kind,
  never anything of the servers or their logins. What's as it starts out isn't written, and what
  this kendai doesn't know is ignored, so a later one can add to them, though this one drops what it
  didn't know when it writes a file afresh; a change this one would read wrong comes with a new
  version, whose files it leaves alone, saying so, as it does a file it can't read or one over 16 MB
  (`LARGEST`), a book's with some 16,000 highlights. Kendai never writes a bigger one: a book whose
  file would be keeps what changes in it here, and says so, while its last file stays in the folder
  and what changes elsewhere still comes; so do the groups, said as the groups rather than counted
  as a book (`SyncProblem.GroupsTooBig`). Files are read and written a little at a time, never held
  whole, nor read into a tree of all of it, though what they say is held as it's merged, and each
  change to a book sends its whole file again. A file the server won't let kendai read, or that
  fails part-way through, as a lock or a disk error makes it, or that it won't let kendai take away
  once what it held is in another, is left too, and said. None of them stops the rest, though a
  connection lost stops the sync.
- **Merging:** thing by thing, the newest change wins, wherever it was made: each device's place,
  each bookmark, highlight, group and book in a group by its id, and a book's status, star, hiding
  and edits each as one. A tie goes to the higher device id, then to the one whose `toString()`,
  which says all it holds, sorts later, so every device makes the same of them (`Merging.kt`).
  Clearing a book's reading data takes away each place, bookmark, highlight and status changed
  before it, on every device; deleting a group takes away its books changed before. A group moved
  into one inside it, on two devices before either synced, makes a loop: the group of it moved
  last goes to the top, as if moved just after. The same place bookmarked on two devices before
  either synced is one bookmark: the one made first stays, and the other is taken away a moment
  after it last changed, on every device (`withoutTwins`). The one that stays takes the name the
  twin changed last was given, if either was, a moment after the last of them changed, so a name
  given or changed on one device before it synced isn't lost.
- **Clocks:** each change is stamped after the one it replaces, and anything new in a book after its
  reading data was cleared, a millisecond after if this device's clock is behind them (`stampAfter`,
  in `Stamps.kt`), so a change made to what a device has from another wins, whatever either clock
  says. Clearing reading data is stamped after all it clears, and deleting a group after it and its
  books last changed. Changes are taken as they're dated, however far ahead, as dating one again
  would let it beat what's changed after it. One that comes dated more than a day ahead of this
  device's clock, to a book, the groups or the devices that had none, only has Settings › Sync say a
  clock is wrong, as what's changed after it is dated after it, whatever the clocks say now. That's
  noted with sync's settings as it comes, before it's kept, and said beside how the last sync went
  till Settings › Sync has said it (`SyncSettings.ahead`), so neither a sync that fails as it goes
  on nor a problem said at every sync hides it. What that leaves: a change made on a device before
  it has synced one to the same thing dated far ahead loses to it, until real time passes that time,
  whether a clock far ahead dated it or it was stamped after one so dated, as a place read on from
  one is. Continue reading and Sort by Last read don't wait for that: they order books by when this
  device's clock saw each place and mark, as it was kept here or sync brought it, or by its stamp if
  that's sooner (`seenAt`, Room 16, a sync's places and marks seen as it began, and those it brings
  again as they were seen first), so a book read here after one stamped far ahead came is first. A
  book read or marked here once this device's clock is put back, after it was far ahead, and each
  sync as it starts, bring those it saw later back before then (`seenBefore`): together,
  keeping their order, to start just after the last it saw before them and end before now, so the
  book read now is first, and a book read on another device since, which the sync brings, comes
  before them. The time between them is kept, unless they'd run past now from there, when it's
  shortened to fit; a sync moves them in one transaction, so a place kept meanwhile isn't moved by
  what it found before. A file with a
  change dated past 2100 (`LATEST_STAMP`), which no clock anywhere near right makes, but a file
  made to win forever would, is left alone and said, so there's always a moment after a stamp; and
  none is written: a book, or the groups, with a change here dated so, as only a clock set past
  2100 makes, keeps what changes here, here, and its file there as it was, while what changes
  elsewhere still comes, and Settings › Sync says so (`SyncProblem.TooLate`). Where this device
  left a book is its own: what a file says of it never counts. Clocks a little apart only change
  which of two changes made moments apart wins.
- **A sync** (`SyncRun`) lists the kendai folder, then takes the books open, as their readers wait
  on what's been read elsewhere, the groups, the other books 200 at a time, and last the devices, as
  what matters least. When a book's only file there is the one the last sync kept, and the book's
  data here is as it was then, there's nothing to do (`sync_files` keeps, for each, that file and a
  hash of what it held here then, which are only ever a shortcut, as names say what files hold).
  Otherwise it reads each of the book's files there, merges them with what's here, keeps the result
  here in a transaction that merges again with anything changed meanwhile (`LocalData.keep`), writes
  it as a new file unless it's one of those read, and deletes the rest of those read. A file another
  device wrote meanwhile wasn't read, so stays for the next sync: two devices syncing at once lose
  nothing.
- **Kept here:** every change to a place, bookmark, highlight, status, favourite, hidden book,
  group, book in a group or edit notes when, and that it was on this device (`device = ''`, sync's
  own id going only in files). What's taken away is remembered in `removals`, but a highlight, which
  stays in its table marked removed; Clear reading data is remembered there too, and counts and
  clears every device's places, bookmarks and highlights of a book. Other devices' places are kept
  apart (`device_places`): while a book has no place here, it opens at the latest of theirs, and the
  library shows how far that is (`PLACES`); once it's read here, its own counts alone. A place is
  only kept here, and synced, once the reader reads on to another page, so opening a book, closing
  it or going into the background leaves its place, and when it was kept, as they were. A move
  within its page is kept apart, as where on the page the reader is (`PlaceEntity.spot`): the book
  opens there again here, but it never syncs, so the other devices keep the place they had. Kept in
  the place itself at the same stamp, it would leave this device and the book's file disagreeing at
  one stamp, so every sync would read the file again. A place kept here is stamped after the newest
  of theirs too, as it's read on from theirs, so a device that has no place of its own opens the
  book where it was read last, whatever the clocks say, as long as the device that read it last had
  synced before it read: one that hadn't stamps its place only after those it had. An edited cover
  stays on its device: only the words of an edit sync, and changing the cover alone keeps when they
  last changed. Removals are kept for good, as they're small.
- **Devices:** each says in the devices' file what it's called and what kind it is
  (`UserDevices.kt`): what Android calls it (`Settings.Global.DEVICE_NAME`), which the user can
  change, or else its maker and model; an e-reader if kendai knows its screen is e-ink
  (`EinkScreen`), a tablet if it's 600 dp across or more at its narrowest, and otherwise a phone
  (`deviceKind`). What kendai says of the device it's on goes by the same kind: "No app on this
  tablet opens CBZ files." (`deviceWord`). It says so again as it syncs once a day has gone by on its clock, so the others see it still syncs,
  or as soon as either changes, and only it does: what a file says of it never counts. A clock put
  back leaves what it said till the clock catches up. No device is ever taken out of the file, as
  one whose clock is far ahead would take out the rest; Settings › Sync lists this device, then by
  name those that have synced in the last 30 days by its clock, and counts them; a book read further
  on another device names it however long ago that last synced, unless it was forgotten. More ›
  Forget a device takes one off the list sooner, as one reset, reinstalled or given away
  (`Sync.forget`): it's said again a moment after it last said itself, with the kind `forgotten`,
  which the others take as they take any newer word of a device, and list it no more. An older
  kendai, knowing no such kind, still lists it, as one whose kind it doesn't know, and writes it
  again as it is. A device forgotten that still syncs takes that from the file, though it takes
  nothing else said of it there, and says itself again at its next sync, so it's back; and all the
  devices' syncs keep what they make of the file with what they kept, so one forgotten as a sync
  runs stays forgotten. A device reinstalled isn't told from a new one by itself. The file is kept with sync's
  settings (`SyncSettings`), and forgotten when sync moves to another folder or stops, as the
  devices that sync through one folder needn't through another; kept so it can't be read, it's none,
  as every reader asks, till the next sync keeps it again. Kendai 0.30 knew no such file, so it
  leaves it alone.
- **When:** as kendai starts, on pulling down the library, on Sync now, and once a folder's chosen;
  as a book opens, so what's been read elsewhere comes in, and as it closes, once its last place is
  saved (`OpenBooks`), and as kendai comes back into the front with a book open, which opens it
  again; and two minutes after a reader last kept a place, so turning pages syncs once they stop, or
  at once as kendai goes into the background, as the screen goes off or another app comes up, so a
  device put down mid-chapter has sent its place (`SyncMoments`). Out of sight, a book read aloud
  keeps a place as the voice reads on to each page, each sentence only moving where on the page it
  is, which waits as in front, all going as reading stops or pauses; any other place kept there, as
  a reader saves as kendai goes, goes at once. A sync that starts after a place was kept takes it,
  whatever asked for it, so a place waiting syncs no more once one has; one sync at a time, one
  asked for meanwhile following it, once (`Sync.syncSoon`, as `Library.lookSoon`). Changes made
  offline keep when they were made, so they wait for the next sync. Choosing another folder, or Stop
  syncing, cancels the sync running; stopping leaves what's on the device, and the folder's files,
  as they are. Choosing another folder forgets the places the other devices left, which that
  folder's sync brings back, so only its devices offer to go further. Whatever a sync trips over, its settings unreadable or memory run out too, ends that
  sync alone: the next one asked for still runs.
- **Trying again:** a sync its server didn't answer is tried again while kendai's in front, two
  minutes later, then twice as long after each that stops in a row, up to an hour (`retryWait`),
  till one goes through; kendai syncs as it starts too, so a try that was waiting as it closed
  comes then. Out of sight, where Android 11 to 13 phones without the cached-apps freezer keep
  kendai running, a try waits till kendai's back in front (`Front.inFront`, which stays so as the
  phone turns). It's timed by the clock, as a `delay` doesn't count time the device slept, so one
  whose time came meanwhile goes as kendai comes back, but waits no longer than it was to, should
  the clock be put back. A sync that found its folder locked, read-only or full, or went wrong in a
  way nobody foresaw, may need the user, so it's tried an hour later, three times at most till
  kendai starts again or the user taps Sync now (`HOURLY_TRIES`). A sync whose folder has gone, or
  that its server didn't let in, isn't
  tried again by itself, as only the user can mend it, and trying a login again and again can lock
  an account out. Settings › Sync
  says when the next try is, by the time of day, as a time doesn't change each minute to be said
  again. Stopping, choosing another folder, or a sync that goes through meanwhile tries nothing
  again.
- **Not a job:** a sync is small and quick, and never something to wait on, so it runs quietly in
  the app's scope rather than queueing behind a long Clean up, or showing a notification for every
  pull of the library. Settings › Sync says how the last one went: when it finished, and through how
  many devices, which it names, or what went wrong, in words (`SyncProblem`): a server that didn't
  answer, a folder gone, locked or read-only, a full server, or one that may be either, a login
  turned away, files a newer kendai wrote or that couldn't be read or replaced, books too big to
  sync or with changes here dated past 2100; and, beside that, a sync that brought in changes dated
  more than a day ahead. A folder kendai could look in but not change is read-only, though rights on
  an SMB share, or `sftp-server -R`, say it as no access; as OpenSSH says no more of a disk full, or
  one that can only be read, than that it failed, that's said as either. A change turned down for a
  reason kendai can't put into words, as for a file in use, is something that went wrong, as a bug
  is.
- **Choosing the folder** (`SyncFolderViewModel`) lists one server's folders a level at a time,
  from where kendai starts on it, as Move or copy does, saying when kendai syncs through the folder
  open already, from another device. It leaves that kendai folder out, the one with sync files
  in it, as syncing through it would make another inside; a folder of the user's own of that name
  is listed as any other.

## Jobs

Converting books, cleaning up a book, keeping books on servers offline, and deleting, renaming,
moving and copying books' files run as jobs.

- **`Jobs`** runs one job at a time, in the order they were started, converting a job's books one
  after another into a folder of its own in kendai's files, or downloading them into the books kept
  offline (see Opening a book), but for deleting and renaming files on the device, which take a
  moment and run in a lane of their own beside the rest, so they never wait behind a long job, such
  as a Clean up. A job holds its lane's turn while it runs (`Hold`), but for while a conversion
  waits for a PDF's password: it lets go of it then, so the next job in its lane starts, as
  keeping a folder offline does while nobody's there to type the password, and once the password's
  typed it takes the turn back, waiting, its card saying it waits its turn (`Progress.waitingTurn`),
  while another job has it. Paused or cancelled meanwhile, it stops at once, without the turn,
  and a run that ends lets go only of its own turn, so a job resumed as it stopped, running again,
  keeps its new run's. Two jobs never change one book's file at once: a job waits while another is running
  on one of its books' files, or one started before it is waiting to. Nor do two put files in one
  folder at once, as two picking a free name there could pick the same one: a rename waits while a
  move or copy into its folder runs, and the other way round. A job paused or cancelled lets one
  waiting for it start at once. A job can be paused, resumed and cancelled, and one that stopped can
  be tried again; each book that failed says why. A book paused halfway is converted again from its
  start, and cancelling throws away what the job made; a pause tapped after a cancel, while the job
  stops, doesn't take the cancel back. Anything a job trips over that nobody foresaw, as far as a
  page tree looping until the stack runs out, stops that job, its books left counting as damaged, or
  too big for the memory Android gives kendai, and the jobs after it still run.
- **Converting a guide to UTF-8** is a conversion into TXT that says the encoding the guide was
  written in (`Job.encoding`), which the journal keeps, so `Jobs` has the converter write it again
  (`Converter.recode`) rather than convert it. Its title says "to UTF-8", and the save sheet names
  it as its original, with "(UTF-8)" after it.
- **A server's book** is converted or cleaned up from its copy on the phone (`ServerCopies`): the
  one kept offline, or the one fetched to be read, or else it's fetched into the cache of books
  fetched to be read now, as a download to keep is (`FetchedBooks.download`), so Pause and Cancel
  take effect at once; it starts again from its start when the job carries on. While it comes, the job stays where
  the book starts and says how much of it has come ("Getting it from its server · 45%",
  `Progress.fetched`). The copy stays open while the job reads it, so the cache can't drop it. One
  changed on its server since the library looked is converted as it is now, and the library looks
  again; the job knows it by the fingerprint of the book it converted, so saving it in its place
  replaces that book, and its places come from it. One kept offline is converted from that copy,
  the book the library and the job knew, even if its server's has changed since, so the book saved
  from it is kept offline too, and saving it in its place finds the original changed. Clean up and Convert to UTF-8 aren't done on a
  book changed since: what was chosen for it, its pages or its encoding, was chosen for the book as
  their screens found it, which the job's book's fingerprint is, so the job stops, saying the file
  changed since the job was added (`ConvertFailure.Changed`), and the library looks again. So it
  does for a book on the phone changed in place before its job runs, or while it's paused, by
  another app, a sync or another Clean up saved in its place. The pages a paused Clean up made of
  the book as it was go then, as Try again can't use them; and a note beside the job's partial file
  has Try again say so at once, without fetching the book again, while its server's file is still
  of another size or time than the book the job was chosen for.
  A book that can't be fetched fails, saying why: gone, no room on the phone, or its server out of
  reach or turning kendai away ("Couldn't get it from its server", `ConvertFailure.NotFetched`).
- **Cleaning up** is a job for one book (`Job.cleanup`: the fixes, the pages in their
  order, each with its turns, and the details changed), written by `BookCleaner` into the job's
  folder as one file in the book's own format, or a CBZ for any comic. The pages it made, each from
  one of the original's, go into the journal with it, so the book's places can follow them when it's
  saved; an EPUB or an FB2, whose details are all Clean up changes, makes none, so its places stay
  as they are. A book saved in its own format, as one whose details alone are written is, keeps its
  page layout too. A picture to be the book's cover is copied into the job's folder as the job is
  added, so it's there however long the job waits. A pause carries on from the page it reached,
  as the pages it made are kept in the job's folder (`MadePages`).
- **Keeping books offline** is a job for one server's books (`Job.into` is null, `Job.from` names
  the server), run by `DownloadJobs`. Each book downloads into a partial file in the job's folder and is kept as soon as
  it's whole, so cancelling stops what's left and keeps what's kept. How much of each book on its
  way is safely on the phone (`Job.partlyDownloaded`, by the book's path) goes in the journal every
  16 MB and as it stops, so a pause, Try again or a job brought back after a restart carries each
  book on from there, whichever comes first then, as when Try again starts with a book that was
  passed over before, and the time left is guessed from this run's pace. Pause and Cancel take effect at once, even on a link that's gone
  bad, where a server can take until its timeout to answer: `FetchedBooks.download` copies in the
  background while the job waits for it, so the job can stop waiting. The copy it lets go of stops
  as soon as the server answers, closing the file it opened, and keeps no book once it's let go of,
  even if that answer was its last bytes: they're left in the partial file, all safely on the phone
  as `Job.partlyDownloaded` says, for a paused job to keep as it carries on, while a cancelled job's go
  with its folder. A download carried on into the same partial file waits for it to stop first. A
  book that's gone from the server, or that it can't read or won't let kendai read, is passed over;
  anything else, such as the server out of reach or removed, or the phone out of room or its storage
  failing, stops the job, saying why, as the rest would fail the same way. A job that kept some
  books ends as Saved, saying how many couldn't be kept. A book changed on the server since the
  library looked is kept as it is now, even with its old copy in the cache, and the library looks
  through the server again, as opening one does, so it knows the book by its new fingerprint.
- **Changing files** is a job for any books' files, on the device and servers alike (`Job.change`:
  delete, rename with each file's new name, or move or copy into a folder; `Job.from` names the
  servers it reaches). Which files a chosen book means is the library's choice
  (`LibraryUiState.chosenFiles`): in Folders a row is the file in that folder; in every other view,
  and in the search, a book is all its files. Delete and Rename list and change them all, each with
  its place, and Move or copy takes one (`MoveBooksViewModel.pickedFor`): one on the file system
  it's going to, as a move there is a rename, or else the one on the device, or else the first; the
  others stay where they are, as the screen's foot says. A book with a copy in the folder already
  is there, and stays as it is, so two copies of a book never go into one of the library's folders:
  in Folders, where a book chosen is the file chosen alone, the copies the library knows count too
  (`Library.copiesOf`).
  `FileChanger` changes one file at a time through `Locations`, and never writes over a
  file: a name that's taken, in any case, gets a number ("Kokoro (1).epub"). A rename whose new name
  differs from the old only in case passes through a hidden name, as storage that doesn't tell cases
  apart takes one for the other. A file moved or copied keeps its name, made one any storage takes
  (`portableName`), as a renamed one's is. A move within one volume is a rename; anything else,
  including a move to another of a server's disks, is copied to a hidden part file in the folder
  it's going to (`.kendai-<job>.part`), checked to be as big as the original and to have its
  fingerprint, its five samples rather than every byte, as reading a copy on a server back whole
  would fetch it all again, and given its name. Only then, for a move, is
  the original deleted, once it's found as it was when the copy began: one that changed meanwhile,
  in size or when it was changed, is kept, and so is the copy, the book saying so. A delete that
  finds it gone counts as done, as when a delete went through but its answer was lost. A delete that
  fails any other way deletes the copy again, but only once the original's found still there: if
  it's gone the move is done, and if that can't be found out, both are kept and the job stops. A
  copy that fails or is cancelled is deleted at once. The hidden file a book uses is written down
  before it's used (`Job.writing`), and if it can't be, as on a device that's full, the job stops
  rather than use one. A job stopped midway, by kendai closing or being killed, undoes it as kendai
  starts again, as its next run starts, or as it's cancelled: a part copy is deleted, and a file
  half renamed gets its name back. One a failure leaves, as a rename that can go neither on nor
  back, is undone before the next book, or else the job stops there, to undo it on Try again, which
  stops again while it can't. One cancelled or dismissed before then is kept in the journal's
  leftovers, and undone as kendai starts, until it is. A file already in the folder it's moved or
  copied into stays as it is. Each book done is written down at once. A change and a save of the
  same book's file wait for each other (`PathLocks`), and a save made to replace its book, finding
  it moved or changed meanwhile, doesn't. Delete, rename and move wait while the reader has the book
  open, saying so; a copy doesn't. A book whose file can't be changed is passed over, saying why
  (gone, not allowed, read-only, or anything else); a server out of reach or turning kendai away, or
  no room left, stops the job, as the rest would fail the same way, and Try again carries on with
  what's left. Its progress counts the files, a book's one by one ("Book 2 of 3"). Books moved out
  of the library's folders leave the library, as Move or copy's foot says, their reading data kept
  by their fingerprints, should the folder be added. A file change can be cancelled but not paused; one Android pauses, with every job at
  the end of a day's data sync, starts its book again. As each file changes, `FileShelf` tells the
  library at once, so it shows the new path without waiting for its next look
  (`Library.filesChanged`: a file where the library doesn't look, in none of its folders or in one
  left out of them, isn't one of its copies; it's decided with the library's folders as they are as
  the copy is put, in one transaction, so a folder giving way between can't leave the copy naming
  it), and once the job's done the library looks through the
  device and the servers it changed, so a look
  that read them before they changed can't leave them as they were. A book kept offline whose last
  file on a server goes, deleted, moved to the device or moved where the library doesn't look, frees
  its room. Its places, bookmarks,
  highlights, groups, status, star and edits stay with its fingerprint, as when a file goes any
  other way, so the book comes back with them wherever its file turns up again.
- **The journal**, `jobs.json` beside the jobs' folders, is written after each change, synced to
  the disk before it takes the old one's place, and read as kendai starts, off the main thread. It
  holds the jobs, and the leftovers: change jobs cancelled or dismissed while a file was still under
  a hidden name, kept until that's undone. A job kendai was closed in the middle of comes back
  paused, keeping the books it had converted whole (each is synced to the disk before the journal
  counts it, and checked against its size), and one waiting to be saved still waits. Saved and
  stopped jobs are kept for a week, but for one with a file still under a hidden name, which stays
  until that's undone; files no job owns are cleared away before any job starts. Jobs are numbered
  by the clock, so a number is never given twice, even across restarts, nor one a leftover has.
  Each job is read on its own, so one this kendai can't read, as one an older kendai kept
  differently, is left out, not all of them. Enums and kinds of change are written by name, so a
  test (`JobsJournalTest`) holds every name the journal has written: one renamed keeps its old name
  with `@SerialName`, or the jobs written with it couldn't be read.
- **`JobService`**, a data sync foreground service as in tansu, keeps kendai running while a job
  runs, waits or is being saved, with the progress of the job running: one waiting for a password
  first, as it waits for the user, else the one at work, the one started first when one runs in
  each lane, in a notification with Pause (but for a file change) and Cancel, changed at
  most once a second; and while a book comes from its server to be opened, with its progress, when
  no job is running. It stops once nothing is left to do, leaving a notification saying how the last
  job ended, unless kendai is on the screen; there, the Jobs tab's badge counts every job that isn't
  saved yet, and TalkBack says how each job ended as it ends (`JobEndings`). Each job's notification
  opens that job, and goes once the job is saved or thrown away. A job started just as the service
  stops keeps it going. Android won't start the service while kendai is off the screen, as when a
  save waiting its turn starts after the user leaves; the work carries on anyway. Android 15 caps a
  day's data sync: when it's reached, the jobs pause, to be resumed by hand.
- **Saving** (`SavedFiles`) first checks where each book goes: a name asked for must be free, and
  the others take their originals' names with the new extension, made free with a number
  ("Kokoro (1).epub"). Each file is copied under a hidden name, synced to the disk and given its
  own with a move that won't replace a file that took the name meanwhile. An original being
  replaced is removed only then, and if it can't be, the new file goes again; an original that
  changed since it was converted isn't replaced at all. A book replacing one in its own format, as
  a cleaned-up PDF does, keeps the original's name: once it's whole under its hidden name, it takes
  the original's place in one move. Each saved book is written down before
  its converted copy goes, takes its original's place with it, and the library looks again; a
  library that can't take note, as when the device is full, doesn't undo the save. A job being
  saved can't be cancelled or discarded, and saves run one at a time.
- **Saving on a server**, next to a server's book or in its place, goes through `Locations`: the
  names in its folder are listed to pick a free one, in any case, and the book is copied to a
  hidden name of that try's own there, `.kendai-saving.<random>.part`, checked to be as big as the
  book and to have its fingerprint, and renamed, taking a number if the name was taken meanwhile,
  unless the user typed it. Each try has its own, as an SMB server holds a file that a dropped
  connection was writing open for hours, so it can't be written again or deleted till then, and as
  another phone can be saving in the same folder. One a failure leaves is deleted after it, if the
  server answers, even when the save's coroutine is cancelled, and any left there a day or more
  before the next save in that folder go as its own is made, as none still being written is that
  old: told by the server's clock, from when its own was made, as a device's own can be a day or
  more ahead and take a copy another device is writing for one left. An original replaced is checked unchanged again once its
  book is uploaded, as that can take minutes, and deleted only once the book has its name, one
  already gone counting as deleted. If the delete fails, the new file goes again, but only once
  the original's found still there: one that's gone was deleted, its answer lost on the way, and
  one that can't be found out about stays with the new file, and the save fails. Each name a book
  is about to be given on its server is written down in the job first (`Job.placed`), so a try
  whose rename or delete loses its answer, or that kendai stops between the two, leaves the book
  where the next finds it: saving again, under a name the user didn't type, carries on with that
  file, if it's still there whole and in the folder the book's saved in, rather than saving the
  book there twice. A rename whose answer is lost is tried once more, unless it went through. As a server can't rename over a file,
  a book replacing one in its own format is saved under a numbered name first, "Scan (1).pdf", and
  takes the original's name once that's deleted: never under a hidden name alone, and if the name
  can't be taken back, it stays numbered. One whose original has gone takes its name at once, as a
  book saved by hand in place of one deleted meanwhile is saved all the same; a job saving by
  itself doesn't bring a book back. An original is checked unchanged by its fingerprint, read on
  the server; one that can't be read to tell isn't replaced. A server out of reach, or dropping,
  fails the save, saying so, with no half-written book left behind, and saving again starts again.
  The book saved stays on the phone, offline if its original was kept so, or else with the books
  fetched to be read (`ServerCopies.keep`, `FetchedBooks.keepSaved`), so it opens without being
  fetched back, and the library looks through its server. The save sheet names a server's folder
  as "NAS › Books".

## Read-aloud

Readium's speech reader (`AndroidTtsNavigator`) reads the Readium formats aloud, EPUB (fixed-layout
ones too) and the FB2 and Kindle books converted to it, driving Android's `TextToSpeech` a sentence
at a time, and PDFs and guides through books made of their text (below). Comics have no text to
read. `ReadAloud` keeps the one book being read (`Speech`) for all of kendai, and
`ReadAloudService`, Media3's session service around the speech reader, keeps it going while kendai
is out of sight, with its controls in a notification, on the lock screen and on headphones, where
previous and next go a sentence back or on, and Play plays as the reader's does (`SentencePlayer`).
`Speech` drives the speech reader through `SpeechReader`, which tests stand in for. The
notification says who the book is by, as it names its author, or no one: Readium leaves out an
author a book doesn't name, which the phone's media controls can then show as "null".

- **Voices** are the device's own (`Voices`): those that read the book's language on the phone
  itself. A voice that needs the internet, or whose data isn't on the phone yet, is left out, so a
  book's text never leaves the phone; kendai brings none. A book that doesn't say its language, or
  says "und", is read in the phone's. Android doesn't say whether a voice is a man's or a woman's,
  so the voice sheet numbers them and plays a sample of each, pausing the book, which reads on as
  the sheet closes. The speed is kept for every book, and the voice for each language. A language
  with no voice on the phone says so, with a way into Android's text-to-speech settings, and so
  does a page with no text after it, as a last page that's only a picture. The voices are found
  again as the sheet opens, and as Settings › Reading defaults comes back, as more may have been
  added in Android's settings: the engine is asked away from the main thread, as it's a call to
  another app, and the sheet's words, "Looking for the voices…" until they're found, are a polite
  live region, so TalkBack hears them found.
- **Where it starts.** Reading starts at the page on the screen. A script in the web view showing
  it (`PageOnScreen.kt`) counts the letters before the first line that's mostly on the screen, and
  `startOf` (`PageInView.kt`) finds the paragraph holding that letter in the chapter's HTML, with
  jsoup, starting the speech reader at it by a CSS selector. The speech reader starts only at a
  paragraph's beginning, so a page that starts part-way through one is read from the page before,
  which the page turns back to. If the page can't say, the paragraph is estimated from how far
  through the chapter the page is, counting the text as the speech reader reads it.
- **Following the voice.** The sentence being read is marked with a decoration, and the page turns
  or scrolls to it as it starts. Readium's `goTo` hides the page until it's there, which would
  flash on every sentence, so kendai finds the sentence on the page with a script of its own and
  turns or scrolls the web view itself, as far as it takes; `goTo` is left for a sentence in a
  chapter that isn't on the screen. A web view's scripts see the page as it was last drawn, a
  moment behind a turn or a scroll, so the page is asked only once it has drawn where it is
  (`postVisualStateCallback`), and scrolling distances are counted in the screen's pixels, so a
  page made shorter that hasn't heard of it yet still answers right.
- **The mark** (`PageMark`, which marks the words a search found too) blends into the page,
  multiplied into a light one and screened onto a dark one, so the text stays as crisp as the
  rest; in e-ink it's a black underline. ReadiumCSS
  makes everything see-through, with `!important`, where the book's colours give way to the look's,
  so the mark's own styles are `!important` too.
- **Room for the bar.** While a book is read aloud, the page sits above the read-aloud bar, whose
  height is known at once, measured without the system bars. In a window on its side, or one less
  than 480 dp high, as half a phone's screen, the bar is compact (`compactBarIn`), for books, PDFs,
  comics and guides alike: one row, the timer and speed to one side of the buttons and the voice
  to the other, where it's 700 dp wide inside its margins, as a phone on its side is; otherwise the
  timer, speed and voice over the buttons. Making room lays the chapter's pages
  out again, and Readium passes through other pages on the way back, so a picture of the page
  (`drawToBitmap`) stands in until the reader is back and the web view has drawn, for 2 seconds at
  most, and the same as the bar goes. Scrolling text needs neither: it shows a little less of
  itself, or more.
- **Keeping the place.** `PlaceKeeper` takes the reader back after anything that lays the pages out
  again, a new look or the bar: it watches what Readium's reader shows, waits for it to stay put and
  goes back to the sentence being read, or the reader's place, as many times as the layout moves.
  The page isn't turned to each sentence meanwhile, as that would look like the page moving.
  Touching or turning the page lets go of it: laid out again, it keeps to where the reader went, and
  it goes back to the voice at the next sentence. So a link followed while listening, as to a note,
  is a look: the voice reads on where it was. It's the same as the book opens: Readium goes to the
  reader's place as the page is first laid out, in a font standing in for the reading font, and
  keeps that offset as the font comes and lays the page out again, which can be a screen before, and
  the first screen of the chapter for a place on its second. So the page goes where the book opened
  at once, and again as it moves, till the reader moves from there
  (`ReaderUiState.Reading.openedAt`), as turning the phone after shouldn't take them back.
- **Fixed-layout books** show each page whole, so reading starts at the top of the page on the
  screen, or of the first of two, and the book turns to each sentence's page with Readium's
  `goTo`, which leaves a page that's shown already be. Making room for the bar only fits the pages
  smaller, so neither a picture of the page nor `PlaceKeeper` is needed. A page the reader turns
  to while listening is a look too: the book goes back to the voice at the next sentence.
- **PDFs** are read by the same speech reader, from a publication made in memory of the PDF's text
  (`SpokenPdf`): the PDF's pages in parts of XHTML, a hundred at most, each holding the sentences of
  as few pages as that takes, and made as the speech reader comes to it. Converting the whole PDF
  into an EPUB, as the library does, would take as long as that before the first word, and only
  parts made of its own text say which page each sentence is on. The paragraphs are the
  converter's (`PdfParagraphs`), from the lines it reads (`pdfLinesOf`), found with three pages
  either side, as a running head is told by coming back and the text by its size, except that one
  running over a page is split where the page ends, so each sentence is on one page; the pages
  found lately are kept, as many as the part being read, 20 pages without text and the next part
  with text take, and a page kept is found without waiting on one being read. Each paragraph is
  split into sentences as the
  speech reader splits them (Readium's `DefaultTextContentTokenizer`), and each sentence is a
  paragraph of its part's XHTML, whose id names its page and its place there, as the speech reader
  only starts at a paragraph: so it can start at any sentence, and kendai knows the sentence it
  reads first, which Readium doesn't say after a jump. Half of a letter outside Unicode's first
  plane on its own, as a broken glyph's can be, is left out, as Readium would read it as a question
  mark, which ends a sentence. Readium unescapes the text it reads once more than XML does, so the
  pages' ampersands are escaped twice. A PDF doesn't say its language, so it's read in the phone's.
  The notification names it, by its author as the library lists it (`Library.shownOf`). Read-aloud
  reads the cover the library shows for it, or with none it can read, as for a PDF opened from
  outside the library's folders, draws its first page small (`firstPageSmall`), and hands it to
  Media3 as a picture, as the phone's media controls can't read the file kendai keeps it in, made
  once and only for what's being read (`SentencePlayer`): given to each part, Media3 would keep a
  copy of it for each, which for a long PDF would be tens of megabytes. Whether the S24's media
  controls show it is still to see (see [plan.md](plan.md)).
  - **Where it starts.** Reading starts at the top of the page on the screen, the first of two, or
    of the first page after it with text, the 20th at most (`SpokenPdf.MOST_EMPTY_PAGES`: a
    book's photographs take 8 or 16 pages, with a blank page or two around them). Without text
    there, as in a scan, it says which pages have none (`ReadAloudTrouble.NoTextOn`), or that
    there's none to the end of the PDF, without starting a voice. A jump
    while it reads holds the voice, and it reads on from the top of the page jumped to from the
    contents, a bookmark or the slider; from the start of the paragraph that holds a search's find,
    found by its letters as a sentence is (`saidRange`); and after Back, from the sentence it was
    reading where the jump started. A jump while it's still starting starts it there instead. A
    stop as a jump finds where to read on, as from the notification, stops the jump too, so the
    voice isn't sent on, nor does it say there's nothing to read.
  - **Pages without text.** The speech reader looks for text a page at a time, each read through
    PDFium, and before it starts it reads back to the sentence before where it starts, so a scan's
    hundreds of pages would each be read before the first word, or before it gave up. Pages more
    than 20 before where it starts read as empty, and so do those after 20 in a row without text as
    it reads on: it stops there. If the PDF has text after them, it says the page it stopped after,
    and to turn to where the text starts and read aloud again (`SpokenPdf.gaveUpAfter`,
    `ReadAloudTrouble.NoTextAfter`); if not, that's the PDF's end, and reading ends quietly, as
    there. That's said only once the voice has read to the end (`Speech.ended`): the speech reader
    reads a sentence ahead, so it gives up a sentence early, and a stop from the notification, the
    lock screen or a headset in that sentence says nothing. The text is looked for then
    (`SpokenPdf.goesOnAfter`), a page at a time to the end, by reading's own rules, so plates that
    only say their pages' numbers have none; the look finds its pages apart from reading's, so the
    pages kept for reading stay. PDFium opens each page, keeping the pages and search waiting, so it
    looks through 200 pages at most, and a PDF with more after them is taken to go on; it stops
    looking once reading aloud starts again, jumps or stops, and says nothing if read-aloud has said
    something else meanwhile. A page PDFium can't open has no text, as for reading; anything else
    going wrong stops the look, and only the kind of failure is logged. However the voice stops,
    reading stops, pages read ahead too: every page reads as empty then, so a speech reader still
    starting, which isn't cancelled part-way, gives up at once.
  - **Marking and following.** Each sentence's locator names its page and sentence, where it's
    found after the text that comes before it, and then in PDFium's text of the page by its letters
    and digits alone (`drawnRange`), as that's what's alike between the two: read aloud, words
    broken across lines are whole, ligatures are spelled out, running heads are left out and a drop
    cap is back at the start of its paragraph. Where those letters are on the page more than once,
    as a short sentence's can be, it's the place with the most letters alike around it. It's marked
    as a search's words are, where PDFium draws it, a box for each line it's on, through its
    punctuation, as its quotes and closing full stop, where the page has the same beside its
    letters. The voice's moves, to each sentence it reads on to while it plays, or that it's skipped
    to, from the reader, the notification, the lock screen or a headset (`SpeechState.skips`), are
    counted (`VoiceAt`), and the pages follow each once: scrolling, they bring the sentence's first
    line a third of the way down the screen, with as many of its lines after it as fit
    (`PageColumn.toFollow`), so a sentence that runs on into the next column is followed where it
    starts, unless that's on the screen already (`PageColumn.shows`); turned, they turn to its page
    unless it's shown. A move the reader is making finishes first: a finger on the pages, from the
    first down until the last is up (`Zoomable.touching`), as in e-ink a swipe turns the page only
    as it lifts; a fling; a double tap's zoom; or a turn sliding. The screen keeps the last move it
    followed as it's made anew, so turning the phone doesn't take the pages back to it; a move made
    while kendai was out of sight is followed as it
    comes back. The place follows the voice's page too, zoomed in as the reader had it, so it's
    kept even if Android stops kendai in the background meanwhile: pages made anew for another
    opening of the book go where it opened (`PagesUiState.Reading.opened`), not back to where they
    were. Once reading ends, the last sentence is no longer marked but its page is the one shown. A
    jump is no move, as the pages go there with it: the mark goes at once and comes on the first
    sentence there. Readium can say the sentence it read on to, or was skipped to, before a jump
    even after the jump is made, so each start and jump is a turn, and each sentence's id says the
    turn the speech reader was started or sent in, whenever its part is read: one from an earlier
    turn isn't found, nor one still being found as a turn starts. A page's text, and its letters,
    are kept for the few pages marked lately, so PDFium is only asked where each sentence is drawn.
  - **Its cost.** For each word it says, Readium works out where it is on the main thread, going
    through the publication's parts from the first to the word's: read a page to a part, a word on
    page 5,000 took 2.2 ms of the main thread on the emulator, against 15 µs on page 1. And it
    reads a part whole before it goes on into it, the voice silent meanwhile. So a PDF is read in
    at most 100 parts, a page each under 100 pages, or, past 1,000 pages, in parts of 10
    (`SpokenPdf.MOST_PART_PAGES`): each part before a word's costs it about 0.44 µs on the
    emulator, so a word at the end of 5,000 pages, in the 500th part, costs about 0.2 ms. As each
    part is first read, the pages after it are read in the background: those of parts without
    text, which the speech reader goes through before it says the sentence before them, and of the
    next part with text, as far as reading looks for text. So the voice doesn't wait at a part's
    edge, nor at a run of pictures. A jump or a stop cancels that, and a page that can't be read
    ahead is left to the speech reader, which says reading failed as it reads it; only the kind of
    failure is logged, as what it says can hold the page's text. Reading starts or jumps once its
    part's pages are read, 10 at most, with up to 20 before it, as the speech reader looks back
    for the sentence before, and the next part's if it starts at its part's last sentence. kendai
    finds a sentence's part from its page at once.
  - **The rest of the page reader.** The read-aloud bar takes the footer's place under the pages,
    which keep room for it, and the bars go as reading starts. A page PDFium can't open has nothing
    on it to read.
- **Guides** are read by the same speech reader, from a publication made in memory of the guide's
  lines (`SpokenGuide`): its lines in parts of XHTML, each made as the speech reader comes to it.
  The speech reader reads a part whole before it goes on into it, in a time that grows as the square
  of the part's sentences, as Readium looks through the part for each one's selector, and finds the
  part each word is in by going through them from the first. Parts are planned from the index,
  before their text is read, so rather than counting sentences, a part holds 300 lines or 8 KB at
  most: about 300 sentences where they're short, as a walkthrough's are, or a table's rows, a
  sentence each. The next part is read ahead in the background, which a jump or a stop cancels; a
  part that can't be read ahead is left to the speech reader, and reading ahead stops until reading
  starts again or jumps. A part that can't be read, as once the file has gone, stops the voice,
  which says so, rather than being passed over, as Readium passes over a part it's told it can't
  read. A part ends after a blank line near its end where there's one, so a paragraph isn't split
  between two. A sentence running over a part's edge is the part's it starts in. Each part reads the
  lines around it too, as far as a line without words, where a paragraph ends, or 1,000 letters and
  two lines more, twice as many as are said at once: so its first and last sentences are found as
  they are in the whole guide, and a sentence running on past those lines, too long to say at once,
  is broken at the edge, so the parts on either side find the same pieces of it wherever it starts.
  Reading from a part's first lines looks in the part before for a sentence running on into them.
  Lines without a letter or a digit aren't read, as rules, blank lines and pictures drawn in symbols
  are, nor are banners drawn in letters and numbers: three lines or more in a row, half of whose
  words or more are strokes in ASCII rather than words. Most banners are drawn in d, P, Y, b, o, O
  and 8, so a word of only those is a stroke with a backtick, or a double quote between letters, as
  `88"Yb` has, two tildes, as `88~~~b.`, or ending in a capital after a small letter, as `dP`; so is
  a word going from letters to 8s and back, as `d88P` and `MM88MMM`, but not one with other digits,
  as a code, a time or a level has; and 8s over and over, even twice, an o, as `888` and `ooooo`, or
  a bar of one letter in both cases with a capital at both ends, as `MMmmmmMM`, but not a word drawn
  out, as `Mmmm` and `Zzzz`. Banners drawn in other letters draw stems of a capital over and over,
  as `HH` and `EEEEEEE`, which a move, a rank or a numeral can be too (`AA`, `SS`, `III`), so a line
  of those looks drawn only if every word on it is a stroke or a stem, and it has two at least.
  Fewer lines are read however they
  look, as is every number, code, move and letter in a line of words, as a code lost is worse than a
  banner read aloud, and so are the serifs some fonts draw over and under their letters, as
  Georgia11's `7MMF'` and `.JMML.`, which look like codes. A row of marks in a line of words, which
  the speech engine would name one by one, is read as a gap: the same mark three times or more, as
  a rule beside a heading or an arrow drawn long, `--->`, or a dot four times or more, as three are
  an ellipsis, with single spaces between them or none and any arrowheads at either end; and a
  table's lines drawn in box drawing. Not `!` or `?`, which end a sentence however many there are.
  The lines with words make paragraphs, as a guide's lines are wrapped to its width. A line split
  from the one before as too long goes on from it, without a space where it was split between
  letters, as in Japanese. Otherwise neither of two lines carries on the other if either has gaps
  between columns, three spaces but in a justified line, a tab or four dots, as a table's rows and
  the contents' lines do, even in lower case (a tab is seen as a gap, as the spaces it makes on the
  screen aren't always three), or three spaced
  dots or a bar in a line that looks like a table's row, as a sentence can have them too, as an
  ellipsis or a choice: with two of them that don't overlap, as a leader of spaced dots holds
  however long it is, or one lined up with one on the line before or after, spaced dots to a column
  either side, as the words before them, odd or even in length, leave them; and a line carries on
  the one before if it starts in lower case, or if the one before is full, three quarters of its
  paragraph's width or more, rather than short, as a heading's or a list's line is. A justified
  line has its words spread out to fill it: four gaps between them at least, none more than a space
  wider than another, one after a sentence's end counting a space less, as typists left two there,
  and fewer than half its words starting where words on the line before or after do, as a table's
  columns line up even where they're spaced out evenly. A line's
  paragraph is as wide as the widest line within two lines of it, or half the guide at least, so a
  part wrapped narrower than the rest runs on too, and a long line far away doesn't count: every
  part judges a line the same, whatever lines it reads around it. A word hyphenated at a line's end,
  a letter and a hyphen before a line starting in lower case, is said whole, and marked on both
  lines. Each paragraph is split into sentences as the speech reader splits them, a long one in
  pieces of 500 letters at most, broken at a space, as the speech engine can't say more than a few
  thousand at once. Each sentence is a paragraph of its part's XHTML, whose id names the line and
  letter it starts at, so the speech reader can start at any sentence and kendai knows the one it
  reads first; and each start and jump is a turn, which every id names too, so a sentence Readium
  says it read before a jump isn't taken for one read since. The sentences of the four parts read
  lately are kept. A guide doesn't say its language, so it's read in the phone's.
  - **Where it starts.** Reading starts at the sentence holding the start of the line at the top of
    the screen, which can begin on a line above the screen, or the first after it; with none from
    there to the guide's end, it says so without starting a voice. A jump, from the sections, a
    search's find, a bookmark, the page bar or a section's code, holds the voice and reads on from
    the line it jumped to, though the screen can't bring that line to its top, as near the guide's
    end, or from the sentence holding the words a search found; with nothing to read from there,
    reading stops, saying so. Back reads on from the sentence the voice was reading where the jump
    started.
  - **Following the voice.** The view model finds each sentence the speech reader says it reads,
    and counts the voice's moves to new ones, kept while Android stops kendai (`GuideVoice`); the
    sentence a jump starts at is marked, but isn't a move, as the jump has taken the guide there.
    The screen follows each move once, keeping the last it followed as it's made anew
    (`GuideFollower`). A sentence all on the screen stays where it is; otherwise its first row
    comes to the top, unless it's there already, the sentence longer than the screen. The way back
    after a jump floats over the foot of the screen, so a sentence under it isn't all on the
    screen (`GuideFollower.covered`): it comes to the top too, as in a window half the screen's
    height the way back covers a good share of the guide. One on the
    screen, if only in part, is slid to, or moved to at once in e-ink; one elsewhere is gone to at
    once, as near as how many letters a row holds tells, and then exactly, once its line is set, as
    the screen keeps how each of its lines is set (`SetLines`). Zoomed in, the zoom stays, and the
    guide pans to the sentence's start if that's off the screen, bringing it to the left margin, or
    to the right edge in words that run right to left, which start at their right. Following waits
    while a finger is on the guide, seen before what's under it takes it, and for a fling or a turn
    to finish. While kendai is out of sight, the place follows the voice to a line that isn't on the
    screen, zoomed in and across as it was, so the guide opens there again, even after Android
    stopped kendai: the screen made anew for another opening of the guide goes where it opened, not
    back to where it was (`GuideScroll.saver`).
  - **The mark** is the one words a search found have, bold and underlined in e-ink, over the
    sentence's letters on each line it's on.
  - **The rest** is as a book's: the read-aloud bar under the guide in place of its strip, the
    notification and the lock screen, the volume keys, from the moment reading starts, and the sleep
    timer. Leaving the guide stops reading. Once the voice stops, from the notification or at the
    guide's end, the guide stops being read for it, and a jump still finding where to read on from
    is let go, so the voice isn't sent on, nor told there's nothing more to read. Any book's voice
    stopping, as from the notification, stops read-aloud starting too, so no voice starts after it.
- **The rest of the reader.** A jump, from the contents or the slider, holds the voice and reads on
  from the page it lands on. Leaving the book stops reading. The volume keys set the volume while a
  book is read, rather than turning pages, and a sleep timer pauses it after 15 to 60 minutes,
  counting on if it's paused sooner. A voice that fails stops reading, and Play tries again, even
  on the last sentence, which Readium's speech reader says has ended at once after it says it
  failed: the speech engine kendai gives it says whether the sentence it said last failed
  (`WatchedEngines`). Read-aloud shows it failed for as long as the speech reader stays at that
  end, however it's played again, from kendai, the notification, the lock screen or a headset, or
  until a jump passes over it (`LastSentence.failing`); a jump while it still means to play reads
  on from where it lands, as at its end the speech reader reads from where it's sent only once
  it's played. A jump while the book is paused, as by headphones unplugged, a call or the sleep
  timer, is kept until it plays, from kendai or outside it (`Speech.jumpedTo`), with the sentences
  skipped on or back meanwhile, and only then sent, and skipped: the speech reader is played
  before it's sent somewhere, as sent first, and played while it's still finding where it was
  sent, it would start the sentence there twice. Without a jump, a sentence is skipped at once.
  A PDF and a guide know their sentences (`KnownSentences`), so they find one skipped to after a
  jump meanwhile themselves (`SentenceSkips`), and mark and follow it at once, as they do where a
  jump lands, and the book reads from that instead (`Speech.waitingJump`); those skipped before
  from the notification, the lock screen or a headset, which the voice keeps, count from there
  too (`Speech.takeSkipsAfterJump`), as reading on from it would forget them.
  Readium's sentences end at titles and initials too, as at "Mr." in "Mr. Holmes"; kendai joins
  those to the next (`sentencesIn`): English's titles and French's, German's, Spanish's,
  Portuguese's, Italian's and Dutch's, and a capital on its own, but not the last of letters with
  stops, as in "U.S."; nor before a word that sentences in the book's language often start with,
  or the phone's for a PDF or a guide, which are read aloud in it, as English's "Then", "It", "The"
  and "He" (`OPENERS`), so "Press A. Then press B." and "He lived on Baker St. It rained." are two
  sentences each, as a paragraph's last sentence ending on one is; but after a title, such a word
  followed by another capitalised word starts a name, as in "Dr. He Jiankui" or "Mr. And Mrs.
  Smith". Other abbreviations, as "etc.", end a sentence before a capital, as they
  mostly do there; before a small letter, Readium reads on. The speech engine, another
  app, has half a minute to answer, as after a while unused it can take more than 10 seconds to
  start; read-aloud shows it's starting meanwhile (`Voices.open`). Starting it isn't cancelled
  part-way, even if the reader stops it, as it wouldn't let go of the speech engine; it's closed
  once it has started instead. Nor does Readium let go of the engine it started for a speech reader
  that then can't read, as when the text around where it starts can't be read, so kendai closes it
  (`WatchedEngines.started`), and says there's nothing to read, rather than failing. What was being
  read aloud falls silent as another book starts, but goes only once that one reads, or can't: so a
  stop meanwhile, as from the notification, is one from outside, rather than kendai's own, and the
  book starting doesn't read after it. A PDF or a guide stops starting at once then, nor marks
  where it would have started. A start that's stopped itself, as one is when the reader jumps and
  starts again, leaves what was being read held, for the start made in its place, or paused, as
  the notification shows it.

## Search

Search looks through every book with text: EPUBs, fixed-layout ones too, the FB2 and Kindle books
converted to them, PDFs and text guides. Comics have no text to search.

- **Looking through a book** (`BookSearch`) reads its chapters in reading order, each as the text
  of its page's body, read with jsoup, and finds the words with ICU's collator in the book's
  language, ignoring case and accents (`rangesOf`). Readium's
  search service only answers once it has found something, so a long book with few finds would
  sit silent; kendai's answers after every chapter, saying how far through the book it's got, and
  the search page lists the finds as they come. It shows each find and each whole percent, and no
  more often, so a book of many short chapters doesn't draw the page again for each. A search
  stops at a thousand finds, as more would be no use and fill the memory, and says it got as far
  as the last one it lists. Cancel stops it where it is, and a new search stops the one before
  (`Searching`). A chapter that can't be read stops the search there, which says so. The book
  isn't closed until every search has stopped reading it, one stopped for a new search too.
- **A PDF** (`PdfSearch`) is searched a page at a time through PDFium's text, read as pdf.js reads
  it: lines run on with a space, and a word broken across two lines with a hyphen is whole again
  (`searchTextOf`). The hyphen goes too if it's a soft one or the next line starts with a small
  letter, and stays otherwise, as in "1990-2000" or "Jean-Pierre". PDFium does one thing at a
  time, so the search takes turns with the pages being drawn. A page PDFium can't open stops the
  search there, as an unreadable chapter does. Reading the text is most of a search's work, some
  85% of it in a guide of 486 dense pages, so each page's text is kept once a search has read it,
  while the PDF is open, and the searches after the first don't wait for PDFium: on a desktop PC,
  the guide took 1.1 s to search through the first time and 0.17 s after. Up to 4 million letters
  are kept, some 8 MB at most, the pages read first: 650 pages of that guide, or many more of a
  usual book. Each find keeps which of its page's letters its words are, and where PDFium draws
  them, a box for each line they're on, is read as the reader goes to it: opening each page of
  finds again for them would cost a later search for a common word as much as reading the text.
- **A guide** (`GuideSearch`) is read from its file a thousand lines at a time, or as many as make
  some 64,000 letters if they're long, its lines run on with the next few's, so words split across
  two lines are found; nothing else of it is kept. The lines go into one piece of text, used again
  for each block, straight from their bytes unless they're more than ASCII. It says how far through
  the guide it's got, as a book's search does. Each find says its section and line and shows its
  line and the next in the guide's font, wrapping as on the design's search board, each cut to some
  five hundred letters around the words, with "…" where it's cut, between whole letters, never
  between the halves of an emoji. A tap brings the row of the line the words are on a third of the
  way down the screen and, zoomed in, the words a third of the way across, as far as the guide pans:
  at first as reckoned from how far into the line they are and how many letters a row holds, worked
  out in whole pixels, and once the line is set, from where it really draws them (`Landing`), as
  wrapping between words leaves them a row or so lower for every dozen, and further left in their
  row, and words in Hebrew in a line of English run right to left. The reckoning goes no further
  down the line than keeps its start on the screen, as letters with marks that take no room would
  take it past the line's end, and the screen would come to the lines after it until the words land;
  a line on the screen is set already, so the words land at once. A line not read yet is a row tall
  until it is, so the jump starts at its first row. Words that haven't landed by the time their line
  has come onto the screen and left it, or the reader turns or drags the guide, don't, so they can't
  pull the screen back to them later. The words are marked until their line has come onto the screen
  and left it. A jump to a section, a link or a bookmark pans back to the guide's left edge, one
  along the page bar stays as far across as it was, and Back pans back to where the jump started.
- **A find** quotes the words with sixty letters of the text either side, which is how Readium
  finds them on the page, in the text of its body (its `textContent`). That text has every line
  break, run of spaces and soft hyphen in the page's file, and paragraphs run into each other
  without a space, so a quote of the text as it reads wouldn't be found where a book's lines are
  wrapped in its file, as many are. So each chapter's text is kept both ways (`ChapterText`): the
  search looks through it as it reads, a space for each run of spaces and between paragraphs, and
  soft hyphens gone, and each letter there knows where it is in the page's own text, which the
  quote is taken from. Readium goes to the words by the two letters either side of where it splits
  that quote, which it looks for exactly, telling the same two apart elsewhere by the text around
  them; kendai splits it after the words' first letter, so both letters are the words' own. A
  find's page is reckoned from how far through the chapter's text the words are
  (`Pages.pageIn`), as Readium's own search does, so a chapter whose pages hold more or less text
  than most, as one with headings or pictures, can list a find a page out; a PDF's is the page it
  was found on, with its chapter from the outline. The list shows each find amid its sentence:
  from the sentence's start if that's close enough and to its end if that comes soon enough, or
  else cut at whole words with "…" (`snippetOf`); text without spaces, as Japanese, is cut where
  it has to be.
- **The words found** that the reader goes to are marked on the page as the sentence read aloud is
  (`PageMark`), once the jump to them is under way, until the page moves on from where it landed
  (`FoundMark`). The phone turning lays the page out again, so the mark goes then too. A PDF's
  are drawn over its page in the same colour, multiplied into the white paper, or underlined in
  e-ink, until their page has come onto the screen and then left it (`PageMover.onScreen`), which
  a page too short to cross the middle of the screen, as the last can be, does too; they stay as
  the phone turns, keeping where they're drawn. The jump waits for PDFium to say where that is,
  opening their page for a moment, and brings them a third of the way down the screen, keeping
  their page across its middle, as the page being read is, and moves a zoomed-in page across so
  they're on the screen (`PageColumn.scrollToSee`); a page turned to shows whole, the one being
  read too. Going to them is a jump, so Back returns to where the reader was.
- **The search page** lies over the book's, so it keeps the search while it's closed and opened
  again, and its list where it was scrolled to. A new search opens with the keyboard up; one with finds shows them, until the field is
  touched or cleared. The field has the keys either way, so none turn or scroll the page under it,
  and the page under it is out of a screen reader's reach. A screen reader is told what the search
  found once it's over, rather than each find as it comes.

## Highlights

Words can be highlighted in the books Readium shows: EPUBs, fixed-layout ones too, and the FB2 and
Kindle books converted to them; and in PDFs, on kendai's page reader, described at the end. Comics
have no text. Text guides are read in kendai's own reader, where words can't be selected, so they
have no highlights, no menu for them and no Highlights tab in their Sections sheet.

- **Selecting:** a long press on the page selects words, with Android's handles to choose more or
  fewer. Readium starts an action mode for the selection with kendai's callback
  (`TextSelection`), which leaves Android's toolbar empty and only says whether there's a
  selection: the page drops one whose action mode doesn't start. Back puts a selection away,
  rather than leaving the book or going back after a jump (`rememberHighlighter`), and so does
  its page leaving the screen, as another chapter or page takes its place. Putting it away clears
  it from every page Readium has loaded, as well as putting the menu away.
- **Following it:** Android doesn't say as the handles move the selection, so while there's one
  and kendai is on the screen, the menu (`SelectionMenu`) looks at it four times a second
  (`SelectionLook`): where it is, and which text it is, as a handle can change it without moving
  its box, moving along a line inside it. The menu shows at the first look, is put away while the
  selection moves or changes, as Android's own toolbar is, and shows again once it stays put. A
  selection seen on the screen, and then not there twice running, has gone with its page, and is
  put away. A reflowed page is asked for the selection's box and where its ends are
  (`selectionLook`), which is quick, as nothing is read. A fixed-layout book's pages are in frames
  kendai can't script, so Readium is asked, which is quick for a page's little text, and its box
  goes from the pages' corner to the window's (`PageTaps.onScreen`). Readium's answers come back
  on another thread to a list of questions that thread and Android's main one both change
  unguarded, so two questions at once can lose an answer, which it then waits for in vain: it's
  asked one question at a time, and what it says is what's read. Every question has a time limit,
  a second for Readium's on a fixed-layout page, and an odd answer is taken as none.
- **What's selected** is read once for each selection the menu shows: as it shows, or as a choice
  is made if it hasn't been read yet. Readium says what's selected and its chapter, with the text
  either side, which is how
  it finds the words again. Chromium selects the spaces and line breaks around words too; they go
  to the text either side (`Locator.trimmed`), so the words are kept, looked up, copied and shared
  without them, and the page still finds them. Where they are in their chapter is counted in
  letters, anything but spaces: a reflowed chapter's page counts the letters before the
  selection's start and end, and all of its own, which says how far through the chapter the words
  start too (`selectionInChapter`); a fixed-layout page's words are found by their quote in the
  page's text, read from the book (`ChapterText.lettersOf`), whatever their case and without soft
  hyphens and the like, as the page quotes them as it shows them, which a book's style can put in
  capitals; and how far down the page they start comes from the selection's box
  (`PageTaps.downThePage`), to list the page's highlights in order.
- **The menu** floats above the words, or below them, clear of the handles, where there's no room
  above, within the screen's safe area (`menuPlace`). Its four colours highlight the words, Note
  opens the note sheet for them, Look up hands them to the dictionary app the device has, as
  Android hands selected text to other apps (`ACTION_PROCESS_TEXT`), the first 500 characters at
  most, or says there's none, Copy puts them on the clipboard and Share sends them to the app the
  reader picks. A choice puts the menu away at once, but the selection stays, holding taps and
  Back, until the choice is made, and is then put away; words that can't be read, as when the page
  doesn't answer in time, say so. E-ink has no colours, so there the menu has one Highlight. Words
  that are a highlight, or lie within one, are that highlight (`Highlighting.around`): the menu
  rings its colour, another colour changes it, e-ink's Highlight keeps it, even when it's chosen
  before the words are read, and Note opens its note.
- **Kept** in Room by the book's fingerprint, beside the bookmarks (`Marks`): each highlight has an
  id of its own, Readium's locator, its chapter and where its words start and end in it, in
  letters, if that's known; how far through the book it starts (to list them in reading order),
  its colour and note, and when it was made and last changed. One taken away stays, marked
  removed, so sync can take it away on the reader's other devices too, the newest change winning;
  but its note is blanked and its locator emptied (`FORGOTTEN`), so nothing of its words is kept.
  Words highlighted again, or within a highlight in the same chapter, take the new colour, and the
  new note unless it's blank, rather than making a second highlight; of highlights one within
  another, it's the one fitting the words closest. Words that only overlap a highlight are a
  highlight of their own, and their colours blend on the page. Words whose letters aren't known,
  as when a fixed-layout page's text hasn't their quote, are the same highlight only at the very
  same place, for the menu as for highlighting them again. The changes are made in the app's
  scope, one at a time and in order (`Highlighting`), as bookmarks' are.
- **On the page** they're Readium's decorations, a group of their own beside the sentence read
  aloud and the words found (`marksOn`): the colour behind the words, multiplied into a light
  page and screened onto a dark one so the text stays crisp, and underlined in seal if there's a
  note; underlined in black in e-ink. A fixed-layout book's pages keep their own colours, light as
  a rule, so their highlights are the light looks'. Readium hands a tap on a decoration to its
  decoration listener rather than the input listener, so the page's taps (`PageTaps`) open a
  highlight's note wherever it is, the page's sides too, and pass a tap on the other marks on as a
  tap, which turns the page at its sides and brings the bars elsewhere. Links come first, and go
  through the page's taps too. While text is selected, and for a moment after its action mode
  ends, a tap, a link's too, only puts the selection away, as the tap that put it away can come
  after; two fixed-layout pages side by side are each in a frame of their own, where a tap on the
  other page would leave the words selected. Readium looks for the mark tapped through its groups
  in the order they were first made on the page, so where the sentence read aloud or a word found
  lies over a highlight, whichever group was made first wins; and it turns each group's list
  around every time it looks, so taps on highlights one over another take turns. Both are
  Readium's.
- **The note sheet** quotes the words, with their chapter and page, and has their colour and the
  note, whose label is the field's own, so a screen reader reads what's typed; Save keeps both and
  Cancel neither. Opened from the menu for new words, it has the keyboard up, and Save highlights
  them; opened for a highlight, from the page, the menu or the Highlights tab, it can remove it
  too. What it's open for is kept while the screen turns and when Android stops kendai in the
  background (`NotingSaver`).
- **The Highlights tab** of the contents sheet lists them in reading order once they've been read,
  each with its words in its colour, its note, and its chapter and page, reckoned as a search
  find's are. A tap goes to the words, as to a find; it's a jump, so Back returns. Each one's menu,
  as a bookmark's, edits it in the note sheet, over the contents, or removes it. Export, in the
  sheet's header, writes them out as they're kept, rather than as the screen has them: the book's
  title, then each highlight's chapter and page, its words in quotes and its note. Save writes a
  text file where the reader chooses, through Android's file picker, opening it with "w", as every
  documents app allows, and takes the file away if it can't be written, whichever way its app
  fails, or if the save is given up before the highlights are written, as when the reader leaves.
  Share sends the text, or, past 50,000 characters, which Android can fail to hand over, a file of
  it from kendai's cache (`cache/shared`, through its FileProvider), which the app picked may
  read. Each file is kept a day, as the app may read it a while after, and its name is cut short
  without cutting a letter in two. The library exports several books' highlights the same way (see
  The library).
- **In a PDF** the page reader selects words itself, from PDFium's text, as its pages are
  pictures, and the menu, the note sheet, the Highlights tab and how highlights are kept are a
  book's:
  - **Selecting:** a long press on a page selects the word there, a letter or digit within reach
    of the finger, as ICU breaks words in the phone's language (`PageSelection`, `DrawnText`), and
    the page reads its text for it, with where PDFium draws each letter, all in one call
    (`OpenPageText.drawnText`). A teardrop handle hangs under each end of the words, as on the
    design's reading-tools board, and a drag from one moves that end a letter at a time, to the
    letter nearest where the finger takes it, lines weighing more than letters across them. The
    touch is the selection's from the start, so the pages don't scroll, pan, turn or follow a link
    under it (`wordTouches`). A tap, or Back, puts the words away; with none, a tap on a highlight
    opens its note. TalkBack has no handles to drag, so its long click selects the page's first
    sentence, and the page's actions choose the words from there a sentence or a line at a time:
    the next, the one before, the next added to them, or the page's text whole, each offered only
    while there's one (`wordsByStep`). Sentences are split as reading aloud splits them, the lines
    running on, and lines are PDFium's (`WordSteps`). While words are selected on a page, its state
    is the words, which TalkBack says as they change, and after the page's name; more than 30 are
    said as how many, from their first three to their last three, so a page's text selected whole
    isn't read again each time TalkBack comes on the page (`selectedWords`). The menu looks at
    the words as it does a book's, where their page is on the screen; a page scrolled away goes
    from it, but one turned from stays laid out beside the one shown, so turning the page puts the
    words away, however it's turned: a swipe, a key, a jump or the voice reading aloud
    (`TurningPages`).
  - **Kept** as a book's highlights, the same columns: the locator names the page, as a place in
    the PDF does, with how far through the page's text the words start, and the boxes PDFium draws
    them in, a box for each line, so they're drawn without asking PDFium again; the chapter is the
    page ("pages#page=3"), and the words start and end at PDFium's characters on it. A highlight's
    words are its text, without the text either side, as the page has no other words to find.
    Words highlighted again on the same page are that highlight, as in a chapter.
  - **On the page** they're drawn over it, under the words found and the sentence read aloud, in
    the light looks' colours multiplied into the page, which is white in every look, so its words
    stay crisp, and underlined in seal if there's a note; underlined in black in e-ink, where the
    words selected are outlined in black and their handles are black. They zoom with the page, in
    pages and scrolling and in spreads; the handles stay as big whatever the zoom.
  - **Converting** a PDF to EPUB carries its highlights over to their words in the EPUB's
    chapters (`WordMoves`), found as search finds them, whatever their case and accents; words
    found more than once go to the find nearest where they were: as far into the text of their
    page as they were into the page's own, where the EPUB marks its pages, as kendai's does, a page
    without a mark sharing the text of the pages marked either side, or else as far through the
    book as their page was. Each is
    then kept by its chapter and the letters it takes there, as one made in the EPUB is. An EPUB
    saved on a server is read from its copy kept on the phone. Words the EPUB doesn't have, as a
    figure's labels, which are in its picture, stay on their page, which the EPUB doesn't show.

## Clean up

Clean up mends a scanned PDF's or a comic's pages, and writes a book's details into its file, in
slices (see [plan.md](plan.md)): first the fixes below; then shrinking, Tesseract recognising text
into an invisible text layer, with its language data from its repository on GitHub when the user
asks for a language, and fixing details.

- **The fixes** (`cleanup/`) are kendai's own Kotlin, from textbook methods, on a page's picture as
  planes of levels (`Plane`, `Picture`): one for a grey page; red, green and blue for a colour one.
  Each page is looked at on a whitened copy about 1600 pixels long (`PageFixer.look`), and drawn
  again at full size with what was found (`PageFixer.draw`). A page's planes can be most of the
  memory Android gives kendai, so each piece of it is levelled and cut to its box in one go, as a
  picture of its own, which the fixes after change in place:
  - *Straighten*: the slope of the page's lines, by projection profiles (Postl's method): the ink
    is counted along lines at each slope from -6° to 6°, coarsely then finely, and the slope whose
    counts change most sharply from line to line wins. A page without clear lines, as a picture
    is, isn't turned (`Skew`).
  - *Crop borders and margins*: the box the page's marks fill, found on the page levelled from its
    dark blobs, by connected-component labelling (`Blobs`), leaving out dust, marks no more than 1.2
    mm across, and the scanner's borders, which touch an edge and lie almost all within 8% of the
    edges, or as much further as levelling the page slopes them. The box also takes in the art
    whitening hides (`Art`): pixels tinted away from the paper's colour, its lightest pixels', less
    the paper's own tint darkened as each pixel is, so a shadow on yellowed paper isn't art; and on
    a page that isn't whitened, as a comic's isn't, pixels lighter or darker than its paper by more
    than a mark is, as a soft gradient, a pale wash or a screen tone is. A page whose lightest
    colour is tinted more than paper is, cream's red, green and blue being up to about 60 apart,
    shows no paper and is kept whole. So a comic's page drawn to its edges in pale colours keeps
    them, where whitening alone took them for paper and cut them away. A margin of 2% of the page is
    left round it, each side's stopping short of a border, and a page with little on it keeps at
    least half its width and height. On a page straightened, whitened, sharpened or made black and
    white, what's left of a border inside the box, as where one runs into a corner once the page is
    levelled, is painted over with paper. A page only cropped, as a comic's are, is only cut, so a
    drawing running off its edge is never painted over.
  - *Whiten the paper*: flat-field correction (`Paper`). The paper's level in each cell of a grid
    about 32 cells across is as light as nine in ten of its pixels; cells that are mostly ink, as a
    photo's are, take their neighbours'; and each pixel is divided by the paper under it, then the
    levels stretched so the paper is white. It takes out yellowed paper, a spine's shadow and uneven
    light, and on a colour page, plane by plane, the paper's tint; a page whose only colour was its
    paper's is then kept grey, in a third of the memory. A page most of whose cells are darker
    than 140 isn't whitened: it's a dark page, a photo or a night scene, which dividing by its own
    levels would make white.
  - *Sharpen the text*: unsharp masking, and specks taken out: dark blobs no more than 2 pixels
    across at 300 dpi, with paper all round, painted over with it (`despeckle`).
  - *Black and white*: whitened, then Otsu's threshold.
  - *Leave out blank pages*: judged on the page as it looks, levelled, not whitened, as whitening
    a dark page or a pale wash makes it white. A blank page is light, its middle level 140 or more,
    and darker than its paper, below 215 or 25 levels below paper that isn't white, so pencil
    counts, only in the scanner's borders, outside the box the crop keeps, in marks covering less
    than 0.01% of it, as a page number alone does, and in dust covering less than 0.5% of it. Dust
    is a blob no more than 3 mm across, as two specks touching are once scanning blurs them, lying
    alone or in a pair. Three or more blobs each within a millimetre of the next are letters, in a
    word or a line, however small, and count as marks, as bigger blobs do.
  - *Split two-page scans*: a page more than 1.15 times as wide as it's tall splits at the clearest
    column near its middle, or at the middle where ink runs across, as a drawing over two pages
    does. Each half is straightened and cropped on its own, and they go right to left in a book
    read that way: as the reader was set to turn its pages, or else as the book says, as a comic's
    `ComicInfo.xml` can. Under the switch, Clean up says which half comes first.

  The fixes are kendai's own Kotlin, from textbook methods, as CLAUDE.md records: OpenCV, the
  first plan, would add 137 MB of native code across the four ABIs to a 42 MB APK, for what these
  few hundred lines do. Leptonica comes with Tesseract, for recognising text, and can take over any
  fix it does better.
- **Reading text** (`recognition/TesseractRecogniser`, behind `cleanup/TextRecogniser`): Tesseract
  5.5 with Leptonica 1.85, from tesseract4android 4.9.0, Apache-licensed, built with libjpeg and
  libpng, all listed in Settings › Licences with libjpeg's notice. It's published only on JitPack,
  so `settings.gradle.kts` takes that one group from there and nothing else, and as JitPack builds a
  library from its source when it's first asked for, Gradle checks its files against the SHA-256s
  pinned in `gradle/verification-metadata.xml` (see [development.md](development.md#versions)). It
  reads a page's grey picture, told its resolution, with the LSTM engine, the only one
  tessdata_fast's models have, laying the page out into columns and blocks itself (`PSM_AUTO`, as
  Tesseract's own command does; its API reads a page as one block otherwise). Lines and words come
  from walking what it read, each with the box round it; a word with no letter or digit is kept only
  if Tesseract is at least 50% sure of it, as specks, rules and the edges of pictures are read as
  marks, and one of three characters or fewer only if it's at least 20% sure, as "Ee" and "iil" are
  read off photos and borders, though a Chinese, Japanese or Korean word, a character or a few, is
  kept however sure it is: any word with a Chinese character, kana or Hangul in it, as "第1章" has.
  Tesseract asks after each word whether to stop, so a job paused or cancelled stops partway through
  a page: kendai says stop from Tesseract's own progress callback, on the thread it reads on, as
  tesseract4android's `stop()` from another thread could race that callback. R8 keeps the callback,
  which only the native code calls, by name. Its native libraries are already stripped and come to
  about 7 MB an ABI, so kendai ships three ABIs rather than four: arm64-v8a for phones, armeabi-v7a
  for older e-ink readers and x86_64 for the emulator, leaving out 32-bit x86, which no device with
  Android 11 uses. Tesseract and its libraries come to 21 MB of the APK across the three, and
  leaving out x86 takes 7.5 MB off, so the release APK goes from 42.8 MB in 0.18.0 to 56.3 MB.
- **Languages** (`recognition/Languages`): Tesseract's models from its tessdata_fast repository on
  GitHub, the integer versions of its best ones, a few times faster and a fraction of the size, 1 to
  8 MB each, for a little less accuracy, which suits a phone or an e-ink reader; tessdata_best's are
  several times bigger and slower, and the first tessdata's carry the old engine too. Nothing is
  bundled, and nothing is asked of GitHub until the user asks for a language. Each of the 25
  offered, English, the major European languages, Japanese, Chinese and Korean, then more of
  Europe's and Afrikaans, is pinned in code to one commit, tessdata_fast's newest, with its size and
  SHA-256, as downloaded when it was pinned and checked against GitHub's own hashes of its files. A
  download is read no further than its pinned size, into a file of its own, and kept, in kendai's
  own files under `tesseract/tessdata`, only once its size and SHA-256 match and it's synced to the
  disk; anything else is thrown away. As kendai starts, a download stopped partway and any model
  that isn't the size pinned are cleared away, and as a job opens Tesseract, each model it reads is
  read through for its SHA-256 again, 20 to 40 ms a model: one damaged since is removed, to be
  downloaded again, and the job stops, saying its language isn't downloaded any more. So Tesseract,
  which reads models in native code, never reads one that isn't the one pinned. Downloads run in the
  app's scope, so they go on when the screen that asked goes, each with its progress at every whole
  percent and Cancel; a Cancel too late to stop one, its model in its place, leaves it installed. A
  download isn't a job: jobs but for deleting and renaming on the device run one at a time, in the
  order they were started, so a language would wait behind the Clean up that needs it, and they're
  about books, with a save at the end; a language is one small file, fetched while the user waits on
  the screen that asked, as an update's APK is. Language downloads and updates share `httpGet`, each
  naming only kendai in its User-Agent. Settings › Text recognition
  (`ui/settings/TextRecognitionScreen`), as on the design's board 11.4, lists those installed, each
  with Remove, as the board's tick would leave no way to take one off, then the rest, the device's
  own language first and three until More languages, though one downloading or failed is always
  listed; each says its size, then how far it's got, with Cancel. A language available says its own
  name too, tagged with its locale (`Language.tag`), Chinese's with its script, so it's drawn in its
  own shapes, as Chinese, Japanese and Korean draw some of the same characters differently.
  Settings' Languages row names those installed.
- **The text layer** (`TextLayers`): the words read on a page are laid over it as invisible text,
  render mode 3, as Tesseract's own PDFs do, so search, selection, highlights and read-aloud, which
  read PDFium's text, find each word over its picture. The font is Tesseract's GlyphLessFont, the
  573 bytes of its `pdf_ttf.h` (Apache-2.0), kept in the code as hex: a composite font, Identity-H,
  whose codes are UTF-16 code units, every one drawn as glyph 1, a box half an em wide and an em
  tall, with a ToUnicode map that turns each code back into itself, in 256 ranges of one first byte
  each, as the specification asks. So a reader needs no font for any script; a letter beyond
  Unicode's first plane is two codes, as in Tesseract's PDFs, which PDFium reads back as the pair.
  Each word's characters are stretched by the text matrix across the word and up its line, from its
  bottom to its top, so a reader's boxes for them cover it, and a highlight is as tall as its line.
  On a page kept as it is that was scanned skewed, a line's box is taller than its letters by how
  far it slopes across, so each word is laid over its own part of the line, as tall as the
  letters, along the page's slant: the middle of the slopes of its lines of three words or more,
  each through its words' middles (`Band`). A line that would slope less than a tenth of its
  height across, as a level one's words can with or without descenders, stays level.
  The size a line's characters say they are, which PDFium reports as the size set, not as the matrix
  stretches it, is how tall most of the page's lines are, unless a line is under half or over 1.25
  times that, as a heading is: a line's box is taller or shorter with the letters it has, and
  read-aloud's paragraphs are lines of one size. A space, stretched to fill the gap, goes between
  words, but not between Chinese characters, kana and the punctuation among them, where each ends
  where the next starts instead: reaching it, so PDFium doesn't put a space in the gap and a search
  for a phrase across Tesseract's words finds it, and stopping there, so none overlaps the next;
  Korean keeps its spaces. A word of Chinese characters and kana comes from Tesseract as its
  characters, each from where Tesseract found it, as spread evenly across a long word's box they
  drifted up to half a character off their own, and a highlight with them; a word in any other
  script is one box. The box Tesseract gives a word's first character can run over the rest of the
  word, which stopping at the next character puts right. The layer is drawn before the page's own
  content, in its own `q`/`Q`, with the font added to the page's resources under a name no other
  font has, and the page's content and pictures keep their bytes. A page drawn again has its text
  laid over its new picture as it's added; a page kept as it is has it read as it's shown, turned
  but before it's cropped to its part, and a half gets only the words whose middles are on it, a
  word whose middle is on the split going to the second half alone. Tests read the layer back with
  PDFBox; PDFium's reading of it, its text, lines, characters' boxes and search, was checked outside
  the build with pypdfium2 (PDFium 159).
- **The pages** (`PageSource`): a PDF's are drawn through PDFium, on white, at the resolution they
  were scanned at: the size of the picture filling the page, read from its dictionary with PDFBox,
  its scratch files beside the new book, so nothing is decoded, kept between 150 and 400 dpi; 300
  dpi for a page that isn't one picture; and never more than 5,000 pixels a side or 9 megapixels, an
  A4 page's at 300 dpi. A device that gives kendai less memory, as an e-ink reader can, gets fewer
  (`mostPixelsFor`): a colour page takes about 8 bytes a pixel as it's fixed, kept to a third of
  ActivityManager's `memoryClass`. A comic's pictures are decoded as they are, scaled down to that
  most if they're bigger, and taken as 10 inches tall. A page drawn goes grey to save memory if
  hardly any of it is coloured, as a scan on yellowed paper is; a comic's only if none of it is,
  so a small logo keeps its colour. The fixes' sizes, such as a speck's, go by
  the resolution. The job lets go of a page as drawn once it's turned, and of the page once its
  pieces are fixed, before they're saved.
- **The screen** (`ui/cleanup/`), as on the design's Clean up boards, opens the book's pages itself,
  closing them once it's gone even if they were still opening, and draws one at a time. It fixes or
  looks at one page at a time, for memory's sake, a preview no longer wanted dropped while it waits
  its turn; a page the preview trips over, whatever stops it, says it can't be shown. It starts with
  the fixes a book like it needs: a scan's are all but black and white and splitting, with Shrink;
  a PDF with text on any page only leaves out blank pages, as the fixes that draw its pages again
  make them pictures, which it says once one's on, and as one made on a computer seldom has
  pictures bigger than they need be; a comic only crops, leaves out blank pages and shrinks. Under
  Text and size, as on the board, Recognise text is above Shrink for a PDF whose pages are only
  pictures, not a comic or a PDF with text, saying the languages it reads, "English · makes the
  text searchable". It starts on once a language is installed. With none, turning it on asks to
  download the language a PDF says it's in (its catalog's /Lang, `PdfPages.language`), if it's
  offered, or else the device's, or English, saying how big it is, then turns on; the switch says
  how far the download's got, the job's button waits for it, and a download that fails, or is lost
  as Android closes kendai, turns it off again, saying so on the switch and by the job's button,
  which then starts the job without it. Turned off while the download it asked for is on its way, it
  cancels it, though not one asked for in Settings. The job reads text in every language installed,
  the one the PDF says it's in first, then the device's, the order the switch lists them in, as
  Tesseract lays a page out in the first, but those left out: with more than one
  installed, Languages, under the switch, ticks those it reads in, at least one, and those left
  unticked are kept in the settings (`KendaiSettings.languagesLeftOut`), so the next job leaves them
  out too, while one downloaded later is read in, as every one is at first, even one left out before
  it was removed in Settings (`KendaiSettings.forgetLeftOut`). If those it reads in are all removed,
  it reads in every one again. A PDF a password protects from changes is told its copy won't be, as
  neither way of writing a PDF keeps the password. Turn, move or remove pages shows the pages small:
  those tapped are turned, moved a place together, removed or put back, a page removed staying where
  it was, dimmed. While blank pages are left out or scans split, the screen looks through the pages
  as the job will, one at a time, each drawn about 1,600 pixels long: a page left out as blank is
  dimmed and tagged Blank, a two-page scan with a blank half is tagged Half blank, and Put back
  keeps either whole. Clean up's button counts the pages the job will make, as far as it's looked,
  and says while it's looking that the count may change. The preview draws any page kept about 1,600
  pixels long, before and after, either side of a divider dragged across it (a slider to TalkBack).
  After is the page as it's saved, but uncut, so it lines up with before: paper where the crop cuts
  it away, the box it keeps outlined and the rest shaded, or hatched in e-ink, and the line it
  splits along marked. What's chosen outlives Android closing kendai behind it. Clean up starts the
  job and closes; the job counts pages, and its save sheet names a new file as the original, with
  "(clean)" after it.
- **Details** in the screen come after Text and size, in a form of their own (`ui/details/`,
  `DetailsForm`, which Manage books' Edit details is to use too): the title, author, series and
  number, and cover, filled in from what kendai reads of the book (`BookDetails`), each only where
  the format has a place for it (`DetailsOffer`). A PDF has a title and an author, and says it has
  no place for a series or a cover. The series' number is shown as the book writes it, and checked
  only once it's changed (`SeriesNumbers`): a number such as 2, -1 or 2.5, its decimal comma written
  as a point; a whole number in FB2, as its schema has it; and in a comic, whose ComicInfo.xml holds
  text, up to 16 letters or digits, such as 1A, ½ or Annual. Only what's typed differently, trimmed,
  is written (`DetailsFormState`), the series' name and number each on its own, so renaming a series
  keeps its number, and a number cleared is taken away; a blank title, or a number changed to one
  that isn't, holds the job back, saying why. A comic's cover is one of the pages it keeps, chosen
  on a step of its own, the pages shown small, as Turn, move or remove pages has them. An EPUB's or
  an FB2's is a picture from the system's photo picker, kept in kendai's cache by `CoverPictures`
  until the job has its own copy, or until Clean up closes without one: a JPEG or a PNG as it is, if
  it's upright, and any other picture Android draws, such as a HEIC, or one its EXIF says to turn
  (read with AndroidX's ExifInterface, which Media3 brings already), drawn upright by `ImageDecoder`
  as a JPEG no more than 2,400 pixels long, and shown upright in the form. One that can't be read
  says so, and one over 20 MB says it's too big. Written into the book, a picture over 2,400 pixels
  on its long side is drawn again 2,400 long, as a JPEG at quality 90, as Clean up draws a page
  whose own isn't known, anything transparent on white, decoded straight to that size, so a big
  picture never takes its own size in memory, and going in as it is if there isn't the memory even
  so; one no longer goes in as it is, so a cover is never made worse for nothing (`fittedCover`). A comic's is a page, left alone. Decided with
  the owner on 2026-12-18. What's typed and chosen outlives Android closing
  kendai, though a picture let go of with the cache meanwhile is to be picked again. The foot of the
  screen stays above the keyboard. A CBR, CB7 or CBT has no details here: converted to a CBZ, it
  has.
- **Fix the details**, in the library's actions for one EPUB, FB2, PDF or CBZ, opens
  Clean up for the details alone (`CleanUpBook.detailsOnly`), as an EPUB or an FB2, which has no
  pages to fix, always is: no fixes, no preview, and a button that writes them, once something's
  changed; a CBZ keeps its cover step. A PDF's or a CBZ's job has no fixes and every page in its
  place, in its own format, so `BookCleaner` writes the details alone. In Clean up too, with every
  fix off and the pages as they were, the button writes the details without a preview.
- **Writing** (`BookCleaner`) goes page by page, in the order chosen, each turned as chosen first.
  Pages are looked at about 1,600 pixels long to crop, split or leave out, as the screen looks at
  them, so the pages it said are left out are, and only those kept are drawn at full size. A page
  put back is kept even if it's blank; if every page would be left out as blank, the job stops,
  saying so.
  - A PDF whose pages are drawn again, by straightening, whitening, sharpening or black and white,
    is a new PDF written with PDFBox's Android port (`PdfPagesWriter`): each page a picture as big
    as the page was on paper. A page in colour is a JPEG at quality 85, or with Shrink 75, the IJG
    encoder's own default, in the middle of the 50 to 95 its guide suggests for photographs; one in
    grey is a JPEG of one grey component, at the same quality, which kendai writes itself (`Jpeg`), from the JPEG standard, ITU-T T.81,
    and its Annex K tables, as Android's JPEGs are always in colour; and one in black and white is
    a bit a pixel, compressed as faxes are, CCITT Group 4, by PDFBox's own encoder, given the bits,
    as its CCITTFactory reads an Android bitmap's wrongly. With Shrink, pages are drawn at no more
    than 300 dpi (`SHRUNK_DPI`), what's long been scanned at, as text read again or recognised
    needs no more, and about as many pixels as the largest screens show across a page, 2,480
    across A4, against 2,400 on a 13.3-inch e-ink reader; a 600 dpi scan comes out with a quarter
    of its pixels. Its outline goes to the pages its pages became, and it keeps its title and
    author. Its text is gone; Recognise text, for a scan, lays its own over the pages.
  - Any other PDF keeps its own pages (`PdfRearranger`): put in the order chosen, turned with their
    rotation, cropped and split with their crop boxes, so their text, links and outline stay, and a
    password that only stops changes is taken off. A page split in two is its own page and a copy
    sharing its drawing, each cropped to a half, the copy with its own copies of the page's links,
    notes and highlights. What points at pages goes with them (`PageReferences`): the outline, links
    and the page the PDF opens at go where they went, or to the top of the nearest page kept if
    theirs was left out; form fields go with their pages, and page labels follow theirs. What can't
    follow is left out: named destinations, once what used them points at pages instead, the
    structure tree and article threads. So nothing points at a page left out, and it isn't saved.
    With Shrink, its oversized pictures are shrunk in place (`PdfPictures`), so its text, links and
    outline still stay. The pages' drawing is followed, as PDFBox's `PDFStreamEngine` reads it, for
    only what places pictures, so text, whose fonts aren't there, isn't read: each picture's size
    where it's drawn largest says how many pixels 300 dpi gives it. One with more is scaled down to
    that, decoded by Android if it's a JPEG, at half its size or less where that still gives enough,
    or by PDFBox, taking one pixel in every few, and saved again in its place as a JPEG at 75 or its
    own quality if that's lower, grey only if it was grey or every pixel is, so a signature or an
    icon keeps its colour, and with its ICC profile, if it has one, and as many components, so its
    colours stay as they were. A black and white one keeps every pixel, as no way of scaling one
    down that was tried kept both a line a pixel wide and a halftone's or a dither's grey: it's read
    whole, a bit a pixel, unless its bits would take more memory than a picture decoded whole may,
    and saved again at its own size as a fax, CCITT Group 4 (`faxedAgain`), which keeps each pixel
    as it was. One that wouldn't come out smaller keeps its bytes, and so does
    any picture saving it again could change the look of: a mask, a picture with a see-through part,
    colours other than grey or red, green and blue (a JPEG's ICC profile can say those), or JPEG
    2000 or JBIG2, which neither can decode. A picture drawn only somewhere the drawing doesn't go,
    such as a link's or a note's own look, is left as it is. Forms within forms are followed 50
    deep, as PDFBox's own drawing follows them, so a form that draws itself goes no further; a
    picture that can't be decoded, however that fails, is left as it is, and a page whose drawing
    can't be read leaves every picture as it was. Shrinking pictures takes what looking at the pages
    leaves of the job's progress, all of it if nothing looks at them, and stops after any picture
    when the job is paused or cancelled.
  - With Recognise text, a scan's pages have their text read in the languages installed when the job
    was started, but those left out (`Cleanup.languages`), the device's first, as Tesseract lays a
    page out in the first it's given (with English first, a Japanese page's title was once read as
    Latin), by one Tesseract for the whole job, opened when the first page is read and closed once
    the last is, so its native memory is free for shrinking pictures and writing the PDF on an e-ink
    reader with little to spare, or when the job fails, is paused or is cancelled (`BookCleaner`'s
    `recogniser`, a fake in tests); if Tesseract won't start, short of memory or unable to read a
    model, the job stops, saying text recognition couldn't start. A page drawn again is read on its
    new picture, each piece as it's saved; a page kept as it is is drawn whole, as it's shown, at no
    more than 300 dpi, without its annotations, notes, stamps and form fields, which it keeps as
    they are, so their words aren't read as its own, and a page's two halves are read once. Each is
    read at the resolution it's drawn at: a page drawn again at its scan's own, 150 to 400 dpi, or
    no more than 300 with Shrink, as Tesseract reads 400 dpi as well as 300, if a little slower.
    One under 200 dpi is read scaled up to 300, as Tesseract reads small letters better so, but to
    no more pixels than a page is drawn with, so a page bigger than A4, drawn under 200 dpi to fit
    them, isn't drawn again at 300, which for A1 would be 70 million pixels, a byte each in kendai's
    memory and again in Tesseract's; one that would be scaled up by less than a tenth is read as it
    is. The words' boxes are then scaled back to the page's pixels (`readText`).
    Reading takes most of a job's time, so the job says which page it's reading, "Recognising text ·
    page 32 of 64 · 3 min left", from the moment it starts on one. It counts the book's own pages,
    64 being how many the file has, known as the job starts, whichever are planned, and a page split
    in two is one page, whether its pages are kept as they are or drawn again; so does the job's
    "Page 33 of 64" while it isn't reading (`Cleanup.count`), 33 being the book's own number for the
    planned page it's on. Decided with the owner on 2026-12-18. Of a PDF kept as it is, looking at
    the pages takes 5% of the progress, shrinking its pictures 10%, and reading the rest. A pause or
    cancel stops Tesseract partway through the page. A paused Clean up carries on from the page it
    reached: each page drawn again is kept in the job's folder as soon as it's made (`MadePages`),
    its pieces' pictures as the PDF or the CBZ keeps them, each after what's said of it as JSON, the
    text read on it among that, so the pages before it are neither drawn nor read again. They're
    kept under the fingerprint of the book they were made of (`made/<fingerprint>/pages`), so pages
    made of another version of the book are never carried on with: they go. A job doesn't clean up
    a book changed since its pages were chosen, on the phone or on its server, but stops. A comic's own picture, kept as it is, is read from the
    comic again rather than kept twice. Each page's file is written as a part and renamed, and ends
    with a mark, so one a device's crash left cut short or as zeros is made again. A PDF whose pages
    are kept as they are is rearranged from its first page again, which is quick, but the text
    already read on its pages isn't read again: each picture's text is kept as JSON beside the
    pages, in `texts` (`Work.keep`), in the order the pictures are read, as it is for a page drawn
    again that a pause cut short. Both are let go once the book is whole. They add about the book's
    size to the room the job needs, and stay while a job that stopped waits to be tried again.
  - A comic is zipped again as a CBZ (`CbzWriter`), its pages numbered in order, with at least four
    digits, and stored, as pictures are compressed already, but for a BMP, which is deflated, and a
    picture whose first 64 KB deflate a tenth smaller or more, at the quickest level, which is then
    deflated whole, as some JPEGs deflate by half: Rainy Days.cbr's pages, 1.5 MB in all, deflate to
    694 KB. Trying a picture's start alone costs little, as most don't deflate. Each page the crop
    keeps whole, and that isn't split, turned or drawn again, keeps its picture byte for byte; by
    default only the pages the crop cuts are drawn again. An animated WebP page keeps its picture
    whatever was planned for it, as Android draws only its first frame: its extended header's flag
    or its animation chunk says it's one (`Webp.isAnimated`, read as RFC 9649 lays a WebP out).
    With Shrink, a page whose shorter side is over 2,400 pixels is drawn again with 2,400
    (`SHRUNK_SIDE`): the largest screens kendai reads on, 13.3-inch e-ink readers of 2,400 by
    3,200, show that many across a page, more than the biggest tablets, about 1,850 by 2,960, so
    it still looks sharp on them; a long strip keeps its length. A page Shrink alone changes
    keeps its picture if the new one wouldn't be smaller in the CBZ, deflated or stored as each
    would be (`CbzWriter.sizeInCbz`): a 1.5 MB JPEG that deflates to 750 KB isn't swapped for a
    1 MB one that doesn't. A page drawn again is a PNG if its picture was one or it's black and
    white, a grey one a grey PNG and a black and white one a one-bit PNG (`GreyPng`, as Android
    writes only colour ones); a WebP if its picture was one, lossless if that was, as its
    picture's chunk is a VP8L rather than a VP8; and otherwise a JPEG. A JPEG or a lossy WebP is
    saved at about its picture's own quality, so a page cropped isn't saved bigger than it was:
    a JPEG's, read from its luminance table against the standard's, as the IJG's encoder scales
    it by quality (`Jpeg.qualityOf`), or 90 for a picture that doesn't say, as a WebP doesn't.
    Its ComicInfo.xml stays, saying the new page count, without its list of pages, which no
    longer fits: read as the library reads it (`xmlTextOrWindows`), and written in UTF-8, saying
    so.
  - Shrink never offers a bigger file. When it's all that changed a book, whatever else was chosen,
    because nothing else drew its pages again and every page was kept whole and in its place, a book
    that comes out no smaller isn't offered: the job stops, saying shrinking wouldn't make it any
    smaller. With other fixes, a book shrunk no smaller says so on the job's line, "Ready to save ·
    19 MB, no smaller than it was", rather than pass for shrunk; so does one smaller by less than
    its size shows, which would read "35 MB to 35 MB" (`shownSmaller`). Once a book shrunk smaller is
    saved, its line says by how much, in the board's words for its done notice: "Saved as Router
    manual (clean).pdf · 18 MB to 4.1 MB", in Jobs and in the notification. The job keeps the size
    of what it saved for that, as saving a book lets go of what it made.
  - Saved from the save sheet, a book whose text was recognised, or that was shrunk smaller, opens
    in the reader on the page it was on, as its places followed it, saying so over the page as the
    board's done notice does: "Router manual is searchable now · 18 MB to 4.1 MB", or "is smaller
    now" for one only shrunk (`cleanedBy`). `JobsViewModel` hands the Jobs screen the book to open,
    its `ReadBook` carrying what cleaning it up did, and `ReaderRoute` shows `CleanedNotice` over
    whichever reader opens it, in the Kit's snackbar (`KendaiSnackbar`), which the library's use
    too. The notice goes after ten seconds, longer if accessibility settings ask for more time, and
    isn't said again as the reader comes back. A book cleaned up any other way, which the board has
    no words for, or saved by its job by itself, in place of its original, doesn't open.

  PDFBox's fonts, character maps and glyph lists, 4.6 MB, are left out of the APK: only reading a
  PDF's text with PDFBox, or writing it in PDFBox's fonts, needs them. The text layer is written in
  a font of its own, as PDF objects, and tests read it back with PDFBox's parsers, as its text
  stripper needs the glyph lists. JPEG 2000 pictures would need jp2-android, which isn't there
  either; PDFBox decodes a PDF's pictures only for Shrink, and only those Android can't.
- **Details** (`DetailsWriter`): a book's title, author, series and cover, only those changed,
  written into its file as its format has them, for the formats with a sound place for them; the
  rest of the file stays as it was. XML is changed through `XmlText`, which reads XML as its own
  text, a token at a time, so what's written back keeps its quotes, entities, spacing and order,
  and a new element is set in as its neighbours are.
  - An EPUB (`EpubDetailsWriter`) keeps every file as it's stored, byte for byte, copied raw with
    the Apache Commons Compress that Readium carries (`ZipRewrite`), its `mimetype` first and
    stored, as OCF asks. Only its package document is written again, and any cover page that shows the old cover's
    picture, so it shows the new one (the guide's cover and the first in the spine; their `img` or
    SVG `image` links): `dc:title` and the first
    `dc:creator`, each without the old name to sort by or in another script; the series, as EPUB
    3's collection of type series, or else the one with no type, as kendai reads it, with its group
    position, and as Calibre's `calibre:series` and `calibre:series_index` metas, which EPUB 2 books
    use and an EPUB 3 that has them keeps in step;
    a cover, a new manifest item beside the package document, which EPUB 2's `cover` meta names
    too, and EPUB 3's only `cover-image`, taken from an EPUB 2's old cover too where one strays
    there; and an EPUB 3's `dcterms:modified`. A ZIP whose names aren't UTF-8, and don't say they
    are, as an older tool wrote them in its computer's code page, has them read in one that gives
    each back as it's stored, and written again so: a byte a character (ISO 8859-1), unless a name
    from Windows has a backslash's byte but no slash, which Commons Compress takes for a DOS
    path's, as a character's second byte can be in Japanese and Chinese, when Windows' Japanese
    code page, GBK and Big5 are tried first. One that's encrypted, whose names say they're UTF-8
    but for one that isn't, or that none of those reads as it's stored, can't be copied raw, so it
    isn't written.
  - An FB2 (`Fb2DetailsWriter`) is read and written a token at a time, in UTF-8 whatever it was in,
    its declaration saying so, even after white space, as its encoding is found there, so its text
    stays character for character; only its title-info changes: the book title, the first author's
    name (its last word the last name, with the words before it that start one, as in Le Guin or van
    Gogh, and the rest the first; but a name given again for an author the book has, sharing its
    last word, or its first with the whole old last name, case and accents aside, keeps the old last
    name's length, as García Márquez's does typed as Garcia Marquez), the first sequence's name and
    number, a whole number as FB2's schema has it, and a coverpage showing a new binary, put after
    the others, the old one kept.
  - A CBZ (`CbzDetailsWriter`) keeps every file but its ComicInfo.xml byte for byte, as an EPUB
    does; ComicInfo.xml, made if there isn't one, or if it's blank or broken, rather than fail a
    long job at its end, gets Title, Series, Number and Writer, each where the schema's order puts
    it, and keeps what else it says, every element and attribute: one that isn't text in the
    encoding it says is read as the library reads it (`xmlTextOrWindows`), rather than made
    afresh. A comic's cover is one of its pages,
    marked `FrontCover` in its list of pages, as the schema has it, rather than moved: its pages
    stay as they are, and a reader that doesn't read the mark shows the first, as it did. Kendai
    reads the mark in a ZIP's comic (`ComicDetails`).
  - A PDF (`PdfDetailsWriter`) gets its title and author in its document information and in its
    XMP, if it has any, as `dc:title` and `dc:creator`, in the descriptions right inside its RDF,
    not those a pantry or a history keeps of other documents, each found wherever it says what
    Dublin Core's prefix stands for; XMP that isn't UTF-8 is left as it is. A PDF has no place for
    a series or a cover.
    They're added to its end as an update, PDFBox's incremental save, so every byte it had stays;
    one protected from changes by a password is saved whole without it, as the rest of Clean up
    saves it.

  A series' name and number are each written only if they changed: a series renamed keeps its
  number, a number cleared is taken away, and a series cleared takes its number with it.

  Details are written in Clean up's job (`BookCleaner`): alone for an EPUB or an FB2, and for a
  PDF or a CBZ when no fix is chosen and every page is kept as it was, in its place; otherwise
  into the book the fixes make. A PDF whose pages are drawn again gets the new title and author
  in its new document information, and one that keeps its pages gets them as one written alone
  does, saved whole; a comic's new ComicInfo.xml gets them too, its front cover the first page
  made from the one chosen, if that's kept. Shrink with details is never refused for coming out
  no smaller, as it isn't all that changed.

The converters are kendai's own code, since Calibre's are GPL: FB2, Kindle books and PDFs into
EPUB, described with the formats above, EPUBs into MOBI and AZW3, comics into CBZ, and guides into
UTF-8.

- **EPUB to MOBI** (`EpubToMobi`): Convert to MOBI, in the library's actions for an EPUB on the
  device, writes MOBI 6, the PalmDOC-compressed format every Kindle reads when a book is sideloaded.
  It's written from the MobileRead wiki's pages on the Palm database, MOBI, EXTH and PalmDOC, and
  from nothing else; none of Calibre's or KindleUnpack's code, which is GPL, was looked at. It's
  checked only through kendai's own Kindle reader (the tests convert generated EPUBs and read the
  MOBIs back); its header layout was compared by hand with real MOBIs' while it was built. It has
  never been tried on a Kindle.
  - `EpubSource` reads the EPUB: the container and package document, the spine's chapters, the
    contents from EPUB 3's navigation document or EPUB 2's NCX, the cover and the details. A book
    whose `encryption.xml` names anything but font obfuscation is locked; a book without a
    container, package document or chapters is damaged.
  - `MobiMarkup` flattens the chapters into one page of Mobipocket's HTML (jsoup reads each as a
    browser would): headings, paragraphs, superscript and subscript, lists, quotes, tables, rules
    and line breaks, with every other element giving way to what it holds, `<mbp:pagebreak/>`
    between chapters (not after one that shows nothing), and `<img recindex="N">` for pictures,
    including an SVG's `image`. A paragraph left empty goes. Before the chapters comes a contents
    page of links, from the navigation, else from each chapter's first heading; the `<guide>`
    names it and the start.
  - What the tags and the book's CSS say of an element, as far as MOBI 6 can show it, is its
    `MobiStyle`, which `MobiStyles` works out for each chapter from the style sheets it links to,
    its own `<style>`s and each element's `style`: the rules whose selectors are CSS's own and
    pick elements, `p + p`, `li:first-child`, `:nth-child(2n+1)`, `:not(.a)` and `[lang]` as well
    as element names, classes and ids, joined by CSS's combinators, weighed and ordered as CSS
    does, with `!important`. Only those go to jsoup, checked against CSS's grammar first and no
    longer than 256 letters: jsoup's own pseudo-classes, such as `:matches()`, which runs a pattern
    over each element's text, and `:has()`, which looks through all that's inside, could keep a
    conversion busy for ever, so they're passed over, as `:is()` and the like are. A word in a list
    (`~=`) and a language with its dialects (`|=`) are matched as CSS matches them, with a pattern
    of kendai's own, as jsoup's `~=` would take the book's for one. Styling says how far the
    conversion has got every 64 elements, so a long chapter stops when the job does. A
    pseudo-element, such as `::first-line`, a state, such as `:hover`, and at-rules' blocks,
    `@media`'s included, are passed over, but for `@media amzn-mobi`'s, whose rules are those a
    Kindle reading a MOBI follows, read in their places, four of them deep at most, so a sheet
    nested over and over isn't read again at every depth. A shorthand (`margin`, `padding`,
    `list-style`, `text-decoration`, `border`, `font-variant` and the older `page-break-before`
    and `-after`) is read as the longhands it sets, so whichever
    declaration CSS picks wins. HTML's own attributes and tags for a look count as the
    CSS they stand for, below the book's rules and an element's `style`, as CSS 2.1 counts them:
    `align` on a paragraph, a `div` or a heading as `text-align`, `<center>` as a centred block,
    `<font size>` (1 to 7, or `+N` and `-N` from 3) as the size browsers give it, and `<big>` and
    `<small>` as larger and smaller; books made from MOBIs, kendai's and others', are full of them.
    What an element takes from the one it's in, its text's
    look, alignment, indent and list markers, comes down as CSS has it, and a line under or through
    text stays under or through what's in it, as CSS draws it. A font size is measured as CSS
    measures it, from the size it starts with, `html`'s and `body`'s sizes included, `rem` from
    `html`'s. It's written as Mobipocket's readers know it, as real MOBIs have it: bold, italic,
    underline and strike as `<b>`, `<i>`, `<u>` and `<s>`, and a font size as `<font size="1">` to
    `"7"`, the nearest of the sizes browsers give those (10, 13, 16, 18, 24, 32 and 48 pixels of
    16), 3 being the size CSS starts with, each inside the block that holds the text and only
    where it changes; a block's alignment, the space above it (the larger of its top margin and the
    last block's bottom one) and its first line's indent as its `align`, `height` and `width`, in
    whole ems or else points, 12 to the em; its left margin and padding as a `blockquote` for each
    em, at most 10, a percentage being a share of a line of 40 ems, less the 2.5 ems CSS's own
    sheet indents a list or a quote by, as a MOBI indents them about as far by itself, and none for
    a list's item, which its list indents; and a page break before or after it as
    `<mbp:pagebreak/>`, the marks for where links land after the break before it, so a link lands
    on its page. An ordered list keeps its `start`, and its `type` from its `list-style-type`, else
    from the list's `type`, which CSS's rules outweigh; a list item keeps its `value`. A list CSS
    shows without markers, `list-style-type: none`, is written as plain blocks. An element CSS
    hides, `display: none`, is left out, though a link to it lands where it was, and one CSS shows
    as a block, `display: block`, is a block. Small capitals, `font-variant: small-caps`, are
    written as capitals, the small letters' a font size smaller, as MOBI 6 has none. A table is a
    table, its caption a paragraph before it, its rows from its head, body and foot, and each cell,
    empty ones too, with its `colspan`, `rowspan`, `align` and `valign`; one with a border has
    `border="1"`. A table in another's cell, which a MOBI can't show, has its cells run on with a
    space between.
  - Links are written in two steps, as a link's `filepos` is a byte of the text, and the text
    isn't known until it's whole. The markup carries marks for where a link can land (an element's
    `id`, a chapter's start) and for each link, a placeholder as wide as `filepos`'s ten digits;
    `MobiOffsets` then turns the text into UTF-8 bytes, taking the marks out and noting where each
    anchor fell, and fills in each link, so nothing moves after. The marks are characters for
    private use, U+E000 to U+E002, which a book never means, so they're taken out of what the book
    holds first: its words, its attributes and its contents' titles, those written as character
    references too. A link to an id the book doesn't have lands at its chapter's start; one to a
    file outside the book shows only its text.
  - The contents are also an index, the NCX, which a Kindle's Go to menu and its marks for the
    chapters read (`ContentsIndex`): a line for each of the contents page's, with its title, its
    depth, the byte it starts at, from where its link landed, and how far it runs, to the next
    line not under it, the last to the end of the body. `IndexRecords` writes it as INDX records,
    as the wiki's MOBI page describes them: a first record with the TAGX table of the tags each
    entry has (1 its start, 2 its length, 3 its title among the strings, 4 its depth, and when the
    contents nest, 21, 22 and 23, its parent and its first and last child) and, for each record of
    entries, its last label and how many it holds, listed by an IDXT table; the records of entries,
    at most 32 KB each, with their own IDXT tables; and the records of strings (CNCX), 64 KB each,
    which the titles point into. Nested lines go a level at a time, so a line's children come
    together, and labels count the lines in hexadecimal, all as wide, as real books' do; the INDX
    header's fields the wiki leaves unknown are as real books have them. A flat book's index has
    only the first four tags, as an older MOBI's has.
  - `MobiImages` numbers the pictures as `recindex` counts them, each once, the cover first and its
    thumbnail after it. `MobiPictures` keeps a JPEG or GIF of at most 127 KB, the limit in Amazon's
    guidelines for the older readers, and draws any other picture, a bigger one, and a JPEG that
    is progressive, CMYK or turned by its EXIF orientation (`JpegLook`; Kindles ignore it) again
    as a baseline JPEG: at most 1,600 pixels a side, on white where it was clear, at lower quality and then a
    quarter smaller each time until it fits. One Android can't read is left out. Each goes into a
    file beside the book, in the job's folder, as it's fitted (`RecordSpool`), and is read back one
    at a time as the book is written, so a book of a thousand big pictures needs the memory of one;
    the file goes once the book is written, or the job stops.
  - `MobiWriter` writes the file: the Palm database header and its record list, record 0 (the
    PalmDOC header, a 232-byte MOBI header for version 6 in UTF-8, EXTH, and the title), the text in
    records of 4,096 bytes before compression, each packed by `PalmDocPacker` (LZ77 with copies of
    three to ten bytes from up to 2,047 back, a space folded into the next letter, and runs of the
    bytes that can't stand for themselves), the contents' index, the pictures, and the FLIS, FCIS
    and end-of-file records; the header's first record after the book's text, and its NCX, are the
    index's first. Each text record ends with the multibyte entry the extra-data flags (1) ask for: the
    bytes of the character that carries over into the next record, up to three, and their number,
    so a character split between records reads right. Real books with an NCX also have the
    trailing entry the wiki calls TBS, and flags 3; it isn't described, so it isn't written, and
    how a Kindle takes an NCX without it is untried. The MOBI header's locale is the Windows
    number of the book's language for the common ones (English is 9), else 0. EXTH holds the authors (100), publisher
    (101), description (103), ISBN (104), date (106), cover and thumbnail offsets (201, 202), title
    (503), language (524) and, for a book that turns right to left, its direction (527). More than
    65,535 records is too big, and a picture over 16 MB, which the ZIP reader refuses, is left out
    like a missing one. The text goes out a record at a time, then the pictures from their file,
    and the header is written last, once every record has its place.

- **EPUB to AZW3** (`EpubToAzw3`): Convert to AZW3, beside Convert to MOBI, writes KF8 alone, as
  Kindles since 2012 read it, keeping the book's own pages, styles, fonts and pictures. It shares
  `EpubSource`, `MobiImages`, `ContentsIndex`, `IndexRecords` and `MobiWriter` with EPUB to MOBI.
  The MobileRead wiki gives KF8's header and EXTH but not the rest, so the rest is written as two
  real AZW3s from Project Gutenberg have it, read byte by byte while it was built and not kept, and
  as kendai's own KF8 reader reads it, which the tests read it back through: the FDST record, the
  indexes of skeletons and fragments, KF8's NCX tags, the `kindle:` addresses, the font records and
  the header's fields the wiki doesn't give. No other writer's code was looked at. It has never been
  tried on a Kindle.
  - `Kf8Markup` reads each chapter with jsoup, as XML if it's XHTML a reader can read and has a
    body (`Xhtml.isXml`), else as a browser reads HTML, as kendai's own KF8 reader does
    (`Xhtml.asHtml`), as a page can be HTML or have a mistake in it; and it makes it a file of the
    book, written as XHTML, in XHTML's namespace if the page didn't say. Scripts go. Each
    style sheet a page links to, and each of its own `<style>` blocks, becomes a flow (`Kf8Flows`),
    linked as `kindle:flow:NNNN?mime=text/css`, its `@import`s other flows and its `url()`s fonts
    and pictures; a picture is `kindle:embed:NNNN?mime=…`, and an SVG file shown as one is a flow
    of its own; a link to a place in the book is `kindle:pos:fid:FFFF:off:OOOOOOOOOO`, a fragment
    and how far into it, in base 32 (`Kf8Address`); a link to a file outside the book keeps only
    its text. Every element in the body that can hold something gets an `aid`, as real books'
    do. What the body holds, or what the one `<div>`, `<section>`, `<article>` or `<main>` it holds
    does, is cut between its children into fragments of about 8 KB; what's left is the file's
    skeleton, and the fragments go back in at the start of that element, which each fragment's
    selector (`P-//*[@aid='…']`) names.
  - `Kf8Text` lays the text out as KF8 has it: each file's skeleton and then its fragments, file
    after file, which is the first flow, and then the style sheets and SVG pictures, a flow each,
    which the FDST record lists. Links are filled in once every place is known, as for MOBI 6: the
    places ids name are marked, the marks taken out as the text becomes bytes, and each link's
    placeholder, as wide as its address, replaced; a place in a skeleton counts as its first
    fragment's start. The index of skeletons gives each file's place and length and how many
    fragments it has, each twice, as real books do, labelled `SKEL0000000000` on; the index of
    fragments gives each its place in the whole flow (its label, ten digits), its selector among
    the index's strings, its file, its number, and its place and length in its element. The
    contents' index adds to MOBI 6's tags the parent and children (21 to 23, always) and tag 6, the
    fragment and how far into it; its tag 1 is the place in the whole flow.
  - `MobiImages` keeps a KF8 book's pictures as `MobiPictures.fitForKf8` fits them, a JPEG, PNG or
    GIF of at most 256 KB as it is, else drawn again as MOBI 6's are, and its fonts: TrueType and
    OpenType ones (a Kindle shows no others), each in a FONT record, a 24-byte header (`FONT`, the
    font's size, flags 1 for zlib, where the font starts, no key) and the font compressed with
    zlib. A font the EPUB obfuscated is undone as it's read (`FontKey`): as the IDPF's 2008 font
    embedding says, its first 1,040 bytes mixed with the SHA-1 of the book's unique identifier
    without its spaces, or as Adobe's says, its first 1,024 with the 16 bytes of the book's UUID.
    A WOFF font is made the TrueType or OpenType font it holds again (`Woff`), as the W3C's WOFF
    1.0 says: each table inflated with zlib where it's smaller than it was, the tables laid out as
    the font's, in their tags' order on 4-byte bounds, and the `head` table's checksum adjustment
    worked out again. Before any table is unpacked its directory is checked: a table outside the
    file or over another, or one packed larger than it is, makes the font damaged, and a font that
    would be larger than a font record holds (32 MB, `KindleFont.MAX_FONT`) is too big; either is
    left out, rather than failing the book. The font is laid out from the directory's sizes and
    each table unpacked straight into its place, so making it takes no more memory than it does;
    a sheet's `format()` after a font goes, as it says WOFF. A WOFF 2 font, compressed with
    Brotli, which Android can't undo, is left out, as any font a Kindle can't show is (see
    [plan.md](plan.md)).
  - `MobiWriter` writes it as a MOBI 6, with what KF8 has more: version 8 in a 264-byte header,
    the FDST's record and how many flows there are where MOBI 6 says which records hold content,
    the indexes of fragments and of skeletons after the text and before the contents' (their
    first records at 0xF8 and 0xFC), no guide or DATP, the FDST before the FLIS, KF8's 52-byte
    FCIS, and the EXTH records for how many resources there are (125) and the cover's address
    (129). A fixed-layout book, `pre-paginated` in its package document or with Amazon's
    `fixed-layout` meta, says so (122, `true`), with the way it locks the screen (124, `portrait`,
    `landscape` or `none`) and the size its pages were made at (126, as `1072x1448`, from Amazon's
    `original-resolution` meta, else `rendition:viewport`, else the first page's viewport), the
    records the wiki gives for them. Its extra-data flags are 1, the multibyte entry, as for
    MOBI 6: real books also have the trailing entry the wiki calls TBS but doesn't describe, so it
    isn't written. Real books also have a guide index, naming the contents page, and a record of a
    zero byte or two after the text; kendai's have neither.

- **Comics to CBZ** (`ComicConverter`): Convert to CBZ, in the library's actions for CBR, CB7 and
  CBT comics, reads a comic as the reader does (`ComicArchives`), libarchive's pages
  on the way kept beside the CBZ in the job's folder, and zips each page's picture as it is, in the
  reader's order, named by its number, as Clean up names them (`CbzWriter`), then every other file
  in the archive (`isComicExtra`) byte for byte at its own path, such as its ComicInfo.xml, page
  list and all, a scanner's notes or a picture kendai doesn't show, streamed from the archive read
  through again (`ComicArchive.eachExtra`). A Mac's leftovers, its `__MACOSX` folder and `._` files,
  are left out, as is a second file at a path. Its pages are the comic's, one for one, so it keeps
  the place, bookmarks, highlights and page layout as they are, and its names are UTF-8, as Java
  reads a ZIP's, so Fix the details copies it as it copies any CBZ (`ZipRewrite`). The pages kept
  on the way from a run the app's closing or a power cut stopped are deleted before it starts. A
  comic with no pages is damaged.
- **Guides to UTF-8** (`TextRecoder`): Convert to UTF-8, in the library's actions for a text guide,
  opens a screen of its own (`ui/convert/`), which says it's opening the guide if that takes a
  moment. It reads 64 KB of the
  guide from its first byte beyond ASCII, and a few kilobytes before it, or its start if it has
  none, and lists the encodings it could be written in (`TextEncoding`), likeliest first
  (`rankedEncodings`): a UTF-16 byte-order mark puts its UTF-16 first; then UTF-8, if the bytes are
  mostly UTF-8 as the guide reader judges them (`isMostlyUtf8`), with a letter beyond ASCII at
  least; then those that read the bytes without a mistake; then code page 437 after the rest,
  unless the guide reader would read the guide in it (`readsAsDos`, see Text guides), and
  Shift-JIS after the rest, unless the guide has a letter it writes in two bytes, as Japanese has,
  rather than only half-width kana, a byte each, as Windows-1252's leaders of middle dots read in
  it; then by how much the text each reads looks like writing (`scoreOf`); then in
  `TextEncoding`'s order: UTF-8, Windows-1252 and code page 437 first, as most guides are written
  in them, so a French guide, whose accents Windows-1250 reads as letters too, "COMPLČTE", or a
  price in pounds, which KOI8-R reads as "ё39.99", is Windows-1252's; and code page 437 before
  Shift-JIS, which reads its box drawing as half-width kana. ASCII, the no-break space, line
  breaks, kana, the symbols Japanese guides draw with (※, arrows, shapes, stars, ♪ and ×), the
  commonest Chinese characters and Hangul syllables count fully, as do signs where writing has
  them: a currency sign before a digit, as in a price; a middle dot or an arrow of « or » beside
  another, as leaders and a heading's arrows are drawn; and Spanish's ¿ and ¡ opening a word,
  which Windows-1250 reads as letters, "żDónde". Rarer ones, and Latin-1's other signs, count
  half; control characters, private use and "�" against; a word that mixes alphabets, has a
  capital in its middle, repeats a letter three times, or is accented Latin letters alone, as
  Cyrillic read in a Latin code page is, a quarter; box drawing counts fully only beside more of
  it, and not as the third of one in a row unless it's a line across or shading, as a row of
  corners is Windows-1252's middle dots read in code page 437 or KOI8-R; and half-width kana only
  in a word of them, and not as the third of one in a row, as box drawing read as them is. Code
  page 437 is the device's, or kendai's own table, from Unicode's
  mapping, if Android lacks it (`DosCharset`); Windows-1252 is always kendai's own
  (`Windows1252Charset`), which reads the five bytes it has no letter for as the control characters
  of the same numbers, as Android does, where Java's says they aren't text, so the tests read a
  guide as a phone does; Japanese, Chinese and Korean prefer Windows' code pages, which extend the
  standards. UTF-8 (`MendedUtf8`) keeps the guide's UTF-8 as it is and reads
  each stray byte as Windows-1252 does, so a quote pasted from Windows comes out right; kendai reads
  the UTF-8 itself, by Unicode's table of well-formed UTF-8, as Android's decoder needn't say where
  a stray byte was. The screen previews the guide's first lines from the one with the first byte
  beyond ASCII, as the encoding chosen reads them, in the guide reader's type; a guide that's UTF-8
  already, or all ASCII, says there's nothing to convert. The job decodes the guide as it streams, a
  byte the encoding has no letter for becoming "�", and writes UTF-8 without a byte-order mark, each
  line ending as it did.

## Tablets and e-ink

- **The window's width** picks the layouts, from 600 dp, where Material's medium width class
  starts: a tablet's, or a phone's on its side. There the places have a rail down the side rather
  than the bar along the bottom (`Frame`), and Home has its pinned groups beside Recently added.
  Both go by the window's width, as the reader's panel does, not by the room a screen is given in
  it, so a window 600 to 680 dp wide has the rail and Home's two columns, rather than the rail
  leaving Home too narrow for them (`windowAtLeast`). Only crossing a width composes a screen
  again, not each step of a window being resized. A window is measured as it is, so one side of a
  split screen gets what its width calls for. The library's grids fit as many covers across as
  there's room for (`GridCells.Adaptive`).
- **Two pages in landscape:** PDFs, comics and fixed-layout EPUBs show two pages side by side in a
  window wider than it's tall, unless that's turned off for the book. A reflowed book's pages show
  in as many columns as fit lines of 65% of Readium's optimal 640 dp, with their margins
  (`preferencesOf`): two on a tablet on its side, from about 950 dp wide, one on a phone or a
  tablet upright. Readium's own optimal line fits two only from 1,400 dp.
- **A side panel** holds the contents (a guide's sections), with the bookmarks and highlights, and
  the search, beside the page in a window 840 dp wide or more, where Material's expanded width class
  starts, as on the Tablet guide board: a tablet on its side, and also a phone on its side when it's
  840 dp wide, as a Pixel 8 is at 911 dp. It's 320 dp wide, as high as the reader, with the page and
  its bars past it (`ReaderSheets`, `SidePanel`), and keeps clear of where Android's bars are even
  while the reader has put them away, so it stays still as they come and go (`panelInsets`). It
  stays open as the reader goes places from it, the bars staying as they were, until its button, now
  "Hide contents" or "Hide search", or Back hides it. Back's gesture takes it as it goes, as it does
  Material's navigation drawer: it shrinks toward its side, by as much as 24 dp across and 48 dp
  down, or stretches 12 dp across when the gesture comes from its own edge, and closes as the
  gesture ends, or grows back if it's given up; in e-ink it stays still till then
  (`rememberPanelBack`, `goingBack`). TalkBack names it, and a keyboard comes into it, at the
  contents' tabs, which take a keyboard's focus but not a touch's, or at the search's field. The
  page-turn buttons and volume keys turn pages with it open, and the arrows too, unless it has the
  keyboard's focus, as the search's field or the sections' filter has once typed in
  (`panelHasKeys`); a search over the page, in a narrower window, has all the keys. The appearance
  and the voices still open over the page, and in a narrower window everything opens over the page
  as before, putting itself and the bars away as the reader goes places.
- **The panel keeps the place.** Opening or closing it narrows or widens the page, which is laid out
  again. A reflowed book's page is readied for that first, as for the read-aloud bar: the page makes
  room for the panel, or takes it back, only after `PlaceKeeper.resize`, so where Readium passes
  through on the way isn't taken for the reader moving, and they're taken back to their place
  (`rememberPanelRoom`). The two pages, the compact read-aloud bar and Readium's columns go by the
  room left beside the panel, not by the window, so opening it can show one page where there were
  two, or one column for two, and the place is kept through that too. Readium says a spread of a
  fixed-layout book is at its first page, so the book keeps to the page the reader was on while it's
  still shown, going one page to two and back without moving them to the other, and says nothing
  while it lays the pages out again (`FixedPlace`). Readium drops a turn asked for while it takes
  the pages back to the reader's page, as its moves only try for the lock that its going to a page
  holds, so a turn asked for then waits till they're laid out, and turns after those kept before it,
  as Readium drops a turn asked for while another's under way too; a jump made meanwhile lets them
  go, as they'd turn on past where it went (`TurnsOnceLaidOut`, `FixedPlace.jumped`). PDFs and
  comics keep the place the same way, turned (`TurningPagesState.placeAmong`) or scrolled in rows of
  two (`ScrollingPagesState.place`).
- **E-ink mode** is a theme of its own, black on white with no shadows, greys or colour
  (`WashiEink`), where nothing ripples; screens ask `Washi.eink`, and the readers' bars and screens
  come and go at once. Material's own motion, as a sheet rising, a menu opening or a switch sliding,
  is where it's going at once, the theme's motion scheme being all snaps (`StillMotion`). A sheet
  leaves the page above it as it is, rather than dimming it in a grey that ghosts, and has a 2 dp
  black rule round it, as the E-ink reader board's card has, drawn where the sheet is as it's
  dragged (`KendaiSheet`). Back closes it at once, rather than shrinking it with the predictive
  gesture, which would ghost and leave the rule where the sheet was, as Material draws the shrink
  inside what kendai's rule is drawn round. A question's window neither dims the page nor fades,
  and has the rule too (`KendaiDialog`, `StillWindow`). Pull to refresh shows a still ring where
  Material's would spin,
  once pulled far enough and while kendai looks (`PullIndicator`). Icons are drawn in 2 dp lines
  rather than 1.6, each kept drawn both ways (`KendaiIcons`). A PDF's page thumbnails are edged in
  black rather than shadowed. A button that can't be used yet is ink on paper inside a dotted rule,
  as the E-ink library board's Previous page is; its usual colours would both be black
  (`InkButton`); `LinkButton` and `RuleButton` get one too, menus have a rule in place of a shadow
  (`Menu`), and `SelectionMark`'s empty circle is paper in an ink rule. The first time a book is
  read in e-ink, the reader shows where to tap, as on the E-ink reader board: the zones for back,
  the menu and next, as Settings has the sides, in the 30%, 40% and 30% of the width every reader's
  taps go by (`SIDE_SHARE`) and clear of its bars, swapped for a book read right to left, though not
  for a language written so, under a card saying so, until Got it or Back. The card waits for the
  first page to be drawn (`PagePictures.drawnOne`), in a PDF or comic. Taps go no further meanwhile,
  and TalkBack reads only the card and the zones, each saying what a tap there does. It's kept in
  settings as seen (`TapZones`), and each reader's route holds two state holders: its reader's view
  model, and `TapZonesViewModel`, which says only whether the zones show. E-ink mode is switched on
  for known e-ink makers (Onyx, Bigme, Meebook and others), with a setting to override. Page-turn
  buttons arrive as page and volume key events. A swipe turns a book's page at once, reflowed or
  fixed (`swipesTurnAtOnce`), rather than Readium's pager following the finger. Every so many pages
  turned, as Settings › Reading defaults' Full refresh chooses (every 3, 6 or 12, or never; 6 at
  first, as on the E-ink reader board), every reader on an e-ink screen shows a frame of black, then
  one of white, 200 ms each, over the whole screen, to clear what earlier pages leave behind: an
  e-ink screen redraws whole for a change as big as that, so no maker's own way of asking for it is
  needed (`FullRefreshes`). The library's lists still scroll; see the plan's Left for later.

## Accessibility

The rules every screen follows, so TalkBack, Switch Access and large text work without a separate
mode; the pass of 2026-12-18 brought the rest of the app up to them.

- **Icon-only controls** have a `contentDescription`; a picture beside words has none. A job card's
  buttons say which job they're on ("Cancel, Converting Kokoro to EPUB"), as every card would
  otherwise say the same.
- **Touch targets** are 48 dp: a small custom clickable is within 48 dp of its edges, as Compose
  takes a touch that near, and Material's controls keep `minimumInteractiveComponentSize`.
- **Rows** that act as one control are `clickable` (which merges what's in them) with a `Role`;
  choices are `selectable` or `toggleable`, so TalkBack says whether they're chosen or on.
- **Section titles are headings** (`semantics { heading() }`): a screen's or sheet's title, a
  dialog's, an empty page's, `Overline`, and the book's title on Details. TalkBack can jump between
  them.
- **Progress** is a `progressBarRangeInfo` (`ProgressLine`). What changes on its own, such as a
  server's answer or a search's count, is a polite `liveRegion`, on a line that's already on the
  screen, as TalkBack doesn't hear a region as it appears. A job that ends while kendai is on the
  screen is said once, in a few words ("Converted Kokoro to EPUB", "Converting Kokoro to EPUB
  stopped"), by `JobEndings`: a polite region over every screen, a dot that draws nothing, as
  TalkBack leaves out a node with no size or one under another, whose words go after five seconds.
  Android 16 deprecated `announceForAccessibility`, so a region is the way. What it says, and when,
  is a plain holder's (`JobEndingWords`), which says jobs that end close together, the next before
  TalkBack has the first, together, or how many, for more than three (`endingsOf`), and follows the
  jobs only while its words are collected,
  as they are while kendai is on the screen, and afresh each time: jobs that ended while kendai was
  away, which their notification told of, aren't said as it comes back, nor a cancelled one, nor a
  save the user made. Before new words the region is empty for 200 ms, longer than the 100 ms over
  which Compose gathers changes for TalkBack, so words the same as those just said, as when a job
  stops again straight after Try again, are heard too; and the words count as heard only once
  they've shown for as long, so words put away sooner, as another job ends, are said again with
  its.
- **The reader's touches have actions.** A tap at a side, a tap in the middle and a pinch are
  `pageActions`, custom actions on a book's page, a PDF's or a comic's: next page, previous page,
  show or hide the bars, and for a PDF or comic zoom in or out. A guide's lines offer the same,
  and the bars' progress rule is a slider (`setProgress`).
- **Large text:** a fixed `height` is a `heightIn(min)` wherever words sit in it, so the bar, chip
  or field grows with them, and text ellipsizes or wraps rather than clips. `sp` is for text and
  `dp` for everything else. A field only a few characters wide, as an SFTP server's port is, keeps
  its width from the boards unless the text it's for needs more at the user's text size
  (`fieldWidthFor`, measured as typed).
- **Contrast:** text and icons are 4.5:1 or better on their surfaces in light, dark and e-ink, as
  the theme's tokens are, and outlines 3:1. On the Sepia reading theme, whose page is darker than
  Paper's, `readerColors` gives the reader's bars and sheets the seal and the outline a touch darker
  (`#A43D29`, 4.7:1, and `#887C6D`, 3.0:1, where the light theme's are 4.49:1 and 2.9:1), as the
  owner chose on 2026-12-19; `ReadingLooksTest` checks every theme. Hairline rules (1.3:1) are
  decoration.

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

A Markdown or HTML document is kept offline a fourth way, as it's converted: nothing in it that
would fetch something, from the web or the device, comes into the book (`BodyCopy`,
`DocumentStyles`).

## Servers and secrets

As in tansu: server details in DataStore, passwords and keys encrypted with an Android Keystore key
and kept out of backups, and SFTP host keys saved on first connect and checked after.

- **Adding one:** Settings › Add a server picks SMB or SFTP, then its form. Connect checks the
  details by listing the server's starting folder on a connection of its own (`ServerCheck`), and
  only then saves it. Nothing is saved from a check that fails, or one given up on.
- **What's kept:** `Servers` keeps each server in the `servers` DataStore, in the order it was
  added, and its password, or private key and passphrase, in the `secrets` DataStore, sealed with
  AES-GCM under the `kendai-secrets` Keystore key (`StoredSecrets`, `KeystoreCipher`), off the main
  thread. A secret that can no longer be opened, as after the Keystore lost its key, is a login to
  enter again. A saved server that can't be read, as from a kendai that kept them otherwise, is
  left out and logged rather than taking the rest with it, and goes for good when another is
  saved. Removing a server forgets its secret first, so one left behind asks to sign in again. The
  form keeps what's typed across Android closing kendai, never a password, nor a key file picked,
  and so nor its name. A key file that can't be read, or is too big to be a key (over 64 KiB), is
  said to be so.
- **SFTP keys:** a server never seen before is refused with the key it sent, which the form shows
  to trust; once trusted, it's pinned with its kind (`Server.trustedKey`), and any other key stops
  the connection until the user decides, shown beside the trusted one. Kendai asks the server for
  the trusted kind first, as OpenSSH does for a host it knows, so a server that adds a newer kind
  of key, as an upgrade or `ssh-keygen -A` can, still sends the one trusted. Changing the host or
  port forgets the pinned key. Android's own BouncyCastle is replaced by the whole one when kendai
  starts, for SSH's key exchanges. Its provider names each algorithm's class as a string, so R8
  keeps the provider whole, and the class sshj looks up by name to know it can decrypt an old PEM
  key; the rest of BouncyCastle shrinks to what they use (`proguard-rules.pro`).
- **SMB shares:** a share that isn't there is answered with the shares the server has, asked for
  over its `srvsvc` pipe (`Srvsvc`), to pick from. A share the server has but won't open says so.
- **The home network:** on Android 17, Connect asks for local network access first, whatever the
  host: a name can't say for sure where a server is, as a router's own names and split DNS show.
  Turned down, a host that can only be at home, a private or link-local address or a `.local`
  name, is said to be out of reach at once, without trying it; any other is tried, as it may be on
  Tailscale, whose addresses (100.64/10 and `fd7a:115c:a1e0::/48`) aren't home. One that looks
  local and can't be reached (`LocalNetwork.looksLocal`: those, a bare name, or one ending in
  `.lan`, `.home`, `.internal`, `.home.arpa`, `.localdomain` or `.fritz.box`) is said to be kept off
  the home network, and Connect then asks again, opening kendai's settings once Android has
  stopped asking. The phone itself (`localhost`, `127.0.0.1`, `::1`), as for an SFTP server in
  Termux, is never the home network.
- **Passwords on screen:** a hidden password reaches accessibility services as dots, one a
  character, as from Android's own password fields; shown with its eye button, it's the password.
- **Removing one:** its edit screen asks once, saying how many library folders and books leave the
  library with it, then takes them out and forgets the server and its secret. Each book counts once,
  and one also in another library folder stays, so it isn't counted; when none leave, it says so.
  Places, bookmarks and highlights stay. Its books kept offline that are on no other server leave
  the device, as they'd be out of sight, as Delete frees a book's room, and the dialog says how many
  (`ServerLibrary.Held.kept`). The library frees them itself (`Library.removeServer`), as it knows
  which those are: it asks before the folders go, leaving the server's own files out, as a look
  walking them meanwhile may put some back. Leaving the screen part-way doesn't cut it short, nor a
  new share's save: a server left with no folders would keep its books kept offline out of sight for
  good. Nothing on the server changes.
- **Changing one:** a new host, port or sign-in keeps its folders. A new share takes them out of the
  library, as they're in the old one, so Connect asks first, saying how many of its books kept
  offline leave the device, then goes on to choosing folders on the new share. Those books wait
  (`Library.changeShare`) for the first look that reaches the new share, as it may have them too,
  such as a share renamed on the NAS with the same files: they stay kept if it finds them, by their
  fingerprints, and what it doesn't find on any server leaves the device then. A look that can't
  reach the server, or can't finish, leaves them waiting for the next, as does one during which the
  share changed again, as what it found may be of either share. They wait in kendai's own
  files (`KeptFromOldShares`, `old-shares.json`), written down whole on each change, until the look
  that settles them is done, so they still wait should Android end kendai first, even in the middle
  of that look.
