# Version history

## 0.4.6 (2026-12-30)

- **Chinese writing help** gives the on-device model a different example for each of the six actions in Simplified and Traditional Chinese. If an edit fails validation or a rewrite repeats the original, Kotomo can try once more on the device. You can stop at any time. See [writing help](ai.md).
- **Longer** and **Shorter** now check that the length actually changes in the requested direction. Kotomo checks line breaks and the order of negations, numbers, times and foreign words before showing a suggestion. If it cannot verify an edit, the original stays in place and you can try a shorter selection.
- Updated librime to `1.19.1` and CC-CEDICT to `2026-12-30T03:34:35Z`. The Android and host builds use the dictionary index constant supplied by librime.
- **Checked, unchanged.** Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370` (Mozc `r29`), SDK `37.2` (target `37`), Build Tools `37.0.0`, CMake `4.4.5`, Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, Commons Compress `1.28.0`, Commons IO `2.22.0`, zstd-jni `1.6.0-3`, JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Kaikki `2026-10-30`, Rime schemas and data, Wanxiang, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, MLIT, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Kanjium, Tomoshi `2026-11-16`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.4.5 (2026-12-30)

- **Translate** has one language row with a swap button. Scroll the original and the translation independently, side by side on wide keyboards. Preview a change, copy it or replace the original and undo. Missing models show their source and approximate download size before you decide. See [offline translation](ai.md).
- **More tools** keeps your shortcuts in order and separates keyboard layout from rules for the current app. On unfolded screens, tools stay visible beside the settings. The global incognito switch stays with the tools.
- **Clipboard** gives the bottom row back to your clips. Tap the shield for retention, app exclusions and history management. A paused indicator explains why recording stopped. The grid adds columns on wide keyboards and makes room for larger text. See the [user guide](user-guide.md).
- When you rotate or unfold, the panels keep your place in the same eligible editor. Kotomo checks the original text and selection before restoring a translation after an editor reconnects.
- **Checked, unchanged.** librime `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370` (Mozc `r29`), SDK `37.2` (target `37`), Build Tools `37.0.0`, CMake `4.4.5`, Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, Commons Compress `1.28.0`, Commons IO `2.22.0`, zstd-jni `1.6.0-3`, JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`, CC-CEDICT `2026-12-29T05:38:59Z`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Kaikki `2026-10-30`, Rime schemas and data, Wanxiang, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, MLIT, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Kanjium, Tomoshi `2026-11-16`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.4.4 (2026-12-30)

