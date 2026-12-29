# Changelog

What changed in each version of kendai, newest first, in plain words. A release moves what's under
"Unreleased" under its version; see [docs/releasing.md](docs/releasing.md).

## Unreleased

## 0.41.0 - 2026-12-29

Fixes: pulling down to refresh no longer hangs, or closes kendai, over big PDFs on a server.

- Pulling down to refresh no longer hangs with its ring at the top, and kendai no longer closes
  while it looks through a server with big PDFs in it. Reading a PDF over 16 MB in parts for its
  cover, new in 0.40.0, could take all the phone's memory on some PDFs, so it's taken out: a bigger
  PDF on a server shows its file's name, without a cover, until you first open it, as before. Those
  that have their covers keep them.

## 0.40.0 - 2026-12-20

The notes left for later, built: saving on servers and sync made safe, Clean up, converting and
read-aloud, guides in more encodings and read as a book, and the library's folders.

- A guide on a server opens at once the next time, while kendai still has its copy, rather than
  being read through again each time it's opened.
- A guide read aloud brings the sentence it reads up from under the way back after a jump, rather
  than reading it there, hidden, as it could be in a window half the screen's height.
- Reading a guide aloud passes over rows of marks beside its words, as dots leading to a page,
  rules beside a heading, long arrows and a table's lines, rather than naming each mark; and a guide
  justified with runs of spaces between its words is read in sentences across its lines, rather
  than a line at a time, as a table's rows still are.
- A Clean up or a Convert to UTF-8 of a book on the phone that changed in place before it ran, or
  while it was paused, stops, saying the file changed, rather than using the pages or the encoding
  chosen for the book as it was.
- Recognise text reads a page drawn at under 200 dpi, as a scan at 150 dpi is, scaled up to 300,
  which Tesseract reads better, as far as the pixels a page is drawn with allow, and reads a PDF
  that says what language it's in in that language first, offering it to download if no language
  is installed.
- On a skewed scan whose pages are kept as they are, a highlight of recognised text sits on its
  word's own part of the sloping line, rather than covering the line's whole height.
- A story, or anything else in a .txt file, can be read as a book: Read as a book, in the library's
  actions beside Convert to UTF-8, opens it in the book reader, its text flowing to fit the screen
  as a Markdown document's does, saying how far it's got as it's first read. Where you are in it
  is kept apart from the guide reader's place, and synced; the library's progress follows the guide
  reader.
- Guides saved as UTF-16 or Shift-JIS open in the guide reader, read from a copy in UTF-8 that
  kendai makes the first time and keeps, or again if the guide was still being written then, as by a
  download; the guide itself isn't changed, and Convert to UTF-8 still converts it.
- In e-ink, the screen is fully refreshed every 6 pages, flashing black and then white to clear
  what earlier pages left behind. Settings › Reading defaults › Full refresh makes it every 3 or
  12 pages, or never.
- In a guide, Chinese, Japanese and Korean letters take two columns, as where the guide was written,
  and accents that combine with the letter before them take none, kana's voiced sound marks among
  them, so what follows them on a line lines up. A guide read before is read through once more, the
  first time it's opened, to count them so.
- In a guide, a line in Hebrew, Arabic or another right-to-left script is set against the guide's
  right edge, as the first of its letters with a direction says, rather than at its left; a
  table's rows, drawn in boxes or ASCII's rules, stay left to right at its left, as their borders
  do, but not a heading between short rules, nor words with a "|" among them.
- When two jobs end at almost the same moment, TalkBack says how each of them ended, rather than
  only the later; when more than three do, it says how many.
- In e-ink, a swipe turns a reflowed book's page at once, as it does a fixed-layout book's, rather
  than sliding it across, and Back closes a sheet at once rather than shrinking it as you swipe.
- An old DOS guide shows the boxes and rules it was drawn in, and its accented letters, as a German
  or Spanish one's, rather than rows of accented letters and signs, with letters missing, without
  converting it to UTF-8 first; Convert to UTF-8 picks DOS's code page for the same guides, and only
  for them. It puts Windows-1252 first for a guide that reads as well in another code page, as a
  French or Spanish guide's accents and a price in pounds do, rather than one that reads "£" as "ё".
- Reading a guide aloud passes over more of the banners drawn in letters, such as those drawn in
  stems of one capital, as HH, while codes and moves that look like them are still read.
- With TalkBack, selecting a PDF's text starts with the page's first sentence, rather than the
  whole page, and the page's actions choose the words from there a sentence or a line at a time:
  the next, the one before, one more, or all of them. TalkBack says the words as they change, or
  for more than 30, how many, and the first and last few.
- A link in a PDF to a place on another page takes you to that place, a third of the way down the
  screen and across to it, or to its half of a double page shown in halves, rather than to the top
  of its page. In a PDF over 32 MB, the first link you follow can still go to the top of its page,
  while kendai reads where the PDF's links go.
- On a tablet, the contents or the search beside the page shrink toward their side as you swipe
  back, and close as you let go, or grow back if you don't.
- A PDF scrolled two pages to a row stays on the page you were on as the panel beside it opens or
  closes, rather than moving to the other page of its row; and with two pages shown, the page a
  link or a search goes to is where you are, rather than the one beside it.
- A page turned in a fixed-layout book while it's laid out again, as the panel beside it opens or
  closes, turns once it's ready, rather than being lost, and so does each turn after it; a jump made
  meanwhile goes where it's meant to, rather than a page past it.
- Open with always lets you choose the app, in Android's chooser, even when one is set to open that
  kind of book, and offers comic readers that know CBZ and CBR comics only by their older types
  too.
- Rename can name books with their series and number too, as "Author – Series 4 – Title", for
  several books at once or, with Name it with its series too, for one.
- Move or copy says where the books come from, as Delete does, and its size is only what goes
  into the folder you're in: a book with a copy there already stays as it is.
- Move or copy from the Folders view leaves a book with another copy in the folder you choose
  where it is, rather than putting a second there, as "Kokoro (1).epub".
- Move or copy says nothing at its foot until it has read the books chosen, rather than "0 books",
  and says so if none of them are in the library any more.
- A server folder taken out of the library and added back before Undo runs out, or before kendai
  next starts, keeps its books kept offline, rather than letting them go, and so does a folder
  inside it added, or the same folder taken out again while Undo is offered.
- A book cleaned up or given new details and saved in its own place while the library is looking
  through its folders shows as soon as the library finds it, rather than only after it looks again.
- A cover picked from your pictures is never written into a book cut short, even after the power
  goes as it's kept, and a cover kept for details that couldn't be saved doesn't take up room.
- A cover picked from your pictures while Also write into the files is off is written into the
  book as you picked it once you write its details, rather than not at all.
- Shrink keeps every pixel of a black and white picture in a PDF whose pages are kept as they are,
  saving it again as a fax only where that's smaller, rather than scaling it down, which could lose
  a line a pixel wide.
- Folders on the phone are chosen in kendai, as a server's are, from the first run's Add another
  folder and Settings › Library folders, so Download can be added, and folders inside one left out.
  A phone with an SD card starts with each of its storages, named as Android names them.
- In e-ink, a swipe across a fixed-layout book's page turns it at once, as a tap does, rather than
  sliding it across; a page zoomed in still pans, and a drag up or down never turns it.
- A fixed-layout book's page shown alone where two pages show side by side, as a cover often is,
  is in the middle of the screen, as a comic's is, rather than on its side of the spine beside an
  empty page.
- Settings › Reading defaults chooses the voice books in the phone's language are read aloud in,
  each heard first, as the reader's voice sheet does. Its sheet opens at once, saying the voices
  are being looked for until they're found, which TalkBack says too, and a voice or speech engine
  installed meanwhile is found as you come back.
- A comic's double page can be read a half at a time on an upright phone: Split double pages, in
  the page bar while pages turn one by one, shows each half in turn, as big as fits. It's off to
  start with, and holds for every comic and PDF. A comic whose last page is a double page is read
  to its end at that page's second half.
- Settings › Reading defaults chooses what a tap at each side of the page does, in every kind of
  book: left back and right on, the other way round, both sides on for reading with one hand, or
  neither, so a tap anywhere only shows the bars.
- A PDF can scroll or turn pages on its own, whatever Settings says for PDFs: a toggle in its page
  bar switches it, beside Fit to width and Two pages.
- A book marked finished, or new, by hand keeps that status when it's laid out anew while it's
  open, as in another size, turned, or with two pages side by side, as long as the screen still
  shows where it was.
- Clean up keeps a comic's WebP page a WebP when it draws it again, rather than making it a
  JPEG, and keeps every pixel of one that kept them all. An animated WebP page is kept as it is,
  rather than losing all but its first frame.
- A paused Clean up carries on from the page it reached, rather than drawing its pages again from
  the first.
- Settings › Reading defaults sets the look of every book too, as the Appearance sheet does: the
  theme, font, size, line spacing, margins and justifying.
- With two pages side by side, a comic's double page, or any page wider than it's tall, has the
  screen to itself, and the pages after it pair up from the next, wherever you open the comic; a
  double page you've zoomed into stays zoomed as you turn two pages on or off.
- Swiping to a book's very first or last screen no longer leaves the page resting between two
  screens: once your finger's up, it settles on the nearer one, unless you touch the page again
  first.
- A book whose file holds several chapters names the one you're reading in its bars, even straight
  after a jump or on a picture, rather than the file's first throughout, and the time left in it
  runs to the next one. So do its bookmarks, highlights and search finds, by the chapter their
  words are in, a highlight's as soon as it's made; words just before a chapter's heading on the
  same screen, as its number, are in that chapter, whether found, bookmarked or highlighted, and on
  a tablet's bigger screen too.
- The time left in a chapter, under a book's page, learns how fast you read as you turn its pages,
  rather than going by an average reader's pace. Skimming, putting the book down, jumping about,
  pages the voice turns as it reads aloud and a fixed-layout book's pages don't count, one slow page
  hardly changes it, and two books open at once both teach it.
