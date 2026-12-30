# Kotomo privacy policy

Kotomo is an input method (keyboard) for Chinese, English, and Japanese on Android. This policy
describes what the app stores locally, learns on your device, and transmits when you use optional
network features.

## In short

- Typing works offline, and what you type is never sent over the network. The app holds the
  internet permission, which the ML Kit library for on-device AI declares (Google's ML Kit may send
  its own diagnostic data, such as app name and version, identifiers and sizes, when writing help
  or translation runs; Kotomo adds no text to it); Kotomo itself uses the
  network for dictionary downloads and optional updates of installed dictionaries after you accept the notice (see
  "Downloaded dictionaries"), and ML Kit downloads translation and handwriting models from Google
  only when you tap Download in the translate or handwriting panel. Voice typing uses the microphone
  only while you have tapped it, through Android's on-device speech recognition.
- What you type stays on your device. Kotomo has no analytics, no advertising, no crash upload and
  no account.
- In password fields, in fields that ask not to be learned from, and in incognito mode, Kotomo
  learns nothing and keeps no history.

## What Kotomo keeps on the device

All of it lives in the app's private storage, which other apps cannot read; Android's cloud backup
and device-to-device transfer are turned off for it.

| Data | Why | Where it is not kept |
|---|---|---|
| Your settings | So the keyboard behaves as you chose | — |
| Chinese learning data (librime's user dictionary: words and how often you chose them) | Better candidates over time | Sensitive fields, incognito mode |
| Mixed mode's learned readings: the letters you typed and the candidate you chose for them, how often and when; listed on Settings → Privacy → See what was learned, where you can search and filter all entries and rank each lower, hide it, keep it first or delete it; emptied synchronously by Clear learning data (which also scrubs learned readings from the internal restore-undo copy); fades by half every 30 days without use; kept in a file in the app's private storage, encrypted with a key kept in Android's keystore if you turn on Settings → Privacy → Encrypt what was learned (off by default); you can export it to a file you choose, which is not encrypted, and import such a file (neither exports nor backups include surrounding text or in-field pairings) | The reading you chose comes first next time | Password fields, fields that ask not to be learned from, incognito mode and apps where "Don't learn in this app" is on (nothing is recorded there, and what was learned is not used there) |
| In memory for the current field, Kotomo keeps up to 32 UTF-16 units before the composition, repeated word pairs and three temporary scores for the languages of confirmed choices. It starts with text supplied by the editor and updates the scores as you type. | Distinguishing homophones, adjusting Mixed language preferences and suggesting next words | Never written to disk, exported, backed up or logged. Cleared on field switch, cursor jump, sensitive fields, incognito mode and apps where learning is turned off. |
| The pending input, selected candidate and panel choices can stay in memory for up to two seconds while an editor reconnects. After inserting a Japanese form, the previous composition and replacement are held for Undo until the next key or the end of the field. | Continuing after a display change or taking back an insertion in the same field | No disk storage, logging or network transfer. Recovery across connections and Undo are unavailable in sensitive fields, incognito mode and apps with learning disabled. The practice screen uses a built-in example and separate temporary bookmarks. |
| Clipboard history stores copied text and images while Kotomo is the selected keyboard. Opening or returning to history also checks the current system clip when recording is enabled. Android Keystore protects the history and image files separately. Unpinned items expire after your chosen retention period (7 days by default, up to 200 items and 30 unpinned images). In Settings → Privacy you can disable recording, clear history, search, edit and delete entries. Disabling recording keeps saved items until expiry or deletion. Use “Not in this app” in the keyboard panel to exclude an app. Kotomo cannot identify the source of a copy. An unmarked sensitive clip can be saved when you use an ordinary field. | Pasting text or images into supported fields and offering a newly copied item for 60 seconds | Password fields, fields that request no personalized learning, incognito mode, clips marked sensitive and excluded input apps |
| The time of the last clip refused in a sensitive field or incognito mode (a number only, never the text), so it is not recorded later in another field | Keeping a refusal across a restart of the keyboard | — |
| Your dictionary: the words you add, import or make with an AI model (word, reading, priority, where it came from), the previous version of that list so a change can be undone, the switches of the dictionary page, and librime's tables made from them. Imported files are read only when you pick them and are not kept; exported files go where you save them. With password protection on (off by default), the list, its previous version and exports are encrypted with a key derived from your password, which Kotomo never stores and cannot recover; the tables the keyboard types from stay readable in the app's private storage until you tap Lock now | Your own words among the candidates | — (the words are yours; sensitive fields still learn nothing new) |
| Words and individual meanings you save from Chinese, English and Japanese dictionary panels, including language, headword, reading, part of speech, definition and save time. A saved meaning may include its dictionary source, example sentence and translation (`files/keyboard/vocab.json`). | Looking up and reviewing saved words on this device | Lookups stay offline. Bookmarks are never sent over the network. Pronunciation uses an installed offline voice. |
| Recently used emoji (up to 32) and how often each was sent (up to 200 counts) | The Frequently used and Recents groups of the emoji panel | Sensitive fields, incognito mode |
| Per app: the last input mode used there, the mode you fixed for it, the Chinese script you chose there, and whether you turned off learning there or made its fields type code (the app's package name and those choices only) | The keyboard comes back in that mode and script | Sensitive fields, incognito mode |
| Optional writing help and word explanations use Gemini Nano on this device. English and Japanese writing use the proofreading and rewriting tools. Chinese writing and Japanese word explanations use the Prompt API. AICore downloads models from Google when you tap Download. | The selected text or short field, or a Japanese word with its reading, part of speech and optional sentence. Requests and suggestions stay in memory during the session. A confirmed edit keeps the original briefly for Undo. | Off by default and unavailable in sensitive or incognito fields. Kotomo does not log or save prompts. Copy sends text to the system clipboard. A confirmed suggestion also goes there if the eligible destination changed. Clipboard history rules apply. |
| Translation (off with writing help, which is off by default): the text you translate, held only while the keyboard's translate panel is open; translated on the device by ML Kit. Its language models (about 30 MB per language) are downloaded from Google only when you tap Download under a notice that says so, and can be deleted on Settings → Writing help | Translation you ask for | Never stored or logged; never in sensitive fields or incognito mode |
| Handwriting (the Handwriting tool): the strokes you write, held only while the keyboard's handwriting panel is open, and up to 20 characters before the cursor as context (never read in fields that ask for no learning, incognito mode, or apps where learning is turned off); recognized on the device by ML Kit. Its models (about 20 MB per language) are downloaded from Google only when you tap Download under a notice that says so, and can be deleted on Settings → Keys and gestures | Typing by writing | Never stored or logged; not offered in password, e-mail and web-address fields |
| Voice typing (the Voice tool): Kotomo asks for the microphone the first time you open it; after you tap the microphone, Android's on-device speech recognition (the system's own service, not Kotomo) listens until you stop or it hears the end, and Kotomo receives only the words. A missing language model is downloaded by the system's speech service only when you tap Download under a notice that says so. Kotomo never uses a recognizer that sends audio over the network | Typing by speaking | Never stored or logged; not offered in password and other sensitive fields, e-mail and web-address fields or incognito mode |
| Emoji style (Settings → Themes): which style the keyboard's emoji panel uses, the Noto Color Emoji font if you downloaded it (from raw.githubusercontent.com, only after a notice that names it; the request carries nothing of yours), and a font you imported | Drawing emoji your way in the keyboard | — (no personal data) |
| Backups (Settings → Backup and sync): only when you make one, a file where you save it with the parts you tick (settings, themes, your dictionary, learned readings, keyboard memory; never the clipboard), encrypted if you set a password; automatic backups, if you turn them on, go to a folder you choose, are not encrypted and keep the newest five by default. Before a restore Kotomo keeps a copy of the current data in its private storage (`before-restore.kbak`, sealed with AES-256-GCM using a key in Android's keystore) so you can undo it; clearing learning data removes learned readings from that copy too while keeping any other modules undoable | Moving to another device, undoing mistakes | — (you choose where the file goes) |
| Sync (off by default; Settings → Backup and sync): the parts you tick (settings, themes and your dictionary by default; learned readings and keyboard memory only if you tick them; never the clipboard) go, when you sync, to a folder you chose or to your own WebDAV server over HTTPS, after a notice that names its host. The WebDAV password is kept encrypted on the device and never synced or backed up | Keeping your devices alike | Never what you type, never the clipboard |
| Downloaded dictionaries: the words of each dictionary you downloaded, its previous version, where it came from and its license, and whether you accepted the download notice. The downloaded files are converted and then deleted | The downloaded words among the candidates | — (the files hold none of your data) |
| Downloaded & imported Japanese reference dictionaries: compiled read-only `.kdic` dictionary files (`JMdict Common` / `JMdict Full` from `scriptin/jmdict-simplified` or local Yomitan `.zip`/`.kdic` files you pick), enabled switches and priority order | Richer Japanese dictionary lookups without sending typed words | — (reference dictionaries hold no user text) |
| Diagnostics: timings of key presses and drawing, memory use, the state of the dictionaries | The Diagnostics page, to find problems | Never what you type |

Japanese conversion (Mozc) and English suggestions do not learn from what you type.

## What Kotomo never does

- It never sends what you type, your candidates, your composition or your clipboard anywhere.
- It never writes what you type to a log.
- It never shows ads or collects analytics.

## Sensitive fields

Password fields and fields that set `IME_FLAG_NO_PERSONALIZED_LEARNING` are sensitive: nothing
typed in them is learned, no clipboard history is recorded, no emoji recents or per-app settings are
kept, and writing help is not offered. Password fields also get direct typing (every key types its
letter, with no composition or candidates); a field that only asks for no learning still converts
Chinese and Japanese. E-mail and URL fields get direct typing too. Incognito mode (in the settings
and the keyboard's quick settings) turns off learning and history everywhere; "Don't learn in this app"
in the keyboard's More panel does the same for one app. Suggestions from your autofill service
(a password manager, for example) are drawn by Android in Kotomo's bar; Kotomo never sees their text,
and a tap fills the field without passing through the keyboard (Settings → Layout and size → Toolbar
turns them off).

## Deleting your data

Settings → Privacy → Clear learning data deletes the learned words, the emoji history and the
modes and scripts remembered per app (the modes you fixed for apps, your settings and the
clipboard history stay; the clipboard has its own Clear). Uninstalling Kotomo, or clearing its storage in Android's app settings, removes everything listed
above.

## Downloaded dictionaries

Settings → Dictionaries lists the publishers and licenses. Before the first check or download,
Kotomo asks you to approve the network notice. Automatic updates are initially selected and run
only after approval. This also applies to existing installations upgrading from a manual-only notice.
You can keep manual downloads and turn off automatic checks globally or for individual packs.
Only installed online packs are checked. Kotomo stores the update preferences, check time and public
file versions locally. Android schedules background checks on an unmetered connection by default.
Public files and release metadata come from `api.github.com`, `github.com`,
`release-assets.githubusercontent.com`, `raw.githubusercontent.com`, `kaikki.org`,
`sudachi.s3.ap-northeast-1.amazonaws.com` and `nlftp.mlit.go.jp`.

- A download is an ordinary HTTPS request for a public file. It carries no identifier, no account,
  nothing you typed, none of your words and nothing from your clipboard; like any connection, it
  shows your IP address and the requested public file to its host.
- Files from GitHub releases are checked against the checksum GitHub publishes for them; files
  whose source publishes no checksum are protected by the secure connection only, and the page says
  so. Only HTTPS is used.
- The files are converted on the device and deleted; the words stay until you remove the
  dictionary. Downloads run in the background and can be cancelled; a failed or cancelled download
  changes nothing.

## Sync

Kotomo connects to a sync server only if you set up WebDAV sync, only to the host you confirmed,
and only over HTTPS, when you tap Sync now or once a day if you turned that on. It sends the synced
parts' files and a small lock file naming a random id of this device, with your user name and
password for that server; it never sends what you type or the clipboard. Folder sync writes into a
folder you chose; whatever app syncs that folder handles it from there.

## Contact

Kotomo is open source under GPL-3.0. Questions and reports go to the project's public issue
tracker.
