# Openink privacy policy

Last updated: 3 December 2026

Openink is a note-taking app for Android tablets. Its developer runs no server and receives no
data from the app. It has no ads, and no analytics, tracking or crash reporting of its own.

## Your notes

Notes, imported PDFs, pictures and settings are stored in the app's private storage on your
device. They leave it only in these cases:

- **You export, share or copy something.** It goes where you send it.
- **You switch on Google Drive sync** (see below).
- **Android's own device backup is on.** Android may then include app data in the backup in your
  Google account. This is controlled in your device's settings.

## Google Drive sync (optional, off by default)

Nothing is sent to Google by Openink unless you connect Drive in Settings.

- Openink asks only for the `drive.file` permission: it can see and change only the files it
  created itself, not the rest of your Drive.
- It stores your notebooks, their imported files and a PDF copy of each in an "Openink" folder in
  **your own** Drive, and reads them back to sync your devices.
- On the device it remembers the connected account's email address and which files are synced.
- Data goes directly between your device and Google. The developer cannot see it, and it is not
  shared with or sold to anyone, or used for advertising or training.

Settings → Google Drive → Disconnect withdraws access and forgets the account. Your notes stay on
the device and in your Drive; delete the "Openink" folder there to remove the Drive copies.

Openink's use of information received from Google APIs follows the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including its Limited Use requirements.

## Handwriting recognition (optional, off by default)

If you switch on **Handwriting recognition and search** in Settings, Openink uses Google's ML Kit
to read your handwriting and the text on imported PDF pages. This happens on your device: your
writing, pages and the recognised text are not sent to Google or to the developer. The search index
stays on the device and is not part of Drive sync.

While it is on:

- The recognition models are downloaded from Google (the language you choose, and, for PDF text, a
  model delivered by Google Play services).
- ML Kit sends Google usage and diagnostic data about itself, such as device and app information,
  identifiers, performance figures, settings and error codes, and may contact Google for fixes and
  model updates. See [Google's ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).

Typed text boxes can be searched without switching this on, and nothing is sent anywhere for that.

## AI models (optional, downloaded on request)

Settings → AI models lets you download language models for summaries and speech to text, or import
your own model file. Nothing is downloaded until you tap **Download**. Models come from Hugging Face
(huggingface.co) without an account; Hugging Face sees what any web request shows, such as your IP
address, under [Hugging Face's privacy policy](https://huggingface.co/privacy). No notes or account
details are sent. The models run on your device; they are never synced to Google Drive and are left
out of Android's backup. A download shows a notification while it runs.

## AI summaries (on the device)

When you tap **Summarize**, Openink gives the text of the chosen notes (typed text, recognised
handwriting and PDF text) to the AI model on your device. The summary is written there, offline:
neither your notes nor the summary are sent to the developer, Google, Hugging Face or any AI
service. The summary is added to a notebook only where you choose (a new page or a text box), and
then syncs like the rest of that notebook if Drive sync is on.

## Update checks (on request)

When you tap **Check for updates** in Settings, or after you switch on **Check automatically** (off
by default; at most once a day), Openink asks GitHub for the latest release. If you tap
**Update**, it downloads the new version from GitHub. No notes or account details are sent;
GitHub sees what any web request shows, such as your IP address, under
[GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).

## Permissions

Internet and network state (Drive sync, update checks and model downloads), permission to install apps (only to
open Android's installer for an Openink update; you allow it yourself and confirm each install), and the background-work permissions Android's
WorkManager needs to run that sync and model downloads (wake lock, start after reboot, foreground service), and showing notifications (only the progress of a model download; Android asks you first). Pictures
and PDFs are chosen through Android's pickers, so Openink asks for no storage permission.

## Removing your data

Uninstalling Openink deletes everything it stored on the device.

## Contact

Questions: open an issue at https://github.com/Parth-Kinkar/openink/issues