- **Keep editing when you rotate or unfold.** The keyboard keeps the pending input, selected form and open word panel when the editor stays active. If the app reconnects, Kotomo checks the field, text and cursor position before resuming.
- **Compare Japanese forms and patterns** in a grid. Wide keyboards show readings, meanings and usage beside the choices. Preview the sentence before inserting, then use **Undo** to return to the editable reading when available.
- **Try keyboard → Practice Japanese forms** walks you through `kite` → `来て` → `来てください`. You can explore the dictionary, try other expressions and undo your choice without enabling Kotomo or changing your saved words. See the [user guide](user-guide.md).
- Fixed a dictionary lookup that could show the meaning of a different Japanese word with the same reading. A spelling such as `来る` now keeps its own definitions across dictionary layers.
- **Checked, unchanged.** librime `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370` (Mozc `r29`), SDK `37.2` (target `37`), Build Tools `37.0.0`, CMake `4.4.5`, Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, Commons Compress `1.28.0`, Commons IO `2.22.0`, zstd-jni `1.6.0-3`, JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`, CC-CEDICT `2026-12-29T05:38:59Z`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Kaikki `2026-10-30`, Rime schemas and data, Wanxiang, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, MLIT, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Kanjium, Tomoshi `2026-11-16`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.4.3 (2026-12-29)

- **Writing help** can now proofread and rewrite Simplified and Traditional Chinese on devices with a compatible Gemini Nano model. Check the suggested language, compare alternatives and preview exactly what will be copied or inserted. English and Japanese keep their dedicated tools. Results and language quality vary by device.
- **Japanese word explanations** keep the reading and sentence in view. Read the meaning, usage and translated example, then go back to the same dictionary entry and continue typing. Both [AI screens](ai.md) format headings, emphasis, lists, quotes and code locally. A cancelled or incomplete edit cannot replace text.
- **Pinyin to Japanese** now includes dictionary equivalents such as `diannao` → `コンピューター` and `bingxiang` → `冷蔵庫`. The kanji and katakana switches work independently. Mixed mode still offers the original Chinese words.
- **Try keyboard** and Settings editors now make room for the keyboard once. Short windows keep fields and dialog actions within reach, including the password field and custom emoji keywords.
- Updated CC-CEDICT to `2026-12-29T05:38:59Z`. The [engine contract](engine-contract.md) is version `15`. The [cross-language index](lexicon-format.md) uses reciprocal Chinese and Japanese Wiktionary definitions, checked against CC-CEDICT and Mozc.
- **Checked, unchanged.** librime `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370` (Mozc `r29`), SDK `37.2` (target `37`), Build Tools `37.0.0`, CMake `4.4.5`, Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, Commons Compress `1.28.0`, Commons IO `2.22.0`, zstd-jni `1.6.0-3`, JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Kaikki `2026-10-30`, Rime schemas and data, Wanxiang, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, MLIT, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Kanjium, Tomoshi `2026-11-16`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.4.2 (2026-12-29)

- In Mixed mode, keep typing after committing a prefix, or return to the whole sentence after inspecting a segment. When two choices have the same text, the prefix shows which letters it consumes. Fixed missed selections after editing a segment or undoing a commit.
- Improved the order of pinyin candidates in the expanded list. Hong Kong Traditional Chinese gives local words such as `的士` more prominence. Mixed mode can suggest a correction for swapped letters or one missed or extra repeated letter. The original first choice remains available.
- Mixed English suggestions use touch positions and the previous word when available. Capitalized abbreviations such as `API` keep their spelling. In Japanese, `shi` and `si` put `し` near the top, and typing or deleting after a confirmed segment preserves its conversion.
- Choose separate light and dark keyboard themes and switch automatically with Android. The Settings home screen uses Kotomo’s launcher icon. Opening clipboard history now picks up eligible copies missed while the keyboard was disconnected, without duplicating entries.
- For developers, the engine contract is version `14`. The build uses CMake `4.4.5`, checks dictionary downloads against shared source records and reuses the verified main build for release signing. See the [development guide](development.md).
- **Checked, unchanged.** librime `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370` (Mozc `r29`), SDK `37.2` (target `37`), Build Tools `37.0.0`, Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, Commons Compress `1.28.0`, Commons IO `2.22.0`, zstd-jni `1.6.0-3`, JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`, CC-CEDICT `2026-12-28T09:15:13Z`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Kaikki `2026-10-30`, Rime schemas and data, Wanxiang, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, MLIT, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Kanjium, Tomoshi `2026-11-16`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.4.1 (2026-12-28)

- Try the keyboard in a day or night conversation on the redesigned Settings home screen. The layout, gesture, theme and emoji pages show changes as you adjust them. Sample text stays out of your typing history.
- Download an entire dictionary family such as Wanxiang in one action. New branches start enabled. Turn off individual branches in Details. Updates and the family switch preserve those choices. A shared archive downloads once, with one progress bar and one cancel button.
- Long-press a Chinese, English or Japanese word to see offline definitions in the other two languages when available. Choose a preferred language for each source, switch between Simplified and Traditional Chinese, and save a word or just one meaning. Existing Japanese bookmarks are preserved.
- Fixed a first-start crash while unpacking Chinese dictionaries and a crash when opening word details from the expanded candidate list. Saving a meaning keeps the other definitions visible.
- Updated JMdict, JMnedict and KANJIDIC2 to `3.6.2+20261228215504`. Added Chinese and Japanese Wiktionary data from Kaikki / Wiktextract `2026-10-30`. The [source inventory](third-party.md) and `build-lock.json` record licenses, versions and digests.
- **Checked, unchanged.** librime `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370`, SDK `37.2` (target `37`), Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, Commons Compress `1.28.0`, Commons IO `2.22.0`, zstd-jni `1.6.0-3`, CC-CEDICT `2026-12-28T09:15:13Z`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Rime schemas and data, Wanxiang, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, MLIT, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Kanjium, Tomoshi `2026-11-16`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.4.0 (2026-12-28)

