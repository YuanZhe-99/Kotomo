# User Guide

This guide walks through installing Kotomo, typing in Mixed and single-language modes, editing sentence segments, looking up Japanese pitch accents and conjugations, managing dictionaries and personal learning, using the encrypted clipboard and optional on-device AI tools, and backing up or syncing your configuration.

## 1. Installation and First-Time Setup

Download the signed APK matching your device architecture from [GitHub Releases](https://github.com/YuanZhe-99/Kotomo/releases):

| Device Type | APK File | Requirements |
|---|---|---|
| **Android Phones, Tablets & Foldables** (ARM64) | `Kotomo-v<version>-arm64-v8a.apk` | Android 8.0 (API 26) or newer |
| **Android Emulators & ChromeOS** (`x86_64`) | `Kotomo-v<version>-x86_64.apk` | Android 8.0 (API 26) or newer |

To enable and activate Kotomo:
1. Install and open **Kotomo** from your app launcher. The same keyboard icon appears beside **Kotomo** on the Settings home screen and in the navigation pane on wide screens.
2. On the home screen, tap **Enable Kotomo** and turn **Kotomo** on in Android's on-screen keyboard list.
3. Return to Kotomo, tap **Select Kotomo**, and select **Kotomo** in the system input-method picker.
4. Tap **Try keyboard** in the status strip. The sample conversation uses a local preview and the paper plane adds a bubble to that example. Expand **Test the active keyboard** to open a regular field or a password field with the system keyboard. Settings scrolls the focused field into view above the keyboard. Collapse the section to clear both test fields.
5. Open **Practice Japanese forms** in **Try keyboard** to try the word panel before enabling Kotomo. Pick a form of `来る`, compare patterns and meanings, then insert or undo in the example. Practice never writes to another app or your saved vocabulary.

In dictionary, clipboard, theme and backup dialogs, scroll the fields above the keyboard to reach the rest of the form. The confirmation and cancel buttons stay with the dialog.

- **Interface language**: On Android 13 and newer, open **Settings › Interface language** inside Kotomo to switch the UI between English, Simplified Chinese (`简体中文`), Traditional Chinese (`繁體中文`), and Japanese (`日本語`) independently of your system locale.
- **Before first unlock (Direct Boot)**: If your phone restarts and asks for your PIN or password before unlocking storage, Kotomo runs with built-in Chinese and English layouts and default settings only, without accessing personal files, clipboard history, or Japanese user storage until you unlock the device.

## 2. Input Modes and Mixed-Language Typing

Kotomo provides five switchable modes on the language key (or by long-pressing the space bar):

| Mode | Badge | Best For |
|---|---|---|
| **Mixed** (default) | `混` / `Mix` | Typing Chinese pinyin, English, and Japanese romaji continuously on one keyboard without switching modes |
| **Chinese** | `中` | Dedicated Chinese typing with double pinyin, 9-key T9, `v` quick input, `u` stroke lookup, and regional scripts |
| **Japanese** | `日` | Dedicated Japanese romaji or 12-key flick typing with bunsetsu resizing and cross-language lookup |
| **English** | `EN` | Direct English typing with touch-proximity correction, next-word prediction, and smart spacing |
| **PC** (optional) | `PC` | Sending full US desktop key combinations (`Ctrl`, `Alt`, `Meta`, `Esc`, `Fn`) to SSH and remote-desktop apps |

### How Mixed Mode Works

In **Mixed** mode, you do not need to toggle languages mid-thought:
- **Whole-sentence trilingual conversion**: Type `chidai ni kai ni ikou` (or unspaced `chidainikainiikou`) to get `池袋に買いに行こう`, or `mingtian meeting yuyue` to convert Chinese and English together.
- **Cross-language Japanese lookup**:
  - Type Chinese pinyin to get Japanese kanji words (`dongjing` → `東京`, `mianjie` → `面接`).
  - Type English words to get katakana loanwords or Japanese words of the same meaning (`coffee` → `コーヒー`, `zailiucard` → `在留カード`).
  - For words with a matching entry in both directions of the Chinese and Japanese dictionaries, pinyin can also suggest a different Japanese word. For example, `diannao` offers `电脑` and `コンピューター`.
  - In **Settings › Mixed mode** and **Settings › Japanese**, turn pinyin to kanji, pinyin to katakana, English to kanji and English to katakana on or off independently. A separate switch controls cross-language words inside longer sentences.
- **Conversion aggressiveness & language weights**: Under **Settings › Mixed mode**, choose **Conservative** (strongly favors the typed language), **Balanced** (default: keeps original-language candidates ahead of cross-language ones unless personal learning prefers another), or **Aggressive**, and fine-tune sliders for Chinese, English, Japanese, and Emoji.
- **Continuing in one language.** Equal language sliders give equal manual preference. If you choose 日本 from `nihon`, ambiguous letters that follow lean toward Japanese. Choosing the same text from `riben` favors Chinese. A single acronym has little influence. Spaces preserve the tendency, a comma weakens it and a sentence ending resets it. Clear spellings still let you switch languages mid-sentence. This temporary preference stays in the current field and never moves the sliders.
- **Language badges**: Mixed candidates display compact `中`, `EN`, `日`, or `中日` (shared Chinese/Japanese kanji surface) badges so you can tell identical characters apart at a glance.

### Space, Enter, and Long-Press Enter While Composing

Each composing mode lets you customize what **Space**, **Enter**, and **Long-press Enter** do while letters are underlined:

| Mode | Default Space | Default Enter | Default Long-Press Enter |
|---|---|---|---|
| **Mixed** | **Separate** (marks a word boundary without committing) | **First candidate** | **Raw letters** (`shown`) |
| **Chinese** | **Commit first candidate** | **Raw letters** (`shown`) | **First candidate** |
| **Japanese** | **Next candidate** (cycles conversions in place) | **Kana as shown** (`shown`) | **First candidate** |

While composing pinyin in Chinese or Mixed mode on the letter layout, the **Shift** key temporarily becomes the syllable separator **`'` (`分词`)** (for example `xi'an` → `西安`) unless Caps Lock is active.

### Per-App Mode Rules

Open **More** at the left of the idle toolbar. **Tools** lists the shortcuts that are hidden or do not fit above it, in your chosen order. **Layout** controls one-handed mode, split keys and Chinese script. On a wide keyboard, tools stay on the left while you change settings on the right. Tap the keyboard icon to return to typing.

Choose **This app** to set rules for the current app.
- **Fix this mode here**: Always open Kotomo in the selected mode whenever you focus this app.
- **Code in this app**: Treat ordinary text boxes in this app (such as code editors or terminals) as code fields with half-width ASCII punctuation and no smart-quote substitution.
- **Don't learn in this app**: Disable all personal learning, context tracking, and emoji history in this app (equivalent to per-app incognito mode).

## 3. Segment Editing, Japanese Dictionary, and Conjugations

### Editing Individual Segments and Partial Commits

Tap the expand arrow (`⌄`) at the right end of the candidate bar while composing:
- **All candidates view**: Browse up to hundreds of single-character or phrase candidates in a multi-column grid.
- **Segments view** (Mixed and Japanese modes):
  - **Mixed mode**: Tap any segment chip at the top to choose or lock a specific Chinese, English, Japanese, or raw-letter piece. Confirmed pieces stay locked while surrounding unlocked text re-converts in context. Tap **Commit up to here** to commit the leading segments and keep typing the rest, or **Restore input** to clear all locks.
  - In **Japanese mode**, tap **Shorter** or **Longer** to adjust an unconfirmed segment, then choose its kanji or kana. A boundary stops at the next confirmed segment. Typing or deleting later letters keeps the earlier choices whose readings still match. Press Enter to commit the sentence.

### Shared `中日` Kanji Script Switching

Long-press a candidate carrying the `中日` badge to check its Chinese and Japanese meanings. When a different character form is available, tap **`→ 日`** or **`→ 中`** in the candidate details to switch between Chinese characters and Japanese Shinjitai (`図書館` ↔ `图书馆`). Japanese fragments without a dictionary entry or conjugation keep the short details bar above the keys so you can continue typing.

### Japanese Dictionary, Pitch Accent, Forms, and Patterns

Use **Search settings** to find a page by name. In **Learning and definitions**, choose which languages you read definitions in, independently of the interface language. Long-press a Chinese, English or Japanese candidate to look up the word offline. Chinese entries can include pinyin, English entries can include pronunciation and forms, and Japanese entries can include kana and pitch. Available details depend on the dictionary. A spelling shared by Chinese and Japanese can have different readings and meanings.

Set the first definition language separately for each input language. You can show the other language too, or turn definitions off for that input language. **Auto** puts your native language first when available. The speaker uses an installed offline voice for the word's language.

Tap the star to save a whole word or the bookmark beside one meaning to save just that sense. In **Saved words**, search by spelling, reading or meaning and filter by language. Tap a word to look it up again, or tap its star or bookmark to remove it. The keyboard and Settings share the same local vocabulary book, including existing Japanese bookmarks.

Long-pressing a Japanese word or conjugable sentence in Japanese or Mixed mode opens the full-height Japanese inspection panel without shifting keyboard height:

- **Dictionary (`Dict`)**: Shows part of speech, transitivity, multi-reading selector pills (`いく` / `ゆく`), NHK-aligned mora pitch-accent contour diagrams (`⓪`, `①`, `②…`), numbered Chinese and English senses, offline **`ja-JP` audio playback** (speaker icon), a **Bookmark** star (saved locally to your vocabulary book), a **Base / Form** query toggle, and — when Writing Help is enabled — an **AI Explain** button.
- **Conjugation (`Forms`, Beta)**: Choose Plain, Polite, Honorific or Humble, then tap a labeled form to preview it. **Usage** shows how the form works and lists alternatives when available. On wide keyboards the word and usage sit beside the choices.
- **Grammar Patterns (`Patterns`, Beta)**: Filter by joining form and JLPT level. Each result shows the joined expression. Check its variants before inserting.

Switching tabs leaves the text in the editor untouched. **Insert** applies the preview, preserving the rest of a sentence such as `池袋に買いに参ります`. In segment editing it confirms the focused piece. For a whole composition, tap **Undo** in the candidate bar before the next key to return to the form you chose. This requires an unrestricted editor that can confirm the replacement and cursor position. Use the keyboard button to keep typing. Rotation and unfolding keep the open panel and pending selection when Android retains the editor or Kotomo can verify the same composition. A changed field or missing original text prevents restoration.

## 4. Chinese, Japanese, and English Typing Features

### Chinese Tools (`Settings › Chinese`)
- Choose **Simplified**, **Traditional**, **Traditional (Taiwan)** or **Traditional (Hong Kong)**. Taiwan vocabulary such as `滑鼠` and `資訊` and Hong Kong words such as `的士` appear earlier when the engine offers them. Use **More** to choose a script for one app.
- **Double pinyin & 9-key**: Choose full pinyin or **Microsoft**, **Sogou**, **Xiaohe**, or **Ziranma** double pinyin, or enable the **9-key** keypad layout.
- **Fuzzy pinyin & key correction**: Toggle 11 independent, non-chaining fuzzy-pinyin pairs (`z/zh`, `c/ch`, `s/sh`, `n/l`, `f/h`, `l/r`, `an/ang`, `en/eng`, `in/ing`, `ian/iang`, `uan/uang`) and QWERTY neighbouring-key correction (`nohao` → `你好`). Schema redeployment runs in a background `:deploy` process so typing never pauses.
- In Mixed mode, key correction can also suggest a word after a transposition or a missed or extra repeated letter. The suggestion leaves the first choice and confirmed segments alone. When the same text can commit either a prefix or the full sentence, the prefix shows the letters it consumes. Choose it to keep typing the remaining letters.
- **`v` quick input**: Type `v` at the start of a Chinese composition for dates (`vrq`), times (`vsj`), weekdays (`vxq`), Chinese numerals and formal currency (`v1234` → `一千二百三十四` / `壹仟贰佰叁拾肆`), arithmetic (`v1+2*3` → `7`), Unicode hex (`vu4e2d`), or your own `key=text` shortcuts.
- **`u` stroke lookup**: Type `u` followed by `h` (横 `一`), `s` (竖 `丨`), `p` (撇 `丿`), `n` (捺/点 `丶`), and `z` (折 `𠃍`) to look up unfamiliar characters by stroke order (`uhs` → `十`).

### Japanese Tools (`Settings › Japanese`)
- **Layouts**: Switch between QWERTY **Romaji** and traditional **12-key flick** (`あかさたな…` with the `゛゜小` voicing/small-kana cycle key).
- **Fuzzy readings**: Toggle 12 independent rules covering omitted/extra long vowels (`tokyo` → `東京`), geminate `っ` (`zashi` → `雑誌`), moraic `ん` (`konichiha` → `こんにちは`), voiced/semi-voiced consonants (`wadashi` → `私`), yoon (`kiyou` → `今日`), yotsugana (`じ/ぢ`, `ず/づ`), `ら/な/だ`, `ひ/し`, loanword variants, `l` as `r` (`lamen` → `ラーメン`), and `cu` for `つ`. Fuzzy proposals are validated against Mozc's dictionary so non-words never pollute candidates.

### English & Punctuation Tools (`Settings › English`, `Settings › Keys and gestures`)
- **Touch-coordinate correction & prediction**: Uses exact key tap coordinates to weigh neighbouring QWERTY keys (`helo` → `hello`) and suggests next words from bigram context while keeping your literal typed word in slot 1.
- **Smart punctuation & symbol pages**: Optional **Smart quotes** (`“”` / `‘’`) and **Auto-pair brackets** (`()`, `[]`, `「」`, …) outside code/URL/email fields. Two symbol pages expose all 32 printable ASCII symbols without duplicates; long-pressing full-width punctuation on the letter bar selects its half-width ASCII counterpart first (and vice versa on symbol pages).

## 5. Layouts, Gestures, Themes, and Multimodal Input

In **Layout and size**, **Keys and gestures**, **Themes** and **Emoji**, type in the preview while adjusting settings. The draft, cursor and example suggestions stay inside Settings and never teach the keyboard new words. Reset the example to try another layout. On short screens the preview scrolls with the controls. If the system keyboard leaves too little room for a pinned preview, the preview temporarily hides and keeps its draft. In **Themes**, compare the keyboard thumbnails and switch between Expressive and Material 3. Pressing an Expressive key changes its shape without moving its touch target. The expanded candidates, emoji controls and quick settings follow the active keyboard palette. Chinese nine-key and Japanese flick rows share fixed columns, including on wide screens.

- **Split, Foldable, One-Handed & Floating**:
  - Wide screens and unfolded foldables split the letter rows automatically into left and right thumb zones (`Auto`, `Always`, or `Never` in **Settings › Layout and size**); half-folded tabletop posture places keys cleanly below the hinge.
  - Toggle **One-handed** mode (left or right, with draggable width remembered per screen and orientation) from the **More** panel, or undock the keyboard with the **Floating** tool.
- **PC Remote-Control Layout**: Turn on **PC layout** in **Settings › Input modes** to unlock a US desktop keyboard with latching/locking `Ctrl`, `Alt`, `Win`/`⌘`, `Shift`, `Esc`, `Tab`, arrow cluster, and an `Fn` page (`F1`–`F12`, `Home`/`End`/`PgUp`/`PgDn`, and host-specific shortcuts for Windows, macOS, or Linux).
- **Gestures & Customization**: Slide across the **Space bar** to move the cursor, swipe left from **Backspace** to delete whole words, double-tap **Shift** within 400 ms for **Caps Lock**, double-tap **Space** for a period, customize `a`–`z` long-press symbols, and tune height, key gap, label size, key/candidate tap haptics, and toolbar button order.
- **Settings › Themes** lets you pick a palette, adjust individual colors, add a photo or use Material You on Android 12 and later. Turn on **Switch keyboard themes automatically**. Select **Light** or **Dark**, then pick a built-in theme, apply a saved theme or edit the preview. Repeat for the other appearance. Each side starts with your usual theme and keeps its own edits. Export shares the side you are editing. A themes backup includes both sides.
- The keyboard switches when Android changes appearance, including on a schedule. You can keep Settings in a different appearance. A theme assigned to an input mode takes priority. Choose **Current theme** for that mode to follow the automatic pair. Turning automatic switching off restores your usual theme and keeps both choices. You can also download **Noto Color Emoji** or import a `.ttf` emoji font for the emoji panel.
- **Hardware Keyboards, Handwriting & Voice**:
  - **External USB/Bluetooth keyboards**: Compose in Chinese, Japanese, or Mixed mode with only the candidate bar shown; press `1`–`9` to pick candidates, `Esc` to clear, and `Shift+Space` to cycle modes.
  - **Handwriting & Stylus**: Tap **Handwriting** on the toolbar (or write directly in any text field with an Android 14+ stylus after downloading the ~20 MB ML Kit ink model in **Settings › Keys and gestures**).
  - **Voice typing**: Tap **Voice** on the toolbar on Android 12+ devices with system on-device speech recognition installed; audio never leaves the device's local speech service.

## 6. Dictionaries and Personal Learning

### Managing Personal Learning (`Settings › Privacy`)
- Open **See what was learned** to search and filter (`All`, `Pinned`, `Lowered`, `Hidden`) every reading Mixed mode has learned. For any entry, choose **Keep first** (pins to top), **Rank lower**, **Never offer** (blocks), or **Delete**.
- Toggle **Encrypt what was learned** to seal `learned.kenc` with an Android Keystore key, export/import plain JSON snapshots, or tap **Clear learning data** to wipe librime user dictionaries, Mozc history, Mixed learned readings, and emoji recents at once.

### User, LLM-Generated, and Downloadable Dictionaries (`Settings › Dictionaries`)
- **Your dictionary**: Add Chinese words manually (high priority), import TSV, CSV, JSON, or Rime `.dict.yaml` files with a validation and conflict preview (sandboxed in a lower-priority tier so untrusted lists never override core vocabulary), roll back the last change in one tap, or enable **Password protection** (`PBKDF2-HMAC-SHA256`, 600,000 rounds + `AES-256-GCM`).
- **Make a dictionary with an AI model**: Tap **Copy prompt** on the Dictionaries page, paste it into any LLM with your topic or document, save the resulting JSON, and import it with **Made with an AI model** ticked (weights are automatically capped at 20).
- **Installed / Get dictionaries / Your dictionary**: Use the first tab to control installed packs, search the catalog on the second, and edit or import your words on the third. Packs cover Chinese domains, English and technical vocabulary, Japanese input and reference dictionaries. Conversion and indexing run on the device.
- Tap **Download all** on a family such as Wanxiang to install and enable its branches together. Tap the cover or name to choose individual branches, disable one without deleting it or install the remaining branches. Switching the family off and back on preserves your choices. Updates preserve disabled branches. JMdict Common and Full are alternative editions.
- **Installed dictionaries** show the space used by pack files and rollback copies. Sort input packs by language, size or enabled status. Japanese reference dictionaries stay in lookup order. **Get dictionaries** shows estimated downloads, including any shared archives needed for conversion.
- **Automatic updates** are selected by default. Allow the network notice to start checks for installed packs. Use **Update settings** for conditions and frequency, and **Details** for individual packs. JMdict Full replaces Common only after validation and installation. The complementary rime-ice base and extension can stay together.
- **Layered Japanese reference dictionaries**: Download verified **JMdict Common** or **JMdict Full** packs, or import local **Yomitan** `.zip`, JMdict JSON, or `.kdic` archives, and reorder their lookup priority above the bundled Japanese dictionary.

## 7. Clipboard, On-Device AI, Backup, and Troubleshooting

### Clipboard History and Verification Codes
- If a recent copy is missing, check that Kotomo is the selected keyboard and history is on in **Privacy**. Reopen **Clipboard** to check the current system clip. Android only keeps the latest copy. Private fields, excluded apps and sensitive clips stay out of history.
- Open the **Clipboard** tool on the toolbar (or **Settings › Privacy › See, search and edit the history**) to search, pin, edit, batch-delete, or save **Quick phrases** across text and image (`PNG`, `JPEG`, `WebP`, `GIF`) clips.
- Whenever you copy a message containing a one-time verification code (OTP), a single-row **Quick-paste strip** appears in the candidate bar for 60 seconds offering the extracted code pill first; starting to type suppresses the banner in that field without shifting keyboard height.
- In the keyboard clipboard, choose a category and tap an item to paste. Tap a verification message to paste the code alone, or hold it to paste the full message. Hold any card to pin, unpin or delete it.
- Tap the shield for retention and **Not in this app**, or open **Manage** there to search and edit history in Settings. A paused indicator explains why new items are not being saved. Turn on **Incognito** in **More** to suspend learning and clipboard recording in all apps.

### Optional Writing Help and Offline Translation (`Settings › Writing help`)
- Turn on **Writing help** (off by default) to enable three local tools outside sensitive and incognito fields:
  - **Writing help** opens the selected passage or a short field of up to 2,000 characters. Check the language beside the title, especially for a name written only in Han characters. Choose Simplified Chinese, Traditional Chinese, English or Japanese, then **Proofread**, **Rephrase**, **More formal**, **Friendlier**, **Longer** or **Shorter**. The results depend on the device's Gemini Nano model. Use the arrows to compare alternatives and check the exact text before replacing the original.
    - Keep the screen open during Chinese writing. If the model repeats a passage you asked it to rewrite or returns an edit that cannot be verified, Kotomo can try once more locally. You can stop at any time. If no edit passes the checks, select a shorter passage. Check names, dates and meaning before replacing.
  - **AI Explain** opens the Japanese dictionary entry with its reading, part of speech and any available context. Choose one of the four explanation languages. Read the meaning and usage alongside a Japanese example and its translation. Copy the explanation as plain text or return to the dictionary. If the model is unavailable the offline entries still work.
  - **Translate** works offline between Chinese, English and Japanese using ML Kit models of about 30 MB per language. Tap either language to change it, or tap the arrows to swap directions. Scroll the original and the preview separately, stacked on phones and side by side on wide keyboards. Tap the shield for details. Missing models require a tap on **Download**.
- Preview a writing suggestion or translation and tap **Replace** to apply it, or **Copy** to keep it on the clipboard. The candidate bar offers **Undo** after replacement. Word explanations can be copied or regenerated without changing the text you are typing.

### Backups, Sync, and Diagnostics (`Settings › Backup and sync`, `Settings › Diagnostics`)
- **Manual & automatic backups**: Export selected modules (**Settings**, **Themes**, **Your dictionary**, **Learned readings**, **Keyboard memory** — never the clipboard) to a `.kbak` archive with optional password encryption, schedule daily/weekly automatic folder backups, preview newer-data warnings before restoring, and use **Undo restore** if needed.
- **Folder & HTTPS WebDAV sync**: Sync chosen modules across devices through a local/cloud-synced folder or your own confirmed **HTTPS WebDAV** server. Concurrent changes surface side-by-side conflicts (**Keep this device's** vs. **Use the synced copy**) rather than overwriting data silently.
- **Diagnostics**: Open **Settings › Diagnostics** to inspect key-to-candidate latency percentiles (`p50` / `p95`), engine thread timings, memory usage, and native engine / dictionary self-check status (containing timings and counts only — never typed text).
