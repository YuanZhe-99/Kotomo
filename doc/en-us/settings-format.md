# Settings format

The settings the person changes in the settings app live in one Preferences DataStore file,
`files/datastore/settings.preferences_pb` in the app's credential-protected storage. The settings
app and the keyboard run in the same process and share one `SettingsStore`
(`app/src/main/java/com/yuanzhe/kotomo/settings/SettingsStore.kt`).

## Reading and writing

- `SettingsStore.flow` is a `StateFlow<Settings>` that emits whenever the file changes; it starts
  with the defaults and holds the file's values a few milliseconds after `SettingsStore.get`.
- `SettingsStore.loaded` is the same flow but null until the file's first read; the keyboard's
  fuzzy-pinyin deploy waits for it, so the defaults never trigger a deploy.
- `SettingsStore.current` returns the latest value without I/O, so the keyboard may read it on the
  main thread and on the key path.
- `SettingsStore.set` (fire and forget, kept in call order) and `SettingsStore.update` (suspends
  until durable) apply a `copy` of `Settings` and write only the keys whose value changed.
- A corrupt file is replaced by an empty one, which reads as the defaults.
- The interface language (Settings → Interface language, Android 13 and later) is not in this
  file: it is Android's per-app language (`LocaleManager`, the languages listed in
  `res/xml/locales_config.xml`), which Android keeps and which the system's own app-language
  setting changes too; Kotomo's backups do not carry it. The keyboard reads it each time it opens.

## Versioning and compatibility

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | Format version that last wrote the file; this build writes `1` and never lowers a newer value |
| `updated_utc_ms` | long | Time of the last change, UTC milliseconds since the epoch |

- A missing file, or a missing key, reads as the default; the file is created on the first change.
  Moving from "no file" to version 1 therefore needs no migration step.
- Keys this version does not know are never removed.
- A value this version does not understand (an unknown enum name, a number out of range) reads as
  the default and stays in the file until the person changes that setting, so a newer version's
  value survives a run of an older version.
- Enum values are stored as the lowercase constant name (`balanced`, `left`); renaming a constant
  is a format change.

## Keys

Mixed mode reads its keys on every key typed (the mixed-input coordinator gets them as options,
`engine-contract.md`). Japanese mode reads `japanese.cross.*` the same way: it asks the
coordinator for Japanese candidates only and adds the cross-language ones to Mozc's own, and with
`pinyin_to_kanji`, `english_to_kanji` and `english_to_katakana` all off, and no
`japanese.fuzzy.*` rule on, it does not ask at all.
`readings` shows a cross-language Japanese candidate's reading next to it in the candidate bar.
Neither mode reads `pinyin_to_katakana` yet (no data maps pinyin to katakana words).
In 0.2.2 the Japanese settings page saves `japanese.cross.emoji`, but the keyboard checks
`mixed.cross.emoji` in every mode. The Japanese panel lists words without the emoji inserted in
the bar, yet a whole-candidate tap or long press uses the same position in the bar.
The table lists every key.

