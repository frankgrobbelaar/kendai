<div align="center">

# kendai

**見台 · a calm e-reader for your books, guides and comics**

A kendai is the stand a Japanese book rests on while it's read. This one holds the books on your
phone, tablet or e-ink reader, and the ones on your own servers, and always opens where you left
off.

[**Download the latest APK**](https://frankgrobbelaar.github.io/kendai/) ·
[What's new](CHANGELOG.md) · [What's planned](docs/spec.md) · [How it's built](docs/README.md)

[![CI](https://github.com/frankgrobbelaar/kendai/actions/workflows/ci.yml/badge.svg)](https://github.com/frankgrobbelaar/kendai/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/frankgrobbelaar/kendai?label=release&color=A9402B)](https://github.com/frankgrobbelaar/kendai/releases/latest)
[![Android 11 or newer](https://img.shields.io/badge/Android-11%2B-5E6B4E)](https://frankgrobbelaar.github.io/kendai/)
[![MIT license](https://img.shields.io/badge/license-MIT-A89A8A)](LICENSE)

</div>

## What it will do

- Read everything readers commonly use: EPUB, FB2, MOBI and AZW3, PDF, CBZ, CBR, CB7 and CBT
  comics, and TXT, Markdown and HTML.
- Remember where you left off in every book, whatever its format, and carry it between your devices.
- Bring in folders from your own SMB and SFTP servers, at home or over Tailscale.
- Organise the library with nested groups that never move a file, or browse it by folder, author,
  series and kind.
- Make large game guides easy: jump to a section, search, bookmark, keep the screen on, and keep a
  plain-text guide in its fixed-width layout.
- Read books aloud in the phone's own voices, following along on the page.
- Convert FB2, Kindle books, PDFs, Markdown and HTML to EPUB, EPUBs to MOBI and AZW3 for Kindles, and clean up
  poor scans: straighten,
  crop and sharpen them, and make their text searchable.
- Work on phones, tablets and Android e-ink readers.
- Update itself from GitHub, checking once a day unless you turn that off.

## What it doesn't do

No sign-in, accounts, ads or tracking, and no books with DRM. Server passwords stay on your device,
encrypted. Besides your own servers, kendai only talks to GitHub.

## Status

Version 0.38.1 reads EPUB, FB2, Kindle books, PDFs, comics, and Markdown and HTML documents from the
device and from SMB and SFTP servers, such as a NAS, at home or from anywhere through the Tailscale
app, keeping the ones you choose offline. It converts FB2, Kindle books, PDFs and documents on the
device to EPUB, comics to CBZ and garbled guides to UTF-8, cleans up scanned PDFs and comics,
straightening, cropping and whitening their pages, leaving out blank ones and shrinking oversized
ones, makes scans' text searchable, fixes books' titles, authors, series and covers, reads books,
PDFs and guides aloud, and updates itself. Fixed-layout EPUBs, as picture books and comics made as
EPUBs are, keep their pages as they were made. Books can be put in groups of your own, nested as
deep as you like and pinned to Home, which starts with the books you're reading. Books can be marked
new, being read or finished, starred, and hidden, alone or by folder, and found by author, by series
in reading order or by kind, or searched for by title, author or series, filtered, sorted, and shown
as covers or a list. A book's details can be seen and edited, for one book or many, and written into
its file, and books' files can be deleted, renamed, and moved or copied between the device and
servers. Books can be shared, opened in other apps and shown in their folders, and their reading
data cleared or their highlights and notes exported. Every book has bookmarks, Back goes back after
a jump, and every book with text can be searched. EPUB, FB2 and Kindle books, PDFs and documents can
be highlighted, with notes, and words looked up in the phone's dictionary. Places, bookmarks,
highlights and notes, groups, statuses and edited details are kept in step between devices through a
folder on one of your servers, as you read, and a book you got further in on another device offers
to go there. Text guides, as games' walkthroughs are, open in a reader of their own, their maps and
tables lined up as their authors drew them. The rest is being built in iterations, tracked in
[docs/plan.md](docs/plan.md); the [spec](docs/spec.md), the [architecture](docs/architecture.md) and
the [design](docs/design.md) are in [docs/](docs/README.md). Kendai is shared the way tansu is: not
on any store, on purpose, with a [downloads page](https://frankgrobbelaar.github.io/kendai/) that
explains installing it.

## License

[MIT](LICENSE). Kendai is a personal project and doesn't accept contributions, but you're welcome
to fork it.
