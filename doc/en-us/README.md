# Kotomo Documentation

Kotomo is a local-first Chinese, English, and Japanese input method for **Android**, combining a Kotlin input method service, custom Canvas keyboard, and Jetpack Compose settings app with a C++ mixed-input coordinator over [librime](https://github.com/rime/librime), [Mozc](https://github.com/google/mozc), AOSP LatinIME's suggestion core, and [OpenCC](https://github.com/BYVoid/OpenCC).

`doc/en-us/` is the authoritative English reference and `doc/zh-cn/` is its full Simplified Chinese mirror.

## Guides and Reference

| Document | Audience | Covers |
|---|---|---|
| [user-guide.md](user-guide.md) | Users | Installation, input modes, Mixed-mode whole-sentence typing, segment editing, Japanese dictionary & conjugations, language tools, layouts, dictionaries, clipboard, AI, and backups |
| [dictionaries.md](dictionaries.md) | Users & Developers | Dictionary priority, reading validation, imports and exports, password protection, family downloads, layered Japanese dictionaries and offline definitions across Chinese, English and Japanese |
| [clipboard.md](clipboard.md) | Users & Developers | Text & image clipboard recording rules, Keystore encryption (`KCLP` / `KCLI`), clip classification, verification-code extraction, and the constant-height quick-paste strip |
| [ai.md](ai.md) | Users & Developers | Opt-in on-device AI rules, foreground `AiActivity` hand-off, Gemini Nano proofreading, rewriting & Japanese word explanation, and ML Kit offline translation |
| [backup.md](backup.md) | Users & Developers | `.kbak` backup archives, optional password sealing, restore preview & Keystore-sealed undo (`KUND`), automatic folder backups, and folder / HTTPS WebDAV sync |
| [settings-format.md](settings-format.md) | Developers | Preferences DataStore keys & defaults, theme & library JSON schemas, emoji style files, keyboard memory, vocabulary bookmarks, learned readings (`KLRN`), and Direct Boot |
| [engine-contract.md](engine-contract.md) | Developers | Engine ↔ app binary contract (version 14), requests, language evidence, candidate ranges, selection, stale-update ordering, Stage-1 cancellation and engine C function tables |
| [lexicon-format.md](lexicon-format.md) | Developers | Binary layout, build pipeline, validation, and memory-mapped reading for `cross.klx` (`KOLX` v2) and `collocations.kcol` (`KCOL` v1) |
| [decisions.md](decisions.md) | Developers | Architecture decision records (ADR-001 through ADR-017) covering engines, library isolation, UI toolkits, prebuilt schemas, permissions, and storage security |
| [platform-notes.md](platform-notes.md) | Users & Developers | Supported Android form factors and OS versions, system integration details, build host toolchains, verification coverage, and current known limitations |
| [upstream.md](upstream.md) | Developers | Verified upstream contracts and integration specifics for `librime`, Mozc, OpenCC, LatinIME, the Android IME framework, ML Kit, and lexical datasets |
| [third-party.md](third-party.md) | Users & Developers | Bundled and downloadable open-source code, dictionary datasets, fonts, license obligations, source audit, and interaction design acknowledgements |
| [development.md](development.md) | Developers | Build requirements for Linux, macOS and Windows (WSL2), dependency management, native and lexicon commands, conversion evaluation, emulator setup, CI and release verification |
| [translation-guide.md](translation-guide.md) | Contributors | Structural mirror rules between `doc/en-us/` and `doc/zh-cn/`, writing style, and English–Chinese terminology glossary |
| [version-history.md](version-history.md) | Users & Developers | Release changelog and historical upstream version checks |
| [functions/INDEX.md](functions/INDEX.md) | Developers | Package-by-package and module-by-module directory of responsibilities and primary entry declarations |

## Upstream versions

Kotomo tracks the latest stable releases of its upstream engines, Android toolchain, and data sources, pinned with cryptographic hashes in `build-lock.json` and `gradle/libs.versions.toml`.

| Component | Version | Source of Truth |
|---|---|---|
| librime | 1.19.0 | `build-lock.json`, `third_party/librime` |
| Mozc | 3.35.6354 | `build-lock.json`, `third_party/mozc` |
| OpenCC | ver.1.4.2 | `build-lock.json`, `third_party/opencc` |
| English engine (HeliBoard AOSP LatinIME core) | HeliBoard v4.2 | `build-lock.json`, `third_party/heliboard` |
| Boost (headers) / LevelDB / marisa-trie / yaml-cpp | 1.93.0 / 1.23 / v0.3.1 / 0.9.0 | `build-lock.json` |
| Android SDK (`compileSdk` / `targetSdk` / `minSdk`) | API 37.2 / 37 / 26 | `app/build.gradle.kts`, `build-lock.json` |
| Gradle / Android Gradle Plugin / Kotlin / NDK | 9.9.4 / 9.5.3 / 2.5.0 / 30.0.16248370 | `gradle/libs.versions.toml`, `build-lock.json` |
| Compose BOM / Activity Compose / DataStore | 2026.12.00 / 1.13.1 / 1.3.0 | `gradle/libs.versions.toml` |
| ML Kit GenAI (Proofreading & Rewriting / Prompt) | 1.0.0-beta1 / 1.0.0 | `gradle/libs.versions.toml` |
| ML Kit (Translate / Digital Ink Recognition) | 17.0.3 / 19.0.0 | `gradle/libs.versions.toml` |
| JMdict (`jmdict-simplified`) | 3.6.2+20261228215504 | `build-lock.json` |
| CC-CEDICT | 2026-12-29T05:38:59Z | `build-lock.json` |
| Chinese and Japanese Wiktionary extracts (Kaikki / Wiktextract) | 2026-10-30 | `build-lock.json`, `lexicon/study.tsv` |
| Dictionary codecs (Commons Compress / IO / zstd-jni) | 1.28.0 / 2.22.0 / 1.6.0-3 | `gradle/libs.versions.toml`, `build-lock.json` |
| Unicode / Unihan / CLDR (`cldr-json`) | 18.0.0 / 49.1.0 | `build-lock.json` |
| Noto Color Emoji / Twemoji | v2026-09-24-unicode18_0 / 17.0.3 | `app/src/main/java/com/yuanzhe/kotomo/ime/EmojiStyles.kt`, `third-party.md` |