| Key | Type | Default | Setting |
|---|---|---|---|
| `default_mode` | string | `mixed` | Mode the keyboard starts in: `mixed`, `chinese`, `japanese`, `english`; a hidden mode falls back to the first one shown |
| `modes.url_english` | boolean | `false` | Web-address fields (`TYPE_TEXT_VARIATION_URI`) type directly in English; off, they convert like other fields and start in the mode last used in the app, keeping the web-address bottom row, since a browser's address bar also searches. E-mail, password and code fields are not affected |
| `modes.order` | string | `mixed,chinese,japanese,english,pc` | The language choice's order, mode names joined by commas; a missing mode joins at the end, names this version does not know are kept after the known ones |
| `modes.hidden` | string | empty | Modes the language choice does not offer, joined by commas; with all of them hidden, all are offered |
| `mixed.level` | string | `balanced` | Mixed-mode level: `conservative` doubles the cost of a cross-language word, `aggressive` halves it and lets a cross-language candidate come first; `balanced` keeps the original language first |
| `mixed.weight_chinese`, `mixed.weight_english`, `mixed.weight_japanese`, `mixed.weight_emoji` | int 0–100 | 70, 60, 60, 30 | Mixed-mode candidate weight per language. A language's candidates move up or down by how far its weight is from its default (nothing moves at the defaults); the emoji weight places the emoji, in every mode (PLAN §10.6): after the two best candidates at 100, one place later for every 20 points below. `mixed.emoji_eager` may bring a whole word's best emoji forward |
| `mixed.space` | string | `separate` | Space while composing in Mixed mode (ADR-010): `separate` marks a boundary inside the composition and commits nothing, `commit_first` commits the first candidate, `next` shows the first candidate in the field and, pressed again, the next one (Enter then commits the one shown) |
| `mixed.enter` | string | `first` | Enter while composing in Mixed mode: `first` commits the first candidate, `shown` the letters as the field shows them |
| `mixed.enter_long_press` | string | `shown` | Long-press Enter while composing in Mixed mode: `shown` commits the letters as typed, `first` the first candidate, `off` behaves like a short press |
| `japanese.space` | string | `next` | Space while composing in Japanese mode: `next` or `commit_first`, as for `mixed.space`; any other value reads as the default |
| `japanese.enter` | string | `shown` | Enter while composing in Japanese mode: `shown` commits the kana as typed (the conversion once a segment was chosen), `first` the first candidate |
| `japanese.enter_long_press` | string | `first` | Long-press Enter while composing in Japanese mode: `first` commits the first candidate, `shown` the kana as typed, `off` behaves like a short press |
| `chinese.space` | string | `commit_first` | Space while composing in Chinese mode: `commit_first` or `next`; any other value reads as the default |
| `chinese.enter` | string | `shown` | Enter while composing in Chinese mode: `shown` commits the letters as typed, `first` the first candidate |
| `chinese.enter_long_press` | string | `first` | Long-press Enter while composing in Chinese mode: `first` commits the first candidate, `shown` the letters as typed, `off` behaves like a short press |
| `mixed.emoji_eager` | boolean | `true` | Shows a word's emoji early, in every mode (feedback C2): when the letters typed are a whole emoji word (`cat`, `pingguo`), not the start of one, its best emoji comes after the three best candidates at the latest, whatever the emoji weight; the word's other emoji stay where the weight puts them. Off: every emoji is placed by `mixed.weight_emoji` alone. Either way a word's emoji are listed best first |
| `mixed.language_tags` | boolean | `true` | Shows a small target-language badge (`中` / `EN` / `日`) next to each candidate in Mixed mode (bar and expanded panels) |
| `mixed.abbreviation` | boolean | `true` | Abbreviated pinyin in Mixed mode: a syllable may be typed by its initial alone (`tq` → 天气, `woxhni` → 我喜欢你). Off: only whole syllables are read as pinyin, apart from the one still being typed. Chinese mode always reads abbreviations |
| `mixed.cross.*`, `japanese.cross.*` | boolean | `true` | Cross-language switches of Mixed and Japanese mode: `pinyin_to_kanji` (a Japanese kanji word typed by its Chinese reading), `pinyin_to_katakana`, `english_to_kanji` (an English word as the Japanese word that means it), `english_to_katakana` (as its loanword), `whole_sentence` (off: a cross-language word is offered only when it is the whole composition), `readings`, `emoji` |
| `chinese.script` | string | `simplified` | Chinese output: `simplified` (Mainland), `traditional` (OpenCC standard), `taiwan`, `hong_kong` (with regional phrases); the quick panel also remembers a choice per app in the keyboard's memory (below) |
| `chinese.fuzzy.<rule>` | boolean | `false` | One switch per fuzzy-pinyin rule (PLAN §9.6): `z_zh`, `c_ch`, `s_sh`, `n_l`, `f_h`, `l_r`, `an_ang`, `en_eng`, `in_ing`, `ian_iang`, `uan_uang`; a key is written once its switch has been changed. The keyboard turns the rules that are on into librime's `kotomo_fuzzy.yaml` and deploys it ([upstream.md](upstream.md)) |
| `english.suggestions` | boolean | `true` | English corrections and predictions in the candidate bar |
| `english.auto_capitalize` | boolean | `true` | Capital letter at the start of a sentence |
| `layout.split` | string | `auto` | Split keyboard: `auto` (by window width), `always`, `never` |
| `layout.thumb_zone_dp` | int 200–340 | 268 | Width of one split half in dp |
| `layout.tabletop_lower_half` | boolean | `true` | Move the keyboard below the hinge when half-folded |
| `layout.one_handed` | string | `off` | One-handed mode as builds before 2026-11-11 kept it, for every screen: `off`, `left`, `right`. Now read only for a screen and orientation that has no `one_handed` entry in the keyboard memory (below), never written |
| `layout.height_percent` | int 80–120 | 100 | Keyboard height in percent of the designed height |
| `keys.long_press_symbols` | boolean | `true` | Long-press a key for its symbol |
| `keys.shift_separator` | boolean | `true` | While Chinese or Mixed mode composes pinyin, the Shift key types the syllable separator `'` (labeled 分词) and is Shift again once the composition ends; the 9-key page keeps its own separator key |
| `keys.backspace_restores_commit` | boolean | `false` | Backspace right after a Mixed-mode commit brings the composition back, with the pieces chosen in it (PLAN §5.6); off, it deletes one character as anywhere else. Chinese, English and Japanese mode always delete. Not the undo of an automatic replacement, which this switch does not touch |
| `keys.corner_hints` | boolean | `true` | Show the long-press symbol in the key's corner |
| `keys.haptics` | boolean | `true` | Vibrate on key press |
| `keys.candidate_haptics` | boolean | `true` | Vibrate briefly when tapping a candidate in the bar or expanded candidate/segment/forms panels |
| `keys.sound` | boolean | `false` | The system's key click on key press |
| `gestures.space_cursor`, `gestures.delete_swipe`, `gestures.double_space_period`, `gestures.space_language`, `gestures.smart_space` | boolean | `true` | One switch per gesture: slide on the space bar to move the cursor, slide left from delete to delete words, two quick spaces type a full stop, long-press space for the language choice, smart space around punctuation after a suggested English word |
| `punctuation.smart_quotes`, `punctuation.auto_pair` | boolean | `false` | Smart punctuation (PLAN §10.8): the `"` and `'` keys type curly quotes and apostrophes from the character before the cursor; an opening bracket or quote types its closing one too, typing that closing mark steps over it and backspace right away deletes the empty pair. Neither applies in code, URL, e-mail or direct-input fields |
| `privacy.incognito` | boolean | `false` | Incognito mode: no learning, history or clipboard recording |
| `privacy.learned_encrypted` | boolean | `false` | Keeps Mixed mode's learned readings in an encrypted file (below, ADR-013) |
| `clipboard.history` | boolean | `true` | Keep copied text in the clipboard history ([clipboard.md](clipboard.md)) |
| `clipboard.retention_days` | int 1–90 | 7 | Days unpinned clipboard items are kept (the Privacy page offers 1, 7 and 30) |
| `clipboard.quick_paste` | boolean | `true` | Offer what was just copied, and codes in it, above the keys |
| `clipboard.excluded_apps` | string | empty | Package names, joined by commas, of the apps in whose fields nothing is recorded or offered ([clipboard.md](clipboard.md)); entries that are not package names are dropped when read |
| `theme.choice` | string: `system`, `light`, `dark`, `dynamic` | `system` | The keyboard's colors; `dynamic` is Material You (Android 12 and later). Read only until the theme file exists (below), never written after that |
| `theme.key_radius_dp` | int, 0–24 | `12` | Key corner radius in dp; read only until the theme file exists |
| `ai.enabled` | boolean | `false` | Let the AI button use writing help ([ai.md](ai.md)) |
| `pc.enabled` | boolean | `false` | Offer the PC layout (PLAN §10.11) in the language choice; it is the PC row's show/hide switch on the Input modes page, so the layout stays hidden until turned on. `modes.order` and `modes.hidden` list `pc` like the other modes |
| `pc.host` | string: `windows`, `macos`, `linux` | `windows` | The computer the PC layout types to: the modifiers' names and order, the Fn page's shortcuts and the security combination (Ctrl+Alt+Del, ⌥⌘Esc on macOS); the key codes sent are the same |
| `pc.wide` | string: `full`, `split` | `full` | The PC layout on a wide screen: the function strip and the whole PC keyboard, or the phone pages as two halves at the sides |
| `toolbar.order` | string | `clipboard,ai,translate,settings,edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice` | The toolbar's tools after More (PLAN §10.10), tool names joined by commas; More is always first and never listed. A missing tool joins at the end, names this version does not know are kept after the known ones |
| `toolbar.inline_autofill` | boolean | `true` | Show an autofill service's inline suggestions over the idle toolbar (Android 11 and later, PLAN §10.10); off: Kotomo asks for none |
| `keys.gap_dp` | int 2–12 | `6` | The gap between keys, in dp (PLAN §10.9) |
| `keys.text_percent` | int 80–140 | `100` | Key label size, in percent of the design's |
| `keys.long_press_custom` | string | empty | The person's long-press symbols: lines `letter=symbols` (a–z); lines that are not one are dropped when read |
| `layout.number_row` | boolean | `false` | A row of digits above the letters |
| `layout.space_percent` | int 60–140 | `100` | The space bar's width, in percent of the design's |
| `layout.mirrored` | boolean | `false` | The function keys on the other side: the bottom row and the ⇧ … ⌫ row mirrored |
| `layout.floating` | boolean | `false` | The keyboard floats over the app and can be dragged; never split |
| `chinese.idioms` | boolean | `true` | After a Chinese commit that starts an idiom, offer the rest (PLAN §10.8); the idioms come from the downloaded Idioms dictionary (`zh-thuocl-idioms`), so nothing is offered without it |
| `chinese.quick_input` | boolean | `true` | `v` at the start of a Chinese composition opens the quick input: numbers, capital money, dates, times, Unicode, sums, the person's replacements (PLAN §10.4) |
| `chinese.quick_custom` | string | empty | The person's quick-input replacements, `abbreviation=text` per line (lowercase letters and digits, at most 16); other lines are dropped |
| `chinese.stroke_lookup` | boolean | `true` | `u` at the start of a Chinese composition looks characters up by strokes (luna_pinyin's stroke reverse lookup) |
| `chinese.key_correction` | boolean | `true` | Neighbouring-key correction in Chinese mode: a key hit next to the one meant still finds the word (`nohao` → 你好). Corrected readings are listed after the exact ones. On is the state of the prebuilt data, so nothing deploys for it; turning it off writes librime's `kotomo_fuzzy.yaml` and deploys, as a fuzzy rule does (ADR-016). It applies to full pinyin on the letter layout, not to the 9-key layout or a double pinyin scheme. Mixed mode corrects by touch position instead and does not read this key |
| `chinese.double_pinyin` | string | `none` | The double-pinyin scheme: `none` (full pinyin), `microsoft`, `sogou`, `xiaohe`, `ziranma` (PLAN §10.4); an unknown value reads as full pinyin |
| `emoji.favorites` | string | empty | The emoji panel's favorites, one per line in the order added (PLAN §10.6); at most 64, the oldest dropped first; switched from an emoji's long-press card |
| `emoji.combos` | string | empty | The person's own emoji combinations, one per line; the panel shows them after Kotomo's under Combinations |
| `emoji.mappings` | string | empty | The person's emoji for words, `word=emoji` per line (the word in lowercase letters as typed, at most 24); they come first among the emoji suggestions for exactly those letters |
| `japanese.flick` | boolean | `false` | Japanese mode uses the 12-key flick layout |
| `japanese.fuzzy.<rule>` | boolean | `false` | One Japanese fuzzy rule (feedback B4), read by Japanese mode and by Mixed mode: `long_vowel` (a long vowel left out or typed too much, `tokyo` → 東京), `sokuon` (the small っ, `zashi` → 雑誌), `moraic_n` (ん before a vowel, や行 or な行, `konichiha` → こんにちは), `voiced` (か/が, さ/ざ, た/だ, は/ば, `wadashi` → 私), `semi_voiced` (は/ぱ, ば/ぱ), `yoon` (a small or a full ゃ ゅ ょ, `kiyou` → 今日), `yotsugana` (じ/ぢ, ず/づ), `ra_na_da` (ら行 for な行 or だ で ど), `hi_shi` (ひ/し), `loanword` (ヴァ/バ, ティ/チ, ファ/ハ), `l_as_r` (romaji l for r), `cu` (romaji `cu` for つ; in Mixed mode `cu` is read as pinyin as well). Each rule is its own switch and none turns another on; a rule that was never switched on is not written. A rule only adds readings that are words of the Japanese dictionary, and what was typed is still offered |
| `chinese.nine_key` | boolean | `false` | Chinese mode uses the 9-key layout: keys 2–9 stand for their letters and librime's 9-key schema reads the digits as pinyin (PLAN §10.9); the fuzzy-pinyin rules and a double-pinyin scheme apply to it as to the letter layout (with double pinyin on, the digits spell the scheme's two keys); the person's and the downloaded dictionaries, whose codes are letters, are not reached |
| `toolbar.hidden` | string | `edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice` | Tools kept off the bar, joined by commas; they wait under More with the tools the bar has no room for. Written together with `toolbar.order`; a tool missing from a stored `toolbar.order` (one a later version adds) takes its default place |