- A book whose file was deleted or moved away outside kendai stays in its groups, dimmed and marked
  Missing, rather than vanishing from them. Tap it to see where it was last seen, look for it
  through the library's folders and servers, with TalkBack saying how that went, or remove it from
  the library on this device, which leaves it in its groups on your other devices. Found again,
  anywhere kendai looks, it's back in its groups with its place and highlights. A book kendai
  deletes, moves or replaces itself is never marked Missing, even while the library is looking
  through its folders.
- Removing a folder in Settings › Library folders offers Undo for a few seconds, which puts it back
  as it was, with its books, the folders hidden in it and those left out of it, and its books kept
  offline still kept. Leaving the screen straight after removing a folder, or after Undo, still has
  it done, and closing kendai while Undo is offered still frees the room its books kept offline
  take, as kendai next starts. Undo's time running out for one folder never lets go of another
  removed just after it.
- Each book in a list now ends with a More button, as in the design, which opens the actions sheet
  for that book alone. Closing the sheet, or cancelling what it asked, leaves no books chosen.
- Details shows how many pages a PDF or a CBZ comic has before it's ever opened, counted from its
  file, and a PDF's description, from its subject. A CBR, CB7 or CBT comic's pages, and a PDF's on
  a server, show once it's been opened, as counting them would unpack or download the whole file
  each time.
- A comic's page or a folder whose name starts with a mark that shows nothing, as a direction mark,
  now sorts among the rest by its name, rather than after them.
- Choose folders and Move or copy ask a server no more than four things at once, the folder opened
  too, where they could ask five or six as one folder was opened while another's were still being
  counted.
- A folder added to the library inside one left out of another folder of it now shows its books
  under itself alone, not under the other folder too, and each counts only its own books.
- Writing a book's edited details into its file no longer leaves a copy of the cover picked for it
  behind in kendai's storage, even when Clean up or a conversion saves the book in another format
  in its place.
- A PDF whose author line lists its authors with "and", as "Neil Gaiman and Terry Pratchett", or
  with commas between three or more, is now under each of them in the view by author, while a name
  with one comma, as "Le Guin, Ursula Kroeber" or "Jane Doe, Product Manager", stays one author.
- A series' books numbered in other scripts' digits, as fullwidth "３" or Arabic-Indic "٣", are put
  in order by their number's value, among those numbered in 0 to 9.
- Settings › Library has a default sort and view, set in the same sheet as a list's: every list
  of books starts out as it says, until it's given its own, but Continue reading's and Recently
  added's pages, as Home shows them, and a series', in the series' order.
- Books on a server can be converted, cleaned up, have their details fixed and guides converted to
  UTF-8, as books on the phone can. Kendai gets the book from its server first, saying how far it's
  got, or uses its copy kept offline, and saves the new book next to it on the server, in its place,
  or on the phone. A server that stops answering as a book is saved leaves no half-written book, and
  Save tries again; a book that changed on the server meanwhile, even as the new one was copied
  there, isn't replaced, and a book saved in place of one that's gone since is saved all the same.
  Saving again after the server stopped answering as the new book was given its name or the old one
  was deleted, or after kendai was stopped between the two, saves the new book once, rather than
  twice.
  A book converted after it changed on its server, before kendai looked again, is converted as it
  is now, and saved in its place; one cleaned up or converted to UTF-8 after it changed on its
  server stops, saying so, as what was chosen for it may not fit it any more, and Try again says so
  at once, without getting the book again, while it's still changed. A phone whose clock
  is a day or more ahead no longer deletes a book another device is still saving on that server.
- Keeping books offline: Try again carries on each book from where it stopped, even when another
  book comes first or the connection drops just as it carries on, unless it's changed on its server
  since, when it starts again, even if it was
  rewritten with the same size and date; so does a book being fetched to be read when Android
  closes kendai. Books kept offline from a server's old share still wait for a look at its new one
  if Android closes kendai meanwhile, rather than staying on the phone out of sight. A job kendai
  can't read after an update is left out, rather than all the jobs with it.
- A book on a server rewritten with the same size and date, as some tools write files, opens as it
  is now the next time, rather than as it was. Two copies of a book under different names, as a ZIP
  and a CBZ, each open as what their names say. A CBR, CB7 or CBT comic from a server still reads
  if Android clears kendai's copies of books while it's open.
- PDFs over 16 MB on a server have their covers, titles and authors in the library once kendai has
  looked through the server, rather than once they're opened: kendai reads only the parts of them
  it needs for those. One whose cover is too big to read that way has its title and author all the
  same.
- Moving a book to a folder on another of an SFTP server's disks works: kendai copies it there,
  then deletes the original, as it does on an SMB share over two disks.
- A sync that stops as the server's out of reach is tried again while kendai's in front: two
  minutes later, then a little later each time, up to an hour apart, and as kendai comes back if
  its time came while it was out of sight. One that found its folder locked,
  read-only or full is tried again hourly, three times, and Sync now tries again; one whose folder
  has gone isn't tried again by itself. Settings › Sync says when the next try is. A server that
  turned kendai's login down isn't tried again by itself, as only its details in Settings ›
  Servers can mend that.
- Settings › Sync can forget a device you no longer sync, as one reset, reinstalled or given away,
  from its More menu: it's off the list on all your devices once they sync, rather than for 30
  days. Two devices by one name are told apart by when each last synced; one whose clock is
  ahead says it synced just now.
- Continue reading and Sort by Last read put the book read last on this phone first, even after
  one read on a device whose clock was set far ahead, or on this phone while its clock was. Books
  read on this phone while its clock was ahead keep their order among themselves once it's put
  right, after the book read before them, and a book read on another device since comes before
  them.
- Sync: the same place bookmarked on two devices before they synced is one bookmark after it,
  keeping the name either was given, the newer if both were.
  Groups holding too many books to sync are said to, rather than counted as a book too big.
- Converting a PDF locked with a password asks for its password, as the reader does to open it,
  and tries it before the PDF is converted: as you start, for a PDF on the phone, or once its job
  has fetched it from its server, on the Jobs screen, where the job waits for it while the jobs
  after it run, and carries on once it's typed, after the one running then. The password is
  kept only while the job needs it, never saved, so a conversion carried on after kendai was closed
  asks for it again, and a book that failed keeps it only while its job offers Try again. Books
  converted while a password is asked for wait their turn, rather than taking the place of those
  asked about, and aren't lost by leaving the library; if opening the PDFs takes a while, the
  library says how far it's got, with Cancel.
- A PDF written top to bottom, as Japanese and Chinese often are, converts: its columns are read
  right to left, and its lines join without spaces, as those languages are written. A paragraph in
  a script without capitals, as those and Hindi, Urdu and Arabic are, ends at its full stop, on its
  page and over it, rather than running on into the next.
- A drop cap that's a word of its own, such as "I", keeps its space in a converted PDF, so it no
  longer runs into the next word.
- A PDF's table becomes a table in the converted book when its cells line up in columns, and
  read-aloud reads it a row at a time. A list, its bullets or numbers set apart from its words, as
  "1.1" and "1.2" are too, and a list of contents without dots to its page numbers, stay text, an
  item or a line each, with a heading over its page numbers or in parts, in Chinese, Japanese or
  Korean too, and numbered past the PDF's own pages, as an article's in a journal is. A price list
  or a table of levels whose numbers go up stays a table.
- A PDF's figures, such as charts, diagrams and photos beside the text, are pictures in the
  converted book, with their labels and their small parts, such as a legend's swatches, rather than
  lost, and an equation set on its own is a picture of it, which read-aloud still reads. A scene
  break's signs, a game's points or a line of code set on its own stay text. A PDF with pages as big
  as a poster's converts without running out of memory, and a PDF opened meanwhile isn't kept
  waiting.
- A PDF's highlights show in the EPUB converted from it, on the same words, those on their own
  page where the words come more than once: the EPUB marks where each of the PDF's pages starts,
  as an EPUB marks a printed book's pages, in the middle of a paragraph carried over from the page
  before too.
- An EPUB converted to MOBI keeps more of its look: styles for a paragraph after another, a list's
  first item and the like apply, small capitals show as capitals a size smaller, and what the book
  hides stays hidden. What a Kindle book's styles say for MOBIs alone counts too, so a fallback for
  older Kindles shows. Only CSS's own selectors are followed, and comments are read once, one
  never closed taking the rest, so no book's styles can keep its conversion from finishing, or
  from stopping when it's cancelled.
- A damaged Kindle book, or an EPUB with damaged styles converted to AZW3, that starts many tags
  or links it never ends converts at once, rather than for minutes that Cancel couldn't cut short.
- An EPUB converted to AZW3 keeps its WOFF fonts, as the TrueType fonts a Kindle shows, and a
  fixed-layout book, such as a picture book, says so in the AZW3, with the size its pages were made
  at. A damaged WOFF font, or one larger than a book's, is left out rather than unpacked.
- An EPUB converted from a PDF names the authors the library lists the PDF under, so a PDF by "Neil
  Gaiman and Terry Pratchett" has two authors in both.
- Choosing a server's folders, and Move or copy, count the books in four folders at once, so a
  folder of many small folders on a server far away fills in its counts sooner.
- Read-aloud reads on past other languages' titles, as French "M.", Portuguese "Sr." and German
  "Hr.", past "St." and past initials, as in "J. R. R. Tolkien", rather than stopping after each;
  but not past one that ends a sentence, as in "Press A. Then press B." or "He lived on Baker St.
  It rained.", the next starting with a word sentences often start with, in the book's language
  or, for a PDF or a guide, the phone's; unless a name starts with it after a title, as in "Dr. He
  Jiankui said" or "Mr. And Mrs. Smith".
