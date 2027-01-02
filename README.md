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
Always install over the current version. Uninstalling deletes the notes on the tablet, unless you tick
**Keep app data** in Android's uninstall dialog; then they're back when you install Openink again on that
tablet. It's no backup: for that, use Google Drive sync or a notes folder.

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
- **Pen buttons**: with an S Pen and many others, hold the button to erase. On the Moto Pen Pro and
  Honor and Huawei pencils (tried with the Choice Pencil and the M-Pencil 3), a double press switches to the eraser and back
- **Scroll with the pen** by dragging beside the page, with the pen, highlighter or sticky notes. On
  the page they work as usual
- **Pen, highlighter, eraser**: each tool keeps its own colour, stroke widths you set as numbers, a partial or whole-stroke
  eraser (it also erases shapes, and text word by word) that can grow while you rub fast, optional scribble-to-erase (scribble over
  writing with the pen to remove it), pen colours that adapt to dark paper, a colour wheel for any colour, and colour palettes you
  can edit (the pencil beside the colours: remove, add or replace them). You choose what the eraser removes, such as
  ink only or only the highlighter; tables, pictures and sticky notes are safe until you switch them on. Its bar has an
  icon for each kind: tap to switch it on or off, hold for only that kind.
  Each tool's settings sit in a fold-away bar, so the toolbar stays short; two quick taps on a
  tool open all of them
- **Four pens**: ballpoint, fountain (pressure and speed shape the line), calligraphy (a flat nib whose
  angle you set) and brush (from hair-thin to very thick). Each keeps its own colour, widths and pressure sensitivity, and
  the settings of the pens, highlighter and laser have a sheet to try them on while you change them. Save up
  to six favourite pens and switch to one with a tap, or lasso your writing and change its pen
- **Highlighter under the ink**: it always lies below your writing and a PDF's printed text, so text
  stays clear. A switch makes every highlight a straight line, exactly level or upright when nearly so
- **Straight and steady lines**: keep the pen still at the end of a line and it turns straight. It shows
  its angle, and locks to every 45°. Tap it with a finger later to pull its ends. A slider evens out small shakes (off at first)
- **Hold to draw shapes**: keep the pen still at the end of a rough circle, box, triangle, diamond, hexagon, other polygon or arrow and it
  turns into a neat shape. Keep the pen down to size it; afterwards it can be changed like any other shape
- **Insert space**: drag down to push everything below down, or up to close a gap, on pages and on the
  canvas. What no longer fits on a page goes to a new page right after it