## Theme file

The keyboard theme lives in its own JSON file, `files/themes/current.json` (PLAN §8.6), written
through a temporary file and an atomic replace on every theme change. Until it exists (an install
from before it), the theme is read from the `theme.*` keys above; the first change writes the file
and leaves those keys untouched, so an older build still reads its last value.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 2 (version 2 added the members from `name` on; version 1 files read unchanged) and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `base` | string: `system`, `light`, `dark`, `dynamic` | The colors the theme follows |
| `key_radius_dp` | int, 0–24 | Key corner radius in dp |
| `name` | string, at most 40 characters | The theme's name (a built-in theme's, or the one it was saved under); left out when empty |
| `colors` | object | The person's own colors over the base (PLAN §11.4), each `#RRGGBB` or `#AARRGGBB`: `background`, `key`, `key_function`, `key_pressed`, `text`, `text_secondary`, `accent`, `on_accent`, `candidate` (the highlighted candidate), `candidate_text`; a color left out follows the base |
| `background_image` | string | The background picture's file name in `files/themes/images/` (a plain `.png` name, never a path) |
| `background_opacity` | int, 0–100 | The picture's opacity in percent; default 60 |
| `press_highlight` | boolean | Whether pressed keys change color; default `true` |

Unknown members (a newer format) are kept when the file is rewritten; unknown or out-of-range
values read as the defaults, and a color that is not a valid hex color or a picture name that is not
a plain file name is left out. A file that is not a JSON object is moved aside to
`current.json.unreadable` and the defaults apply.

