// Builds kendai's downloads page: the newest APK with how to install it, and every version's notes.
// The downloads workflow publishes it on GitHub Pages after each release.
//
//   node scripts/downloads-page.mjs <folder>                     # reads the releases from GitHub
//   node scripts/downloads-page.mjs <folder> --releases <file>   # from a saved list, to preview
//
// See docs/releasing.md.
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const REPOSITORY = "frankgrobbelaar/kendai";

// Kendai's mark: an open book on its stand, in paper on the seal, as the launcher icon draws it
// (app/src/main/res/drawable/ic_launcher_foreground.xml).
const MARK = `<svg viewBox="18 22 72 72" width="40" height="40" aria-hidden="true">
  <rect x="18" y="22" width="72" height="72" rx="16" fill="#a9402b"/>
  <path fill="#f5efe4" d="M30 37 52 42.5V62L30 57ZM78 37 56 42.5V62L78 57Z"/>
  <path d="M28 63.5h52M41 64l26 15M67 64 41 79" fill="none" stroke="#f5efe4" stroke-width="3.5" stroke-linecap="round"/>
</svg>`;

export function escapeHtml(text) {
  return String(text)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function inline(text) {
  return escapeHtml(text)
    .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '<a href="$2">$1</a>')
    .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
    .replace(/`([^`]+)`/g, "<code>$1</code>");
}

/** The little Markdown the changelog uses: paragraphs and lists whose items wrap. */
export function markdown(text) {
  const html = [];
  let list = null;
  let paragraph = [];
  const close = () => {
    if (paragraph.length) html.push(`<p>${inline(paragraph.join(" "))}</p>`);
    if (list) html.push(`<ul>${list.map((item) => `<li>${inline(item)}</li>`).join("")}</ul>`);
    paragraph = [];
    list = null;
  };
  for (const raw of String(text).replaceAll("\r\n", "\n").split("\n")) {
    const line = raw.trim();
    const item = /^[-*] (.+)$/.exec(line);
    if (!line) {
      close();
    } else if (item) {
      if (paragraph.length) close();
      list ??= [];
      list.push(item[1]);
    } else if (list && /^\s/.test(raw)) {
      list[list.length - 1] += ` ${line}`;
    } else {
      if (list) close();
      paragraph.push(line);
    }
  }
  close();
  return html.join("\n");
}

/** [major, minor, patch], or null when the text isn't a version like 1.2.3. */
export function parseVersion(text) {
  const match = /^(\d+)\.(\d+)\.(\d+)$/.exec(String(text));
  return match ? match.slice(1, 4).map(Number) : null;
}

function compareVersions(a, b) {
  const [x, y] = [parseVersion(a), parseVersion(b)];
  for (let part = 0; part < 3; part++) if (x[part] !== y[part]) return x[part] - y[part];
  return 0;
}

function day(iso) {
  const options = { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" };
  return new Date(iso).toLocaleDateString("en-GB", options);
}

/** Published versions, newest first, each with its APK. */
export function versions(releases) {
  return releases
    .filter((release) => !release.draft && !release.prerelease)
    .map((release) => ({ release, version: String(release.tag_name).replace(/^v/, "") }))
    .filter(({ version }) => parseVersion(version))
    .sort((a, b) => compareVersions(b.version, a.version))
    .map(({ release, version }) => ({
      version,
      date: day(release.published_at),
      notes: release.body ?? "",
      page: release.html_url,
      apk: release.assets?.find((asset) => asset.name === "kendai.apk") ?? null,
    }));
}

function size(bytes) {
  return `${(bytes / 1e6).toFixed(1)} MB`;
}

function checksum(apk) {
  return apk?.digest?.startsWith("sha256:") ? apk.digest.slice(7) : null;
}

function hero(latest, repository) {
  if (!latest?.apk) {
    return `<section class="hero" aria-labelledby="latest">
  <p class="overline">Downloads</p>
  <h1 id="latest">Kendai is on its way</h1>
  <p class="lede">No version is out yet. The first one will be here, ready to download, with how to install it.</p>
  <div class="actions"><a class="button" href="${repository}">Kendai on GitHub</a></div>
