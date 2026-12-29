# Third-party notices

Kotomo is licensed under GPL-3.0 (`LICENSE`). This file holds the notices of the third-party code,
data and assets it includes or downloads. The inventory with versions, modifications and
obligations is [doc/en-us/third-party.md](doc/en-us/third-party.md); the settings app lists the
same components on its open-source licenses and data sources pages. The full license texts are in
each upstream's repository (the submodules under `third_party/` and the pinned sources in
`build-lock.json`); release builds ship them with the complete corresponding source.

## Code in the APK

Dictionary conversion uses Apache Commons Compress 1.28.0 and Commons IO 2.22.0 (Apache-2.0), Zstandard 1.6.0 (BSD-3-Clause, Meta Platforms, Inc. and affiliates) and zstd-jni 1.6.0-3 (BSD-2-Clause, Luben Karavelov). The [distributed notices and full license texts](app/src/main/assets/notices/) are also packaged in the APK.

| Component | Notice | License |
|---|---|---|
| librime | Copyright (c) 2014, RIME Developers | BSD-3-Clause |
| darts-clone (in librime and OpenCC) | Copyright (c) 2008-2014, Susumu Yata | BSD-2-Clause |
| utf8-cpp (in librime) | Copyright 2006 Nemanja Trifunovic | BSL-1.0 |
| LevelDB | Copyright (c) 2011 The LevelDB Authors | BSD-3-Clause |
| marisa-trie | Copyright (c) 2010-2025, Susumu Yata | BSD-2-Clause |
| yaml-cpp | Copyright (c) 2008-2015 Jesse Beder | MIT |
| OpenCC (with rapidjson, MIT) | Copyright (c) BYVoid and the OpenCC contributors | Apache-2.0 |
| Boost (headers) | Boost Software License 1.0 | BSL-1.0 |
| Mozc, with japanese-usage-dictionary, Abseil and Protocol Buffers | Copyright 2010-2018, Google Inc.; its dictionary data carries the NAIST IPAdic notice with the ICOT "NO WARRANTY" terms, which ship in full with Mozc's LICENSE | BSD-3-Clause; BSD-2-Clause; Apache-2.0; BSD-3-Clause |
| AOSP LatinIME suggestion core (through HeliBoard) | Copyright (C) The Android Open Source Project | Apache-2.0 |
| Google ML Kit (GenAI proofreading, rewriting and prompt, on-device translation, digital ink recognition) | Copyright Google LLC; closed-source libraries used under the ML Kit Terms of Service (https://developers.google.com/ml-kit/terms); not covered by Kotomo's GPL-3.0 | ML Kit Terms of Service |
| AndroidX, Jetpack Compose, the Kotlin standard library, kotlinx.coroutines, okio | Copyright The Android Open Source Project, JetBrains s.r.o. and contributors, Square, Inc. | Apache-2.0 |
| Material Icons (twelve outlined icons on the settings home) | Copyright Google LLC | Apache-2.0 |

## Data in the APK

| Data | Notice | License |
|---|---|---|
| rime-luna-pinyin, rime-prelude, rime-essay | the Rime developers | LGPL-3.0 |
| rime-ice (`cn_dicts/8105`, `base`, `ext`, weights >= 100) | iDvel and the rime-ice contributors (merged into `luna_pinyin` via `tool/BuildRimeDict.java`) | GPL-3.0 |
| Mozc dictionary data | the notices and disclaimers of Mozc's `src/data/dictionary_oss/README.txt` | IPAdic (NAIST, ICOT terms), Okinawa dictionary, Google |
| Unihan, Unicode Emoji data, CLDR annotations including Hong Kong and Cantonese short names | Copyright © 1991-2026 Unicode, Inc. | Unicode License v3 |
| [CC-CEDICT](https://www.mdbg.net/chinese/dictionary?page=cc-cedict) | MDBG, based on CEDICT by Paul Andrew Denisowski. Readings and Chinese–English definitions normalized and indexed by Kotomo. | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| [JMdict](https://www.edrdg.org/wiki/index.php/JMdict-EDICT_Dictionary_Project) | © Electronic Dictionary Research and Development Group. Kotomo indexes readings and Japanese–English meanings from jmdict-simplified. | [CC BY-SA 4.0, EDRDG licence](https://www.edrdg.org/edrdg/licence.html) |
| [Wiktionary via Kaikki / Wiktextract](https://kaikki.org/dictionary/rawdata.html) | [Chinese Wiktionary](https://zh.wiktionary.org/) and [Japanese Wiktionary](https://ja.wiktionary.org/) contributors. Kotomo selects, normalizes and indexes multilingual entries without external audio and pairs reciprocal definitions for the pinyin-to-Japanese lexicon. These adaptations retain the source license. | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| English word list | Leipzig Corpora Collection, Universität Leipzig, through HeliBoard's aosp-dictionaries; converted | CC BY 4.0 |

## Dictionaries downloaded on request

Users select these packs in Settings. With approval, installed packs may also receive automatic updates. [Dictionary processing](doc/en-us/dictionaries.md) describes the local changes.

| Data | Notice | License |
|---|---|---|
| rime-ice (`base`, `ext`, `en_ext`, `8105`, `41448`) and rime-frost (`base`, `ext`) | iDvel, gaboolic and contributors, normalized readings and weights | GPL-3.0 |
| [Wanxiang](https://github.com/amzxyz/RIME-LMDG) | amzxyz and contributors, normalized data only | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| [JMdict, JMnedict, KANJIDIC2](https://www.edrdg.org/edrdg/licence.html) | Electronic Dictionary Research and Development Group via scriptin. Indexed spellings, names, glosses and readings. Pinyin aliases additionally use rime-ice. | CC BY-SA 4.0, GPL-3.0 for combined pinyin data |
| [Kanjium](https://github.com/mifunetoshiro/kanjium) | mifunetoshiro, extracted pitch accent records | CC BY-SA 4.0 |
| [Tomoshi Open Data](https://github.com/tomoshi-app/tomoshi-dict-data) | Tomoshi and EDRDG contributors, bilingual glosses extracted from JMdict-derived entries, including machine translations | CC BY-SA 4.0 |
| [Kaikki](https://kaikki.org/dictionary/rawdata.html) | [Chinese Wiktionary](https://zh.wiktionary.org/) and [Japanese Wiktionary](https://ja.wiktionary.org/) contributors via Wiktextract. Kotomo extracts definitions and pronunciations and builds offline lookup indexes. | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| SudachiDict | Works Applications and The UniDic Consortium, extracted spellings and readings. [Notices](app/src/main/assets/notices/sudachi.txt) | Apache-2.0 and BSD-3-Clause |
| [MLIT N02-25](https://nlftp.mlit.go.jp/ksj/gml/datalist/KsjTmplt-N02-2025.html) | 国土数値情報（鉄道データ）（国土交通省）を加工し、SudachiDict の読みを付与 | CC BY 4.0 and SudachiDict terms |
| [mozcdic-ut](https://github.com/utuhiro78) | Japan Post place names, utuhiro78 personal names and Japanese Wikipedia contributors, filtered word and reading pairs | Public domain, Apache-2.0 and CC BY-SA 4.0 respectively |
| ESDB / SCOWL | Kevin Atkinson and contributors. US English size 60 headwords only. [Full notices](app/src/main/assets/notices/scowl.txt) | SCOWL permissive terms |
| THUOCL | Copyright (c) 2018 THUNLP. Cite: Han Shiyi, Zhang Yuhui, Ma Yunshan, Tu Cunchao, Guo Zhipeng, Liu Zhiyuan, Sun Maosong. THUOCL: Tsinghua Open Chinese Lexicon. Tsinghua University, 2016. | MIT |
| Noto Color Emoji (emoji style, downloaded on request) | Copyright 2013 Google LLC; flags from region-flags, public domain or exempt | SIL Open Font License 1.1 |
| fcitx5-pinyin-zhwiki web slang, article titles and Wiktionary | Chinese Wikipedia and Wiktionary contributors, converted by Felix Yan, filtered and indexed by Kotomo | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) (converter Unlicense) |