- Read-aloud, paused, keeps a jump for when it plays, and the sentences skipped after it, so its
  first sentence there is read once however soon Play comes, from kendai, the notification, the
  lock screen or a headset; a PDF or a guide marks at once each sentence skipped to meanwhile with
  kendai's own buttons, counting those skipped before from the notification, the lock screen or a
  headset; and a voice that failed on the last sentence no longer shows it failed once you jump
  away.
- A PDF read aloud that the library keeps no cover for, as one opened from outside its folders,
  has its first page as its picture in the notification and the phone's media controls.

## 0.39.1 - 2026-12-19

Fixes: sorting titles, pages and folders with numbers written in other ways.

- Titles numbered in other scripts' digits, as fullwidth "２", Arabic-Indic "٣" or mathematical bold
  "𝟐", are sorted by their number's value among those numbered in 0 to 9, and titles that start with
  a circled or superscript number, as "③", come after those that start with any other number.
  Before, titles numbered both ways could close kendai as it sorted the library by title.
- A title whose number comes after a mark that shows nothing, as the direction mark or byte-order
  mark some books' details start with, is sorted by its number among the others, rather than before
  every other title.
- A comic's pages, and folders and groups, numbered in digits such as mathematical bold "𝟐" or
  Osmanya's, are put in order by their value too, as those in fullwidth or Arabic-Indic digits are.

## 0.39.0 - 2026-12-19

Polish: more of the small things a reader would notice.

- Pause and Cancel on a job keeping books offline take effect at once, even when the server has
  stopped answering, rather than waiting for it to give up. A book cancelled as its last bytes come
  isn't kept, and one paused then is kept as the job carries on, without downloading it again.
- Deleting or renaming books on the phone happens at once, rather than waiting behind a long job
  such as a Clean up. A book a job is busy with still waits for that job, and so does a rename in a
  folder a job is moving or copying books into.
- A book Clean up made searchable or smaller opens in the reader once it's saved, on the page you
  were on, saying what changed: "Router manual is searchable now · 18 MB to 4.1 MB". One shrunk by
  less than its size shows no longer says it went from 35 MB to 35 MB.
- With more than one text recognition language downloaded, Clean up's Languages chooses which to
  read a scan's text in: fewer is faster, and often more accurate. The next Clean up remembers.
- A comic in a RAR or 7z whose pages aren't stored in order, as when they're numbered without zeros
  in front, turns its pages without unpacking the archive from its start each time, keeping up to
  100 MB of its pages meanwhile, and one that takes a while to open says how far it's got.
- Choose folders and Move or copy count the books in a big server's folders faster: they look in a
  few folders at once, and in none twice, so going back up a folder, or ticking one, shows the
  books in it straight away.

Converting: more for Kindles.

- Convert to MOBI keeps a book's pictures in a file as it goes, rather than all in memory, so a book
  of many big pictures converts on a phone with little memory.
- A MOBI has its contents as a Kindle looks for them, so Go to lists its chapters, nested as the
  book nests them.
- A MOBI keeps more of the book's look, as far as older Kindles can show it: what its styles say
  of bold, italic, underlined and struck-out text, alignment, indents, margins, type sizes and
  page breaks, its tables as tables, and its numbered lists counting from where they start, in
  letters or Roman numerals if the book says so. Lists and quotes are indented as far as the book
  indents them, a list the book shows without bullets or numbers has none, type sizes are measured
  from the book's own, and a link to a heading that starts a new page lands on that page.
  Centring and type sizes a book sets in its HTML rather than its styles count too, as books
  converted from MOBIs have them, so their headings and big first letters keep their look.
- Convert to AZW3, beside Convert to MOBI in the actions for an EPUB, makes an AZW3 for Kindles
  since 2012, which keeps the book's own look: its styles, fonts, pictures, cover, links and
  contents. It runs as a job and saves as a MOBI does. Convert to MOBI is still the one for any
  Kindle, older ones too.
- Converting to MOBI or AZW3 no longer comes out damaged, or fails, when a book holds one of the
  three characters kendai keeps for marking places as it converts, written as a character
  reference: its title, its words, a picture's description or a link.
- Neither has been tried on a Kindle yet, as there's none to hand: kendai reads back what it writes
  to check it.

Accessibility: more of kendai works with TalkBack and large text.

- A book's title on its details is a heading, so TalkBack can jump to it, as to the other titles.
- TalkBack says each of a book's bookmarks is a button, as it says of its contents and highlights.
- TalkBack says when a job ends while kendai is open, once and briefly: "Converted Kokoro to
  EPUB", or "Converting Kokoro to EPUB stopped". A job that ends while you're away still leaves a
  notification.
- An SFTP server's port shows all five digits with the largest text, as its field is wider then.

Performance: a big library is quicker to search and sort.

- Search gets ready quicker in a big library, as what it searches each book by is quicker to work
  out, and so are the rows it shows.
- A comic's pages, and folders and groups, are put in order quicker, as names numbered like
  "page2" and "page10" are compared without cutting them up.
- Looking for books counts what it's found a few times a second, rather than after every file, so
  the library has less to redraw while it looks.
- Move or copy opens quicker in a big library, as it reads only the books you chose.

Fixes: names numbered in other scripts' digits, and words with marks that show nothing.

- A comic's pages, and folders and groups, numbered in other scripts' digits, as fullwidth "２" or
  Arabic-Indic "٢", are put in order by their value, with those numbered in 0 to 9. Before, a mix
  of them could close kendai as it opened a comic or a folder.
- Search finds a title, series or author by a word that has a soft hyphen in it, or another mark
  that shows nothing, typed as it looks.

## 0.38.1 - 2026-12-19

Fixes: unticking a server's folders, and Sepia's contrast.

- In Choose folders, unticking a server's folder that's already in the library now takes it out of
  the library when you save, as Remove in Settings does. Before, its tick did nothing. Its tick
  shows straight away, too, without waiting for its books to be counted.
- On the Sepia page, the reader's seal-red words and marks and its outlines are a shade darker, so
  they stand out from the page as well as they do on the others.

## 0.38.0 - 2026-12-19

Converting: EPUB to MOBI, for Kindles.

- Convert to MOBI, in the actions for an EPUB on the device, makes a MOBI to copy to a Kindle by
  cable. It runs as a job, and you save it next to the book or in its place, as you do for any
  conversion.
- A book keeps its title, author, language, publisher, description, ISBN, date and cover, its
  chapters in order, its pictures, and the links inside it. Its headings, bold, italic, underline,
  lists and quotes carry over; its fonts and colours don't.
- The book starts with a contents page made from its own contents, each line a link.
- A picture too big for older Kindles is made smaller, and one that isn't a JPEG or a GIF becomes a
  JPEG.
- A book locked with DRM, a damaged one and one too big for a MOBI say so, as the other conversions
  do.

## 0.37.0 - 2026-12-19

Performance: kendai keeps up with a big library.

- Search answers at once on a library of thousands of books: its index is built about three times
  faster, and each search no longer makes a row again for every book it finds.
- The keyboard coming up over the search no longer redraws what it found at each step of its
  motion.
- Lists of thousands of books come up sooner: by title, by kind, an author's page and the rest sort
  their titles several times faster.
- A look for books asked for twice in a row no longer runs a second look that finds nothing.
- A book moved or renamed just as a folder of the library's is taken out no longer drops out of the
  library until the next look.

## 0.36.0 - 2026-12-19

Accessibility: kendai works better with TalkBack and large text.

- On a PDF, a comic or a book, TalkBack and Switch Access can turn the page, show or hide the bars
  and, on a PDF or comic, zoom, from the page's actions, where before it took a tap at the side or
  the middle and a pinch.
- A job's buttons say which job they're on, "Cancel, Converting Kokoro to EPUB", rather than
  "Cancel" on every card.
- Sheet titles and empty pages' titles are headings, so TalkBack can jump between them.
- Rows that open something, such as a highlight, a search result or a setting, are announced as
  buttons.
- Bars, chips, menus and fields grow with large text instead of cutting it off.

Polish: more of the small things a reader would notice.

- Fix the details keeps a long last name whole when you edit an author's name: García Márquez stays
  García Márquez.
- Fix the details changes the picture on an EPUB's own cover page too, so a book that opens with one
  shows the new cover there, as it does in the library.
- Clean up saves a comic page that's grey or only black and white as a grey or a one-bit PNG, so
  the page, and the book, come out smaller than they did when every PNG was saved in colour.
- Keeping books offline shows its progress by how much of the books' bytes it has kept, not by how
  many books, so one big book moves the bar as it comes.
- A Clean up job you pause or that stops carries on without reading again the text it had already
  recognised on the pages before, which saves minutes on a long scan.

## 0.35.0 - 2026-12-18

Polish: more of the small things a reader would notice.

- A pull that finds an author, series or kind sorting first shows it at once, rather than above the
  screen until you scroll up.
- On Continue reading's page, a book you marked as being read, and haven't opened, comes first, as
  it does on Home, rather than last.
- The Kind and Format chips in the search's filters are there as the search opens on a big library,
  rather than coming in late and shifting the others along.
- Free room, on a book kept offline from a NAS that's away, is offered when the book is listed by
  its copy on the phone.
- A book that can't be opened because its server has gone away is listed by its copy on the phone,
  if it has one, from then on, rather than only after the library looks again.
- Adding a server from Settings › Sync, when there are none, takes you back to Sync instead of on to
  choosing library folders.
- A first sync of a large library says how far it's got, as "Syncing… 400 of 1,200 books".
- After you choose another sync folder, the places that devices of the old folder left no longer
  offer to jump ahead.
- Rename's box stays in sight with the keyboard up, even on a small screen.
- Edit details can take a series away: empty the Series field and the book leaves it, its number
  with it.
- Read-aloud no longer stops after "Mr.", "Mrs.", "Dr." and other titles: "Mr. Holmes" is read, and
  marked, as part of one sentence.