</section>`;
  }
  const sum = checksum(latest.apk);
  return `<section class="hero" aria-labelledby="latest">
  <p class="overline">Version ${escapeHtml(latest.version)} · ${escapeHtml(latest.date)}</p>
  <h1 id="latest">Every book you have, on one stand</h1>
  <p class="lede">An e-reader for Android phones, tablets and e-ink readers. Novels, PDFs and comics open where you left them. No sign-in, no ads, no tracking.</p>
  <div class="actions">
    <a class="button primary" href="${escapeHtml(latest.apk.browser_download_url)}">Download kendai</a>
    <a class="button" href="#install">How to install</a>
  </div>
  <p class="file">kendai.apk · ${size(latest.apk.size)} · Android 11 or newer${sum ? `<span class="hash">SHA-256 ${escapeHtml(sum)}</span>` : ""}</p>
</section>`;
}

function earlier(older) {
  if (!older.length) return "";
  const rows = older
    .map(
      (version) => `<details class="version">
  <summary><span class="name">${escapeHtml(version.version)}</span><span class="date">${escapeHtml(version.date)}</span></summary>
  <div class="body">${markdown(version.notes)}
    <p class="small">${version.apk ? `<a href="${escapeHtml(version.apk.browser_download_url)}">kendai.apk ${escapeHtml(version.version)}</a> · ` : ""}<a href="${escapeHtml(version.page)}">Release on GitHub</a></p>
  </div>
</details>`,
    )
    .join("\n");
  return `<section class="panel" aria-labelledby="older"><h2 id="older">Earlier versions</h2>${rows}</section>`;
}

export function renderPage(releases, repository = `https://github.com/${REPOSITORY}`) {
  const [latest, ...older] = versions(releases);
  const whatsNew = latest
    ? `<section class="panel" aria-labelledby="new"><h2 id="new">What's new in ${escapeHtml(latest.version)}</h2>${markdown(latest.notes)}</section>`
    : "";
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Kendai downloads</title>
<meta name="description" content="Download kendai, an e-reader for Android phones, tablets and e-ink readers.">
<link rel="icon" href="data:image/svg+xml,${encodeURIComponent(MARK.replace(' width="40" height="40"', ""))}">
<link rel="preconnect" href="https://fonts.googleapis.com">
<link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
<link href="https://fonts.googleapis.com/css2?family=Literata:opsz,wght@7..72,400;7..72,600&family=Source+Sans+3:wght@400;600;700&display=swap" rel="stylesheet">
<style>
  /* Washi, kendai's look (docs/design.md): warm paper and ink, a vermilion seal, hairline rules. */
  :root {
    color-scheme: light dark;
    --paper: #f5efe4; --sheet: #fbf7f0; --rule: #dcd2c2;
    --ink: #26211c; --ink-2: #625649; --on-ink: #f5efe4;
    --seal: #a9402b; --seal-soft: #f2d9cf; --on-seal-soft: #4a2a20;
    --serif: Literata, Georgia, serif; --sans: "Source Sans 3", system-ui, sans-serif;
    --mono: ui-monospace, "Cascadia Mono", monospace;
  }
  @media (prefers-color-scheme: dark) {
    :root {
      --paper: #1d1a16; --sheet: #27231e; --rule: #3a342c;
      --ink: #eee6da; --ink-2: #b5a898; --on-ink: #1d1a16;
      --seal: #e58a6e; --seal-soft: #4a2a20; --on-seal-soft: #f2d9cf;
    }
  }
  * { box-sizing: border-box; }
  body { margin: 0; background: var(--paper); color: var(--ink); font: 17px/1.6 var(--sans);
    font-variant-numeric: lining-nums tabular-nums; }
  a { color: var(--seal); text-underline-offset: 3px; }
  main, header, footer { width: min(760px, 100% - 40px); margin-inline: auto; }
  header { display: flex; align-items: center; gap: 12px; padding: 28px 0 8px; }
  header svg { border-radius: 9px; }
  header .word { font: 600 24px/1 var(--serif); }
  header .kanji { color: var(--ink-2); font-size: 15px; }
  header nav { margin-left: auto; }
  header nav a { color: var(--ink-2); text-decoration: none; font-weight: 600; }
  main { display: grid; }
  section { padding: 32px 0; border-bottom: 1px solid var(--rule); }
  .overline { margin: 0 0 14px; color: var(--seal); font-size: 13px; font-weight: 700;
    letter-spacing: 0.12em; text-transform: uppercase; }
  h1 { margin: 0; font: 600 clamp(34px, 7vw, 52px)/1.08 var(--serif); letter-spacing: -0.015em; }
  .lede { margin: 16px 0 0; max-width: 34em; color: var(--ink-2); font-size: 19px; }
  .actions { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 26px; }
  .button { display: inline-flex; align-items: center; justify-content: center; min-height: 50px;
    padding: 0 26px; border-radius: 8px; font-weight: 700; text-decoration: none;
    border: 1px solid var(--rule); color: var(--ink); background: var(--sheet); }
  .button.primary { background: var(--ink); color: var(--on-ink); border-color: var(--ink); }
  .button:focus-visible, a:focus-visible, summary:focus-visible { outline: 2px solid var(--seal); outline-offset: 3px; }
  .file { margin: 16px 0 0; display: grid; gap: 2px; font-size: 14px; color: var(--ink-2); }
  .hash { font: 12px/1.6 var(--mono); overflow-wrap: anywhere; opacity: 0.85; }
  .note { margin: 32px 0; padding: 26px 28px; border: 0; border-radius: 8px;
    background: var(--seal-soft); color: var(--on-seal-soft); }
  .note p { color: var(--on-seal-soft); }
  h2 { margin: 0 0 10px; font: 600 24px/1.25 var(--serif); }
  p, li { color: var(--ink-2); }
  p { margin: 10px 0 0; }
  ul { margin: 10px 0 0; padding-left: 22px; }
  li { margin: 8px 0; }
  li::marker { color: var(--seal); }
  ol.steps { list-style: none; counter-reset: step; margin: 16px 0 0; padding: 0; }
  ol.steps li { counter-increment: step; display: grid; grid-template-columns: 36px 1fr; margin: 0;
    padding: 12px 0; border-top: 1px solid var(--rule); }
  ol.steps li:first-child { border-top: 0; }
  ol.steps li::before { content: counter(step); font: 600 20px/1.3 var(--serif); color: var(--seal); }
  strong { color: var(--ink); font-weight: 700; }
  code { font: 15px var(--mono); background: var(--sheet); border: 1px solid var(--rule);
    padding: 1px 6px; border-radius: 4px; }
  .small { font-size: 15px; }
  details { border-top: 1px solid var(--rule); padding: 12px 0; }
  details:first-of-type { margin-top: 6px; }
  summary { cursor: pointer; display: flex; gap: 10px; font-weight: 700; color: var(--ink); }
  summary .name { font-family: var(--serif); font-weight: 600; }
  summary .date { margin-left: auto; color: var(--ink-2); font-weight: 400; }
  footer { padding: 28px 0 56px; font-size: 14px; }
  footer p { margin: 4px 0; }
  @media (max-width: 560px) { .note { padding: 22px 20px; } section { padding: 26px 0; } }
