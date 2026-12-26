<img src="docs/icon.svg" alt="" width="96">

# Openink

A free, open-source handwriting and note-taking app for Android tablets with a stylus.
Low-latency pressure-sensitive ink, notebooks with pages or an infinite canvas, PDF
annotation, and AI summaries that run on the tablet itself. No subscriptions, no account
needed, and your notes stay on your device.

[Support Openink on Ko-fi](https://ko-fi.com/whydoiexist_20)

> **Status: version 2.0**, a redesign of the whole app. It works day to day on the developer's tablet
> (Moto Pad 60 Pro), the only device it has been tested on. Expect rough edges, and back up anything
> important.

[![Watch the 46-second demo](docs/screenshots/video.webp)](https://parth-kinkar.github.io/openink/#demo)

*[Watch the 46-second demo](https://parth-kinkar.github.io/openink/#demo). The page above is a PDF of handwritten notes, marked up in Openink.*

| | |
|---|---|
| ![Library home with folders, notebooks and a task due today](docs/screenshots/library.webp) Library | ![Infinite canvas with shapes, sticky notes, a checklist and a table](docs/screenshots/canvas.webp) Infinite canvas |
| ![Graph of notes joined by links, tags and key terms](docs/screenshots/graph.webp) Graph of your notes | ![To-do list with tasks due today](docs/screenshots/tasks.webp) Tasks |
| ![A short summary of a handwritten page beside the page](docs/screenshots/ai-summary.webp) Optional AI summary, written on the tablet by a small model that reads your handwriting (check it, it can make mistakes) | ![A page in night mode](docs/screenshots/night.webp) Night mode |

## Install

1. On your tablet, download the `.apk` file from the latest [release](../../releases).
2. Open it. Android asks you to allow installing apps from your browser or file manager.

From version 1.1.0, later updates can be installed from **Settings → About → Check for updates**.
Always install over the current version; uninstalling deletes the notes on the tablet.

Needs Android 10 or newer on an ARM tablet (nearly all of them). A stylus is recommended. The app
is about 47 MB; AI models are separate, optional downloads.

## Features

- **A new look in version 2.0**: the whole app was redesigned for tablets in landscape and
  portrait, in dark and light mode, with a new app icon: the library, the notebook editor and its
  toolbox, the notebook panels, the AI panel, Settings and every dialog
- **Ink that keeps up with the pen**: front-buffered, low-latency drawing with motion prediction
  (Jetpack Ink). Line width follows stylus pressure (you can switch
  that off); a finger draws at a fixed width. **Stylus only** turns itself on the first time you use
  a pen, so a resting hand scrolls instead of drawing
- **Pen, highlighter, eraser**: each tool keeps its own colour, stroke widths you set as numbers, a partial or whole-stroke
  eraser (it also erases shapes, and text word by word), optional scribble-to-erase (scribble over
  writing with the pen to remove it), pen colours that adapt to dark paper, a colour wheel for any colour, and colour palettes you
  can edit (the pencil beside the colours: remove, add or replace them).
  Each tool's settings sit in a fold-away bar, so the toolbar stays short
- **Highlighter under the ink**: it always lies below your writing and a PDF's printed text, so text
  stays clear. A switch makes every highlight a straight line, exactly level or upright when nearly so
- **Straight and steady lines**: keep the pen still at the end of a line and it turns straight, and a
  slider evens out small shakes (off at first)
- **Insert space**: drag down to push everything below down, or up to close a gap, on pages and on the
  canvas. What no longer fits on a page goes to a new page right after it
- **Shapes**: lines, arrows, rectangles and ellipses
- **Text boxes typed right on the page**: draw a box and type (or write into it with the
  stylus), with fonts, any size, bold, italic, underline, strikethrough, alignment, colour and
  background
- **Lasso** (freehand or rectangle): move, resize, rotate (with a live slider), duplicate,
  recolour, change thickness or line style (dashed, dotted), copy, cut, paste, delete, screenshot
- **Tidy up handwriting**: lasso your writing and tap Tidy up. Sloping lines become level, words get
  about the same size and even gaps, and lines sit on the paper's ruled or grid lines. A slider sets
  how much, from as you wrote it to fully tidy. Your letters keep their own shapes
- **Audio recordings linked to your writing**: record a lecture while you take notes, then play it back
  and tap any word to hear what was said when you wrote it. Writing from later moments is pale and
  appears as the recording gets there. Recording goes on with the screen off, with a notification to
  stop it. Skip 10 seconds, play at 0.75× to 2×, share the sound as an .m4a file. All on the tablet
- **Laser pointer** for presenting or explaining: a glowing dot, a trail that follows the pen, or
  lines that fade out a moment after you lift the pen. Shows while the pen hovers too. Nothing is
  saved. Pick colour, size, trail length and fade-out delay from its settings card
- **Sticky notes**: coloured notes with a folded corner. Tap to place one (or drag to size it)
  and type; bold, italic, underline, strikethrough, horizontal and vertical alignment, font size,
  fill and text colour. The note grows with its text; move, resize and rotate it with the lasso.
  **Fold** a note into a small marker with the button in its corner and tap the marker to open it;
  hold the pen above a marker to peek. Fold or open all notes at once from the page menu. Exports
  show folded notes open
- **Ruler**, alongside any tool: a straight edge, a protractor (180° or 360°) or a set square
  (60°/30°, 45°/45°, 30°/60°), in centimetres or inches at the page's real size. The pen and
  highlighter follow its edges and arcs for straight lines and circles, with a live length or angle
  readout. One finger moves it; two fingers turn it (clicking to 15° steps) and resize it
- **Clipboard**: the last 20 things you copied with the lasso, in every notebook (also after a
  restart); tap one to paste it. **Press and hold** empty paper with a finger to paste there,
  whether it's ink or objects from Openink or a picture or text copied in another app; press and
  hold a picture or sticky note to select it
- **Tables**: tap or drag with the table tool; header row and column, border width and colour, fill.
  Tap a cell to type in it (rows grow with the text); press and hold, then drag, to pick cells and
  colour them, make them bold, align them, insert or delete rows and columns. Add rows and columns
  with the + at the corner, give every row or column the same size, resize from the corners, or
  select the table with the lasso to turn it, duplicate it or change its outer border; a text card
  sets size, font, style, alignment and colour for the table or picked cells
- **Open links**: press and hold a web or email address in your notes (typed, handwritten or PDF
  text) and tap the link button; the address is shown before your browser or mail app opens it.
  **Links inside imported PDFs** open with a quick tap of the pen or a finger: web and email links,
  and links to another place in the PDF, like a table of contents, with a button that takes you
  back. Writing over a link still works, and a hovering pen shows where it leads. **Not a link** stops Openink from
  offering text that only looks like an address
- **Two notebook kinds**
  - Pages: A3 to A7, portrait or landscape, ruled / grid / dotted / blank, any paper colour.
    Pull up at the end of the last page to add a new one
  - Infinite canvas that grows as you write, with a minimap
- **PDF import**: open any PDF as a notebook and write on it, sharp at any zoom. Use
  "Share → Openink" from other apps; for PowerPoint or Word files, share them as a PDF from
  PowerPoint, Google Slides or WPS
- **PDF and notes side by side**: one button puts notes beside a PDF (above and below in portrait).
  Each PDF page has its own notes page, made when you first write on it, and the notes follow as you
  scroll; or pick any other notebook or canvas. Drag the divider, swap the sides, and use one toolbar
  for both. **Send to notes** puts selected PDF text or a circled part into your notes with a link back
  to its place. The notes are a normal notebook, so search, sync and export work, and a PDF can be
  exported with its notes next to each page. **Hide my notes** shows the plain PDF
- **Folder import**: pick a folder on the tablet and its subfolders come in as they are, with a
  notebook for every PDF. You see what will be imported first, and can stop at any time
- **Export** any notebook, the page you're on, or chosen pages (1-3, 5) as PDF or as PNG pictures (with or without the paper
  background; PNGs can be transparent), to share, save, copy or put in the Gallery
- **Optional Google Drive sync**: off by default. Once connected, every notebook is backed up to
  an "Openink" folder in your own Drive (audio recordings only if you switch that on), together with a PDF copy you can open anywhere (with the
  page template, or plain ink on white). Imported PDF pages in those copies can be Full,
  Smaller or Smallest quality, with an estimate of the upload size for each.
  Interrupted uploads carry on where they stopped instead of starting over.
  Openink can only see the files it created there. Works across devices; when two devices change
  the same notebook, both versions are kept
- **Notes folder**: pick a folder on the tablet or an SD card and Openink also saves every notebook there by
  itself, without any account, so Syncthing or a NAS app can pick it up. It holds the editable notes and,
  if you like, a PDF copy of each in the same folders as in your library. Deleted notebooks stay there
  for 30 days, and a new tablet gets everything back by picking the same folder. It's a backup: changes
  made in the folder aren't read back, and two tablets can't share one folder
- **Pictures**: insert from the gallery, then move, resize, rotate and crop them, and give them a
  border, rounded corners or transparency
- **Page organizer**: thumbnails of every page; drag to reorder, insert, duplicate, delete,
  bookmark, and select several at once
- **Library**, redesigned for tablets in landscape and portrait: a sidebar (or a narrow rail) with
  Home, All folders, All notebooks, Recent, Favourites and your tags; Home picks up where you left off
  ("Jump back in") and shows your latest folders and notebooks. Nested folders with colours, tags,
  favourites, search, sorting (also grouped by folder or A–Z), grid or list view, page counts on
  notebook cards, drag and drop, and actions on several items at once. Closing a notebook brings you
  back to the same page, search, tag filter and scroll position
- **Notebook editor in the same look**: a toolbox with fold-away tool settings cards, a new colour
  picker, corner clusters that fold into one button in portrait, compact bars for the lasso, tables,
  text selection and links, slider pills you drag to see the change live, a page/zoom chip with a
  page grid and zoom presets, and a pull-up card that shows when letting go adds a page
- **Notebook panels in the same look**: the search bar, the Settings panel, the page manager (with a
  New page tile, bookmarks and a "Move after page…" keypad) and the template editor with a live preview
  of the paper size, orientation, colour and pattern
- **AI panel in the same look**: Summarize / Explain with choice chips, the selected text as a quote,
  live progress while the answer is written, and Add as page / Text box / Copy under the result
- **Settings and dialogs in the same look**: the export, PDF import, convert-to-text, screenshot,
  link and confirm dialogs
- A **notebook switcher** (recent notebooks and the rest of the folder) without going back to the
  library
- **Handwriting recognition** (optional, on the tablet): search your handwriting, typed text and
  imported PDFs from the library or inside a notebook, turn selected writing into a text box, and
  long-press a word to select, copy or highlight it
- **AI summaries, written on the tablet** (optional): the sparkle button summarises a page, a range
  of pages, the whole notebook or canvas, or a lasso selection, as key points, a short paragraph or
  study notes with self-test questions. Watch it being written, then add it as a new page, put it
  in a text box, or copy it. For a single page, models that can read pictures (such as Gemma 4) also
  look at the page itself, so handwriting is read much better (tablets with 8 GB of memory or
  more). Works offline; your notes never leave the tablet
- **Explain with AI** (optional): long-press text and tap the sparkle, or use the lasso, to get the
  selection explained in simple words with the rest of its page as context; add it as a text box or
  page, or copy it
- **Cloud AI with your own key** (optional): add a Claude or Gemini API key and pick it in the AI
  panel for better summaries and explanations, optionally with a picture of the page. Keys stay
  encrypted on the tablet; nothing is sent unless you choose it
- **AI models** (Settings → AI): shows your tablet's chip, memory and storage, and a
  list of free on-device models with a fit label for your tablet (Recommended, Works, May be
  slow…): three tested ones (Gemma 4, Qwen3), and on tap the current list of about 25 text models
  from Google's litert-community on Hugging Face (Qwen, Phi, SmolLM, Ministral, Granite…), marked
  "Not tested" until you run the speed test. Downloads run in the background, can be paused and resumed,
  and are checked before use; a speed test shows how fast a model really is. You can also import
  your own model file
- **To-do list**: a Tasks page in the library (Inbox, Today, Upcoming, Completed and your own
  coloured lists), due dates and times with reminders, repeats, subtasks and notes. Circle
  handwriting with the lasso → **Make task**: a tick appears beside the writing, ticking it fades
  the ink, and the task links back to its page. A Tasks panel in every notebook, a Today card on
  Home, and checkbox lines in text boxes. Synced through Google Drive with your notes, and
  optionally with **Todoist** (paste your own API token in Settings → To-do; one project, your
  lists become its sections)
- **Focus timer**: focus sessions and short / long breaks (25 / 5 / 15 min, a long break every
  4 sessions, all adjustable in Settings → Focus). Start it from Home or any notebook; it keeps
  exact time with the app closed, shows a countdown in a notification and tells you when a phase
  ends. Optionally link a session to a task and count focus sessions per task. **Focus sounds**
  in the timer card: **mix up to 3**, each with its own volume. Made on the tablet (works
  offline): binaural beats (14 / 10 / 6 Hz, for headphones), white, pink and brown noise, wind and
  ocean waves. Free downloads (1–2 MB each, from CC0 recordings on Freesound): rain, thunder,
  forest birds, stream, fireplace, café, night crickets and train. Or add your own audio files
  (MP3, WAV, FLAC, OGG, M4A). Sounds play during focus only and pause for breaks, for other apps'
  audio and when headphones are unplugged
- **Links and graph**: link handwriting (with the lasso) or a text box to another notebook or page;
  a small badge opens it, with a way back. The library's **Graph** page draws your notebooks and
  what connects them: your links, tags and the **key terms** notes share, found on the tablet
  without AI. Filter by kind or folder, focus on one notebook, hide a term or turn it into a tag,
  and see which notes nothing links to. A **Related notes** panel does the same inside a notebook
- **Night mode**: a moon button shows paper, ink and imported PDFs dark, on dark grey or pure black.
  Colours that read well on dark paper stay exactly as you picked them, dark ones are lightened;
  sticky notes, tables and other filled boxes keep their colour, dimmed. Dark PDF pages stay as they
  are. Saved colours don't change
- **Reopens where you left off**: every notebook and canvas remembers its position, zoom and
  zoom lock on this tablet
- **Finger taps**: tap the page with two fingers to undo and with three to redo, or give them another
  job (last tool, eraser, night mode, nothing). Some tablets keep three-finger touches for their own
  gestures; switch those off in Android's settings to use them here
- **Button names**: hold the pen just above a button in a notebook to see what it does
- Autosave, undo/redo, full-screen mode, app dark mode (dark grey or pure black), view-only mode, an option to keep the
  screen awake while writing, and a movable, customisable toolbar that remembers your pen
- **Settings** sorted into categories (Appearance, Notebooks, Handwriting & search, AI, Google
  Drive, To-do, Focus, Storage & privacy, About) with a list beside them in landscape, a search that
  jumps to any setting, and a **Storage & privacy** page: how much space notes, PDFs, AI models
  and sounds take, Clear cache, which services can receive data and whether they're on, and the notes folder.
  A notebook keeps a short panel with the writing settings and a link to all of them
- **Updates from inside the app**: Settings → About → Check for updates. **What's new** there lists what
  changed in each version, and **Send feedback** opens this project's issues page in your browser

## Planned

See the [issues](../../issues) for what's being worked on.

## Privacy

Openink works fully offline and doesn't need an account. It has no ads, and no analytics or tracking
of its own.
Google features (Drive sync, handwriting recognition) and Todoist sync are optional: off by default,
and nothing is sent anywhere by Openink unless you turn them on. Disconnecting keeps your notes, on the device and in
Drive. AI models (and the list of them) come from Hugging Face only when you tap Download (or Find more models), and summaries and
explanations are written on the tablet. Only if you add your own Claude or Gemini key and choose it is
the text you summarise or explain sent to that company. Full details: [privacy policy](PRIVACY.md).

## Building

You need JDK 17 and the Android SDK (platform 35). Android Studio works, or the command line:

```bash
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # install on a connected device with USB debugging on
./gradlew assembleRelease    # signed if you provide your own keystore.properties
```

`keystore.properties` (project root, ignored by git) holds `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`. `assembleReleaseTest` builds the shrunk release code under another
app ID, to try it beside an installed copy.

Requires Android 10 (API 29) or newer. Google Drive sync needs Google Play Services, and Google
only accepts builds whose signing key is registered for the app: in your own builds, register your
key in your own Google Cloud project (Drive API + an Android OAuth client for
`io.github.parthkinkar.openink`), or simply leave sync off. Built with Kotlin, Jetpack Compose,
[Jetpack Ink](https://developer.android.com/jetpack/androidx/releases/ink) and
[LiteRT-LM](https://ai.google.dev/edge/litert-lm) (on-device language models).
Fonts: [Inter](https://rsms.me/inter/) (SIL Open Font License 1.1) and
[Material Symbols](https://fonts.google.com/icons) (Apache License 2.0), cut down to what the app
uses by `tools/fonts/build_fonts.py`.

## Contributing

Bug reports and pull requests are welcome. Please open an issue first for larger changes.

## Support

Openink is free, without ads or subscriptions. If it helps you, you can
[buy me a coffee on Ko-fi](https://ko-fi.com/whydoiexist_20).

## Licence

Openink is free software, licensed under the [GNU General Public License v3.0](LICENSE).
