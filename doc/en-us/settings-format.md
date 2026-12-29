# Settings format

User preferences edited in Kotomo's Settings app live in a single Preferences DataStore file, `files/datastore/settings.preferences_pb`, inside credential-protected app storage. Themes, emoji styles, automatic keyboard memory, saved words and meanings in all three languages, and Mixed-mode learned readings live in the versioned JSON or Keystore-sealed files documented below.

## Reading and writing

- **Shared in-process store**: Both `KotomoService` and `MainActivity` run in the main app process and share a singleton `SettingsStore` (`app/src/main/java/com/yuanzhe/kotomo/settings/SettingsStore.kt`).
- **Zero-I/O key-path snapshots**: `SettingsStore.flow` exposes a `StateFlow<Settings>` initialized immediately with defaults and populated asynchronously on first read (`SettingsStore.loaded` remains `null` until that initial disk load finishes so startup defaults never trigger spurious `librime` deployments). `SettingsStore.current` returns the latest immutable `Settings` snapshot without blocking or performing I/O on the main or engine thread.
- **Differential atomic updates**: `SettingsStore.set` (ordered background write) and `SettingsStore.update` (suspending durable write) persist only keys whose values changed; corrupt DataStore files fall back cleanly to defaults.
- **Per-app interface language**: **Settings › Interface language** uses Android's platform `LocaleManager` (`res/xml/locales_config.xml`, Android 13+) rather than DataStore, staying synchronized with Android system per-app language settings.

## Versioning and compatibility

| Key | Type | Meaning |
|---|---|---|
| `format_version` | `int` | Schema version (`1`); newer values are never downgraded |
| `updated_utc_ms` | `long` | UTC millisecond timestamp of the latest preference write |

- Missing files or omitted keys resolve to their compiled defaults; unknown keys written by newer app versions are preserved untouched; out-of-range numbers or unrecognized enum strings resolve to defaults in memory without erasing the stored key until the user modifies that setting.
- Enum options are serialized as stable lowercase identifiers (`balanced`, `separate`, `simplified`).

## Keys