</style>
</head>
<body>
<header>${MARK}<span class="word">kendai</span><span class="kanji" lang="ja">見台</span><nav><a href="${repository}">GitHub</a></nav></header>
<main>
${hero(latest, repository)}
<section class="note" aria-labelledby="why">
  <h2 id="why">Not on the Play Store, on purpose</h2>
  <p>Kendai is a personal app, shared with people its author knows. It isn't on the Play Store or any other store, and it never will be. That's why your device asks before installing it, and why it updates from here rather than from a store.</p>
  <p>It's open source and signed by its author: every version comes from the same code you can read on GitHub, and Android only installs an update signed with the same key.</p>
</section>
<section id="install" aria-labelledby="how">
  <h2 id="how">How to install</h2>
  <ol class="steps">
    <li><span>On your phone, tablet or e-ink reader, tap <strong>Download kendai</strong> above.</span></li>
    <li><span>Open the downloaded <code>kendai.apk</code>. Android asks whether your browser may install apps: allow it, just this once. On an e-ink reader the same switch is usually in its app or security settings.</span></li>
    <li><span>On a Samsung device, turn <strong>Auto Blocker</strong> off while you install (Settings › Security and privacy › Auto Blocker), and back on after.</span></li>
    <li><span>If Play Protect says it doesn't know the app, choose to install anyway.</span></li>
    <li><span>Open kendai and give it <strong>All files access</strong>, so it can find the books on your device.</span></li>
  </ol>
  <p>After that, kendai updates itself: a new version shows in Settings, and one tap downloads it and hands it to Android to install. Your library and every place you left off stay. You can always download the newest version here too, and install it over the one you have.</p>