- In e-ink, menus have a black rule round them in place of a grey shadow.
- In e-ink, the empty circles that show books you can choose are paper inside a black rule, and a
  text button that can't be used yet has a dotted rule, rather than being drawn in grey.
- A PDF or comic shows where to tap, in e-ink, only once its first page is on the screen.
- The line under the page, "Page 214 of 612", keeps room for itself when the phone's font is large.

## 0.34.0 - 2026-12-18

Folders: choose and leave out a server's folders at any depth.

- Any folder on a server, at any depth, can be ticked or unticked when you choose its folders.
  Untick one inside a folder you've chosen, or one in the library, to leave it out: kendai doesn't
  look in it, and books already in the library from it leave, as they would with their folder,
  keeping where you were in them. Nothing on the server is deleted. Tick it again to put it back.
- A folder inside one left out can be ticked to add it on its own.
- A folder's count leaves out the folders left out inside it, and the button says Save changes
  once you've left any out or put any back.
- TalkBack says when a folder is in the library with the folder it's in, left out, or left out with
  the folder it's in.
- Settings › Library folders lists the folders left out under the one they're in, each with Put
  back.
- Move or copy says the library doesn't look in a folder left out, as it says of one outside the
  library's folders, and a book moved there leaves the library at once, as one moved out of its
  folders does.
- Adding a folder around one already in the library keeps that one's books on the shelves, rather
  than dropping them until a look finds them through the new one.
- Leaving a folder out, or taking one out of the library, frees the room its books kept offline
  took, unless they're on another server too, as removing a server does. Put back, they come back
  with where you were in them, just not kept offline.

Polish: the first of the small things a reader would notice.

- A device's name reads right in the offer to go where it got further: "On Alex's Pixel", not "On the
  Alex's Pixel".
- Move or copy is headed "Move or copy 3 books", since it's not known which until you choose, rather
  than "Move 3 books" for a copy too.
- The questions before deleting, renaming or writing a book's details name a book on an SD card's
  folders, "Books › Holmes", rather than "storage › 1234-5678 › Books › Holmes".
- Fix the details is headed "Fix the details" on its own, rather than "Clean up" with it written
  under it.
- The sheet for saving a converted guide says "UTF-8", what changed, rather than "TXT".
- Searching a guide says "the guide" to a screen reader, as it searches and where it couldn't read
  on, rather than "the book".
- Removing a text recognition language that a waiting or paused Clean up needs asks first, as that
  Clean up would stop with no language to read its text in.

## 0.33.1 - 2026-12-18

Fixes: kendai no longer closes while adding a server folder with big PDFs.

- Kendai no longer closes while it adds a server folder with big PDFs in it. A PDF on a server is
  now read whole before its title, author and cover are, up to 16 MB; a bigger one shows its file's
  name, without a cover, until you first open it.

## 0.33.0 - 2026-12-18

Tablets and e-ink: e-ink.

- In e-ink, sheets, menus and switches appear and go at once, rather than sliding or fading, which
  smears on an e-ink screen.
- In e-ink, a sheet or a question no longer dims the page under it in grey, which ghosts; a black
  line runs round it instead, as on its design.
- In e-ink, pulling down the library shows a still ring, rather than one that spins.
- In e-ink, icons are drawn in bolder lines, as on the design.
- In e-ink, a PDF's page thumbnails have a black edge rather than a grey shadow.
- In e-ink, a button that can't be used yet, as Save before anything's changed, is white inside a
  dotted line, as on the design, rather than black with its words lost in it.
- The first time you read a book in e-ink, kendai shows where to tap to turn the page and bring the
  menu, as on its design, until you tap Got it.

## 0.32.1 - 2026-12-18

Polish: more smaller fixes from the plan.

- A find in a guide that's about a third of the way down the screen already, where a find comes to,
  no longer offers Back to the line you're on, as the guide hardly moves.
- A book you marked finished offers to start again wherever it opens, not only at its end, until
  you read on; and a guide offers it too, opened at its end or marked finished.
- The library's sheets stay open when Android closes kendai behind its back: the actions sheet,
  the sheets for the books chosen and Sort and view come back with the books chosen and the list.
- A folder or book a look finds that sorts first shows at the top of a list that's at its top,
  rather than going in above it, out of sight, until you scroll up.
- A book you've chosen stays chosen when a look finds another file of it, which the library then
  lists it by, and so does one chosen in the search as a server comes into reach or goes out of it.
- A PDF read aloud is by its author in the notification, as the library lists it, and a book that
  names no author is by no one there, rather than "null".
- A question about the books you'd chosen, as Delete asks, left open as Android closed kendai
  behind its back, goes if they don't come back chosen, rather than being asked of the next book
  you choose.
- A question about every book you'd chosen, left open as Android closed kendai behind its back,
  is still about just those books when kendai comes back, not ones a look has found since.
- A page-turn button, page key or arrow turns the page while Back to page or Start again shows at
  the foot of it, rather than the first one pressed after a touch doing nothing.

## 0.32.0 - 2026-12-18

Tablets and e-ink: tablets.

- On a tablet, Home has the pinned groups beside Recently added, as on its design, rather than one
  long column.
- On a tablet or an e-ink reader, kendai says "this tablet" or "this e-reader" where it said "this
  phone", as in "No app on this tablet opens CBZ files."
- In split screen, where Android keeps its bars on the screen, a book's, a PDF's or a comic's page
  no longer runs under the navigation bar, and the read-aloud bar no longer covers its last lines.
- With the phone on its side, or in a short window, the read-aloud bar is compact: its controls in
  one row where they fit, rather than taking almost half the screen.
- On a tablet on its side, a book's pages show in two columns, as PDFs and comics show two pages.
- On a tablet on its side, or a phone on its side that's wide enough, the contents, bookmarks,
  highlights and search open in a panel beside the page, as a guide's sections do, and stay open as
  you go from chapter to chapter, until you hide them with their button or Back. The page keeps
  your place as the panel opens and closes, and the page-turn buttons, volume keys and arrows still
  turn pages, the arrows going to the search or the sections' filter while you type in them.

## 0.31.1 - 2026-12-18

Polish: more smaller fixes from the plan.

- A book on its way from a server when Android ends kendai carries on from where it had got to
  the next time it's opened, if its file on the server hasn't changed meanwhile.
- The notification for a book on its way from a server, to read, share or open with another app,
  has Cancel, which stops it as the screen waiting for it does.
- A cover picture over 2,400 pixels long is made that long as it's written into an EPUB or an FB2,
  as a JPEG; a smaller one goes in as it is.
- A Clean up job's "page 15 of 42" counts the book's own pages, 42 being how many it has, whichever
  pages are cleaned up, and a page split in two counts once.
- The library shows a comic's details written in an encoding other than UTF-8, such as an accented
  title, as they're written, and Clean up keeps them so, rather than garbling them, even when they
  don't say which encoding they're in.
- Fixing a comic's details keeps everything else its ComicInfo.xml says, its summary and list of
  pages among them, when the file isn't in the encoding it says it's in, rather than writing a new
  one with only the details changed.
- Back on a server out of reach's card, in one of its folders, goes to the server's tab at once,
  rather than up folders the card hides, showing the same card each time.

## 0.31.0 - 2026-12-18

Sync: as you read.

- Settings › Sync says how many devices sync through the folder, and names them, as "Last synced 2
  minutes ago · 2 devices", then "Galaxy S24 (this phone) and Galaxy Tab". Each is called what
  Android calls it, which you can change in Android's settings, and those that haven't synced in 30
  days drop off the list.
- Sync files hold reading data and each device's name and kind, never anything about your servers
  or their logins.
- Kendai also syncs as a book opens and closes, and two minutes after you stop turning pages, or
  as soon as the screen goes off or you switch apps, so a device you put down mid-chapter has sent
  where you got to. A book read aloud in the background syncs as reading stops.
- Opening a book you got further in on another device, or coming back to kendai with it open, offers
  to go there: "Your tablet got further. On the Galaxy Tab you're on page 214. Here you're on page
  180." Go to page 214 jumps there, and Back returns; Stay here, or reading on, keeps your place on
  this device. Opened again, it offers again, until you read on here: opening or closing a book
  alone never moves its place.
- A book opens again on the screen you left it on, even where a page runs over several screens at a
  large text size.

## 0.30.1 - 2026-12-18

Polish: more smaller fixes from the plan.

- Removing a server frees the room its books kept offline took, as they'd be out of sight, unless
  they're on another server too, and its dialog says how many leave the device. A new share frees
  only those kendai doesn't find again once it has looked through it, so a share renamed with the
  same files keeps them, and its dialog says how many could go.
- The search's place filter, set to a server out of reach, lists a book that's on the device too by
  its copy there, which opens, rather than by its file on the server, which doesn't.
- Keep offline copies a book you've opened lately from the copy kendai fetched to read it, rather
  than downloading it from its server again, unless it's changed there since.
- Keep offline stops, saying there's no room on the device, when the phone can't store a book,
  rather than passing it over as one its server couldn't read and failing the same way with the
  rest.
- With every library folder hidden, the library says so, with Unhide folders, rather than looking
  empty.

## 0.30.0 - 2026-12-18

Sync: your devices keep places, bookmarks, highlights, groups and more in step, through a folder on
one of your servers.

- Settings › Sync, after Servers, lists what's kept in step and your servers. Tap one to choose a
  folder on it, a level at a time, then Sync here; it says when kendai syncs there already from
  another device. Kendai keeps its notes in a kendai folder inside the one you choose.
- Kept in step: bookmarks, highlights and notes, groups and the books in them, statuses marked by
  hand, favourites, hidden books and edited details. An edited cover stays on the device it was
  chosen on.
- Where you left each book: one you haven't read yet on a device opens at the place you left it on
  another, and Continue reading and its cover show how far you got. Once you read it on that
  device, its own place counts there.