| Key | Type | Default | Description |
|---|---|---|---|
| `default_mode` | string | `mixed` | Initial mode (`mixed`, `chinese`, `japanese`, `english`; hidden modes fall back to the first visible mode) |
| `modes.url_english` | boolean | `false` | Force direct English typing in `TYPE_TEXT_VARIATION_URI` fields (`false` keeps normal conversion for browser search/address bars) |
| `modes.order` | string | `mixed,chinese,japanese,english,pc` | Comma-separated mode cycle order (missing modes append in default order; unknown future identifiers stay preserved) |
| `modes.hidden` | string | `""` | Comma-separated modes hidden from the language switcher (if all are listed, all remain visible) |
| `mixed.level` | string | `balanced` | Cross-language aggressiveness: `conservative` (`2×` cross cost), `balanced` (original language first), `aggressive` (`0.5×` cross cost) |
| `mixed.weight_chinese`, `mixed.weight_english`, `mixed.weight_japanese`, `mixed.weight_emoji` | int `0..100` | `70`, `60`, `60`, `30` | Equal language values give equal manual preference. With `d = slider − 60`, the engine receives `d × (30 + abs(d)) / 80` truncated toward zero, at `40` cost units per point. Temporary language evidence never changes these values. Emoji controls placement separately. |
| `mixed.space` | string | `separate` | Space while composing in Mixed mode: `separate` (boundary hint), `commit_first`, or `next` (in-place candidate cycling) |
| `mixed.enter` | string | `first` | Short-press Enter while composing in Mixed mode: `first` (top candidate) or `shown` (raw letters) |
| `mixed.enter_long_press` | string | `shown` | Long-press Enter while composing in Mixed mode: `shown`, `first`, or `off` |
| `mixed.emoji_eager` | boolean | `true` | Place the primary emoji of an exact full-word match within the top 4 candidate slots regardless of `mixed.weight_emoji` |
| `mixed.language_tags` | boolean | `true` | Display `中` / `EN` / `日` / `中日` badges on Mixed-mode candidates |
| `mixed.abbreviation` | boolean | `true` | Allow pinyin syllable initials (`tq` → `天气`) inside Mixed compositions |
| `mixed.cross.*`, `japanese.cross.*` | boolean | `true` | Mixed and Japanese modes each store independent switches for `pinyin_to_kanji` (including kanji equivalents), `pinyin_to_katakana` (dictionary equivalents), `english_to_kanji`, `english_to_katakana`, `whole_sentence`, `readings`, and `emoji` |
| `chinese.space`, `chinese.enter`, `chinese.enter_long_press` | string | `commit_first`, `shown`, `first` | Space (`commit_first` / `next`), Enter (`shown` / `first`), and Long-press Enter (`first` / `shown` / `off`) while composing in Chinese mode |
| `chinese.script` | string | `simplified` | Output script: `simplified`, `traditional`, `taiwan`, or `hong_kong` (with regional phrase promotion) |
| `chinese.double_pinyin` | string | `none` | Double-pinyin scheme: `none` (full pinyin), `microsoft`, `sogou`, `xiaohe`, or `ziranma` |
| `chinese.nine_key` | boolean | `false` | Use the 9-key T9 pinyin keypad in Chinese mode |
| `chinese.key_correction` | boolean | `true` | Enable `librime` QWERTY neighbouring-key correction in full-pinyin Chinese mode ([ADR-016](decisions.md#adr-016-chinese-mode-corrects-neighbouring-keys-with-librimes-search-not-by-touch-position)) and one-edit pinyin recovery in Mixed mode. Fuzzy rules and abbreviations remain independent. |
| `chinese.fuzzy.<rule>` | boolean | `false` | 11 independent non-chaining fuzzy-pinyin switches: `z_zh`, `c_ch`, `s_sh`, `n_l`, `f_h`, `l_r`, `an_ang`, `en_eng`, `in_ing`, `ian_iang`, `uan_uang` |
| `chinese.quick_input`, `chinese.quick_custom` | boolean, string | `true`, `""` | Enable `v`-prefix quick input (dates, numbers, currency, Unicode, math) and custom `abbr=text` lines |
| `chinese.stroke_lookup` | boolean | `true` | Enable `u`-prefix `h/s/p/n/z` stroke reverse lookup |
| `chinese.idioms` | boolean | `true` | Suggest four-character idiom completions when `zh-thuocl-idioms` is installed |
| `japanese.space`, `japanese.enter`, `japanese.enter_long_press` | string | `next`, `shown`, `first` | Space (`next` / `commit_first`), Enter (`shown` / `first`), and Long-press Enter (`first` / `shown` / `off`) while composing in Japanese mode |
| `japanese.flick` | boolean | `false` | Use the 12-key Japanese flick layout instead of QWERTY romaji |
| `japanese.fuzzy.<rule>` | boolean | `false` | 12 Japanese fuzzy switches shared by Japanese and Mixed modes: `long_vowel`, `sokuon`, `moraic_n`, `voiced`, `semi_voiced`, `yoon`, `yotsugana`, `ra_na_da`, `hi_shi`, `loanword`, `l_as_r`, `cu` |
| `english.suggestions`, `english.auto_capitalize` | boolean | `true`, `true` | Show English corrections/predictions in the candidate bar and auto-capitalize sentence starts |
| `layout.split`, `layout.thumb_zone_dp` | string, int `200..340` | `auto`, `268` | Split layout policy (`auto`, `always`, `never`) and per-half width in `dp` |
| `layout.tabletop_lower_half` | boolean | `true` | Confine the keyboard below a horizontal hinge in half-folded tabletop posture |
| `layout.one_handed` | string | `off` | Legacy global fallback (`off`, `left`, `right`) used only when `memory.json` has no per-screen entry |
| `layout.height_percent`, `layout.space_percent` | int `80..120`, `60..140` | `100`, `100` | Keyboard height and space-bar width percentages |
| `layout.number_row`, `layout.mirrored`, `layout.floating` | boolean | `false`, `false`, `false` | Dedicated top digit row, mirrored function keys, and draggable floating keyboard mode |
| `keys.gap_dp`, `keys.text_percent` | int `2..12`, `80..140` | `6`, `100` | Inter-key gap in `dp` and key label font scale percentage |
| `theme.expressive`, `keys.preview` | boolean, boolean | `true`, `true` | Expressive settings and key shapes, and the transient character bubble on press. The appearance preview uses the same key layout and an isolated palette. |
| `theme.appearance` | int `0..2` | `0` | Settings and Writing help follow Android (`0`), use light surfaces (`1`) or use dark surfaces (`2`). Keyboard presets retain their own palette. |
| `study.native` | string | `system` | Preferred definition language, using the device language independently of the app locale, or `zh`, `en` or `ja`. |
| `study.zh`, `study.en`, `study.ja` | string | absent | An optional comma-separated list of the other one or two languages in display order. An empty string hides definitions for this input language. Removing the override restores automatic ordering. |
| `study.readings`, `study.examples`, `study.traditional` | boolean | `true`, `true`, `false` | Show pronunciations and examples, and use Traditional Chinese for Chinese definitions. |
| `keys.long_press_symbols`, `keys.corner_hints`, `keys.long_press_custom` | boolean, boolean, string | `true`, `true`, `""` | Long-press secondary symbols, corner hint glyphs, and custom `letter=symbols` overrides |
| `keys.shift_separator` | boolean | `true` | Repurpose Shift as the pinyin syllable separator `'` (`分词`) during active lowercase pinyin compositions |
| `keys.backspace_restores_commit` | boolean | `false` | Let immediate Backspace after a Mixed-mode commit undo the commit and reopen the segmented composition |
| `keys.haptics`, `keys.candidate_haptics`, `keys.sound` | boolean | `true`, `true`, `false` | Key-press vibration, candidate-tap vibration, and system key-click audio |
| `gestures.space_cursor`, `gestures.delete_swipe`, `gestures.double_space_period`, `gestures.space_language`, `gestures.smart_space` | boolean | `true` | Individual switches for space-bar cursor drag, backspace word-delete swipe, double-space full stop, long-press space mode picker, and English smart spacing |
| `punctuation.smart_quotes`, `punctuation.auto_pair` | boolean | `false` | Context-aware curly quotes and bracket/quote auto-pairing outside code/URL/email fields |
| `toolbar.order`, `toolbar.hidden` | string | all 14 tools; 10 hidden | Ordered toolbar tools after **More** and tools tucked into the **More** grid (`clipboard`, `ai`, `translate`, `settings`, `edit`, `emoji`, `language`, `dictionaries`, `themes`, `floating`, `undo`, `redo`, `handwriting`, `voice`) |
| `toolbar.inline_autofill` | boolean | `true` | Display Android 11+ inline autofill chips over the idle toolbar |
| `emoji.favorites`, `emoji.combos`, `emoji.mappings` | string | `""` | Newline-separated favorite emoji (max 64), custom emoji combinations, and `word=emoji` shortcuts |
| `emoji.large` | boolean | `false` | Increases the size and spacing of emoji in the keyboard grid and the isolated preview. |
| `theme.choice`, `theme.key_radius_dp` | string, int `0..24` | `system`, `12` | Bootstrap theme palette (`system`, `light`, `dark`, `dynamic`) and corner radius read only before `files/themes/current.json` exists |
| `privacy.incognito`, `privacy.learned_encrypted` | boolean | `false`, `false` | Global incognito switch and Android Keystore encryption toggle for Mixed-mode learned readings |
| `clipboard.history`, `clipboard.quick_paste`, `clipboard.retention_days`, `clipboard.excluded_apps` | bool, bool, int `1..90`, string | `true`, `true`, `7`, `""` | Clipboard recording, 60-second quick-paste strip, unpinned retention days, and comma-separated excluded package names |
| `ai.enabled` | boolean | `false` | Master switch for on-device Gemini Nano writing help, Japanese word explanation, and ML Kit translation ([ai.md](ai.md)) |
| `pc.enabled`, `pc.host`, `pc.wide` | bool, string, string | `false`, `windows`, `full` | Show PC mode in switcher, target OS shortcut conventions (`windows`, `macos`, `linux`), and wide-screen layout (`full` or `split`) |

## Theme file

Active keyboard appearance lives in `files/themes/current.json` (`settings/Themes.kt`), written atomically via temporary file replacement:

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version (`2`; reads `1` seamlessly and never downgrades newer versions) |
| `updated_utc_ms` | long | UTC write timestamp in milliseconds |
| `base` | string | Base palette: `system`, `light`, `dark`, or `dynamic` (Android 12+ Material You) |
| `key_radius_dp` | int (`0..24`) | Key corner radius in `dp` |
| `name` | string (`≤ 40` chars) | Display name of the built-in or saved theme (omitted when unnamed) |
| `colors` | object | Optional `#RRGGBB` / `#AARRGGBB` overrides over `base`: `background`, `key`, `key_function`, `key_pressed`, `text`, `text_secondary`, `accent`, `on_accent`, `candidate`, `candidate_text` |
| `background_image` | string | Plain `.png` filename inside `files/themes/images/` (path separators rejected) |
| `background_opacity` | int (`0..100`) | Background image opacity percentage (default `60`) |
| `press_highlight` | boolean | Highlight pressed keys (`true` by default) |

### Theme library

`files/themes/library.json` stores saved themes, mode assignments and automatic switching. A valid mode assignment wins. Otherwise, automatic switching selects the copy for Android’s current night mode. A missing copy or disabled switching uses `current.json`. Editing a copy leaves the other copy, the original theme and the saved preset intact. The library retains pictures used by any of these themes, even when switching is off.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version `2`. Version `1` defaults to a single theme. Newer versions and unknown fields survive a rewrite. |
| `updated_utc_ms` | long | UTC write timestamp in milliseconds |
| `themes` | array | Up to 100 saved theme objects, each carrying `"id": "saved.<uuid>"` |
| `modes` | object | Optional map from mode (`mixed`, `chinese`, `japanese`, `english`) to `saved.<uuid>` or `builtin.<name>` |
| `automatic` | boolean | Follow Android’s light and dark appearances. Defaults to `false`. |
| `light_theme`, `dark_theme` | object | Optional independent copies in the same format as `current.json`. Selecting a saved theme copies its values, including its image name. |

Exported theme files inline the background image as base64 `background_image_png`; imports cap file size at 12 MB, validate every hex color and range, re-encode images to `≤ 2048 px` PNGs, and show a live preview before applying.

## Emoji style file

`files/emoji/style.json` (`ime/EmojiStyles.kt`) selects the typeface used inside the emoji panel, alongside `noto-color-emoji.ttf` (SHA-256-verified download) or `custom.ttf` (validated TrueType/OpenType import `≤ 40 MB`):

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version (`1`) |
| `updated_utc_ms` | long | UTC write timestamp in milliseconds |
| `style` | string | `system`, `noto`, or `custom` (falls back to `system` if the font file is absent) |
| `custom_name` | string (`≤ 60` chars) | Display label of an imported font |

## Keyboard memory file

Automatic state remembered by the keyboard itself lives in `files/keyboard/memory.json` (`ime/KeyboardMemory.kt`):

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version (`1`) |
| `updated_utc_ms` | long | UTC write timestamp in milliseconds |
| `last_mode` | string | Last globally active mode (`mixed`, `chinese`, `japanese`, `english`) |
| `apps` | object | Per package name: `mode`, `pinned_mode`, `script`, `incognito` (`true` = "Don't learn in this app"), and `code` (`true` = "Code in this app") |
| `emoji.recent`, `emoji.uses` | array, object | Up to 32 recent emoji and up to 200 usage counters (`count ≥ 2` populates **Frequently used**) |
| `one_handed` | object | Per `sw<dp>-portrait` / `sw<dp>-landscape` key: `side` (`off`, `left`, `right`) and `width_percent` (`66..92`, default `82`) |

Only host package names and enum settings are recorded — never typed text — and per-app/emoji mutations are suppressed in sensitive fields, direct fields, and incognito mode.

## Vocabulary bookmarks file

Bookmarks live in `files/keyboard/vocab.json` (`ime/VocabStore.kt`). A dedicated background thread publishes changes atomically. A bookmark without `language` is Japanese. Extra fields survive editing and the optional sense fields allow a person to save one meaning separately from the headword.

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version (`1`) |
| `updated_utc_ms` | long | UTC write timestamp in milliseconds |
| `items` | list | Newest first. Each item has `lemma`, `reading`, `pos`, `language`, `saved_utc_ms`, and summaries in `zh_summary`, `en_summary` or `ja_summary`. A particular meaning can also carry `sense_target`, `sense_gloss`, `source`, `example` and `translation`. |

## Learned readings file

Personal Mixed-mode candidate choices live in `files/keyboard/learned.json` (`ime/MixedLearning.kt`, capacity 2,000 entries, migrating `format_version` `1` → `2` transparently):

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version (`2`) |
| `updated_utc_ms` | long | UTC write timestamp in milliseconds |
| `readings` | list | Learned reading records (`1..256` UTF-16 code units per string, file capped at 4 MB) |
| `reading.input`, `reading.text` | string | Lowercase delimiter-free ASCII key and committed surface text |
| `reading.count`, `reading.strength` | int, double | Rounded count (`≤ 1000`) and fractional decayed usage strength (30-day half-life) |
| `reading.active_strength`, `reading.default_strength` | double | Separate decayed strengths for explicit candidate picks vs. default commits |
| `reading.used_utc_ms` | long | UTC timestamp of the last confirmed commit |
| `reading.rank`, `reading.rank_utc_ms` | string, long | Optional manual override (`pinned`, `demoted`, `blocked`, at most one `pinned` per `(input, raw_pattern)`) and its independent edit timestamp |
| `reading.raw_pattern`, `reading.reading` | string | Optional explicit delimiter pattern (`xi'an`) and verified hiragana reading |
| `reading.target`, `reading.typed`, `reading.origin`, `reading.whole_word` | int / bool | Verified recall provenance for Stage-0 whole-word and sub-piece recall (stripped automatically on external JSON import) |

- **Scoring & decay**: Strengths halve every 30 days elapsed (`max(0, now - used_utc_ms)` prevents clock-rollback amplification). Explicit active picks (`+1.0`) yield `−1200` on a single pick and scale smoothly up to `−9500` across repeated picks; passive default commits (`+0.25`, capped at `0.75` / `−450`) never trigger Stage-0 recall or cross-language overrides. Manual ranks apply `−20000` (`pinned`), `+3000` (`demoted`), or `32767` (`blocked`), and `CommitDelta` undo reverses evicted entries cleanly when `keys.backspace_restores_commit` restores a commit.
- **Optional Keystore sealing (`privacy.learned_encrypted`)**: When enabled ([ADR-013](decisions.md#adr-013-optional-encryption-of-the-learned-readings)), `learned.json` is replaced atomically by `files/keyboard/learned.kenc` sealed with Android Keystore `AES-256-GCM` key `kotomo_learned`:

```text
offset  size  content
0       4     magic "KLRN"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the JSON payload + 128-bit tag (AAD = bytes 0..4)
```

## Direct Boot

Before the first user unlock after boot, credential-protected `filesDir` storage is unavailable; Kotomo operates on compiled defaults in a disposable device-protected directory without reading or writing personal history, switching to user files automatically upon unlock.

## Privacy

Configuration files contain preference keys and package-level layout choices only — never raw keystrokes, compositions, or clipboard text — and `allowBackup="false"` prevents automatic cloud extraction.
