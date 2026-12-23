# Kotomo

**Chinese, English and Japanese on one Android keyboard — even in one sentence**

Kotomo is a local-first input method for Android. Chinese pinyin, English and Japanese romaji are
typed on the same keyboard without switching languages. In Mixed mode one continuous string can
hold all three and converts as a whole sentence: `chidai ni kai ni ikou` becomes 池袋に買いに行こう
(池袋 typed by its Chinese reading), and `zailiucard` becomes 在留カード. Chinese pinyin and English
words can also produce Japanese kanji and katakana directly.

> **Status:** beta (`v0.3.1` on
> [GitHub Releases](https://github.com/YuanZhe-99/Kotomo/releases)). Built and tested on Linux/Windows
> hosts and Android emulator, with optional on-device translation (ML Kit) and writing help
> (Gemini Nano: proofreading, rewriting) tested and working on Galaxy Z Fold8; on-device
> latency/memory measurements, on-device voice typing, live WebDAV sync, and milestone gates G0–G5
> remain unverified on physical hardware. See [platform notes](doc/en-us/platform-notes.md),
> [version history](doc/en-us/version-history.md), and [PLAN.md](PLAN.md) (in Chinese).

## Download & Install

- Prebuilt signed APKs (`Kotomo-v*-arm64-v8a.apk` for phones and tablets, `Kotomo-v*-x86_64.apk`
  for emulators and ChromeOS; Android 8.0 / API 26+) are published on
  [GitHub Releases](https://github.com/YuanZhe-99/Kotomo/releases).
- After installing, open **Kotomo** (or **System Settings → System → Keyboard**) to enable Kotomo
  and switch to it.

## Features

| Feature | Status |
|---|---|
| Chinese (pinyin, whole sentences, 11 fuzzy-pinyin rules, double pinyin, 9-key, quick input, stroke lookup), English (correction, next-word prediction, touch-point key correction), and Japanese (romaji, 12-key flick, kana–kanji conversion, 12 fuzzy rules) modes, all offline | implemented (tested on host & emulator; device checklist pending) |
| Mixed mode: Chinese pinyin, English, and Japanese romaji in one continuous string, converted as a whole sentence with native engine scores, stateful beam decoding, Stage-0 path diversity, calibrated cross-engine ranking, dynamic context-aware language bias, per-segment editing, language badges, partial prefix commits, incremental lattice caching, and cancellable Stage-1 refinement | implemented |
| Context-aware ranking & next-word suggestions: static ZH/JA collocation index (`collocations.kcol`) and English dictionary bigrams across both cursor context and internal piece boundaries, ephemeral in-field pairings, and high-confidence idle next-word predictions | implemented |
| Cross-language conversion: Chinese pinyin → Japanese kanji words; English (including LatinIME typo corrections) → katakana and kanji words | implemented (`cross.klx` `KOLX` v2 quality-tiered lexicon) |
| Built-in Japanese dictionary (`jp_dict.kdic`) & layered reference dictionaries: pitch accent contours, multi-reading switching, offline `ja-JP` pronunciation, bilingual ZH/EN senses, optional verified JMdict downloads & Yomitan `.zip`/`.kdic` imports, local vocabulary bookmarks (`vocab.json`), 2D conjugation & keigo (`Beta`), and JLPT N5–N1 grammar patterns (`Beta`) directly from Japanese & Mixed candidates | implemented |
| Simplified and Traditional Chinese output (OpenCC standard, Taiwan, Hong Kong with regional vocabulary) and Shared `中日` kanji script switching | implemented |
| Ranking, touch-position correction, and Mixed-mode personal learning (`LearnedFormat` v2, active vs. default pick scoring, Stage-0 `PersonalIndex` whole-word & cross-sentence fragment recall, coverage-normalized piece boosting, full-list search & filters, Keystore encryption, export/import, and synchronous clear) | implemented |
| User, downloadable (`rime-ice`, `THUOCL`, `fcitx5-pinyin-zhwiki`), and LLM-promptable dictionaries; password encryption; three-language emoji suggestions and style packs | implemented |
| Gboard-style layouts, split/tablet/foldable/one-handed/floating/PC layouts, customizable key & candidate tap haptics, customizable short-press and long-press Enter while composing, themes, and encrypted clipboard history (text & images + verification codes) | implemented |
| Optional on-device translation (ML Kit) and writing help / Japanese word explanation (Gemini Nano: proofreading, rewriting, prompt explanation) | implemented; proofreading, rewriting & translation tested on Galaxy Z Fold8 (Prompt API word explanation device verification pending) |
| Local `.kbak` backup/restore and optional folder / HTTPS WebDAV sync | implemented (WebDAV sync not verified against a live server) |
| Hardware keyboard, handwriting (panel & Android 14+ stylus), and offline voice typing | handwriting & hardware keys tested on emulator; on-device voice typing untested (`NOT_RUN`) |

## Roadmap

Active engineering roadmap after `v0.3.1` (tracked in full in [PLAN.md](PLAN.md)):

- **Q12 — Candidate quality & Mixed-mode whole-sentence ranking overhaul** (*completed in `v0.3.1`, 2026-12-23; verified on host & Android 16 emulator*):
  - **Recall & failure-attribution harness (`Q12-A`)**: five-category mechanistic attribution (`DiagnoseFailure`) plus physically isolated calibration (50 lines) and frozen holdout (50 lines) sets (`T10-Q01`).
  - **Native engine scores & intra-sentence N-best (`Q12-B`)**: `librime` `1.19.0` log-probability weights and provenance (`KotomoRimeApi` v3) with adaptive sub-span N-best; single-call `Mozc` `PinnedConvert` across inline English and non-kana locked spans with multi-segment N-best; `LatinIME` spelling/proximity suggestions and `En→Ja` feeding (`KotomoEnglishApi` v3) (`T10-Q02`, `T10-Q03`, `T08-Q01`).
  - **Quality-tiered cross-language lexicon (`Q12-C`, `KOLX` v2)**: Mozc POS classes, JMdict commonness tiers, reading-derivation confidence, `kCrossInSentence` gating, and cost-margin adaptive pruning (`T10-Q04`).
  - **Stateful decoding, calibrated ranking, sentence-level context & incremental refinement (`Q12-D`–`Q12-F`)**: stateful beam search and Stage-0 path diversity, L2-regularized 7-feature calibration (`calibration.h`, 44 B) with unknown-kana echo suppression and identity vs. display-merge separation, adjacent-piece collocations, verified cross-sentence personal fragment recall with ephemeral Mixed-mode in-field reranking, incremental `LatticeCache` prefix reuse, and lock-free cooperative `Core.cancel()` (`T10-Q05`–`T10-Q08`, `T15-Q01`).
- **On-device verification & milestone gates (`G0–G5`)**: physical reference-device first-candidate latency (`p95 ≤ 50 ms`) and PSS memory (`T15`), signed R8 hardware checklist (`tests/device/checklist.md`), live Gemini Nano Prompt API word explanation, on-device voice recognition, physical stylus/hardware keyboard, and live HTTPS WebDAV sync.

## Architecture

- **The app** — Kotlin: the input method service, a custom-drawn keyboard and candidate bar, and a
  Jetpack Compose settings app.
- **The engine** — C++ through JNI: Kotomo's own mixed-input coordinator (candidate lattice,
  whole-sentence decoder, cross-language lexicon) over [librime](https://github.com/rime/librime)
  for Chinese, [Mozc](https://github.com/google/mozc) for Japanese, AOSP LatinIME's suggestion
  engine for English and [OpenCC](https://github.com/BYVoid/OpenCC) for Simplified and Traditional
  Chinese.

Typing never needs the network, and nothing typed leaves the device unless the person turns on a
feature that says it will.

## Building from Source

Requirements, submodule setup, prebuilt data pipelines, and Gradle commands:
[doc/en-us/development.md](doc/en-us/development.md).

## Documentation

- [English documentation](doc/en-us/README.md) · [中文文档](doc/zh-cn/README.md)

## Privacy

Typing works offline and stays on the device; the network is used only for downloads, ML Kit models,
or WebDAV sync you explicitly start after a notice. See [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

## Acknowledgements

Kotomo's design draws on these input methods. It is an independent project, not affiliated with,
endorsed or authorized by any of them, and it uses none of their code, dictionaries or images.

- **[玛嗒玛嗒 (Madamada)](https://madamada.catchingnow.com/)** and its developer — special thanks.
  Its design for Chinese speakers typing Japanese shaped Kotomo's Japanese input: Japanese kanji
  from Chinese pinyin and katakana from English, mixed continuous typing of pinyin, English and
  romaji, whole-sentence conversion, readings on candidates, verb conjugation and keigo switching,
  categorized Japanese dictionaries, the automatic vocabulary book, and city themes.
- **[Gboard](https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin)** —
  the modern Android keyboard: layouts, touch interaction, the candidate bar, multilingual input,
  emoji, gesture typing and input field adaptation.
- **[Microsoft Pinyin](https://support.microsoft.com/windows/microsoft-simplified-chinese-ime-9b962a3b-2fa4-4f37-811c-b1886320dd72)** —
  fuzzy pinyin, long-sentence conversion, frequency learning, double pinyin, the U/V modes and
  pinyin correction.
- **[Sogou Pinyin (搜狗输入法)](https://shurufa.sogou.com/)** — smart prediction, long-sentence
  input, key correction, dictionary management, user-made words, candidate actions and skins.
- **[Microsoft SwiftKey](https://www.microsoft.com/swiftkey)** — personalized and multilingual
  prediction, English correction, smart spacing, the clipboard and gestures.
- **[Google Japanese Input](https://www.google.co.jp/ime/) / [Mozc](https://github.com/google/mozc)** —
  romaji, kana–kanji and long-sentence conversion, bunsetsu conversion, Japanese dictionaries and
  prediction.

The open source projects Kotomo builds on — Rime/librime, Mozc, HeliBoard/AOSP LatinIME, OpenCC,
Noto Emoji, Twemoji and the dictionaries it uses — are credited with their licenses in
[doc/en-us/third-party.md](doc/en-us/third-party.md).

## Open Source Licenses

Kotomo is licensed under [GPL-3.0](LICENSE). Third-party code, dictionary data and emoji assets with
their licenses are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and
[doc/en-us/third-party.md](doc/en-us/third-party.md). Product names are trademarks of their owners;
Android is a trademark of Google LLC.