- The newest change wins, one thing at a time, so a bookmark added on the phone and a highlight
  made on the tablet both end up on both. Something taken away goes everywhere, and changes made
  with the server out of reach wait for the next sync.
- Clear reading data clears a book's places, bookmarks and highlights from every device, those
  another device made too.
- Kendai syncs as it starts, when you pull down the library and on Sync now, quietly, without a
  notification. Settings › Sync says when it last synced, or what went wrong, such as the server
  not answering, files from a newer kendai, which are left alone, or a book with too many
  highlights to sync, some 16,000, whose changes on a device stay there.
- More › Stop syncing stops it: what's on the device stays, and so does what's in the folder.
- Sync files hold only reading data, never anything about your servers or their logins.
- On the first sync, something you took away before this version can come back from a device that
  still has it, as only what's taken away from now on is remembered. Groups of the same name made
  on two devices both stay, as two groups.
- A device whose clock runs ahead dates its changes ahead: until that time comes round, one wins
  over a change to the same thing made on another device before that device synced it. Settings ›
  Sync says when a sync brings in changes dated more than a day ahead.
- A NAS with a recycle bin, such as Synology's #recycle, keeps there each file sync replaces.

Polish: more smaller fixes from the plan.

- Recognise text reads a scan in the device's language first, of those installed, as Tesseract lays
  a page out by the first: with English first, a Japanese page's title was once read as Latin.
- Recognise text leaves out short words Tesseract is barely sure of, such as "Ee" or "iil" read off
  photos and borders, so they don't turn up in search or read-aloud, though it keeps Chinese,
  Japanese and Korean words, which are a character or a few.
- Turning Recognise text off cancels the language download it asked for.
- A comic Clean up or Convert to CBZ writes deflates each page whose picture deflates a tenth
  smaller, so a comic whose JPEGs deflate well no longer comes out bigger, and Shrink keeps such a
  page rather than swap it for a bigger one drawn again.
- Fix the details writes an FB2's author with their whole last name, such as Le Guin or van Gogh,
  rather than its last word.
- Settings › Text recognition draws each language's own name in its own shapes, so Chinese,
  Japanese and Korean names look as they should.

## 0.29.2 - 2026-12-18

Polish: more smaller fixes from the plan.

- Clear reading data waits for a guide open in the reader to save its last place, as it does for
  books, so the guide can't keep its place again as it closes; Delete, Rename and Move wait for it
  too, as the reader reads its file till then.
- Open with asks again for a CBZ or CBR that no app opens by its type, by the older types many
  comic readers know comics by, before saying no app on the phone opens it.
- A name too long for a file, from Rename or Move or copy, or a server book's copy, is cut short
  between characters as they're seen, so a letter keeps its accent and a flag or an emoji stays
  whole.
- A new cover written into an EPUB 2 whose old cover was marked as EPUB 3's cover-image too shows
  in kendai and other readers, rather than the old one.
- Fix the details, and Edit details' "Also write into the files", work on a CBZ whose names aren't
  UTF-8, as one zipped on an older Windows, keeping every name as it was, rather than refusing it
  as damaged.

## 0.29.1 - 2026-12-17

Polish: smaller fixes from the plan.

- Search finds letters such as "ø", "ł", "đ" and "ß" by their plain letters, so "lodz" finds
  "Łódź" and "strasse" finds "Straße", either way round.
- Groups nested many levels deep keep room for their names in the group sheets: once the deepest
  would be cramped on the screen, each level goes in a little less.
- A group with groups in it, whose own books are all finished and hidden, says so under its groups,
  with Show finished books, rather than leaving the books out without a word.
- TalkBack passes over a book's cover as a picture and reads each book the same whatever its cover:
  a tile's title then its author, format and size or place, and a card's title, author and how far
  through it is.
- A look through a server whose connection drops while it reads a book makes the connection again
  and reads the book once more, so the server is said to be out of reach only if it drops again.
- A bookmark in a fixed-layout EPUB shows the first words of its page, read from the book. Pages
  that are only a picture, as a comic's are, still go by their number.
- A book's own cover that its EXIF turns or mirrors, as a phone's photo can be, shows upright in
  the library, once it's read from now on: covers already kept stay as they are.
- A comic whose ComicInfo.xml is in an encoding other than UTF-8, as it declares, shows its title
  and details as written, in the library and as it's read: "Rêverie", not "R�verie". A ZIP's front
  cover is found in one too.

## 0.29.0 - 2026-12-17

Manage books: share, open with, show in folder, clear reading data, and export highlights and notes.

- The actions sheet's Files gain Share, for up to 500 books, and for one book Open with… and Show
  in folder. In kendai ends with Export highlights and notes and Clear reading data, each offered
  while the books have something to export or clear. Every row is at least 48 dp tall.
- Share sends a file of each book to the app you pick in Android's share sheet: one on the device
  if the book has one, else its copy kept offline, else one fetched from its server, saying how far
  it's got, with Cancel. Nothing about the server goes with it, only the file. A copy fetched for
  it stays a day, past the cache's 1 GB if it must, for apps that read files a while later. A book
  whose file has gone from the device since the library last looked is left out, and Share says
  so; with none left, it says that instead. If Android can't take that many books at once, Share
  says to try fewer.
- Open with… opens one book's file in another app: the one set to open its kind of file, or one
  you pick. If no app on the phone opens it, or Android won't hand it over, kendai says so.
- A book that can't be fetched for Share or Open with because its server turned kendai away, or
  its key changed or hasn't been checked, offers Edit server, as the reader does.
- Show in folder opens the folder view where one book's file is, on the device or a server, with
  the book chosen and scrolled into sight. In Details, each place under Where is now a link to it.
- Clear reading data asks once, saying what goes, as "3 books: 12 highlights, 4 notes, 2 bookmarks
  and where you left off", and that it can't be undone. Then it forgets where the books were left,
  the status they were marked by hand, their bookmarks and their highlights with their notes, so
  they're new again everywhere: out of Continue reading, without progress on their covers, and new
  to the search's status filter. Their groups, favourite stars and edited details stay. A
  highlight cleared, or taken away in the reader, keeps nothing of its words or note, only that it
  went, for sync to take it away elsewhere.
- Export highlights and notes writes the books' highlights as a text file: a part for each book,
  its title and author, then each highlight in reading order, those on one page of a PDF or comic
  in the page's order, with its page, or how far through the book it is, its words and its note.
  Save puts the file where you choose; Share sends it to an app. Books without highlights are left
  out, and the question names them, as it does a book whose highlights can't be read back.

## 0.28.0 - 2026-12-17

Manage books: delete, rename, and move or copy.

- The actions sheet's Files start with Rename and Move or copy to…, and end with Delete, in red,
  with how much it frees. Each takes up to 500 books at a time.
- A book chosen in Folders is the file in that folder; anywhere else it's the whole book, every
  file of it.
- Delete asks once, saying how many books, how much and where, each file named with its place, then
  deletes them for good: there's no trash. A book's place, bookmarks, highlights and edits stay in
  kendai, should it come back, and a book kept offline frees its room once its last file on a server
  goes.
- Rename asks once. One book's files take the name typed, each keeping its extension, which typed
  too isn't doubled, and kendai won't take a name an SD card or a server can't have. Several books
  are named from their details, edited ones included, as "Author – Title" or by the title alone.
- Move or copy to… chooses a folder on the device or any server, a tab for each, showing the books
  each folder holds. It opens where the first book is. Copy here and Move here start a job, taking
  one file of each book: one there already, or on the same storage, or else the device's. A copy
  is the same book, so it shares its place and highlights, and Details shows both files.
- Deleting, renaming, moving and copying run as jobs, in Jobs and the notification, saying how far
  and how long, and can be cancelled. A book open in the reader waits until it's closed, but for a
  copy.
- A file is never written over: a name that's taken gets a number, as "Kokoro (1).epub". A copy is
  written under a hidden name and checked before it takes its own, and a move deletes the original
  only after that, and only if it hasn't changed meanwhile. A copy cut short, by a failure, Cancel
  or kendai being closed, is deleted, and the original stays as it was, even if the job's dismissed
  before that can be done: kendai finishes it when it next starts.

## 0.27.0 - 2026-12-17

Manage books: details and editing.

- The actions sheet starts with Details, for one book, as on the design's board: its cover, title
  and author, Continue reading, then its series, format and size, pages, where each of its files
  is, when it was added and last read, how far it's read, its groups, kind and language, and its
  description.
- Edit details, last under In kendai in the sheet and in Details' bar, edits one book, or up to 500
  at once: title, author, series and number, language, kind and description for one book, and
  author, series, language and kind for several. What several books differ in stays as each has it
  unless something's typed. A series given to several can number them in order from 1, in the
  order shown, each moved up or down. Author names every author, parted by commas, and what's typed
  takes the place of them all.
- What's edited is kept in kendai, by the book, so it works for every format and on read-only
  servers, and it's what the library shows everywhere: the rows and covers, Home, the search, the
  Authors, Series and Kinds views, sorting and filters. Reading the book's file again never undoes
  it. Empty a field to go back to what the file says.
- One book's cover can be one of its pages, for a PDF or a comic on this device, or a picture from
  the device.
- "Also write into the files" writes the title, author, series and number, and a new cover, into
  EPUB, PDF, FB2 and CBZ files on this device, as far as each format has room for them, after
  asking once how many files, how much and where. A job writes each file again and saves it in
  place of the old one, once the book isn't open in the reader; one whose file changed, moved or
  went meanwhile waits in Jobs to be saved by hand. A book written keeps the date it was added, and
  Details goes on showing it.
- Kendai reads a book's description and language from EPUBs, FB2s, comics' ComicInfo.xml and Kindle
  books, for Details and Edit details.

## 0.26.0 - 2026-12-17

Organise: filters, sorting, and covers or a list.