- Try the actual key layout in Settings while adjusting layout, gestures, themes and emoji. Expressive key shapes, aligned Chinese and Japanese keypads and stacked readings share the same geometry as the preview. Search Settings by page name and find Japanese bookmarks in Saved words.
- Long-press a Japanese candidate to inspect readings and meanings. Verbs have a single row of dictionary, conjugation and grammar tabs. Reading-specific meanings appear first. Sensitive copies dismiss older quick-paste offers, and the microphone permission control stays available before checking voice models.
- Search installed and available dictionaries by language or name. Automatic updates are selected by default and require approval of the network notice. Replacing a JMdict edition preserves its priority and enabled state until the new index is ready.
- Download optional Wanxiang, rime-frost, rime-ice rare characters, Wikipedia, Wiktionary, SCOWL, Sudachi, MLIT railway, mozcdic-ut and multilingual JMnedict vocabulary. KANJIDIC2, Kanjium, Kaikki and Tomoshi add reference layers. English and Japanese input packs and personal entries extend native suggestions. Large conversions use sorted runs on disk.
- Updated CC-CEDICT to `2026-12-28T09:15:13Z`. Added Apache Commons Compress `1.28.0`, Commons IO `2.22.0` and zstd-jni `1.6.0-3`. The [source inventory](third-party.md) and `build-lock.json` identify the data and hashes.
- **Checked, unchanged.** librime `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Boost `1.93.0`, Bazelisk `1.31.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370`, SDK `37.2` (target `37`), Compose BOM `2026.12.00`, AndroidX and ML Kit versions in `gradle/libs.versions.toml`, JMdict `3.6.2+20261221203755`, Unicode/Unihan/Emoji `18.0`, CLDR `49.1.0`, Rime schemas and data, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list.

## 0.3.2 (2026-12-27)

- Fixed a native engine crash when Android recreates the keyboard while switching between a phone and a virtual display. Repeated service bindings also share one background dictionary deployment.
- Mixed mode uses the language of recent choices to distinguish shared Chinese and Japanese text. Language sliders now use the same scale. Short acronyms have little influence and sentence endings reset the temporary preference.
- Replacing a long preview with a shorter word retains useful context. Strong compounds can bring less frequent homophones into the first candidate list. Confirmed word pairs also improve next-word suggestions within the field.
- Common verb and object pairs survive dictionary trimming more often. A Japanese case particle can also help the keyboard choose a verb over a similar-sounding noun.
- The [engine contract](engine-contract.md) is version 13. The conversion suite includes 116 contextual comparisons covering both stages, sentence boundaries and private input.
- Updated CC-CEDICT to `2026-12-27T03:30:34Z` and CLDR to `49.1.0`. Updated since the previous release, Boost `1.93.0`, Bazelisk `1.31.0` and Activity Compose `1.13.1` were checked again.
- **Checked, unchanged.** `librime` `1.19.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, LevelDB `1.23`, marisa-trie `0.3.1`, yaml-cpp `0.9.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, NDK `30.0.16248370`, Android SDK `37.2` (target `37`), Compose BOM `2026.12.00`, AndroidX and ML Kit pins in `gradle/libs.versions.toml`, JMdict `3.6.2+20261221203755`, Unicode/Unihan/Emoji `18.0`, Rime schemas and data, rime-ice `2026.06.30`, rime-frost `1.0.6`, zhwiki `0.3.1`, THUOCL, SudachiDict `20261015`, NEologd, mozcdic-ut `2026-12-16`, SCOWLv2 `2026.02.25`, Noto Emoji `2026-09-24`, Twemoji `17.0.3`, AOSP dicttool and the Leipzig/AOSP word list. Exact revisions are in `build-lock.json` and [third-party sources](third-party.md).

## 0.3.1 (2026-12-23)

- **Native engine score passthrough & intra-sentence N-best recall** ([engine-contract.md](engine-contract.md)):
  - Upgraded `KotomoRimeApi` to v3 to pass quantized `rime::Phrase::weight()` probabilities and candidate provenance into Mixed-mode Chinese finishing, added exact-split recovery when `librime` near-key correction overrides a multi-word sentence, penalized rare homophone compositions per syllable, and expanded intra-sentence pinyin sub-spans to adaptive top-4 N-best candidates.
  - Routed inline English tokens and locked non-kana spans as `FIXED_VALUE` segments inside a single `MozcEngine::PinnedConvert` call (`KotomoMozcApi` v3), preserving left and right Japanese sentence context across mixed-language boundaries and emitting multi-segment N-best combinations.
  - Upgraded `KotomoEnglishApi` to v3 to expose JVM-free `Dictionary::getSuggestions` over a built-in QWERTY proximity grid, bringing English spelling/proximity corrections and English → Japanese loanword feeding into Mixed mode while protecting literal typed spellings in slot 0.
- **Quality-tiered cross-language lexicon (`KOLX` v2)** ([lexicon-format.md](lexicon-format.md)): upgraded `cross.klx` to format version 2 (16-byte entry records), storing pure Mozc `base_cost`, 7-class `CrossPos`, 4-tier JMdict commonness and derivation confidence, in-sentence eligibility gating, and cost-margin adaptive pruning.
- **Stateful beam decoding, calibrated ranking & sentence-level collocations**:
  - Upgraded `core/mixed/decode.cc` to stateful beam search (delimiter-hinted switches, escalating unspaced switch penalties, unspaced short lowercase English suppression, `CrossPos` particle constraints, and Stage-0 long-sentence path diversity).
  - Added the 7-feature L2-regularized cross-engine calibration table (`core/mixed/calibration.h`), unknown-kana echo suppression, and candidate identity vs. display-merge separation (`sharedZhJa`).
  - Extended `collocations.kcol` and English bigrams to internal adjacent piece boundaries, added cross-sentence personal fragment recall (`ProposeLearnedFragments`) with coverage-normalized piece boosts, and added ephemeral in-field Mixed co-occurrence reranking (`Collocations.rerankMixed`).
- **Incremental lattice caching & cooperative Stage-1 cancellation**: added per-session `LatticeCache` prefix reuse across `key`, `backspace`, and `refine` (Stage-1 `refine` reuses Stage 0's unlocked lattice with zero proposer calls) plus lock-free atomic `Core.cancel()` to abort superseded Stage-1 refinements immediately.
- **Upstreams checked (2026-12-23)**: updated `librime` `1.18.0` → `1.19.0`, `cc-cedict` → `2026-12-23T06:21:29Z`, and `jmdict-simplified` → `3.6.2+20261221203755`. Checked, unchanged: Mozc `3.35.6354`, OpenCC `ver.1.4.2`, HeliBoard `v4.2`, LevelDB `1.23`, `marisa-trie` `v0.3.1`, `yaml-cpp` `0.9.0`, Boost `1.92.0`, `rime-ice` `2026.06.30`, `rime-frost` `1.0.6`, `mozcdic-ut` `2026-12-16`, `zhwiki` `0.3.1`, SudachiDict `v20261015`, SCOWLv2 `rel-2026.02.25`, Unihan `18.0.0`, Unicode Emoji `18.0`, CLDR `49.0.0`, Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, Compose BOM `2026.12.00`, NDK `30.0.16248370`, and Android API `37.2`.

## 0.3.0 (2026-12-17)

- **Context-aware homophone disambiguation, dynamic language bias & next-word predictions** ([engine-contract.md](engine-contract.md), [lexicon-format.md](lexicon-format.md)):
  - Added in-memory per-field `ContextTracker` (up to 32 UTF-16 units seeded once from `EditorInfoCompat.getInitialTextBeforeCursor` with zero per-key IPC) and ephemeral in-field adjacent-commit pairings.
  - Added the compiled static collocation index `collocations.kcol` (`KCOL` v1, derived from `rime-essay` smoothed PMI and Mozc kanji compounds) and `KotomoEnglishApi` v2 `bigram` lookup, disambiguating homophones across Chinese, Japanese, and Mixed modes (`读` + `shu` → `书` vs. `种` + `shu` → `树`; `新聞` + `kisha` → `記者`).
  - Added `AnalyzeContextBias` token-level language estimation scaled by sentence ambiguity and high-confidence idle next-word suggestions (`Collocations.suggestNextWords`).
- **Personal learning (`LearnedFormat` v2) & Stage-0 recall** ([settings-format.md](settings-format.md)): preserved fractional 30-day half-life decay across restarts, separated explicit `active_strength` picks from capped `default_strength` commits, isolated `raw_pattern` delimiters, added `CommitDelta` undo restoration, upgraded the engine contract to v12 (`learn batch` over `PersonalIndex`) with Stage-0 personal recall, and added full-list search, filters, and pagination to **Settings › Privacy › See what was learned**.
- **Privacy isolation & data-format safety** ([backup.md](backup.md), [clipboard.md](clipboard.md), [ai.md](ai.md)): unified `mayPersonalize` across global incognito, per-app no-learning, sensitive/direct fields, and Direct Boot; bound AI replacements, handwriting/stylus sessions, voice callbacks, commit undo, and `QuickPaste` offers to active field serials; added pre-mutation raw settings import validation, Keystore-sealed pre-restore undo archives (`KUND` v1) with learning-clear scrubbing, and sampled-timestamp sync batching.
- **Upstreams checked (2026-12-17)**: updated Gradle `9.9.1` → `9.9.4`, AGP `9.5.2` → `9.5.3`, Kotlin `2.4.21` → `2.5.0`, Compose BOM `2026.09.00` → `2026.12.00`, Lifecycle `2.11.0` → `2.11.1`, Core KTX `1.19.1` → `1.20.0`, ML Kit GenAI Prompt `1.0.0-beta5` → `1.0.0`, `librime` `1.17.0` → `1.18.0`, `rime-luna-pinyin`/`rime-prelude`/`rime-essay`/`rime-stroke`, JMdict `3.6.2+20261215195728`, CC-CEDICT `2026-12-17T05:49:14Z`, `rime-frost` `1.0.4` → `1.0.6`, and `mozcdic-ut` `2026-12-16`. Checked, unchanged: Mozc `3.35.6354`, OpenCC `ver.1.4.2`, HeliBoard `v4.2`, LevelDB `1.23`, `marisa-trie` `v0.3.1`, `yaml-cpp` `0.9.0`, Boost `1.92.0`, Unihan `18.0.0`, Unicode Emoji `18.0`, CLDR `49.0.0`, `rime-ice` `2026.06.30`, `zhwiki` `0.3.1`, SudachiDict `v20261015`, and SCOWLv2 `rel-2026.02.25`.

## 0.2.2 (2026-12-06)

- **Japanese base-lemma preservation & `Beta` indicators**: long-pressing Japanese candidates (including `する`-nouns such as `紹介` and `勉強`) now preserves the typed base lemma across the panel header and default `Dict` lookup with a **Base / Form** toggle, and badges **Forms** and **Patterns** as `Beta`.
- **Layered open-source Japanese reference dictionaries** ([dictionaries.md](dictionaries.md)): added stacked read-only `.kdic` (`KJPD` v1) dictionary lookup merging pitch accents across layers, verified on-device streaming downloads for **JMdict Common** and **JMdict Full** (`scriptin/jmdict-simplified`), and local import for **Yomitan** `.zip`, JMdict JSON, and `.kdic` files.
- **Optional Gemini Nano Japanese word explanation** ([ai.md](ai.md), [decisions.md](decisions.md#adr-017-on-device-japanese-word-explanation-through-gemini-nano-prompt-api)): added an inline `AI Explain` pill inside the Japanese Dictionary view launching foreground `AiActivity` (`com.google.mlkit:genai-prompt`) under the master `ai.enabled` switch.
- **Upstreams checked (2026-12-06)**: added `com.google.mlkit:genai-prompt:1.0.0-beta5`; `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, and CC-CEDICT `2026-12-06T07:40:29Z` checked, unchanged.

