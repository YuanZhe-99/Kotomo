# Third-party code, data and assets

Kotomo is licensed under [GPL-3.0](../../LICENSE). This inventory documents every third-party library, dictionary dataset, and font reused at build time, bundled in the APK, or downloaded on explicit user request, along with its license and compliance obligations. Full license notices appear in [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md) and in the app under **Settings › About** (**Open-source licenses**, **Data sources**, and **Design acknowledgements**, implemented in `settings/About.kt`).

## Inventory

Dictionary converters use Apache Commons Compress `1.28.0` and Commons IO `2.22.0` (Apache-2.0) for bzip2, and zstd-jni `1.6.0-3` (BSD-2-Clause) with Zstandard `1.6.0` (BSD-3-Clause). The APK carries their licenses and notices in `assets/notices/`.

| Component | Repository and Version | Role in Kotomo | License | Modifications | Obligations |
|---|---|---|---|---|---|
| `librime` (with bundled `darts-clone` and `utf8-cpp` headers) | `rime/librime` `1.19.0` (`49c36d6d`) | Chinese conversion engine (`libkotomo_rime.so`) | BSD-3-Clause (`darts-clone` BSD-2-Clause, `utf8-cpp` BSL-1.0) | Unmodified submodule; built without plugins or logging (`librime_compat.cc` supplies one out-of-line C++17 constant) | Preserve copyright and license notices |
| LevelDB | `google/leveldb` `1.23` (`99b3c03b`) | `librime` user dictionary storage | BSD-3-Clause | Unmodified submodule | Preserve copyright and license notice |
| `marisa-trie` | `s-yata/marisa-trie` `v0.3.1` (`3e87d53b`) | `librime` and OpenCC trie storage | BSD-2-Clause (dual BSD-2-Clause / LGPL-2.1+) | Unmodified submodule | Preserve copyright and license notice |
| `yaml-cpp` | `jbeder/yaml-cpp` `0.9.0` (`56e3bb55`) | `librime` schema configuration parser | MIT | Unmodified submodule | Preserve copyright and license notice |
| Boost (headers only) | `boost.org` `1.93.0` | Header-only C++ utilities for `librime` | BSL-1.0 | Unmodified archive unpacked in `.deps/boost/` | Include BSL-1.0 text in source distributions |
| OpenCC (with `rapidjson` and `darts-clone`) | `BYVoid/OpenCC` `ver.1.4.2` (`025f371d`) | Simplified ↔ Traditional, Taiwan, Hong Kong, and Japanese Shinjitai character/phrase conversion (`libkotomo_rime.so`, `KanjiScript.kt`, `Regional.kt`, `CrossLexicon.java`, `BuildCollocations.java`) | Apache-2.0 (`rapidjson` MIT) | Unmodified submodule; plain text dictionaries, rewritten `t2s.json`, `TSCharactersExt.txt`, `t2twp.json`, and `t2hkp.json` staged at build time | Include Apache-2.0 license and NOTICE; state configuration conversion |
| `rime-luna-pinyin`, `rime-prelude`, `rime-essay`, `rime-stroke` | `rime/*` (`f37b542c`, `f8415578`, `231c194e`, `f82e1d85`) | Built-in Chinese pinyin schema, grammar essay model (`collocations.kcol`), defaults, and `u`-prefix stroke reverse-lookup table | LGPL-3.0 | Unmodified submodules; Kotomo layers custom patch YAML and private/9-key schemas | Ship LGPL-3.0 and GPL-3.0 texts and provide corresponding source |
| `rime-ice` (`8105`, `base`, `ext`) | `iDvel/rime-ice` `2026.06.30` (`6810e891`) | Modern Chinese vocabulary (`weight ≥ 100`) merged into staged `luna_pinyin.dict.yaml` by `tool/BuildRimeDict.java` | GPL-3.0 | Converted to Simplified Han (1–16 code points) and deduplicated against `luna_pinyin` + `essay.txt` | Ship GPL-3.0, credit authors, and provide source |
| Double-pinyin key layouts (Microsoft, Sogou, Xiaohe, Ziranma) | Checked against `rime/rime-double-pinyin` and `rime-ice` (`double_pinyin_sogou.schema.yaml`) | Algebra rules generated cleanly by `ime/Fuzzy.kt` for `chinese.double_pinyin` | Published keyboard layouts (reference schemas LGPL-3.0 / GPL-3.0) | Clean-room rule emitter in `Fuzzy.kt`; no upstream file copied | Covered by Kotomo's GPL-3.0 license |
| Mozc & `dictionary_oss` (`dictionary00–09.txt`, `id.def`, `README.txt`) | `google/mozc` `3.35.6354` (`0136c357`) | Japanese conversion engine (`libkotomo_mozc.so`, `mozc.data`), POS metadata, and build input for `cross.klx`, `collocations.kcol`, and `emoji.tsv` | BSD-3-Clause; dictionary under NAIST IPAdic + ICOT `"NO WARRANTY"`, public-domain Okinawa data, and Google additions | Unmodified submodule; Kotomo's C++ glue lives separately in `core/mozc/` | Ship Mozc's full LICENSE including NAIST and ICOT disclaimers |
| `japanese-usage-dictionary`, Abseil, Protocol Buffers | Fetched by Mozc's Bazel workspace (`2025-01-25`, `20260107.1`, `34.1`) | Linked into `libkotomo_mozc.so` and `mozc.data` | BSD-2-Clause; Apache-2.0; BSD-3-Clause | Unmodified | Preserve copyright notices and license texts |
| AOSP LatinIME native suggestion core (via HeliBoard) | `HeliBorg/HeliBoard` `v4.2` (`0c60dffb`), `app/src/main/jni/src` | English proximity correction, completion, and bigram prediction (`libkotomo_english.so`) | Apache-2.0 (AOSP core files; HeliBoard repo GPL-3.0) | Unmodified submodule; paired with Kotomo's JNI bridge in `core/english/` | Ship Apache-2.0 license text and AOSP notices |
| AOSP LatinIME `dicttool` | AOSP `platform/packages/inputmethods/LatinIME` (`127336e9`) | Build-time compiler producing format-202 `main_en_us.dict` (not shipped in APK) | Apache-2.0 | Unmodified build tool | None for binary APK distributions |
| English word list (`main_en_US__experimental.combined`) | `Helium314/aosp-dictionaries` (`ff0cd52b`), derived from Leipzig Corpora Collection | English vocabulary and bigrams compiled into `main_en_us.dict` | CC BY 4.0 (Leipzig Corpora Collection) | Compiled into LatinIME binary format 202 | Credit Leipzig Corpora Collection (Universität Leipzig) and `aosp-dictionaries`, link CC BY 4.0, note format conversion |
| Unihan & Unicode Emoji (`emoji-test.txt`) | Unicode `18.0.0` | Mandarin readings and old/simplified kanji variants for `cross.klx`; emoji catalog, ordering, and skin-tone variants (`emoji.tsv`) | Unicode-3.0 (Unicode License v3) | `Component` swatch group omitted in `emoji.tsv` | Include Unicode copyright and license notice |
| CLDR annotations (`cldr-json`) | `unicode-org/cldr-json` `49.1.0` (`72ac8030`) | Emoji names and keywords (`en`, `zh`, `zh-Hant`, `ja`) and Hong Kong vocabulary (`zh-Hant-HK`, `yue`) | Unicode-3.0 | Normalized search keys and a sorted `regional-hk.txt` index of distinctive short names | Include Unicode copyright and license notice |
| CC-CEDICT | MDBG export `2026-12-29T05:38:59Z` | Mandarin readings and Chinese to English definitions | CC BY-SA 4.0 (MDBG / Paul Andrew Denisowski) | Normalized into `cross.klx`, `emoji.tsv` and `study-zh-en.kdic` | Credit MDBG/CEDICT and link CC BY-SA 4.0 |
| JMdict (English, via `jmdict-simplified`) | `scriptin/jmdict-simplified` `3.6.2+20261228215504` (JMdict `2026-12-28`) | English glosses, commonness, and loanword metadata for `cross.klx` | CC BY-SA 4.0 (EDRDG licence) | Compiled into `cross.klx` (`KOLX` v2) | Credit EDRDG on the dedicated Data sources screen, link EDRDG licence & JMdict page, refresh across releases |
| Google ML Kit (`genai-proofreading`, `genai-rewriting`, `genai-prompt`, `translate`, `digital-ink-recognition`) | Google Maven `1.0.0-beta1` (proofreading/rewriting), `1.0.0` (prompt), `17.0.3` (translate), `19.0.0` (digital ink) | Optional foreground Gemini Nano writing help & word explanation, offline translation, and handwriting recognition | ML Kit Terms of Service (proprietary SDK) | Unmodified Maven dependencies | Credit on Licenses screen; disclose ML Kit SDK diagnostic collection in `PRIVACY_POLICY.md` |
| AndroidX, Jetpack Compose, Material 3, Kotlin stdlib, `kotlinx.coroutines`, `okio` | Google Maven & Maven Central (`Compose BOM 2026.12.00`, `Activity Compose 1.13.1`, `DataStore 1.3.0`, `Kotlin 2.5.0`) | Settings app, Compose keyboard panels, preferences storage, and inline autofill styling | Apache-2.0 | Unmodified | Ship Apache-2.0 license text |
| Material Icons (12 Outlined vector icons) | `google/material-design-icons` | Settings home category icons (`res/drawable/ic_page_*.xml`) | Apache-2.0 | Tinted via theme tokens | Ship Apache-2.0 license text |
| MyApps conventions (`CheckDocs`) | `YuanZhe-99/Kyokai`, `YuanZhe-99/MyApps-AI` | Structural mirror rules implemented anew in `tool/CheckDocs.java` | GPL-3.0 / AGPL-3.0 (same author) | Clean implementation for Kotomo | Covered by Kotomo's GPL-3.0 license |

