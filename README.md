# Kotomo

**Kotomo** is a local-first Chinese, English, and Japanese input method for **Android**, built in Kotlin and C++.

Chinese pinyin, English words, and Japanese romaji share one keyboard without language switching. In **Mixed mode**, a single continuous input string can combine all three languages and convert as a whole sentence — typing `chidai ni kai ni ikou` produces `池袋に買いに行こう` (with `池袋` entered via its Chinese pinyin reading), and `zailiucard` produces `在留カード`.

**[English Documentation](doc/en-us/README.md)** · **[中文文档](doc/zh-cn/README.md)** · **[User Guide](doc/en-us/user-guide.md)** · **[用户指南](doc/zh-cn/user-guide.md)** · **[Changelog](doc/en-us/version-history.md)**

---

## Supported Platforms

| Platform / Form Factor | Architectures | Requirements | Notes |
|---|---|---|---|
| **Android Phones** | `arm64-v8a` | Android 8.0+ (API 26+) | Full offline Chinese, English, Japanese, and Mixed whole-sentence input; one-handed and floating modes |
| **Android Tablets & Foldables** | `arm64-v8a`, `x86_64` | Android 8.0+ (API 26+) | Adaptive split thumb zones, half-folded tabletop lower-half placement, two-pane Settings layout |
| **Android Emulators & ChromeOS** | `x86_64`, `arm64-v8a` | Android 8.0+ (API 26+) | ABI-split APK with 16 KB page-aligned native JNI libraries |
| **Optional Hardware & OS Capabilities** | `arm64-v8a`, `x86_64` | Feature-dependent | USB/Bluetooth physical keyboards; Android 12+ on-device voice typing; Android 14+ stylus handwriting; AICore Gemini Nano writing help |

Features currently marked **Beta**: Japanese 2D conjugation & keigo matrix, JLPT grammar patterns, and Gemini Nano proofreading & rewriting.

## Key Features