## 0.2.1 (2026-12-06)

- **Candidate tap haptics** ([settings-format.md](settings-format.md)): added an independent **Vibrate on candidate tap** toggle (`keys.candidate_haptics`, enabled by default) under **Settings › Keys and gestures**.
- **Per-mode short-press and long-press Enter while composing** ([decisions.md](decisions.md#adr-010-basic-mixed-mode-the-space-key-and-enter)): added `<mode>.enter_long_press` (`shown`, `first`, `off`) across Mixed, Chinese, and Japanese modes with automatic pairing swap when changing short-press Enter.
- **Build tool `.deps/` refresh**: updated `EmojiData.java` and `CrossLexicon.java` to automatically re-fetch and atomically replace cached `.deps/` archives when upstream pins advance.
- **Upstreams checked (2026-12-06)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, and CC-CEDICT `2026-12-06T07:40:29Z` checked, unchanged.

## 0.2.0 (2026-12-06)

- **Built-in Japanese dictionary, pitch accent, pronunciation & grammar patterns** ([dictionaries.md](dictionaries.md)):
  - Added bundled `jp_dict.kdic` (`KJPD` v1) with lock-free binary lookup, bilingual Chinese/English senses, multi-reading capsules, mora-aligned NHK pitch-accent contours (`PitchAccentText`), offline `ja-JP` `TextToSpeech` playback (`JapaneseSpeaker`), and local vocabulary bookmarks (`files/keyboard/vocab.json`).
  - Upgraded `FormsPanel` into a constant-height (`0px` shift) fused 3-view overlay (**Dictionary**, 13 × 4 **Conjugation** matrix, and 55 JLPT N5–N1 **Grammar Patterns**) opened directly by long-pressing Japanese candidates in Japanese and Mixed modes.
- **Upstreams checked (2026-12-06)**: updated CC-CEDICT → `2026-12-06T07:40:29Z`; `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.8 (2026-11-23)

- **Constant-height candidate bar & redesigned quick-paste strip** ([clipboard.md](clipboard.md)): consolidated live segmentation into `SegmentPanel` and redesigned `QuickPasteStrip` as a single-row `52dp` strip inside `barContainer` (leading **More** button, theme-aware code/text/image chips, trailing **Close** button, and per-field typing suppression) to eliminate vertical keyboard height jumps.
- **Upstreams checked (2026-11-23)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.7 (2026-11-22)

- **Complete ASCII symbol pages & unbroken bracket pairs**: audited and unified both symbol pages across Mixed, Chinese, Japanese, English, and PC modes so all 32 printable ASCII symbols are directly reachable with zero duplicate keys and unbroken bracket/quote pairs across split keyboard halves.
- **Upstreams checked (2026-11-22)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.6 (2026-11-22)

- **Double-tap Shift Caps Lock**: added Gboard-style 400 ms double-tap Caps Lock (`ShiftState`) with dedicated `Caps lock` iconography and TalkBack accessibility announcements while keeping Caps Lock visible during uppercase Mixed compositions.
- **Upstreams checked (2026-11-22)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.5 (2026-11-21)

- **Japanese conjugation & keigo registers**: added verb/adjective inflection across **Plain**, **Polite**, **Honorific**, and **Humble** registers (including lexical keigo, whole-sentence predicate replacement, and stem-preserving Mozc POS lookup in `core/mozc`).
- **Upstreams checked (2026-11-21)**: `librime` `1.17.0`, Mozc `3.35.6354` (prebuilt Android glue refreshed), OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.4 (2026-11-20)

- **Smooth composition bar updates**: eliminated transient bar collapse between rapid keystrokes by retaining previous segment chips until the next engine snapshot arrives.
- **Upstreams checked (2026-11-20)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.3 (2026-11-20)

- **Grouped segment editing & `中日` kanji script switching** ([engine-contract.md](engine-contract.md)): added grouped language/reading segment cards, `sharedZhJa` detection (`中日` badge), and one-tap `→ 日` / `→ 中` OpenCC character conversion on the candidate details bar (engine contract v10), plus inline-autofill popup layering fixes.
- **Upstreams checked (2026-11-20)**: updated Android Gradle Plugin `9.5.1` → `9.5.2`; other upstreams unchanged.

## 0.1.2 (2026-11-19)

- **Field adaptation, modern Chinese vocabulary & encrypted image clipboard**: restricted automatic ASCII code mode to explicit per-app **Code in this app** settings, anchored long-press popups directly over pressed keys, merged high-frequency `rime-ice` `2026.06.30` vocabulary into built-in `luna_pinyin` (plus background-compiled `zh-ice-base` / `zh-ice-ext` downloadable packs), and added Keystore-encrypted `PNG`/`JPEG`/`WebP`/`GIF` image support to the clipboard and quick-paste strip.
- **Upstreams checked (2026-11-19)**: added `rime-ice` `2026.06.30`; `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, and HeliBoard `4.2` checked, unchanged.

## 0.1.1 (2026-11-19)

- **English → Japanese lexicon refinement, Chinese prefix commits & language badges**: improved JMdict loanword/noun ranking and English inflection stemming in `cross.klx`, added syllable-aligned Chinese partial prefix candidates and commits in Mixed mode (engine contract v9), added long-press candidate details in expanded panels, and added `中` / `EN` / `日` candidate badges (`mixed.language_tags`).
- **Upstreams checked (2026-11-19)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, Gradle `9.9.1`, AGP `9.5.1`, Kotlin `2.4.21`, Compose BOM `2026.09.00`, ML Kit GenAI `1.0.0-beta1`, ML Kit Translate `17.0.3`, NDK `r30`, CC-CEDICT `2026-11-14T02:25:17Z`, JMdict `3.6.2+20261109214828`, Unicode `18.0`, and CLDR `49.0.0` checked, unchanged.

## 0.1.0 (2026-11-14)

- **Initial public release**: Android input method for Chinese (`librime` `1.17.0` + OpenCC `1.4.2`), Japanese (Mozc `3.35.6354`), English (HeliBoard `4.2` AOSP LatinIME core), and continuous whole-sentence **Mixed mode** (`libkotomo_core.so` + `cross.klx`), including adaptive phone/tablet/foldable/one-handed/floating/PC layouts, fuzzy pinyin & double pinyin, 12-key Japanese flick & fuzzy kana, `v` quick input & `u` stroke lookup, custom themes & Noto Color Emoji downloads, user & downloadable dictionaries with password protection, Keystore-encrypted clipboard & OTP quick paste, optional Gemini Nano writing help & ML Kit offline translation/handwriting, Android 12+ on-device voice typing, hardware keyboard support, and `.kbak` backup/restore & WebDAV sync.
- **Pinned initial upstreams (2026-11-14)**: `librime` `1.17.0`, Mozc `3.35.6354`, OpenCC `1.4.2`, HeliBoard `4.2`, Gradle `9.9.1`, AGP `9.5.1`, Kotlin `2.4.21`, Compose BOM `2026.09.00`, NDK `30.0.16248370`, API `37.2`, ML Kit GenAI `1.0.0-beta1`, ML Kit Translate `17.0.3`, ML Kit Digital Ink `19.0.0`, CC-CEDICT `2026-11-14T02:25:17Z`, `jmdict-simplified` `3.6.2+20261109214828`, Unicode `18.0.0`, and CLDR `49.0.0`.