- Every list of books has a Sort and view of its own: a folder, a group, an author's, a series' or
  a kind's page, See all's pages and the search's. It sorts by title, author, last read, date added
  or progress, shows covers or a list, and shows the finished books or hides them. Each list keeps
  its own, even after kendai closes. Titles and authors sort as you'd look them up, accents aside,
  and an author by the name their books are filed under, such as "Doyle, Arthur Conan".
- A series' page starts in reading order, which only it offers. Continue reading's and Recently
  added's See all pages start as covers, by last read and by date added. The rest start by title,
  as a list. Home's own rows stay as they are.
- It opens from the bar's More in the folder view, on See all's pages and on an author's, series'
  or kind's page; from a group's menu, on its page; and from "Sorted by title" in the search, which
  now says the order chosen.
- Covers show three to a line on a phone, each with its title. With finished books hidden, Select
  all leaves them out, and a list of only finished books says so, with a button to show them.
- The search has filters, as on the design's board: kind, status (not finished, new, reading or
  finished), place (the device or a server), format, and favourites. They combine, and the count
  says how many books match.
- With no words typed, the filters list every book that passes, so a filter and Select all mark,
  star, hide or group them all at once. A book with files in more than one place shows with its
  file on the place you filter for.
- The filters stay through a turn of the screen, or kendai being closed in the background; each
  new search starts without them.
- Select all on a list of thousands of books could close kendai as it went into the background.
  Now it doesn't, and the books are still chosen when you come back.

## 0.25.0 - 2026-12-15

Organise: search.

- Search, in the library's bar, finds books as you type, by any part of their titles, any of their
  authors or their series, accents, capitals and punctuation aside, every word you type somewhere
  in a book's details. Hidden books never show.
- It says how many books match, listed by title, each opened with a tap. They're chosen, marked,
  starred, hidden and put in groups as in any list, and Select all chooses them all. Back goes back
  to where you were.
- What you typed and what it found stay through a turn of the screen, or kendai being closed in
  the background.

## 0.24.0 - 2026-12-15

Organise: views by author, series and kind.

- Three new views, after Folders: Authors, Series and Kinds. Each has a row for every author,
  series or kind, with three of its covers, how many books it has and how far through them you
  are: how many you've finished, then the one you're reading, or how many you haven't started. A
  tap opens its page, with its books, chosen, marked, starred, hidden and put in groups as in any
  list; Back goes up. Hidden books stay out of them all.
- Authors: a book with several authors is under each of them, but not its translators or
  illustrators, a name matched however it's spaced or capitalised, in order of the names books
  give to sort their authors by, such as "Doyle, Arthur Conan", or else of their names, accents
  aside. The books that name no author come last.
- Series: each in reading order, numbered as its books number themselves, "1A" and "2.5"
  included, the books without a number last; a series' row says who wrote it, a comic's writer
  without its artists.
- Kinds: books, comics, guides and documents, as kendai tells them apart by their formats.
- Kendai now keeps every author a book names, and its number in its series as the book writes it.
  After the update, the books that may say more are read again once, in the background, without
  their covers; those on a server as kendai next looks through it.

## 0.23.0 - 2026-12-15

Organise: statuses, favourites and hiding.

- Books are new, being read or finished: as far as you've read them, or as you mark them from the
  actions sheet, as many at once as you like, and the selecting bar marks them finished with one
  tap. A status you mark holds until you read on in the book; opening it isn't enough. Continue
  reading has the books being read, marked so or not, the one read or marked last first, and a book
  marked new or finished leaves it until you read it again. Starting a finished book again makes it
  one being read.
- In the Groups view, each group says how many of its books are being read and how many are
  finished.
- Star books as favourites from the actions sheet, or take their stars away.
- Hide books from the actions sheet, or a whole folder, on the device or a server, with a long
  press on it in Folders. Nothing is deleted: hidden books don't show or count anywhere in the
  library, and Settings › Library folders lists them, each with Unhide.
- A book saved by Clean up or a conversion keeps the original's status and star. While both are
  being read, and the new one is in the library, the original is marked finished, so Continue
  reading shows the new one alone.

## 0.22.0 - 2026-12-14

Organise: groups, and Continue reading on Home.

- Groups, your own shelves: make them anywhere, inside one another as deep as you like, from the
  new Groups view. Books from the device or a server go in as many as you like, from the selecting
  bar or the actions sheet; in a group, the sheet also moves them out of it into another, or takes
  them out. Files never move. A long press on a group pins it to Home, renames it, moves it
  into another, or deletes it, which asks first whether the groups inside it go too; books are
  never deleted with a group.
- Home starts with Continue reading, the books you've started, each saying how far through you
  are, then your pinned groups, then Recently added. Both lists have See all, which shows every
  book in it. A book read to its end leaves Continue reading: a PDF or comic once its last page
  shows, alone or beside the one before it.
- A book saved by Clean up or a conversion, as a new file or in place of the original, keeps the
  original's groups, as it keeps its place, bookmarks and highlights.

## 0.21.0 - 2026-12-14

Clean up: comics to CBZ, and guides to UTF-8.

- Convert to CBZ, a new action for CBR, CB7 and CBT comics on the device, zips a comic again as a
  CBZ: each page's picture copied as it is, in the order kendai shows them and named by its number,
  then every other file the comic holds copied as it is, such as its ComicInfo.xml or a scanner's
  notes, but a Mac's leftovers. Saved, the CBZ keeps your place, bookmarks, highlights and page
  layout, and Fix the details works on it.
- Convert to UTF-8, a new action for a text guide on the device, saves a guide written in an older
  encoding again in UTF-8, so its letters read as they were written. You choose the encoding from
  a short list, likeliest first: Shift-JIS and EUC-JP, DOS's code page 437, Windows' Western,
  Central European and Cyrillic code pages, KOI8-R, GB18030, Big5, EUC-KR, and UTF-16; or UTF-8
  itself, for a guide in UTF-8 that a few letters from Windows got into, such as a pasted quote,
  which it mends. A preview shows the guide's first lines as the one chosen reads them.
- The guide's lines and how each ends stay as they were, so saved, it keeps your place and
  bookmarks. A guide in UTF-16, which kendai can't open, offers Convert to UTF-8 where it says so.

## 0.20.0 - 2026-12-14

Clean up: Details.

- Details, in Clean up after Text and size, write a book's title, author, series and number, and
  cover into its file, filled in from what the book says. Only what you change is written; if
  nothing's changed, nothing is.
- Fix the details, a new action for one EPUB, FB2, PDF or CBZ on the device, opens Clean up for
  the details alone: no fixes and no preview, just Write the details. In Clean up, with every fix
  off and the pages as they were, the button is Write the details too.
- An EPUB or an FB2 can have a picture from your photos as its cover. An upright JPEG or PNG goes
  in as it is; any other picture, or a photo the camera saved turned, is saved upright as a JPEG.
  A picture over 20 MB is turned down as too big.
- A comic's cover is one of its pages, chosen on a step of its own and marked as the cover in its
  ComicInfo.xml, which is made if it has none, or if the one it has is blank or broken; the pages
  stay in their order. A PDF has a title and an author, and says it has no place for a series or a
  cover.
- A series' number is shown just as the book writes it, and written only if you change it, so
  renaming a series keeps a number such as 1A. Numbers can be negative or have a decimal comma; a
  comic's can be short text, such as Annual, and an FB2's are whole numbers.
- Writing details changes nothing else: an EPUB's other files are kept byte for byte, an FB2 in an
  older encoding, such as Windows-1251, is saved as UTF-8 with its text intact, and a PDF whose
  details alone change has them added to its end. A PDF protected from changes is saved whole,
  without its protection, and a PDF's XMP that isn't UTF-8 is left as it is. With other fixes, the
  details go into the book they make.
- Saved, the book keeps your place, bookmarks, highlights and page layout, and the library shows
  its new details and cover.

## 0.19.0 - 2026-12-14

Clean up: Recognise text.

- Recognise text, under Text and size in Clean up, above Shrink, makes a scan's text searchable:
  Tesseract reads each page, and its words are laid over their pictures, invisible, so you can
  search, select, highlight and listen to them. It's offered for PDFs whose pages are pictures,
  and starts on once a language is downloaded; with none, turning it on offers one to download,
  saying how big it is. A page kept as it is keeps its picture byte for byte. The job says which
  page it's reading, "Recognising text · page 32 of 64", and stops partway through a page when
  it's paused or cancelled.
- Settings › Text recognition lists the languages Clean up can recognise text in: English, the
  major European languages, Japanese, Chinese, Korean and more. Each is a small download, 1 to 8
  MB, fetched from Tesseract's repository on GitHub only when you ask, with how far it's got and
  Cancel, and checked before it's kept. It stays until you remove it.

## 0.18.0 - 2026-12-14

Clean up: Shrink.

- Shrink, under Text and size in Clean up, saves a book's oversized pages smaller. It starts on
  for scans and comics, and off for a PDF with text. A comic's page with more pixels than the
  largest screens show across it, 2,400, is scaled down to that, at its own quality; every other
  page keeps its picture as it was, as does a page that wouldn't come out smaller. A comic's page
  with only a little colour, as a small logo is, keeps it.
- With Shrink, a PDF whose pages aren't drawn again, as a PDF with text's aren't, keeps its text,
  links and outline, and only its pictures with more pixels than 300 dpi gives them where they're
  drawn are scaled down to that and saved again, keeping their ICC profiles and any colour, however
  little; the rest keep their bytes.
- With Shrink, a scan whose pages are drawn again is drawn at no more than 300 dpi, as many pixels
  as the largest screens show across a page, and its pictures are saved at quality 75 rather than
  85.
- A book shrunk says how much once it's saved: "Saved as Router manual (clean).pdf · 18 MB to
  4.1 MB". One that came out no smaller says so before it's saved, and one that shrinking alone
  changed, whatever else was chosen, stops, saying so, rather than offer it.