### Continuous Mixed-Language & Trilingual Input
- **Mixed-mode whole-sentence conversion**: Type Chinese pinyin, English, and Japanese romaji together in one unspaced or space-separated string. A native C++ coordinator builds a unified candidate lattice across [librime](https://github.com/rime/librime) (Chinese), [Mozc](https://github.com/google/mozc) (Japanese), and AOSP LatinIME's suggestion core (English), scoring whole-sentence paths with calibrated cross-engine weights and context-aware language bias.
- **Cross-language Japanese input**: Enter Japanese kanji words directly from Chinese pinyin (`dongjing` → `東京`, `mianjie` → `面接`) and katakana loanwords or Japanese equivalents from English (`coffee` → `コーヒー`, `zailiucard` → `在留カード`), backed by a memory-mapped quality-tiered lexicon (`cross.klx`).
- **Dedicated single-language modes**:
  - **Chinese**: Full pinyin, abbreviated initials, 4 double-pinyin schemes (Microsoft, Sogou, Xiaohe, Ziranma), 9-key T9 layout, 11 non-chaining fuzzy-pinyin rules, neighbouring-key correction, `v` quick input (dates, times, Chinese numerals, currency, math), `u` stroke reverse lookup, and [OpenCC](https://github.com/BYVoid/OpenCC) Simplified, Traditional, Taiwan, and Hong Kong output with regional vocabulary promotion.
  - **Japanese**: Romaji and 12-key flick layouts, kana–kanji sentence conversion, completion predictions, particle pronunciation handling (`wa` → `は`, `o` → `を`, `e` → `へ`), and 12 independent fuzzy-kana / romaji rules.
  - **English**: Touch-coordinate key-proximity correction, spelling completion, bigram next-word prediction, auto-capitalization, smart spacing, and optional curly quotes / bracket auto-pairing.
- **Contextual disambiguation & idle predictions**: Memory-mapped Chinese/Japanese collocations (`collocations.kcol`), English bigrams, and ephemeral in-field word pairings disambiguate homophones (`读` + `shu` → `书` vs. `种` + `shu` → `树`; `新聞` + `kisha` → `記者`) and offer high-confidence next-word suggestions without extra IPC calls on the key path.

### Segment Editing, Japanese Reference & Personal Learning
- **Fine-grained segment editing**: Expand the candidate panel to inspect or lock individual segments without rewriting confirmed parts of a sentence, resize Japanese bunsetsu boundaries (**Shorter** / **Longer**), commit partial prefixes while keeping the remainder composing, or switch shared `中日` kanji candidates between Chinese and Japanese character forms (`→ 日` / `→ 中`).
- **Built-in Japanese dictionary & forms**: Long-press Japanese candidates in Japanese or Mixed mode to view bilingual Chinese/English senses, NHK-aligned pitch-accent contours, multi-reading capsules, offline `ja-JP` pronunciation, local vocabulary bookmarks, a 2D conjugation × register matrix (**Plain**, **Polite**, **Honorific**, **Humble** — **Beta**), and JLPT N5–N1 grammar patterns (**Beta**). Layer downloadable **JMdict** packs or imported **Yomitan** `.zip` / `.kdic` dictionaries in custom priority order.
- **Transparent personal learning**: Mixed mode learns active candidate choices with a 30-day half-life decay, recalls frequent personal words and fragments, and lets you search, filter, **Keep first**, **Rank lower**, **Never offer**, delete, export/import, or encrypt learned readings with an Android Keystore key.

### Adaptive Layouts, Encrypted Clipboard & Dictionaries
- **Every screen & posture**: Custom Canvas-drawn keyboard for low-latency touch response, configurable height, key gap, label scale, optional number row, mirrored function keys, per-mode **Space**, **Enter**, and **Long-press Enter** behaviors, and a dedicated **PC layout** (`Ctrl`, `Alt`, `Meta`, `Esc`, `Fn` keys) for remote-desktop and terminal apps.
- **Themes & trilingual emoji**: Material You dynamic color, light/dark palettes, built-in plain and city themes, custom background images and per-mode theme assignments, trilingual emoji keyword search (Chinese/pinyin, English, Japanese/romaji), kaomoji, and downloadable Noto Color Emoji or custom font packs.
- **Encrypted clipboard & verification codes**: Stores up to 200 text and image clips encrypted at rest (`AES-256-GCM` via Android Keystore) with configurable retention, pins, quick phrases, per-app exclusions, and a constant-height 60-second quick-paste strip that extracts one-time verification codes locally without reading system notifications.
- **Dictionaries** support Chinese, English and Japanese input and lookup. Download a family such as Wanxiang in one step and switch individual branches off or on later. Add words, preview imports, export TSV, CSV, JSON or Rime `.dict.yaml`, roll back changes and protect your dictionary with a password. Imported and AI-generated entries stay in a low-priority tier.

### Opt-In On-Device AI, Multimodal Input & Sync
- **Optional on-device AI (off by default)**: When explicitly enabled, proofread and rewrite English or Japanese text and explain Japanese dictionary headwords on supported devices via **Gemini Nano** (ML Kit GenAI / AICore), or translate offline between Chinese, English, and Japanese via **ML Kit Translation** — always with preview, explicit **Replace** confirmation, and one-tap **Undo**.
- **Handwriting, stylus, voice & hardware keys**: Draw Chinese or Japanese strokes in the handwriting panel or directly inside text fields with an Android 14+ stylus, dictate offline through Android 12+ on-device speech recognition, or type on external keyboards with number-row selection and `Shift+Space` mode switching.
- **Backups & sync**: Export selective `.kbak` archives (with optional password encryption), preview newer-data warnings before restoring, undo restores from a Keystore-sealed local snapshot, schedule automatic folder backups, or sync settings, themes, and dictionaries to a local folder or your own **HTTPS WebDAV** server with explicit conflict resolution.

## Installation & Quick Start

Download the signed APK matching your device from [GitHub Releases](https://github.com/YuanZhe-99/Kotomo/releases):

- **Phones, tablets & ARM64 foldables**: `Kotomo-v<version>-arm64-v8a.apk`
- **x86_64 emulators & ChromeOS**: `Kotomo-v<version>-x86_64.apk`

After installing the APK:
1. Open **Kotomo** from your launcher.
2. Follow the setup card on the home screen: tap **Enable in system settings** to turn on Kotomo, then tap **Choose Kotomo** to switch your active keyboard.
3. Use the built-in **Try it** field to test Mixed-mode sentences right away, or open **Input modes** and **Mixed mode** to customize language weights and key behavior.

For a complete walkthrough of typing modes, Japanese lookup & conjugations, dictionaries, clipboard rules, and backups, read the **[User Guide](doc/en-us/user-guide.md)** ([中文用户指南](doc/zh-cn/user-guide.md)).

### Quick Usage & CLI Reference

| Action | How to Use |
|---|---|
| Type mixed languages in one sentence | Stay in **Mixed** mode and type continuously (e.g. `chidai ni kai ni ikou` or `mingtian meeting yuyue`) |
| Mark a word boundary without committing | Press **Space** in Mixed mode (default `separate`), or tap **`'` (`分词`)** while composing pinyin |
| Commit raw letters vs. top conversion | In Mixed mode, press **Enter** for the top candidate or **long-press Enter** for raw letters (configurable per mode) |
| Edit individual segments or partial commit | Tap the expand arrow on the candidate bar → **Segments** to lock pieces, resize bunsetsu, or **Commit up to here** |
| Inspect Japanese pitch, dictionary & forms | **Long-press** any Japanese candidate to open the Dictionary, **Forms** (conjugation/keigo), and **Patterns** panel |
| Switch shared `中日` kanji script | **Long-press** a candidate badged `中日` and tap **`→ 日`** or **`→ 中`** |
| Chinese quick dates, numbers, math & strokes | Start a Chinese composition with **`v`** (`vrq`, `v1234`, `v1+2*3`) for quick input, or **`u`** (`uhspnz`) for stroke lookup |
| Hardware keyboard shortcuts | **`1`–`9`** picks a candidate, **`Space`** / **`Enter`** converts or commits, **`Esc`** clears composition, **`Shift+Space`** switches mode |

Developers can also install onto a connected device via `adb` and inspect Mixed-mode conversions from a terminal:

```bash
# Install and activate Kotomo over ADB
adb install -r app/build/outputs/apk/release/app-arm64-v8a-release.apk
adb shell ime enable com.yuanzhe.kotomo/.ime.KotomoService
adb shell ime set com.yuanzhe.kotomo/.ime.KotomoService

# Inspect a single Mixed-mode sentence conversion with piece breakdown and calibrated costs on the host
build/host/mixed/kotomo_mixed_corpus . --convert "chidai ni kai ni ikou"
```

## Build from Source

### Prerequisites

- **JDK 21+** (`JAVA_HOME` pointing to a full JDK with `include/` headers for JNI and Bazel builds).
- **Android SDK** (API `37.2`, Build-Tools `37.0.0`, NDK `30.0.16248370`, CMake `3.22.1`) via `ANDROID_HOME`.
- **Host native tools**: CMake, Ninja, a C++17/C++20 compiler, Python 3, `rsync`, and `curl` on Linux, macOS, or Windows (via WSL2 Linux).
  - Android cross-compilation of Mozc (`scripts/build-mozc.sh --abi arm64-v8a --abi x86_64`) requires an `x86_64` Linux or macOS host because upstream Android NDK r29 distributes host toolchains for those platforms only. Without `build/mozc-prebuilt`, Gradle still builds the app for UI and non-Japanese testing unless `KOTOMO_REQUIRE_MOZC=1` is set.

### Build Commands

```bash
# 1. Initialize engine and schema submodules
git submodule update --init --recursive

# 2. Prepare Boost headers, prebuilt Chinese schemas, and Android Mozc libraries
scripts/fetch-boost.sh
scripts/prebuild-rime.sh
scripts/build-mozc.sh --abi arm64-v8a --abi x86_64

# 3. Compile the cross-language lexicon (cross.klx) and static collocation index (collocations.kcol)
java -Xmx4g lexicon/CrossLexicon.java
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol

# 4. Run checks and assemble ABI-split APKs (enforcing all prebuilt assets)
KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 KOTOMO_REQUIRE_LEXICON=1 \
  ./gradlew check assembleDebug assembleRelease
```

APK outputs are written to `app/build/outputs/apk/{debug,release}/`. For host C++ unit suites, conversion corpus evaluation, release signing (`key.properties`), and emulator setup, see [doc/en-us/development.md](doc/en-us/development.md).

## Network Access & Privacy

Typing in Kotomo works **100% offline**. Nothing you type — keys, compositions, candidates, learned readings, clipboard items, or AI prompts — is ever logged, uploaded, or included in telemetry, and Android cloud backup is disabled (`allowBackup="false"`). In password fields, fields requesting `IME_FLAG_NO_PERSONALIZED_LEARNING`, per-app no-learning apps, and incognito mode, Kotomo records zero learning or history.

Kotomo asks before using the network for downloads, scheduled updates or sync.
- **Dictionaries and emoji** use GitHub (`api.github.com`, `github.com`, `release-assets.githubusercontent.com`, `raw.githubusercontent.com`). Additional dictionaries use `kaikki.org`, `sudachi.s3.ap-northeast-1.amazonaws.com` and `nlftp.mlit.go.jp`. Automatic updates for installed packs are selected by default and require acceptance of the network notice. They can be disabled globally or per pack.
- **Google ML Kit & Android AICore** when you tap **Download** for offline translation models, handwriting ink models, or on-device Gemini Nano models (ML Kit's SDK may send its own operational diagnostics as documented in [upstream.md](doc/en-us/upstream.md#ml-kit)).
- **User-configured HTTPS WebDAV** only if you set up and confirm your own WebDAV server in **Settings › Backup and sync**.

For complete details on local storage files and encryption, see [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

## Documentation

- **For Users**: [User Guide](doc/en-us/user-guide.md) · [Dictionaries](doc/en-us/dictionaries.md) · [Clipboard & Verification Codes](doc/en-us/clipboard.md) · [Writing Help & Translation](doc/en-us/ai.md) · [Backup & Sync](doc/en-us/backup.md) · [Privacy Policy](PRIVACY_POLICY.md)
- **For Developers**: [Engine ↔ App Contract](doc/en-us/engine-contract.md) · [Lexicon & Collocation Formats](doc/en-us/lexicon-format.md) · [Settings & Storage Formats](doc/en-us/settings-format.md) · [Architecture Decisions](doc/en-us/decisions.md) · [Package & Module Index](doc/en-us/functions/INDEX.md) · [Platform Notes](doc/en-us/platform-notes.md) · [Development](doc/en-us/development.md)
- **Upstream & Legal References**: [Upstream Contracts](doc/en-us/upstream.md) · [Third-Party Inventory](doc/en-us/third-party.md) · [Translation Guide](doc/en-us/translation-guide.md) · [Version History](doc/en-us/version-history.md)
- **中文文档**: [文档首页](doc/zh-cn/README.md) · [用户指南](doc/zh-cn/user-guide.md) · [引擎契约](doc/zh-cn/engine-contract.md) · [开发指南](doc/zh-cn/development.md)

## Acknowledgements

Kotomo's interaction design draws inspiration from the following input methods. Kotomo is an independent project — not affiliated with, endorsed by, or authorized by any of them — and uses none of their code, dictionaries, icons, sounds, or themes:

- **[玛嗒玛嗒 (Madamada)](https://madamada.catchingnow.com/)** and its developer (*special thanks*) — Inspiration for Chinese-speaker-friendly Japanese input: typing Japanese kanji from Chinese pinyin and katakana from English, continuous trilingual mixed sentences, candidate readings, verb conjugation and keigo switching, categorized Japanese dictionaries, vocabulary bookmarks, and city color themes.
- **[Gboard](https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin)** — Modern Android keyboard layouts, touch ergonomics, candidate bar interactions, multilingual typing, emoji search, and input-field adaptation.
- **[Microsoft Pinyin](https://support.microsoft.com/windows/microsoft-simplified-chinese-ime-9b962a3b-2fa4-4f37-811c-b1886320dd72)** — Fuzzy pinyin, long-sentence conversion, frequency learning, double pinyin, `u`/`v` helper modes, and pinyin correction.
- **[Sogou Pinyin (搜狗输入法)](https://shurufa.sogou.com/)** — Context prediction, key correction, dictionary management, candidate actions, and theme customization.
- **[Microsoft SwiftKey](https://www.microsoft.com/swiftkey)** — Multilingual prediction, English correction, smart spacing, clipboard workflow, and gestures.
- **[Google Japanese Input](https://www.google.co.jp/ime/) / [Mozc](https://github.com/google/mozc)** — Romaji and kana–kanji conversion, bunsetsu resizing, Japanese dictionaries, and completion prediction.

Kotomo builds on open-source engines and datasets including **[librime](https://github.com/rime/librime)**, **[Mozc](https://github.com/google/mozc)**, **[HeliBoard](https://github.com/HeliBorg/HeliBoard) / AOSP LatinIME**, **[OpenCC](https://github.com/BYVoid/OpenCC)**, **[rime-ice](https://github.com/iDvel/rime-ice)**, **JMdict (EDRDG)**, **CC-CEDICT**, **Unicode / CLDR / Unihan**, and **Noto Color Emoji**.

## License

Kotomo is licensed under [GPL-3.0](LICENSE). Third-party libraries, dictionary datasets, and font assets keep their respective licenses and attributions documented in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [doc/en-us/third-party.md](doc/en-us/third-party.md). Product names are trademarks of their respective owners; Android is a trademark of Google LLC.
