# Openink privacy policy

Last updated: 1 January 2027

Openink is a note-taking app for Android tablets. Its developer runs no server and receives no
data from the app. It has no ads, and no analytics, tracking or crash reporting of its own.

## Your notes

Notes, tasks, page templates, fonts you add, imported PDFs, pictures and settings are stored in the app's private storage on your
device. They leave it only in these cases:

- **You export, share or copy something.** It goes where you send it.
- **You switch on Google Drive sync** (see below).
- **You choose a notes folder** (see below): a copy of your notes is then kept outside the app's private storage.
- **You edit a PDF in its original file** (off by default): what you write in that notebook is saved into the PDF you
  chose, with the notebook's internal random number, and anyone who gets the file can see it. Openink can open only the
  files you chose. "Restore original" takes your writing out again.
- **You use cloud AI with your own key** (see below): only what you summarise or explain.
- **You open a link** from your notes: the address goes to the browser or mail app that opens it.
- **Android's own device backup is on.** Android may then include app data in the backup in your
  Google account. This is controlled in your device's settings.

The library of stickers and elements keeps what you save or import there, on the device, until you
delete it. It isn't locked with a locked notebook, and isn't synced to Google Drive.

The clipboard panel keeps copies of the last 20 selections you copied in the app (with their
pictures) in the same private storage, on this device only; they are never synced. Openink reads
Android's clipboard only when you tap Paste after pressing and holding the page.

Your settings, including colour palettes you edit, stay on this device too; they are not part of
Google Drive sync.

Audio recordings are made only when you tap Record in a notebook, and Android shows its microphone
sign while one runs, also when you leave the app or the screen is off. The sound is stored with the
notebook on your device. It leaves the device only if you share it, or if you connect Google Drive
and also switch on **Sync recordings** (off by default). If you choose a notes folder, the sound is copied there too. Openink doesn't turn the sound into text. To
skip silence, it measures on your device how loud a recording is when you play it; the result stays on
the device. Bookmarks are saved with the notebook. Ask the people you record; the law may require it.

Notebooks you lock (⋮ → Lock) open only after Android's own fingerprint, face, PIN, pattern or password check. Openink
learns only whether it succeeded. The lock doesn't encrypt anything: copies in Google Drive, a notes folder, Android's
backup, exported files or a PDF you edit in its original file can be read there. It applies to this tablet only.

## Notes folder (optional, off by default)

If you choose a folder in Settings → Storage & privacy or on the empty library, Openink keeps a copy
of your notebooks there: the notes, imported files, recordings, folders, tags, to-do list, your stickers and elements, the key
terms you hid in the graph, and PDF copies if you want them. It also writes the tablet's model name
and a random number there, to notice when another tablet uses the same folder.

- Openink can open only the folder you chose, and sends nothing over the internet for this.
- The copy isn't encrypted. Other apps that may read your files can read it, and if another app syncs
  that folder (such as Syncthing or a cloud app), that app's own rules apply.
- Deleted notebooks stay in the folder's "Deleted" folder for 30 days and are then removed.
- "Stop using this folder" ends the saving and gives up access. The files stay there, also when you
  uninstall Openink; delete them yourself if you don't want them any more.

## Google Drive sync (optional, off by default)

Nothing is sent to Google by Openink unless you connect Drive in Settings.

- Openink asks only for the `drive.file` permission: it can see and change only the files it
  created itself, not the rest of your Drive.
- It stores your notebooks, your to-do list, your own page templates, the fonts you added, the key terms you hid in the graph, your focus sessions (see "Focus stats"), the notebooks' imported files and a PDF copy of each in an "Openink" folder in
  **your own** Drive, and reads them back to sync your devices.
  Recordings: their names, dates, lengths and bookmarks are part of the notebook; the sound itself is stored
  there only with **Sync recordings** on.
- With **Save this device's settings** on (off by default), it also stores this device's settings there: the choices in Settings, your
  pens, colours, palettes, toolbar and focus timer settings, with the device's name (you can change it), the date and the Openink version.
  Never included: API keys, the Todoist token, your agreement to use cloud AI, and web addresses you marked "Not a link".
  Your other devices can read these settings, and use them only if you choose so there. "As a file" writes the same
  into a file where you choose, without Drive.