- A page Clean up draws again in grey is saved as a grey picture, and one in black and white is
  compressed as faxes are, so both take less room.
- A comic's page Clean up draws again, as cropping does, is saved at about its own quality, rather
  than at a fixed one, so its picture isn't saved bigger than it was.
- Crop borders keeps a comic's page whole where its art runs to the edge in pale colours, soft
  gradients or tones, rather than taking them for paper and cutting them away.

## 0.17.0 - 2026-12-14

Clean up, for scans and comics.

- Clean up, in the actions sheet for one PDF or comic on the device, mends its pages: it can
  straighten them, crop their borders and margins, whiten the paper and take out shadows, sharpen
  the text and take out specks, make them black and white, leave out blank pages, which it shows
  before it runs so any can be kept, and split two-page scans. Pages can be turned, moved and
  removed, and any page can be looked at before and after, with a divider to drag across it. It
  runs as a job, saying which page it's on in Jobs and in a notification, with Pause and Cancel,
  and is saved as a new file or in place of the original: a PDF stays a PDF, and a comic becomes a
  CBZ, each page nothing changes keeping its picture as it was. The new file keeps your place,
  bookmarks and highlights, each on the page it went to, highlights drawn where their words went;
  one whose words the crop cut away stays in the list, with its note, but isn't drawn.
- A PDF with text keeps it when it's only cropped, split, turned, moved or has pages left out, its
  outline and links going to the pages theirs became; the fixes that draw its pages again make
  them pictures, and Clean up says so.
- A PDF a password protects from changes isn't, once it's cleaned up, and Clean up says so before
  it starts.
- A book a job trips over in a way nobody foresaw stops that job, saying the book's damaged, rather
  than holding up every job after it until kendai starts again.

## 0.16.0 - 2026-12-14

Servers: books kept offline, and a server out of reach.

- Keep offline, in the actions sheet for books on a server, one or many: kendai downloads them as a
  job, saying how far it's got and how long is left in Jobs and in a notification, with Pause and
  Cancel, and carries on when kendai is left. A download paused, broken off or stopped with kendai
  carries on where it was. Books kept offline open without a connection, from kendai's own files,
  which Android doesn't clear, until Remove the offline copy frees their room. A book that's gone
  from the server is passed over; a server out of reach or removed stops the job, saying so, and
  Try again carries on. A book changed on the server since the library looked is kept as it is
  now, and the library looks again, so it opens offline; a download carried on into a file that
  changed meanwhile starts over.
- A server out of reach has a dot on its tab in the library's folder view, and the tab says why, as
  the reader does: it didn't answer, turned kendai away, or its key changed. Try again looks
  through it again, showing that it's looking, Edit server opens its details, saving them looks
  through it again, and its books kept offline are listed below, ready to open or to choose.
- A book coming from its server to be opened keeps coming when you switch away from kendai, with its
  progress in a notification that takes you back to it.
- A server's book whose name is longer than Android allows, as a long Japanese title on a Windows
  share can be, opens: its copy's name is cut short, keeping its extension. Cancelling a book while
  its server is slow to answer stops it there, without making room for it or connecting again; two
  books fetched at once make room for each other; and a server removed while one of its books is on
  its way says so.
- Books coming from an SFTP server whose connection breaks just as kendai asks it for more carry on
  over a new connection, where they could stop, or close kendai.

## 0.15.0 - 2026-12-13

Servers: books from a NAS or another computer.

- Servers, in Settings: add an SMB share or an SFTP server, at home or, through the Tailscale app,
  from anywhere. Kendai checks the details work before it saves them, and says what went wrong if
  they don't: a name it can't find, a login turned down, a key it can't use, a server that won't
  take guests or has no way of connecting in common, or a share that isn't there, with the shares
  the server has to pick from. The first time it connects to an SFTP server, it shows the
  server's key to check, and if the key ever changes, it stops and says so. Passwords and keys are
  encrypted on the phone and never leave it. A server can be changed, or removed, which changes
  nothing on the server. On Android 17, kendai asks to use the home network when it connects to a
  server, and kept off it, Connect asks again, or opens kendai's settings once Android won't.
- A server's books in the library: a new server goes on to choosing its folders, a level at a time,
  each with the books it holds, and the books coming in are counted on Home until they're all found,
  each book once however many folders it's in. Home offers to add a server until there's one. Kendai
  reads only what a book's details need, its fingerprint, package and cover, never the whole file; a
  book with too much to read, such as a giant cover, waits for its cover until a copy of it turns up
  on the phone. It looks through a server's folders when the list is pulled down, keeping their
  books while the server's out of reach or stops answering, and saying so on Home for a while, with
  Try again, as it does when a look can't finish. Folders has a tab for each server, named after it,
  beside the device's, and Settings › Library folders a section for each, with one Add a folder that
  asks where; a server's edit screen has Choose folders too, which asks to save any changes first.
  Removing a server, or changing its share, takes its folders out of the library, after saying how
  many books leave with them; a book that's also in another library folder stays, and a new share
  goes on to choosing folders on it. Tapping a server's book opens it in the reader, whatever its
  format: kendai copies it whole into its own storage first, and after a second says how far it's
  got, with Cancel. It opens as any copy of the book does, with its place, bookmarks and highlights.
  A book opened lately opens again at once, even with its server out of reach: kendai keeps up to
  1 GB of them, dropping the one opened longest ago to make room, and Android may clear them when
  the phone runs short of space. A server out of reach says so, with Try again and Edit server; one
  that turns kendai away says why, as Settings does; and a book that's gone from the server says so.
- Folders and Settings › Library folders count each book once, however many copies of it a
  folder holds.

## 0.14.0 - 2026-12-13

Guides, read aloud.

- Guides are read aloud: Read aloud on the page bar reads a guide from the top of the screen, in
  the phone's language, passing over rules and pictures drawn in symbols, with the sentence being
  read marked and the guide following it, zoomed in too. The controls are a book's: under the guide,
  in the notification and on the lock screen, with the volume keys setting the volume. A jump reads
  on from where it lands, a search's find from its sentence, and Back from where the voice was.

## 0.13.0 - 2026-12-13

PDFs: passwords, links, highlights and notes, and quicker search.

- A PDF locked with a password asks for it as it opens, and says so if it's wrong; Back leaves.
  Kendai doesn't keep the password anywhere, so the PDF asks again each time it's opened.
- A PDF's links work: a link to another page goes there, and Back comes back. Links to the web go
  nowhere, as in books. TalkBack reads each link and can follow it.
- Highlights and notes in PDFs: press and hold on a word to select it, and drag the handles to
  take in more or fewer. The menu, the note sheet and the Highlights tab work as in books, and
  Export saves or shares a PDF's highlights with their pages. Highlights show in pages and
  scrolling, zoomed in and in spreads; tap one to open its note. With TalkBack, a long press
  selects the page's text. A PDF's bookmarks now show the first words on their page.
- Searching a PDF again is much quicker: its text is kept while it's open, so only the first
  search reads its pages. In a long guide, a search after the first takes a sixth of the time or
  less.

## 0.12.0 - 2026-12-13

PDFs, read aloud.

- PDFs are read aloud: the page bar's Read aloud button reads a PDF from the page on the screen, in
  the voice and at the speed chosen, with each sentence marked on the page and the pages turning or
  scrolling to follow it. The controls under the page, the voices, the sleep timer and the
  notification are a book's. Going to another page from the contents, a bookmark or the slider
  reads on from its top; a search's find reads on from the start of its paragraph, and Back from
  the sentence it left. A PDF without text, as a scan is, says there's nothing to read.

## 0.11.0 - 2026-12-13

Markdown and HTML documents, opened as books.

- Markdown and HTML documents open in the reader, with everything the reader does for EPUBs, and
  convert to EPUB. Each is split into chapters at its headings, which make its contents, pages
  exported from Word, Notion, pandoc, Sphinx, Obsidian and Typora too, and keeps its tables, code,
  drawings, equations, right-to-left text and the pictures from its own folder, SVG ones too; a
  right-to-left page turns its pages right to left. Markdown has GitHub's struck words, bare links,
  task lists, their boxes drawn in the page's colour on every phone in place of bullets, and
  footnotes, and the title in its front matter names the book. Links are in the seal's colour on the
  light pages too, dark enough to read on Sepia. Nothing that would run, or fetch something from the
  web or the device, comes into the book, and a document of more than 16 MB is too big to open. One
  with a big style sheet or thousands of no-break spaces no longer takes minutes to convert, and
  Back stops it at once.
- A book shows its title and Back as soon as you open it, and keeps that title once it's open. If it
  takes more than a moment, it says it's getting ready, which TalkBack reads out, and the first time
  a document, FB2 or Kindle book opens, how far converting it has got, in tenths on e-ink; Back
  stops it. A book whose first page is damaged says so, rather than getting ready for ever, and if a
  page takes far longer than it should on the screen, the reader says the book may be damaged, with
  Back, and keeps waiting in case it opens; turning the phone doesn't start the wait again, and time
  in the background doesn't count. Books whose chapters have no head, or one not closed the usual
  way, which showed a blank page, open, whatever their chapters' files are called. A book that can't
  be opened keeps its title from the library, and a PDF or comic keeps it once it's open too. Books
  with hundreds of chapters open sooner. A book saved at a page that can't be read opens at the
  nearest page after it that can, or else before it, rather than saying it's damaged, and keeps its
  place until you move from there.
- On e-ink, progress lines are outlined, so they show how far they've got rather than a black bar.

## 0.10.0 - 2026-12-13

Text guides, such as games' walkthroughs, in a reader of their own.