</section>
<section aria-labelledby="what">
  <h2 id="what">What kendai does</h2>
  <ul>
    <li>Finds the books in the folders you choose and shows them with their covers, newest first or by folder.</li>
    <li>Keeps groups of your own, nested as deep as you like, with books from the device and your servers, and starts Home with the books you're reading and the groups you pin.</li>
    <li>Marks books new, being read or finished, as you read them or by hand, stars your favourites, and hides books or whole folders without deleting anything.</li>
    <li>Finds books by author, by series in reading order, or by kind: books, comics, guides and documents.</li>
    <li>Searches the library by title, author or series as you type, accents and capitals ignored.</li>
    <li>Filters by kind, reading status, place, format and favourites, sorts every list its own way, and shows books as covers or a list.</li>
    <li>Shows everything about a book, and edits the title, author, series, language, kind, description and cover of one book or many, kept in kendai or written into the file.</li>
    <li>Deletes, renames, and moves or copies books' files on the device and servers, asking first and never overwriting a file.</li>
    <li>Shares books and opens them in other apps, shows a book in its folder, clears books' reading data, and exports highlights and notes as text.</li>
    <li>Brings in folders from your NAS or another computer too, over SMB or SFTP, at home or from anywhere through the Tailscale app, and keeps the books you choose offline. Books you opened lately open again too when the server's out of reach.</li>
    <li>Reads EPUB, FB2 and Kindle books and Markdown and HTML documents with your choice of theme, font and size, in pages or scrolling, and PDFs and comics (CBZ, CBR, CB7 and CBT) with zoom and two pages side by side on a wide screen.</li>
    <li>Opens text guides, such as games' walkthroughs, in a reader of their own, with their maps and tables lined up as their authors drew them.</li>
    <li>Reads books, PDFs and guides aloud in your device's voices, keeps bookmarks, and searches every book with text. EPUB, FB2 and Kindle books, PDFs and documents take highlights and notes, and words can be looked up in your device's dictionary.</li>
    <li>Cleans up scanned PDFs and comics: straightens and crops their pages, whitens the paper, sharpens the text, leaves out blank pages and splits two-page scans, with a look at any page before and after, and shrinks oversized scans, PDFs and comics, keeping a PDF's text.</li>
    <li>Recognises the text in scanned PDFs, in any of 25 languages downloaded from GitHub when you ask, so you can search, select, highlight and listen to them.</li>
    <li>Fixes a book's title, author, series and cover in its file, for EPUB, FB2, PDF and CBZ, with a picture from your photos, or one of a comic's pages, as the cover.</li>
    <li>Converts CBR, CB7 and CBT comics to CBZ, page for page, and text guides in older encodings, such as Japanese Shift-JIS or DOS's box drawing, to UTF-8, so they read as they were written.</li>
    <li>Opens every book where you left it, saved as you read, even after a book is moved or renamed.</li>
    <li>Works on phones, tablets and e-ink readers, with an e-ink mode in black and white that turns pages instead of scrolling.</li>
    <li>No sign-in, no accounts, no ads and no tracking: besides your own servers, it talks only to GitHub: to look for a new version, which you can turn off, and to download a language for text recognition when you ask.</li>
  </ul>
</section>
${whatsNew}
${earlier(older)}
</main>
<footer>
  <p>Kendai is free software under the <a href="${repository}/blob/main/LICENSE">MIT licence</a>. Literata and Source Sans 3 are under the SIL Open Font License.</p>
</footer>
</body>
</html>
`;
}

async function fetchReleases(repository) {
  const headers = { Accept: "application/vnd.github+json", "User-Agent": "kendai-downloads-page" };
  if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`;
  const response = await fetch(`https://api.github.com/repos/${repository}/releases?per_page=100`, { headers });
  if (!response.ok) throw new Error(`GitHub answered ${response.status} for ${repository}'s releases.`);
  return response.json();
}

async function main() {
  const [folder, flag, file] = process.argv.slice(2);
  if (!folder) throw new Error("Usage: node scripts/downloads-page.mjs <folder> [--releases <file>]");
  const repository = process.env.GITHUB_REPOSITORY ?? REPOSITORY;
  const releases = flag === "--releases" ? JSON.parse(readFileSync(file, "utf8")) : await fetchReleases(repository);
  mkdirSync(folder, { recursive: true });
  writeFileSync(join(folder, "index.html"), renderPage(releases, `https://github.com/${repository}`));
  console.log(`Wrote the downloads page with ${versions(releases).length} versions.`);
}

const runDirectly = process.argv[1] && resolve(process.argv[1]).toLowerCase() === fileURLToPath(import.meta.url).toLowerCase();
if (runDirectly) {
  main().catch((error) => {
    console.error(error.message);
    process.exit(1);
  });
}
