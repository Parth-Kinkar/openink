# Openink

A free, open-source handwriting and note-taking app for Android tablets with a stylus.
Low-latency pressure-sensitive ink, notebooks with pages or an infinite canvas, and PDF
annotation. No subscriptions, no account needed, and your notes stay on your device.

> **Status: early development.** It works day to day on the developer's tablet (Moto Pad 60 Pro),
> but expect rough edges, and back up anything important. There are no release builds yet.

## Features

- **Ink that keeps up with the pen**: front-buffered, low-latency drawing with motion prediction
  (Jetpack Ink). Line width follows stylus pressure; a finger draws at a fixed width
- **Pen, highlighter, eraser** (partial or whole stroke, three sizes), pen colours that adapt to
  dark paper, and a colour wheel for any colour
- **Lasso** (freehand or rectangle): move, resize, rotate (also by a typed angle), recolour,
  change thickness or line style (dashed, dotted), copy, cut, paste, delete, screenshot
- **Two notebook kinds**
  - Pages: A3 to A7, portrait or landscape, ruled / grid / dotted / blank, any paper colour.
    Pull up at the end of the last page to add a new one
  - Infinite canvas that grows as you write, with a minimap
- **PDF import**: open any PDF as a notebook and write on it, sharp at any zoom. Use
  "Share → Openink" from other apps; for PowerPoint or Word files, share them as a PDF from
  PowerPoint, Google Slides or WPS
- **PDF export** of any notebook (with or without the paper background)
- **Pictures**: insert from the gallery, then move, resize and rotate them with the lasso
- Nested folders, autosave, undo/redo, full-screen mode, app dark mode, view-only mode, and a
  movable, customisable toolbar

## Planned

- Optional Google Drive sync (every notebook also saved as a PDF copy)
- Handwriting to text, speech to text, shapes, text boxes
- Optional AI summaries, on-device or with your own API key

See the [issues](../../issues) for what's being worked on.

## Privacy

Openink works fully offline and doesn't need an account. It has no ads, analytics or tracking.
Cloud features such as Google Drive sync will always be optional: off by default, and nothing is
sent anywhere unless you turn them on.

## Building

You need JDK 17 and the Android SDK (platform 35). Android Studio works, or the command line:

```bash
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # install on a connected device with USB debugging on
```

Requires Android 10 (API 29) or newer. Built with Kotlin, Jetpack Compose and
[Jetpack Ink](https://developer.android.com/jetpack/androidx/releases/ink).

## Contributing

Bug reports and pull requests are welcome. Please open an issue first for larger changes.

## Licence

Openink is free software, licensed under the [GNU General Public License v3.0](LICENSE).
