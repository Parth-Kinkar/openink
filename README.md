# Openink

A free, open-source handwriting and note-taking app for Android tablets with a stylus.
Low-latency pressure-sensitive ink, notebooks with pages or an infinite canvas, and PDF
annotation. No subscriptions, no account needed, and your notes stay on your device.

> **Status: early development.** It works day to day on the developer's tablet (Moto Pad 60 Pro),
> but expect rough edges, and back up anything important. There are no release builds yet.

## Features

- **Ink that keeps up with the pen**: front-buffered, low-latency drawing with motion prediction
  (Jetpack Ink). Line width follows stylus pressure; a finger draws at a fixed width
- **Pen, highlighter, eraser** (partial or whole stroke, three sizes; also erases shapes and
  text word by word), pen colours that adapt to dark paper, and a colour wheel for any colour.
  Each tool's settings sit in a fold-away bar, so the toolbar stays short
- **Shapes**: lines, arrows, rectangles and ellipses
- **Text boxes typed right on the page**: draw a box and type (or write into it with the
  stylus), with fonts, any size, bold, italic, underline, strikethrough, alignment, colour and
  background
- **Lasso** (freehand or rectangle): move, resize, rotate (with a live slider), duplicate,
  recolour, change thickness or line style (dashed, dotted), copy, cut, paste, delete, screenshot
- **Two notebook kinds**
  - Pages: A3 to A7, portrait or landscape, ruled / grid / dotted / blank, any paper colour.
    Pull up at the end of the last page to add a new one
  - Infinite canvas that grows as you write, with a minimap
- **PDF import**: open any PDF as a notebook and write on it, sharp at any zoom. Use
  "Share → Openink" from other apps; for PowerPoint or Word files, share them as a PDF from
  PowerPoint, Google Slides or WPS
- **PDF export** of any notebook (with or without the paper background)
- **Optional Google Drive sync**: off by default. Once connected, every notebook is backed up to
  an "Openink" folder in your own Drive, together with a PDF copy you can open anywhere.
  Openink can only see the files it created there. Works across devices; when two devices change
  the same notebook, both versions are kept
- **Pictures**: insert from the gallery, then move, resize, rotate and crop them, and give them a
  border, rounded corners or transparency
- **Page overview** with thumbnails of every page, and a **notebook switcher** (recent notebooks
  and the rest of the folder) without going back to the library
- Nested folders, autosave, undo/redo, full-screen mode, app dark mode, view-only mode, and a
  movable, customisable toolbar that remembers your pen

## Planned

- A page organizer, handwriting to text, speech to text
- Optional AI summaries, on-device or with your own API key

See the [issues](../../issues) for what's being worked on.

## Privacy

Openink works fully offline and doesn't need an account. It has no ads, analytics or tracking.
Cloud features such as Google Drive sync are optional: off by default, and nothing is sent
anywhere unless you turn them on. Disconnecting keeps your notes, on the device and in Drive.

## Building

You need JDK 17 and the Android SDK (platform 35). Android Studio works, or the command line:

```bash
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # install on a connected device with USB debugging on
```

Requires Android 10 (API 29) or newer. Google Drive sync needs Google Play Services, and Google
only accepts builds whose signing key is registered for the app: in your own builds, register your
key in your own Google Cloud project (Drive API + an Android OAuth client for
`io.github.parthkinkar.openink`), or simply leave sync off. Built with Kotlin, Jetpack Compose and
[Jetpack Ink](https://developer.android.com/jetpack/androidx/releases/ink).

## Contributing

Bug reports and pull requests are welcome. Please open an issue first for larger changes.

## Licence

Openink is free software, licensed under the [GNU General Public License v3.0](LICENSE).