- Text guides: a .txt file, such as a game's walkthrough, opens in a reader of its own, in a
  fixed-width font sized so the guide's lines fit the screen, whatever the phone's font size, its
  maps and tables drawn in symbols lined up as their author drew them, in any window size and in
  split screen. A pinch zooms in, and the guide then pans sideways as a whole, so its tables stay
  lined up, in right-to-left languages too; it opens zoomed and panned as you left it. The first
  time a long guide opens, it's read through, saying how far it's got; after that it opens at once,
  where you left it. A guide that can't be opened says why, in a guide's own words. The bar says the
  section and line you're on, and how far through the guide you are; the Sections sheet lists the
  guide's sections from its own contents, with Find a section, and a section's code in the text, as
  "see [ITM01]", goes there. Taps at the sides and the volume keys turn a screen, and guides keep
  the screen on unless Settings › Reading defaults says not to. A guide in UTF-8 that a letter or
  two in another encoding got into still reads as UTF-8. TalkBack reads the lines with words in
  them, and each line offers to show the page bar.
- Search in a guide lists each find with its section and line, its line and the next shown around
  the words, says how far through the guide it's got, and a tap brings the words onto the screen,
  marked, deep in a long line or zoomed in too. Back returns after a jump in a guide, to a section,
  a link, a find, a bookmark or along the page bar, until you've read on five screens from where it
  landed.

## 0.9.0 - 2026-12-09

Highlights and notes, reading defaults, and starting a finished book again.

- Reading defaults, in Settings: whether books and PDFs start out turning pages or scrolling (a
  book's own choice, in its Appearance sheet, still comes first), whether the volume keys turn
  pages, and which kinds of book keep the screen on while they're open. The page bar says when the
  screen is staying on.
- A book that opens at its end offers to start again: "Start again" floats at the foot of the
  page, and Back returns to the end. The last screen of an EPUB, FB2 or Kindle book now counts as
  its last page and the whole book read, 100%, as the last page of a PDF, a comic or a
  fixed-layout book does; and a PDF scrolled to its end counts its last page as read even when
  it's short, as a slide is.
- Highlights and notes: press and hold on the page to select words, and drag the handles to take
  in more or fewer; Back puts the selection away. A menu over them highlights them in seal, ochre,
  sage or slate, writes a note on them, looks them up in the dictionary app you have, copies them
  or shares them. Words already highlighted, or inside a highlight, are that highlight: the menu
  shows its colour, another colour changes it, and a note is its note. Tapping a highlight,
  anywhere on the page, opens its note, where you can write or change the note, pick another
  colour or remove the highlight. The contents sheet's new Highlights tab lists them in reading
  order, each with its note, chapter and page, and a menu to edit or remove it; a tap goes there,
  and Back returns. Export saves them as a text file or shares them. EPUBs have them, fixed-layout
  ones too, and the FB2 and Kindle books kendai converts; in e-ink they're underlined.

## 0.8.0 - 2026-12-09

Search in a book.

- Search in a book: the magnifier in the bar over the page looks for words through the whole book,
  whatever their case or accents, and lists each find as it's found, amid its sentence, with its
  chapter and page, saying how far through the book it's got, with Cancel. A tap goes there, with
  the words marked on the page until you read on, and Back returns. EPUBs, fixed-layout ones too,
  the FB2 and Kindle books kendai converts, and PDFs can be searched. In a PDF, words split across
  two lines with a hyphen are found whole, and a zoomed-in page moves across to show the words.
- PDFs and comics show two pages side by side in the right order, and turn the right way, when the
  phone is in a language written right to left, such as Arabic or Hebrew.

## 0.7.0 - 2026-12-09

Bookmarks, and Back after a jump.

- Bookmarks: the ribbon in the bar over the page marks the page you're on, and is filled in while
  the page has one; tapping it again takes the bookmark away. The contents sheet's new Bookmarks
  tab lists them in reading order, each with the first words on its page, its chapter and page; a
  tap goes there, and More names or removes one. PDFs and comics have bookmarks too, and a book
  converted and saved keeps its original's.
- Back after a jump: after going to a line of the contents, a bookmark, a link in the book or
  somewhere else along the page bar, "Back to page 12" floats at the foot of the page, and it or
  the phone's Back goes back there, in a PDF zoomed in as it was. Reading on a few pages forgets
  the jump, and Back leaves the book again.
- Links in a book stay in the link colour on dark pages and in e-ink. They took the text's colour
  there, and a link to a chapter kendai had ready took the page's, so it vanished.
- Choosing books kendai can't convert, such as EPUBs, no longer says that FB2 books are the only
  ones it converts.

## 0.6.0 - 2026-12-07

Fixed-layout EPUBs, page by page as they were made.

- Fixed-layout EPUBs open: picture books, cookbooks and comics or manga made as EPUBs show each
  page whole, as it was made, one at a time or two side by side, which landscape shows unless
  that's turned off. Pages turn right to left as the book says, which the page bar can change, and
  both choices are kept for each book. Taps, swipes and the volume keys turn pages, the footer and
  the slider say how far through the book the page is, the contents go to a page and the links on
  a page work. Read aloud, the book turns to the page each sentence is on. Kindle comics, and
  other Kindle books made of fixed pages, open the same way, without a cover page of kendai's
  before their own.

## 0.5.0 - 2026-12-07

Books read aloud, in the phone's own voices.

- The page bar's new button reads the book aloud from the page on the screen, marking each
  sentence and turning the page to follow it. The bar under the page pauses and plays, goes back
  or on a sentence, sets the speed (0.75× to 2×) and a sleep timer, and shows the voice: tapping it
  lists the phone's voices for the book's language, each with a sample to hear, since Android
  doesn't say which are male or female. Reading carries on with the screen off or in another app,
  with its controls in a notification, and the book opens again where the voice got to. It stops
  when the book is left, and the volume keys set the volume meanwhile, rather than turning pages.
  Only voices on the phone itself are used, so a book's text never leaves it, and a language with
  no voice says so and opens Android's settings for more. EPUB, Kindle and FB2 books are read
  aloud; PDFs and comics aren't yet.

## 0.4.0 - 2026-12-06

PDFs converted to EPUB, as their text.

- PDFs convert to EPUB from the actions sheet, as their text in paragraphs, headings and chapters
  without their layout: running heads and page numbers go, words broken at the end of a line are
  made whole, and a page that's only a drawing comes as a picture. A scan, which has no text, and
  a PDF locked with a password say so. Saved, the EPUB opens about where the PDF was left.
- A PDF whose first page is a long strip shows it narrower as its cover, rather than squashed.
- Jobs: a job that starts or finishes converting while the list is at its top shows there,
  rather than out of sight above the others.

## 0.3.0 - 2026-12-06

Kindle books, read and converted to EPUB.

- Kindle books: MOBI, AZW and AZW3 show their titles, authors and covers in the library, open in
  the reader, converted to EPUB on the phone as they open, and convert to EPUB from the actions
  sheet. A book made for older and newer Kindles alike is read from its newer part, with the
  book's own styles and fonts. A book locked with DRM says so.

## 0.2.0 - 2026-12-06

FB2 books, and converting them to EPUB as jobs.

- FB2 books open in the reader, converted to EPUB on the phone as they open; one too big to
  convert on the phone says so.
- Choosing books: a long press on a book starts choosing, a tap chooses more, and Select all takes
  every book in the view. The actions sheet converts the FB2 books chosen to EPUB.
- Jobs. Converting runs as a job, which says how far it got and how long is left, here and in a
  notification, and can be paused, resumed or cancelled; one that stops says why, and can be tried
  again or dismissed. A badge on the Jobs tab counts the jobs that aren't saved yet.
- Saving converted books: as new files, next to the originals or in another folder, with a name of
  your own for one book, or in place of the originals, each removed only once its new file is
  whole, and never if the original changed after it was converted. The new file opens where the
  old one was left. A converted book can also be discarded.

## 0.1.0 - 2026-12-06

The first version: the library on the device, and reading EPUBs, PDFs and comics.

- Kendai's first shape: the Library, Jobs and Settings, in Washi, light or dark, with a bar along
  the bottom on phones and a rail down the side on tablets, and an e-ink mode in black and white
  that turns itself on on e-ink readers.
- The library on the phone. The first run asks for All files access in plain words, suggests the
  folders that hold books, and finds them, with their titles, authors, series and covers. Home shows
  what was added recently; Folders shows the real folders that hold books, as a list or as covers,
  sorted by title, author or date added. Kendai looks again each time it opens and when the list is
  pulled down, and the library's folders can be changed in Settings without touching a file.
- Reading EPUB books. A book opens where it was left, on a page that fills the screen; taps at the
  sides, swipes and the volume keys turn pages, and a tap in the middle brings the bars: the
  chapter, the contents, how far through the book, the time left in the chapter and the night
  theme. The Appearance sheet sets the theme (Paper, Sepia, Dusk or Night), the font (Literata,
  Atkinson Hyperlegible or IBM Plex Serif), the size, spacing, margins and justifying for every
  book, and pages or scrolling for each one. In e-ink, books are black on white and always turn
  pages. A book locked with DRM says so.
- Reading PDFs and comics. A PDF scrolls down the screen on the theme's desk, fitted to the width
  or so each page fits whole, and its contents show the pages and the PDF's own outline. Comics
  (CBZ, CBR, CB7 and CBT) turn a page at a time on charcoal, right to left for manga. Pinch or
  double-tap to zoom, and pages are drawn sharp at any zoom. On a wide screen two pages sit side by
  side, with the cover alone. A book opens where it was left, zoomed in on the same spot, and keeps
  its fit, pages and direction. In e-ink, PDFs turn pages too. The library reads PDFs' own titles
  and authors, and every kind of comic's details and cover.
- Updates from GitHub. At most once a day kendai looks for a new version, and Settings shows what's
  in it, with a dot on the Settings tab; it downloads, is checked and goes to Android's installer
  in a tap, keeping the library and every place. The daily check can be turned off, and tapping
  Version checks at once. Settings also lists the open-source work kendai is built with.
- Books stay offline: nothing a book points to online, a picture, a font or a script, is fetched.