### Theme library

The saved themes and the theme each input mode uses live in `files/themes/library.json`
(`settings/ThemeLibrary.kt`), written the same way; the pictures in `files/themes/images/`, which
lose their file once no theme uses them.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 1 and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `themes` | array | The saved themes (at most 100), each a theme object as above with an `id` (`saved.<uuid>`); an entry without a valid id is left out |
| `modes` | object | By mode (`mixed`, `chinese`, `japanese`, `english`): the id of the saved or built-in (`builtin.<name>`) theme that mode uses; a mode left out, or whose theme is gone, uses the current theme |

A shared theme file (Export) is one theme object with the picture inside as `background_image_png`
(base64 PNG) and no file name. Import reads at most 12 MB, checks every value as above, decodes and
re-encodes the picture as PNG (at most 2048 pixels on its long side), and shows a preview before the
theme is used.

## Emoji style file

The emoji style (PLAN §11.5) lives in `files/emoji/style.json` (`ime/EmojiStyles.kt`), with the
fonts beside it: `noto-color-emoji.ttf` (downloaded, checked against the pinned size and SHA-256)
and `custom.ttf` (imported: at most 40 MB, a TrueType or OpenType file that Android loads).

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 1 and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `style` | string: `system`, `noto`, `custom` | How the keyboard's emoji panel draws emoji; a style whose font is missing draws the system's |
| `custom_name` | string, at most 60 characters | The imported font's name, as shown |