- On the device it remembers the connected account's email address and which files are synced.
- Data goes directly between your device and Google. The developer cannot see it, and it is not
  shared with or sold to anyone, or used for advertising or training.

Settings → Google Drive → Disconnect withdraws access and forgets the account. Your notes stay on
the device and in your Drive; delete the "Openink" folder there to remove the Drive copies.
So that deleted notes don't come back if you connect the same account again, Openink keeps a list of
the internal numbers of notes, folders and tags deleted on the device, with a scrambled code that
recognises the account but doesn't contain its address. On connecting again, the Drive copies of those
notes move to Drive's bin and the list is erased.

Openink's use of information received from Google APIs follows the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including its Limited Use requirements.

## Handwriting recognition (optional, off by default)

If you switch on **Handwriting recognition and search** in Settings, Openink uses Google's ML Kit
to read your handwriting and the text on imported PDF pages. This happens on your device: your
writing, pages and the recognised text are not sent to Google or to the developer. The search index
stays on the device and is not part of Drive sync. The key terms in the Graph page and the Related
notes panel are found on the device from that index.

While it is on:

- The recognition models are downloaded from Google (the language you choose, and, for PDF text, a
  model delivered by Google Play services).
- ML Kit sends Google usage and diagnostic data about itself, such as device and app information,
  identifiers, performance figures, settings and error codes, and may contact Google for fixes and
  model updates. See [Google's ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).

Typed text boxes can be searched without switching this on, and nothing is sent anywhere for that.

## AI models (optional, downloaded on request)

Settings → AI lets you download language models for summaries and explanations, or import
your own model file. Nothing is downloaded until you tap **Download**. If you tap **Find more models
on Hugging Face** (or refresh that list), Openink asks Hugging Face for its current list of free
on-device models; the list is kept on your device until you refresh it. Models and the list come from
Hugging Face (huggingface.co) without an account; Hugging Face sees what any web request shows, such
as your IP address, under [Hugging Face's privacy policy](https://huggingface.co/privacy). No notes or
account details are sent. The models run on your device; they are never synced to Google Drive and are left
out of Android's backup. A download shows a notification while it runs.

## AI summaries and explanations (on the device by default)

When you tap **Summarize** or **Explain**, Openink gives the text of the chosen notes (typed text,
recognised handwriting and PDF text; for Explain, the selected text and the rest of its page) to the
AI model on your device, and for a single page also a picture of that page if the model can read
pictures. The answer is written there, offline: neither your notes nor the answer
are sent to the developer, Google, Hugging Face or any AI service. It is added to a notebook only
where you choose (a new page or a text box), and then syncs like the rest of that notebook if Drive
sync is on.

## Cloud AI with your own API key (optional, off by default)

In Settings → AI models you can add your own API key for **Claude** (Anthropic) or **Gemini**
(Google). Keys are stored encrypted on your device with the Android Keystore; they are never synced
to Google Drive, are left out of Android's backup, and are sent only to the company that issued
them. When you save a key, Openink checks it by asking that company for the list of models the key
can use.

Your notes are sent only when you choose **Claude** or **Gemini** under "Use" in the AI panel and
tap Summarize or Explain (Openink asks you once per service first). Then the text of what you
summarise or explain, and, only if you switch on "Send a picture of the page too", a picture of that
page, go straight from your device to that company with your key. They are handled under that
company's terms and privacy policy ([Anthropic](https://www.anthropic.com/legal/privacy),
[Google](https://policies.google.com/privacy)) and billed to your account there. The developer
receives nothing. Choose "This tablet" to keep everything on the device.

## Todoist sync (optional, off by default)

Nothing is sent to Todoist unless you paste your own Todoist API token in Settings → To-do.

- The token is checked with Todoist and then stored encrypted on the device (with a key kept in the
  Android Keystore). It is never synced to Google Drive and is left out of Android's backup.
- Your to-do list is then synced with the Todoist project you choose: task titles, notes, due dates
  and times, repeats, done state, subtasks and the names of your lists (as sections). Tasks linked to
  a notebook get a line naming the notebook and page. Openink reads that project's tasks, your
  projects' names and your Todoist account name to show them in Settings.
- When you connect, you choose whether your existing tasks are copied to Todoist.
- Data goes directly between your device and Todoist (api.todoist.com) under
  [Todoist's privacy policy](https://www.todoist.com/privacy). The developer receives nothing.

Settings → To-do → Disconnect deletes the token from the device and stops syncing. Your tasks stay in
Openink and in Todoist.

## Update checks (on request)

When you tap **Check for updates** in Settings, or after you switch on **Check automatically** (off
by default; at most once a day), Openink asks GitHub for the latest release. If you tap
**Update**, it downloads the new version from GitHub. No notes or account details are sent;
GitHub sees what any web request shows, such as your IP address, under
[GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).

Settings → About → **Report a bug** and **Suggest a feature**, and **Request a feature** under Find a
feature, open a page in your browser, only when you tap them: a short form at Tally (tally.so) or a new
issue on GitHub, whichever you choose. The link fills in a few details, so Tally or GitHub receives
them when the page opens: for a bug, the Openink version, your tablet's model and its Android version;
for a feature, the Openink version and the words you searched for, if any. Openink shows them to you
first, and you can change them on the page. What you write there is sent only when you submit it. The
developer reads answers to the form, handled under
[Tally's privacy policy](https://tally.so/help/privacy-policy); an issue on GitHub is public.
Searching for a feature stays on your tablet.

Settings → About → Support Openink on Ko-fi, and the pop-up shown once after an update, open the developer's page on
ko-fi.com in your browser, only when you tap them. Openink sends nothing itself; what you do there is under Ko-fi's own privacy policy.

## Focus stats

When you use the focus timer, Openink keeps each session on the tablet: when it started and ended,
how long it was, how long each notebook was open during it, and the linked task. They stay until you
delete them on the stats page or remove the app's data. They leave the tablet only through Google
Drive sync, if you turned it on, or when you copy or share them yourself. Notebooks and tasks are
stored by an internal number, not by name.

## Focus sound downloads (on request)

When you tap a nature sound (rain, café…) or **Download all** in the focus timer's Sound library,
Openink downloads that sound (1–2 MB each) from the project's GitHub releases. No notes or account
details are sent; GitHub sees what any web request shows, such as your IP address, under
[GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).
Audio files you add as your own sounds are copied into Openink's storage on the device; they are
never uploaded or synced.

## Google Fonts (on request)

Openink contacts Google Fonts only when you open its list (**Browse Google Fonts** in Settings → Fonts, or
**Google Fonts** from a font menu), without an account. The names you scroll past, the font you pick and the
fonts you download are then asked for from Google (fonts.googleapis.com and fonts.gstatic.com). For a
preview Openink sends the font's name and the different letters it needs, in alphabetical order, not
the words you typed. Your searches stay on your device, because the list of names is part of the app. Google sees what any
web request shows, such as your IP address, under [Google's privacy policy](https://policies.google.com/privacy). Downloaded fonts work
offline; with Drive sync on, they are stored in your Drive like fonts you add yourself.

## Permissions

Internet and network state (Drive sync, Todoist sync, update checks, model, font and focus sound downloads, and cloud AI with your own key), permission to install apps (only to
open Android's installer for an Openink update; you allow it yourself and confirm each install), and the background-work permissions Android's
WorkManager needs to run those syncs, the notes folder and model downloads (wake lock, start after reboot, foreground service), showing notifications (the progress of a model download, and reminders for tasks with a due date; Android asks you first, when you set the first due date; and the focus timer's countdown and end alert, asked when you first start the timer; and a running recording), the microphone (only for audio recordings; Android asks you the first time you tap Record; while one runs, a microphone foreground service with a notification keeps it going), and exact alarms (so a task reminder or the end of a focus timer phase comes on time; set again after a restart; for the timer, Android may ask you to allow "Alarms & reminders"). Focus sounds are generated on the device or played from files on it; while a timer with a sound runs, a media-playback foreground service (no permission prompt) keeps the sound going with the screen off. Focus timer settings, the sound mix, downloaded sounds, your own sound files and session counts stay on the device and are not synced. Pictures,
PDFs, your own sound files and the notes folder are chosen through Android's pickers, so Openink asks for no storage permission.

## Removing your data

Uninstalling Openink deletes everything it stored on the device, unless you tick "Keep app data" in Android's uninstall dialog.
Then Android keeps it on the device for when you install Openink again. To delete it after all, install Openink again and
uninstall it without ticking the box.

## Contact

Questions: open an issue at https://github.com/Parth-Kinkar/openink/issues