- **Shapes**: 36 of them in five groups in the shape tool's card: lines and arrows, flat shapes from triangle to heart,
  solids with their hidden edges dashed, sine, cosine, parabola and cubic curves, 2D and 3D axes, braces and speech
  bubbles. Curves, connected lines and polygons are drawn point by point: drag the first line, tap the next points,
  tap the last one again to finish. Pick a fill and its opacity in the card and closed shapes start with it, with or
  without a border. Pin up to ten shapes to the bar and hold and drag to reorder. Tap the one in use to open the card;
  pinned or all shapes can keep their own look. The last other shape picked stays in the bar.
  Any placed shape can be changed later: tap it and pull its dots (each ray of the axes, the ends, height and period
  of a wave, the corners of a polygon, a rectangle's rounding), or change its colours, fill and its opacity, line type
  and thickness. Dashed red lines show when it lines up with something else, or is exactly as wide as high
- **Text boxes typed right on the page**: draw a box and type (or write into it with the
  stylus), with fonts, any size, bold, italic, underline, strikethrough, alignment, colour and
  background. Tap a box with a finger to go on typing, whatever tool you hold. Pull a side to make it wider or narrower and the words wrap again. Set the space
  between lines, words and letters, let the text stand on the paper's lines, grid or dots, and add
  your own fonts (`.ttf`, `.otf`), which work in tables too. **Google Fonts** has almost 2,000 free ones: search
  them, see your own words in each, and download the ones you like for use offline (Settings → Fonts)
- **Lasso** (freehand or rectangle; with **Select on touch** it picks everything it so much as touches): move, resize, rotate (with a live slider), flip horizontally or
  vertically (typed text stays readable), duplicate, recolour, change thickness, pen or line style
  (dashed, dotted), line up, bring to front or back, **lock** (then it can't be moved or erased, and the lasso passes it by until you unlock it), copy, cut, paste, delete. It can pick only some kinds of things, such as only handwriting, with the same icons in its bar. A short bar beside what you picked, with similar actions grouped in small menus
- **Annotation layers**: open Layers from the notebook menu to keep writing and corrections separate across a notebook.
  Add, rename, reorder, show, hide or lock layers; choose the active editable layer for new writing. The eraser and
  lasso can work on this layer or all visible layers, and the lasso can move a selection to another editable layer.
  The highlighter stays below writing, and the PDF background stays underneath. Visual exports leave hidden layers out;
  editable backups retain all layers.
- **Screenshot**: draw around any part of a page, or pick something first, and copy or share it as a picture, with the
  paper or on a transparent background
- **Tidy up handwriting**: lasso your writing and pick Writing → Tidy up. Sloping lines become level, words get
  about the same size and even gaps, and lines sit on the paper's ruled or grid lines. A slider sets
  how much, from as you wrote it to fully tidy. Your letters keep their own shapes
- **Audio recordings linked to your writing**: record a lecture while you take notes, then play it back
  and tap any word to hear what was said when you wrote it. Writing from later moments is pale and
  appears as the recording gets there. Recording goes on with the screen off, with a notification to
  stop, pause or bookmark it. **Bookmark** a moment while recording or playing, and find it again in a
  list with names. **Place a recording on the page**, right beside what it explains: a small pill with
  its name that plays it with a tap. **Skip silence** jumps over quiet parts without changing the sound. Skip 10 seconds,
  play at 0.75× to 2×, share the sound as an .m4a file. All on the tablet
- **Laser pointer** for presenting or explaining: a glowing dot, a trail that follows the pen, or
  lines that fade out a moment after you lift the pen. Shows while the pen hovers too. Nothing is
  saved. Pick colour, size, trail length and fade-out delay from its settings card
- **Sticky notes**: coloured notes with a folded corner. Tap to place one (or drag to size it)
  and type; bold, italic, underline, strikethrough, horizontal and vertical alignment, font size,
  fill and text colour. The note grows with its text; move, resize and rotate it with the lasso.
  **Fold** a note into a small marker with the button in its corner and tap the marker to open it;
  drag it to move it, hold it to select it, hover the pen above it to peek. With the sticky note tool
  you can drag open notes too. With "Stylus only" on, tap a note with a finger to type in it again,
  in any tool, and tap beside it when you're done. Fold or open all notes at once from the page menu. Exports
  show folded notes open. **Write on a note** with the pen: the ink belongs to the note, so it moves,
  turns, resizes and folds with it, next to typed text. **Write** and **Type** at the top of an open
  note switch between the two
- **Notes linked to a passage**: select text, or circle part of a page with the lasso, and add a note
  about it. The passage gets a thin line under it in the note's colour, and the note shows its page
  and first words. Tap those to jump to the passage, or tap the passage to go to its note; hold the
  pen above either one to see a line between them. Notes you already have can be linked too. In
  exported PDFs, tapping the page and words in a note jumps to the passage
- **Tape** for revising: drag a strip over an answer, then tap it to uncover or cover it again, also in
  View only. Hold the pen above a strip to peek. Pick its colour, thickness and pattern. The eraser
  takes the whole strip and leaves the writing under it. Reopened notes and exports show the strips
  covered, but an exported PDF still holds the text under them, so don't use tape to hide secrets
- **Ruler**, alongside any tool: a straight edge, a protractor (180° or 360°) or a set square
  (60°/30°, 45°/45°, 30°/60°), in centimetres or inches at the page's real size. The pen and
  highlighter follow its edges and arcs for straight lines and circles, with a live length or angle
  readout. One finger moves it; two fingers turn it (clicking to 15° steps) and resize it
- **Clipboard**: the last 20 things you copied with the lasso, in every notebook (also after a
  restart); tap one to paste it. **Press and hold** empty paper with a finger to paste there,
  whether it's ink or objects from Openink or a picture or text copied in another app; press and
  hold a picture or sticky note to select it
- **Colour picker** for ink, shapes and tables: a grid, a spectrum or palettes, hex and RGB values, the last colours you
  picked and a dropper that takes one from the page. Lines and fills of shapes and tables also have an opacity
- **Stickers and elements**: a library that keeps what you save with the lasso (writing, shapes, tables, pictures; it
  stays editable) and pictures you import (PNG, WebP, simple SVG). Tap one to insert it or drag it to its place.
  The library's own bar beside the toolbar has what you used, saved or copied lately: tap one, or drag it onto the page; copies leave it
  after three days unless you save them to a pack. Packs, favourites, names and tags keep it tidy; a pack can be saved as a
  file and opened on another tablet. Callouts, arrows, checkboxes and study labels are included. It's in the notes folder,
  but not synced to Drive
- **Tables**: tap or drag with the table tool; header row and column, border width and colour, fill.
  Tap a cell to pick it and again to type in it (rows grow with the text). Drag over cells, or tap the bars
  along the top and left, to pick several, a row or a column: give them borders and colours, make them bold, align them,
  merge or split them, insert or delete rows and columns. Drag the + at the corner to add or remove rows and columns,
  give every row or column the same size, resize from the corners, or
  select the table with the lasso to turn it, duplicate it or change its outer border; a text card
  sets size, font, style, alignment and colour for the table or picked cells. What you write in a cell by hand moves
  and resizes with it
- **Open links**: press and hold a web or email address in your notes (typed, handwritten or PDF
  text) and tap the link button; the address is shown before your browser or mail app opens it.
  **Links inside imported PDFs** open with a quick tap of the pen or a finger: web and email links,
  and links to another place in the PDF, like a table of contents, with a button that takes you
  back. Writing over a link still works, and a hovering pen shows where it leads. **Not a link** stops Openink from
  offering text that only looks like an address
- **PDF outline**: an imported PDF's own chapters and sections, in the Pages panel. It opens at the section you're reading,
  can be searched, shows your bookmarks between the chapters, and stays in the PDFs you export
- **Two notebook kinds**
  - Pages: A3 to A7, B5, Letter, the shape of your screen or your own size, portrait or landscape,
    any paper colour. Pull up at the end of the last page to add a new one
  - Infinite canvas that grows as you write, with a minimap
- **Template library**: 18 page templates with real previews: blank, ruled, grid, dotted, legal, two
  columns, Cornell, vocabulary, reading notes, handwriting practice, meeting, to-do, daily, weekly and
  monthly planners without dates, music, isometric and Smith chart. Set line spacing, line width and
  two line colours, and star your favourites
- **My templates**: make your own from your settings, a picture, a PDF page or a page you wrote. Use it
  for one page, a whole notebook or new ones, and share it as a file
- **PDF import**: open any PDF as a notebook and write on it, sharp at any zoom. Use
  "Share → Openink" from other apps; for PowerPoint or Word files, share them as a PDF from
  PowerPoint, Google Slides or WPS
- **Import a PDF into your notes**: add the slides or a worksheet to a notebook you're already writing in. Tap
  Import PDF in the page organizer, or in the ⋮ menu of any page. Take the whole PDF or only some pages, put them
  after any page, and undo it in one step. Several PDFs at once work too
- **Resize a page**: run out of space? Pull the edges of a blank, ruled, grid or dotted page to get more room
  around what you wrote. Nothing is scaled, your writing stays on its lines, and a page never gets so small that
  it cuts something off. In the ⋯ menu, or the ⋮ menu of any page
- **Tabs**: every notebook you open gets a tab at the top. Switch with a tap; the one you came from is
  back at once, with its undo steps. Two notes side by side share a tab with both names. Up to 10, still
  there after a restart. Drag to reorder, or hold a tab to close the others, open it beside this one or
  find it in the library. Can be turned off in Settings.
- **Edit a PDF in its original file** (optional, off by default): open a PDF and choose "Edit this file". What you
  write is saved into that PDF when you leave, so there's no importing and exporting. Its text stays selectable and its
  links keep working, pages you add, move or delete change in it too, and one button restores the file as it was
- **PDF and notes side by side**: one button puts notes beside a PDF (above and below in portrait).
  Each PDF page has its own notes page, made when you first write on it, and the notes follow as you
  scroll; or pick any other notebook or canvas. Drag the divider, swap the sides, and use one toolbar
  for both. **Send to notes** puts selected PDF text or a circled part into your notes with a link back
  to its place. The notes are a normal notebook, so search, sync and export work, and a PDF can be
  exported with its notes next to each page, or followed by them with links between the two. **Hide my notes** shows the plain PDF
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
- **Your settings on any device**: switch on "Save this device's settings" and your settings, pens, colours and
  toolbar are kept in your Drive under the device's name. Use them on a new or second device when you choose to, and
  go back if you don't like it. Devices never change each other's settings. Also works with a file, without an account
- **Notes folder**: pick a folder on the tablet or an SD card and Openink also saves every notebook there by
  itself, without any account, so Syncthing or a NAS app can pick it up. It holds the editable notes and,
  if you like, a PDF copy of each in the same folders as in your library. Deleted notebooks stay there
  for 30 days, and a new tablet gets everything back by picking the same folder. It's a backup: changes
  made in the folder aren't read back, and two tablets can't share one folder
- **Pictures**: insert from the gallery, up to 20 at once (side by side on the page, or one per new
  page), then move, resize, rotate and crop them, and give them a border, rounded corners or transparency
- **Pages bar**: tap Pages for page pictures beside the paper. Tap one to go there; the bar follows
  the page you're on. Hold a picture, or hover the pen above it, to see the page larger. ⋮ under a picture inserts, copies, bookmarks or deletes that page or changes its
  template, and Add page puts a new one at the end. By [ankitchanki](https://github.com/ankitchanki)
- **Page organizer**: thumbnails of every page; drag to reorder, insert, duplicate, delete,
  bookmark, and select several at once
- **Bookmarks with one tap**: tap the ribbon beside the page number. Bookmarked pages show a small red
  ribbon outside the paper, so it never covers your notes
- **Fast-scroll handle**: scroll a little and a handle shows at the edge. Drag it with a finger or the pen
  to fly through a long notebook or PDF; it shows the page number, the PDF's chapter and your bookmarks,
  and "Back to p. N" returns you to where you were
- **Back and forward**: look something up on another page and come back with one tap, then go forward
  again. Works after links, page numbers, the Pages bar, search, the lists of highlights and contents,
  and on the infinite canvas after the minimap. Each notebook remembers its places on this tablet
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
  long-press a word to select it, then copy, highlight, underline or strike it through. Drag a handle
  near the top or bottom and the page scrolls along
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
  handwriting with the lasso → Writing → **Make task**: a tick appears beside the writing, ticking it fades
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
- **Focus stats** (**Stats** at the top of Home or on the timer card, or Settings → Focus): a ring that fills
  up towards your daily goal, a ring for each day of the week, your streak and totals. Every notebook has
  its own colour: in the rings, the chart per week or month, the list of notebooks and the line of a
  day's sessions. Also the time per linked task, the hours you focus most, and a calendar. Tap a day for its sessions,
  delete one, or add time you studied away from the tablet. Optional daily goal; copy or share a
  day, week or month as text for a journal. Stopping early keeps the time, but isn't a session.
  Works offline, and syncs through your own Drive if you use it
- **Links and graph**: link anything you pick with the lasso, or a text box, to a page or a place in this notebook, to
  another notebook, or to a web or email address; a tap anywhere on it opens the link, with a way back, and holding it changes or removes the link. Links to pages and
  addresses also work in an exported PDF. The library's **Graph** page draws your notebooks and
  what connects them: your links, tags and the **key terms** notes share, found on the tablet
  without AI. Tap one to see its details beside the graph and follow its links, tags and terms from
  there. Filter by kind or folder, focus on one notebook, hide a term or turn it into a tag, and see
  which notes nothing links to. A **Related notes** panel does the same inside a notebook
- **Highlights & notes in one list**: every highlight, underlined passage, sticky note and bookmark of a notebook in a
  side panel, with its page and colour. Highlights show the text under them, or a small picture of
  the place; linked notes show the passage they're about. Tap one to jump there; filter by kind or
  colour, search, sort by page or newest, recolour or delete, name your bookmarks, and copy or share
  the list as text
- **Night mode**: a moon button shows paper, ink and imported PDFs dark, on dark grey or pure black (Settings → Appearance).
  Colours that read well on dark paper stay exactly as you picked them, dark ones are lightened;
  sticky notes, tables and other filled boxes keep their colour, dimmed. On pure black, lines and
  pen colours look like those of a notebook with black paper. Dark PDF pages stay as they are. Saved
  colours don't change
- **Reopens where you left off**: every notebook and canvas remembers its position, zoom and
  zoom lock on this tablet
- **Double tap to zoom**: two quick taps with a finger show the whole page, two more make it as
  wide as the screen. On the infinite canvas: everything, then 100% where you tapped. Works while fingers only scroll ("Stylus only", or view-only)
- **Finger taps**: tap the page with two fingers to undo and with three to redo, or give them another
  job (last tool, eraser, night mode, back, forward, nothing). Some tablets keep three-finger touches for their own
  gestures; switch those off in Android's settings to use them here
- **Button names**: hold the pen just above a button in a notebook to see what it does
- **Hover previews**: hold the pen just above a notebook in the library, a page in the page manager
  or a picture in the Pages bar, to see it larger
- **More for a hovering pen**: a dot shows the ink's colour and width, or the eraser's size, before you touch the
  page. If you turn them on in Settings: hovering over a tool shows its settings bar, and hovering over
  Back shows your recent and all notebooks to jump to. Each has its own switch, and a slider sets the wait
- **Lock a notebook** (⋮ → Lock): it opens, exports and deletes only with your fingerprint or the tablet's screen lock,
  stays out of previews and library search, and locks again when you leave the app. It keeps out people who hold your
  tablet; it doesn't encrypt copies in Drive, a notes folder or exported files
- Autosave, undo/redo, full-screen mode, app dark mode (dark grey or pure black), view-only mode, an option to keep the
  screen awake while writing, and a movable, customisable toolbar that remembers your pen
- **Arrange the bars**: hold a button on the toolbar, side bars, selection bar or shape bar to move it,
  put it behind ⋯, or hide it. Drag buttons back from ⋯
- **Settings** sorted into categories (Appearance, Toolbar, Pen and eraser, Hover and taps, Tabs and scrolling,
  Handwriting & search, AI, Google Drive, To-do, Focus, Storage & privacy, About) with a list beside them in landscape, a search that
  jumps to any setting, and a **Storage & privacy** page: how much space notes, PDFs, AI models
  and sounds take, Clear cache, which services can receive data and whether they're on, and the notes folder.
  Inside a notebook, a panel shows the first six over the page, with the same search
- **Updates from inside the app**: Settings → About → Check for updates. **What's new** there lists what
  changed in each version
- **Find a feature**: search what Openink can do in everyday words ("black paper", "remove a page"),
  typos included, and it takes you there: it opens the panel or setting, or lights up the button. In
  the library's search, in a notebook's ⋯ menu, and in Settings. It works offline
- **Report a bug / Suggest a feature** (Settings → About): a short form without an account, or a
  GitHub issue, in your browser. You see what is filled in for you

## Planned

The [roadmap](https://github.com/users/Parth-Kinkar/projects/5) shows what's being built, what comes next and
which ideas are waiting. Bugs and tasks are in the [issues](../../issues).

## Privacy

Openink works fully offline and doesn't need an account. It has no ads, and no analytics or tracking
of its own.
Google features (Drive sync, handwriting recognition) and Todoist sync are optional: off by default,
and nothing is sent anywhere by Openink unless you turn them on. Disconnecting keeps your notes, on the device and in
Drive. AI models (and the list of them) come from Hugging Face only when you tap Download (or Find more models), fonts come from Google Fonts only when you browse them, and summaries and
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

Bug reports and pull requests are welcome. For a feature, please open an issue first (or comment on the one from the
[roadmap](https://github.com/users/Parth-Kinkar/projects/5)) and wait until it's assigned to you, so nobody builds the
same thing twice. Small bug fixes need no issue. The details are in [CONTRIBUTING.md](CONTRIBUTING.md).

## Support

Openink is free, without ads or subscriptions. If it helps you, you can
[buy me a coffee on Ko-fi](https://ko-fi.com/whydoiexist_20).

## Licence

Openink is free software, licensed under the [GNU General Public License v3.0](LICENSE).