## Keyboard memory file

What the keyboard remembers by itself, rather than what the person sets, lives in
`files/keyboard/memory.json` (`ime/KeyboardMemory.kt`): the mode last used, per app the mode last
used there, the mode fixed for it ("Fix this mode here" in the quick panel, PLAN §2.3) and the
Chinese script chosen there, the person's own settings for it (no learning, code; the More panel,
PLAN §10.10), the emoji history (recent and how often each was sent), and
one-handed mode per screen and orientation. It is written whole through a temporary file
and an atomic replace on a background thread after each change; the keyboard reads it once when
it starts and keeps it in memory.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 1 and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `last_mode` | string | The mode last chosen anywhere (`mixed`, `chinese`, `japanese`, `english`) |
| `apps` | object | Per package name: `mode` (last used there), `pinned_mode` (fixed for it), `script` (a `chinese.script` value), `incognito` (`true`: nothing is learned or recorded there, "Don't learn in this app") and `code` (`true`: its ordinary text fields behave as code fields, "Code in this app"; PLAN §10.10); each may be missing, the last two are written only when `true` |
| `emoji.recent` | array of strings | Emoji sent from the panel or its search, newest first, at most 32 |
| `one_handed` | object | Per screen and orientation (`sw<smallest width in dp>-portrait` or `-landscape`, PLAN §8.10): `side` (`off`, `left`, `right`) and `width_percent` (66–92, default 82) |
| `emoji.uses` | object | How often each emoji was sent (emoji → count ≥ 1), at most 200, the least used dropped first; those sent twice or more are "Frequently used" |