Generated APK binary assets inherit the licenses of their inputs:
- **`cross.klx`** (`KOLX` v2) uses CC BY-SA 4.0 data from JMdict / EDRDG, CC-CEDICT and matching Chinese and Japanese Wiktionary entries from `lexicon/study.tsv` via Kaikki / Wiktextract. Other inputs include Unihan (Unicode-3.0), OpenCC Shinjitai tables (Apache-2.0) and Mozc `dictionary_oss` (BSD-3-Clause / NAIST IPAdic / ICOT notices).
- **`collocations.kcol`** (`KCOL` v1): LGPL-3.0 (`rime-essay`), Apache-2.0 (OpenCC `TSCharacters.txt`), and Mozc `dictionary_oss` notices.
- **`emoji.tsv`**: Unicode-3.0 (Unicode Emoji, CLDR, Unihan), CC BY-SA 4.0 (CC-CEDICT), and Mozc `dictionary_oss` notices. Base emoji glyphs render through the Android system font without bundling third-party raster emoji sets.
- **Offline definitions** use the [Chinese](https://zh.wiktionary.org/) and [Japanese](https://ja.wiktionary.org/) Wiktionary contributors' text via [Kaikki / Wiktextract](https://kaikki.org/dictionary/rawdata.html), MDBG's CC-CEDICT and EDRDG's JMdict. Kotomo selects entries, normalizes spellings and readings, and indexes definitions by language. The adapted dictionary data retains [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). External media files are excluded.
- **`jp_dict.kdic`** (`KJPD` v1): GPL-3.0 (`lexicon/jp-dict-seed.json`, curated for Kotomo).

## Downloaded on request

Users can download these optional dictionaries and fonts directly from their publishers over HTTPS after accepting the in-app disclosure. [Automatic updates](dictionaries.md) apply to installed online dictionaries with the user's approval.

| Component | Upstream Source | Role | License | On-Device Processing | Obligations |
|---|---|---|---|---|---|
| `rime-ice` (`base`, `ext`, `en_ext`, `8105`) | `iDvel/rime-ice` latest release (host tests pin `2026.06.30`) | Compiled Chinese packs `zh-ice-base` & `zh-ice-ext`, English pack `en-ice-tech`, and character readings for THUOCL | GPL-3.0 | Readings normalized, weights log-scaled, compiled via `:deploy` into `kotomo_packs_bin.table.bin` | GPL-3.0 attribution in `pack.json` and Data sources page |
| `THUOCL` (11 domain word lists) | `thunlp/THUOCL` (`a30ce79d`) | Domain Chinese packs `zh-thuocl-*` (IT, idioms, medicine, law, finance, places, etc.) | MIT (with academic citation request) | Paired with unambiguous `rime-ice` `8105` pinyin readings (derived pack GPL-3.0) | Preserve MIT notice and cite *THUOCL: Tsinghua Open Chinese Lexicon* (2016) |
| `fcitx5-pinyin-zhwiki` | `felixonmars/fcitx5-pinyin-zhwiki` `0.3.1` | Chinese Wikipedia, Wiktionary and web slang | CC BY-SA 4.0 | Filtered and indexed titles | Credit Wikimedia contributors and Felix Yan |
| Wanxiang | `amzxyz/RIME-LMDG` dictionary release | Seven Chinese domains and English | CC BY 4.0 | Normalized readings and frequencies | Credit the authors and describe changes. The license scope excludes the project's tools. |
| rime-frost and rime-ice | `gaboolic/rime-frost` and `iDvel/rime-ice` | Base, extension and rare characters | GPL-3.0 | Compiled Chinese readings | Link sources and retain attribution |
| JMnedict, KANJIDIC2 | EDRDG via `scriptin/jmdict-simplified` | Multilingual names and kanji | CC BY-SA 4.0 | Kana, English spellings, kanji meanings, extra unambiguous pinyin from rime-ice | EDRDG attribution and license, GPL-3.0 for combined pinyin data |
| Kanjium, Kaikki and Tomoshi | `mifunetoshiro/kanjium`, Chinese and Japanese Wiktionary via Wiktextract, `tomoshi-app/tomoshi-dict-data` | Japanese pitch accents and multilingual reference | CC BY-SA 4.0 | Extracted accents and glosses, including machine translations in Tomoshi's JMdict-derived entries | Credit each source, EDRDG and Wiktionary contributors, preserve share-alike |
| SudachiDict, MLIT and mozcdic-ut | Works Applications, Japan MLIT N02-25 and utuhiro78 | Japanese spellings, railway stations, personal names, places and Wikipedia titles | Apache-2.0, BSD-3-Clause, CC BY 4.0, public domain and CC BY-SA 4.0 by source | Filtered kana and surface pairs, station names joined to Sudachi readings | Retain UniDic `LEGAL`, credit MLIT, Japan Post, authors and Wikipedia contributors |
| ESDB / SCOWL | `en-wl/wordlist` US Hunspell release | English headwords | SCOWL size 60 terms | Affix flags removed | Ship the upstream copyright and permission notices |
| JMdict (`jmdict-eng-common`, `jmdict-eng`) | `scriptin/jmdict-simplified` latest release (host tests pin `3.6.2+20261228215504`) | Layered Japanese reference dictionaries `jp-ref-jmdict-common` and `jp-ref-jmdict-full` | CC BY-SA 4.0 (EDRDG licence) | Stream-compiled on device into `"KJPD"` `.kdic` binary indexes | Credit EDRDG on Data sources screen and link EDRDG licence |
| Noto Color Emoji (`NotoColorEmoji.ttf`) | `googlefonts/noto-emoji` `v2026-09-24-unicode18_0` (SHA-256 verified in `EmojiStyles.kt`) | Optional downloadable emoji-panel font style | SIL OFL-1.1 (`region-flags` public domain / exempt) | Used unmodified as a font file | Include/link SIL OFL-1.1; never sell font standalone |

## Source audit

Summary of upstream license compatibility audits for bundled and candidate datasets:

| Source | License | Audit Verdict | Compliance Notes |
|---|---|---|---|
| JMdict (English, EDRDG) | CC BY-SA 4.0 + EDRDG licence | **Usable** (shipped & downloadable) | One-way compatible with GPL-3.0; dedicated Data sources screen credits EDRDG and pins refresh on every Kotomo release |
| Unicode Unihan, Emoji & CLDR | Unicode-3.0 | **Usable** (shipped) | Unicode copyright and license notice included in `THIRD_PARTY_NOTICES.md` |
| `THUOCL`, `rime-ice`, `fcitx5-pinyin-zhwiki` | MIT, GPL-3.0, CC BY-SA 4.0 | **Usable** (offered) | Licenses, attributions, and THUOCL citation embedded in `About.kt` and `pack.json` |
| Noto Color Emoji font | SIL OFL-1.1 | **Usable** (offered as download) | Font files (`2D/fonts/`) are SIL OFL-1.1 and region flags are public domain |
| SudachiDict (`small_lex`, `core_lex`) | Apache-2.0 + UniDic BSD-3-Clause (`LEGAL`) | **Usable** | The APK includes `LEGAL` and the UniDic notices. The raw files contain complementary vocabulary. |
| Twemoji (`jdecked/twemoji` `v17.0.3`) | Graphics CC BY 4.0, code MIT | **Conditional** | Upstream publishes SVG/PNG assets rather than an Android color font; requires an audited font build before offering as a style pack |
| MLIT Japan railway data `N02-25` | CC BY 4.0 | **Usable** | MLIT attribution and the processing statement accompany station names with Sudachi readings. |
| Apple Color Emoji; unverified third-party emoji bitmaps; Tanos unversioned `"CC BY"` JLPT lists; GPL-2.0-only dictionaries (`alt-cannadic`) | Proprietary / unstated / GPL-2.0-only | **Not usable** | Permanently excluded |

## Planned components

Datasets pinned in `build-lock.json` for reproducibility or future evaluation that are **not** shipped or downloaded by the app today:

| Component | License | Reason Not Currently Offered |
|---|---|---|
| `mecab-ipadic-neologd` (`20200910`) | Apache-2.0 | The seed requires an XZ reader and additional source acknowledgements. |
| `rime-ice` `tencent.dict.yaml` | Unresolved | The original embedding vocabulary's distribution terms require clarification. |

## Never shipped

- Apple emoji artwork (prohibited by Apple software licensing and App Review Guideline 5.2.5).
- Emoji bitmaps of unverified provenance (including third-party messenger asset bundles).
- Datasets under GPL-2.0-only, CC BY-SA 3.0, or Creative Commons licenses without an explicit version number.
- Proprietary code, dictionaries, icons, audio, or themes copied from commercial input methods.

## Design references

Kotomo's user experience draws interaction inspiration from the products below. Kotomo is an independent open-source project — not affiliated with, endorsed by, or authorized by any of them — and incorporates none of their code, dictionaries, or visual assets:

| Product | Interaction Aspects Inspired |
|---|---|
| [玛嗒玛嗒 (Madamada)](https://madamada.catchingnow.com/) and its developer (*special thanks*) | Japanese kanji from Chinese pinyin and katakana from English, continuous trilingual mixed sentences, candidate readings, verb conjugation and keigo switching, categorized Japanese dictionaries, vocabulary bookmarks, and city themes |
| [Gboard](https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin) | Modern Android keyboard layouts, touch ergonomics, candidate bar flow, multilingual typing, emoji search, and field adaptation |
| [Microsoft Pinyin](https://support.microsoft.com/windows/microsoft-simplified-chinese-ime-9b962a3b-2fa4-4f37-811c-b1886320dd72) | Fuzzy pinyin, long-sentence conversion, frequency learning, double pinyin, `u`/`v` quick modes, and pinyin correction |
| [Sogou Pinyin (搜狗输入法)](https://shurufa.sogou.com/) | Context prediction, key correction, dictionary management, candidate actions, and custom themes |
| [Microsoft SwiftKey](https://www.microsoft.com/swiftkey) | Multilingual prediction, English correction, smart spacing, clipboard management, and gestures |
| [Google Japanese Input (Google 日本語入力)](https://www.google.co.jp/ime/) & [Mozc](https://github.com/google/mozc) | Romaji and kana–kanji conversion, bunsetsu resizing, Japanese dictionaries, and completion prediction |

## Trademarks

All product and company names mentioned in this document are trademarks of their respective owners. Android is a trademark of Google LLC.