- Only package names are stored, never anything typed. Nothing is recorded per app, and no emoji
  history, in sensitive and direct fields or in incognito mode (PLAN §14); the global `last_mode`
  is the only value written there.
- Unknown members, and values this version cannot read (a newer mode), are kept when the file is
  rewritten; they read as absent. A file that is not a JSON object is moved aside to
  `memory.json.unreadable` and the keyboard starts with nothing remembered.
- Builds before format 1 kept the same values in SharedPreferences (`shared_prefs/ime.xml`:
  `mode`, `mode.<app>`, `script.<app>`; `shared_prefs/emoji_recents.xml`: `items`). While
  `memory.json` does not exist they are read from there; the first change writes the file, and the
  old files are left as they are, so an older build installed over this one still reads them.
- The manifest excludes every file from Android backup and device transfer (`data_extraction_rules.xml`).

The dictionaries keep their own versioned files (`files/dictionaries/user.json`, `state.json`), described in [dictionaries.md](dictionaries.md).

## Vocabulary bookmarks file

Saved Japanese words bookmarked inside the built-in dictionary panel live in
`files/keyboard/vocab.json` (`ime/VocabStore.kt`), written atomically on a single background thread
and versioned like keyboard memory: unknown members are kept, a newer `format_version` is never
lowered or overwritten, and before first unlock (Direct Boot) no file is read or written.

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | format version; this build writes `1` |
| `updated_utc_ms` | long | time of the last change, UTC milliseconds |
| `items` | list | bookmarked words, newest first (`lemma`, `reading`, `pos`, `zh_summary`, `saved_utc_ms`) |

## Learned readings file

What Mixed mode learned from the candidates the person chose lives in
`files/keyboard/learned.json` (`ime/MixedLearning.kt`), versioned like the settings file: unknown
members are kept, a newer format version is never lowered, a damaged file is moved aside to
`learned.json.unreadable`.

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | this build writes `2` (reads and migrates `1`) |
| `updated_utc_ms` | long | time of the last change, UTC milliseconds |
| `readings` | list | one object per learned reading |
| reading: `input` | string | ASCII letters only, folded to lower case, with spaces and apostrophes removed |
| reading: `text` | string | what they were committed as |
| reading: `count` | int | rounded integer remaining after decay and the latest use, capped at 1000 |
| reading: `strength` | double | fractional decayed usage strength (half-life 30 days, UTC milliseconds; `T10-L01`) |
| reading: `used_utc_ms` | long | when it was last chosen, UTC milliseconds |
| reading: `rank` | string | absent, or what the person decided: `demoted`, `blocked`, `pinned` |
| reading: `rank_utc_ms` | long | when `rank` was last changed, UTC milliseconds (absent when 0; migrated from `used_utc_ms` for v1 ranked items) |
| reading: `active_strength` | double | fractional strength from explicit active picks |
| reading: `default_strength` | double | fractional strength from default accepts (absent when 0) |
| reading: `raw_pattern` | string | optional normalized typed boundary pattern (e.g. `xi'an`) |
| reading: `reading` | string | optional verified hiragana reading for Japanese recall |
| reading: `target`, `typed`, `origin`, `whole_word` | int / bool | optional verified recall provenance (cleared on external import) |

Both `KotomoService.commitMixed` (whole and prefix commits) and the segment panel's
`commitMixedPrefix` call `recordMixedCommit` only when `InputConnection.commitText` succeeds in the
active personalizable field (`T09-L01`). A prefix teaches only the consumed span. A successful
restore with `keys.backspace_restores_commit` applies the saved `CommitDelta` (`T09-L02`), restoring
any reading evicted at capacity while leaving post-commit manual rank changes or deletions intact.
Ordinary deletion leaves learning in place.

**Decay and scoring (`T10-L01`, `T10-L03`).** At a commit, `Learned.committedWithDelta` halves the
stored fractional `active_strength` and `default_strength` every 30 days elapsed (using
`max(0, now - used_utc_ms)` so clock rollbacks never amplify history). Explicit active picks add
`1.0`; a single active pick yields a modest `−1200` adjustment, while repeated active picks
(`≥ 1.5`) scale by `((a + 0.5) / (total + 1.0)) × ln(1 + a) × 7500` up to `−9500` so sustained
switching flips order while a single mispick cannot. Default accepts add `0.25` capped at `0.75`
(at most `−450`) and never unlock Stage-0 recall or cross-language override. Below `0.2` the
adjustment is zero. Rank lower adds `3000`, Never offer filters a match (`32767`), and Keep first
subtracts `20000`. Explicit delimiter patterns (such as `xi'an`) are stored in `raw_pattern` so they
do not leak to plain `xian`.

The store targets 2000 readings and evicts the weakest ones without a manual rank first. Privacy →
Learned readings searches and filters (All / Pinned / Demoted / Blocked) across all stored readings
and paginates in steps of 200 (`T10-L04`). The no-learning rules cover sensitive fields, global and
per-app incognito mode and the time before first unlock. Privacy → Clear learning data empties the
file and scrubs `learned` from the sealed undo backup. By default it is plain JSON in private
storage. [Backups and sync](backup.md) use the export format when the person includes learned
readings.

**Merging, validation and undo (`T10-L04`, `T19-L01`–`T19-L03`).** `LearnedFormat.read` requires
a positive `format_version` and a `readings` list (rejecting `{}` and files over 4 MB), enforces the
same 1–256 UTF-16 bounds as writes, and deduplicates before checking capacity. At most one reading
per `(input, raw_pattern)` may be `pinned`; pinning another unpins the prior one while keeping its
strength. Merging compares usage by `used_utc_ms` independently from `rank` by `rank_utc_ms`, strips
unverified recall provenance from imported entries, and rejects the whole import if combined manual
ranks would exceed 2000.

With `privacy.learned_encrypted` on (off by default, ADR-013) the same JSON text is kept sealed in
`files/keyboard/learned.kenc` instead, and `learned.json` is deleted:

```text
offset  size  content
0       4     magic "KLRN"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the JSON text, 128-bit tag; AAD = bytes 0..4
```

- The key is the Android Keystore key `kotomo_learned` (AES-256, GCM, no padding); it never
  leaves the Keystore, so the keyboard reads the file without asking for anything.
- The form on disk is the one found when the process first reads the readings; the switch (and
  the stored setting, whenever the keyboard reads it) changes it. Either way the new file is
  written first, through a temporary file and an atomic replace, and the other one is deleted
  only after that write succeeded; if both are found, the newer one is read. Turning the switch
  off writes `learned.json` back and deletes `learned.kenc`.
- A sealed file with a newer container version is left untouched: nothing is read from it and
  nothing is written for that run. A sealed file that cannot be decrypted or parsed (a lost key,
  damage) is moved aside to `learned.kenc.unreadable` and the readings start empty. If the
  Keystore gives no key when a write is due, that write is skipped and the file on disk stays.

Privacy → Learned readings also exports and imports. An export is the JSON text above, never
sealed (the key cannot leave the device), in a file the person chooses. An import reads such a
file (at most 4 MB), validates it strictly, and merges it (`importReport` counts added, updated,
ignored, and conflicting entries, rejecting manual-rank overflow without modifying existing data).

## Direct Boot

Before the first unlock the keyboard cannot read these files (credential-protected storage) and
neither reads nor writes the keyboard memory. It then uses the defaults, kept in a throwaway file
in device-protected storage that is deleted each
time, and switches to the person's settings once the device is unlocked
([platform-notes.md](platform-notes.md)).

## Privacy

The file holds only choices made in the settings app: no typed text, candidates or clipboard
content. The manifest disables Android backup (`allowBackup="false"`), so the file stays on the
device.
