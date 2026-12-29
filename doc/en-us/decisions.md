# Decisions

Architecture Decision Records (ADRs) documenting Kotomo's core technical choices, their rationale, trade-offs, and the conditions under which they would be revisited.

| ID | Decision | Status |
|---|---|---|
| ADR-001 | Engines: `librime`, Mozc, and AOSP LatinIME's suggestion core | Accepted |
| ADR-002 | `librime` is driven through its session and prism APIs without plugins | Accepted |
| ADR-003 | Mozc is built with its own Bazel workspace into a standalone shared library | Accepted |
| ADR-004 | One shared library per engine, exporting only JNI entry points | Accepted |
| ADR-005 | The keyboard and candidate bar are custom Canvas Views; panels and Settings use Compose | Accepted |
| ADR-006 | Chinese schema data is precompiled at build time; on-device redeploys run in `:deploy` | Accepted |
| ADR-007 | Network permissions merged from ML Kit are accepted under strict offline-typing rules | Accepted |
| ADR-008 | The mixed-input coordinator is a fourth library calling engines via C function tables | Accepted |
| ADR-009 | Engine ↔ app snapshots use a custom versioned compact binary format | Accepted |
| ADR-010 | Mixed mode uses the native coordinator; Space and Enter behaviors are configurable per mode | Accepted |
| ADR-011 | Optional dictionaries download directly from upstream authors and convert on device | Accepted |
| ADR-012 | Optional password protection seals user dictionary files while keeping runtime tables usable | Accepted |
| ADR-013 | Optional encryption of Mixed-mode learned readings uses an Android Keystore key | Accepted |
| ADR-014 | Handwriting uses ML Kit on-device digital ink recognition | Accepted |
| ADR-015 | Voice typing uses Android's system on-device `SpeechRecognizer` exclusively | Accepted |
| ADR-016 | Chinese mode uses `librime` near-key search rather than touch-coordinate proximity | Accepted |
| ADR-017 | Chinese writing and Japanese word explanation use the on-device Gemini Nano Prompt API | Accepted |

## ADR-001 Engines

**Decision.** Chinese conversion uses `librime` with the `luna_pinyin` schema (`rime-luna-pinyin`, LGPL-3.0) augmented at build time with high-frequency modern vocabulary (`weight ≥ 100`) from `rime-ice` (`8105`, `base`, `ext`) via `tool/BuildRimeDict.java`. Japanese conversion uses Mozc with custom C++ converter glue. English correction and prediction use AOSP LatinIME's native suggestion core as maintained by HeliBoard, paired with the Leipzig/AOSP `en_US` dictionary. Simplified, Traditional, Taiwan, and Hong Kong script conversions use OpenCC.

**Why.** Each engine is the mature open-source standard for its language and compiles cleanly for Android NDK targets ([upstream.md](upstream.md)), letting Kotomo focus its custom C++ engineering on the trilingual candidate lattice, cross-language lexicon, and calibrated whole-sentence decoder.

For Chinese, the unaugmented `luna_pinyin` dictionary misses common modern expressions such as `大模型` and `松弛感`. To compare it with the bundled vocabulary, stage the same schemas with `core/rime/stage-data.cmake` in a separate directory and run `kotomo_rime_prebuild` without the vocabulary merge. Use fresh user profiles and the same conversion corpus, spelling rules, emoji index and language weights for both builds. Check the ranks of existing words as well as coverage of new words and unwanted suggestions.

**Reopens when.** Corpus benchmarks demonstrate a clearly superior open-source schema or engine, or an upstream stops receiving maintenance.

## ADR-002 librime through its session API

**Decision.** `core/rime/` drives `librime` through `rime_api.h` (`process_key`, `set_input`, candidate iteration, `select_candidate`, `get_commit`) and memory-maps the deployed schema's `Prism` double-array trie directly (`rime_spellings.h`) for prefix syllable segmentation, without registering custom `librime` plugins.

**Why.** Sub-millisecond prefix queries (`~0.2 ms` on host) and direct read-only prism lookups give the mixed-input coordinator exact parity with Chinese mode's active fuzzy and double-pinyin rules without patching `librime` internals.

**Reopens when.** The coordinator requires internal `librime` lattice edges beyond N-best phrase weights and provenance, or on-device per-span latency exceeds budget.

## ADR-003 Mozc's build

**Decision.** Mozc and Kotomo's C++ glue (`core/mozc/`) build inside a staged copy of Mozc's Bazel workspace via `scripts/build-mozc.sh` (`--nocheck_visibility`), producing 16 KB page-aligned `libkotomo_mozc.so` binaries and `mozc.data` staged under `build/mozc-prebuilt/` and verified against `build-lock.json`. The `third_party/mozc` submodule stays completely unmodified.

**Why.** Mozc supports only Bazel, and converter-level APIs required for mixed-sentence `FIXED_VALUE` pinned spans (`Converter::ApplyConversion`, `DictionaryInterface::LookupExact`) are internal Bazel targets unreachable outside Mozc's workspace.

**Reopens when.** Upstream Mozc publishes an embeddable CMake/converter library target, or Bazel build times become prohibitive in CI.

## ADR-004 One library per engine

**Decision.** `libkotomo_rime.so`, `libkotomo_mozc.so`, and `libkotomo_english.so` ship as separate 16 KB page-aligned shared libraries, each restricted by a linker version script so **only** its `Java_com_yuanzhe_kotomo_engine_*` JNI functions are exported.

**Why.** `librime` links Boost, LevelDB, marisa-trie, yaml-cpp, and OpenCC, while Mozc links Abseil and Protocol Buffers via Bazel. Strict symbol isolation prevents ODR and ABI collisions across C++ dependencies.

**Reopens when.** Never unless all engines share a single hermetic build system and C++ dependency graph.

## ADR-005 Views and Compose

**Decision.** The latency-critical keyboard surface (`KeyboardView`) and `CandidateBar` are custom Android `View` subclasses drawn directly onto a `Canvas`. Secondary overlays (emoji, clipboard, all-candidates, segment editing, Japanese dictionary/conjugation, quick settings, translate, handwriting, voice) and the Settings app use Jetpack Compose with Material 3 (`KotomoService` attaches the required `LifecycleOwner` and `SavedStateRegistryOwner` to the IME window).

**Why.** Hardware measurements on foldable devices showed custom Canvas key drawing completing at `p95 19–21 ms` versus `~73 ms` first-frame composition startup for a rich Compose panel — ideal for on-demand panels, too slow for per-keystroke feedback.

**Reopens when.** Profiling shows any surface missing its frame-time budget.

## ADR-006 Prebuilt Chinese data and a separate deploy process

**Decision.** Release and CI builds precompile `librime` prism and table binaries on Linux (`scripts/prebuild-rime.sh`) so fresh installs unpack and start typing immediately without an initial compilation stall. Whenever on-device schema compilation is required (fuzzy pinyin, double pinyin, toggling Chinese key correction, or enabling large compiled dictionary packs), `RimeDeployService` runs inside a separate `:deploy` Android process into a staging directory and atomically swaps the finished build into the running keyboard.

**Why.** A full `librime` deployment takes `5–15 s` and `~294 MB` peak RSS while blocking active sessions in the deploying process; isolating `:deploy` keeps typing uninterrupted and protects the main IME heap.

**Reopens when.** `librime` gains incremental non-blocking in-process prism updates.

## ADR-007 Network permissions from ML Kit

**Decision.** Kotomo declares `ACCESS_NETWORK_STATE` for network-constrained Android jobs and `RECEIVE_BOOT_COMPLETED` for persistence across restarts. ML Kit contributes `INTERNET` and AICore service binding through manifest merging. Kotomo uses HTTPS for approved dictionary and font downloads, consented updates to installed dictionaries and user-configured WebDAV sync.

**Why.** Keeps on-device translation, handwriting ink recognition, and Gemini Nano writing help available in the standard APK while preserving strict offline-by-default typing guarantees documented in `PRIVACY_POLICY.md`.

**Reopens when.** A purely FOSS flavor without proprietary ML Kit dependencies (for example, an F-Droid build variant) is requested.

## ADR-008 Where the coordinator lives

**Decision.** The mixed-input coordinator (`core/mixed/`) compiles into a fourth standalone shared library, `libkotomo_core.so`, linking no language engine directly. At startup, `Rime.api()`, `Mozc.api()`, and `English.api()` each return a pointer to a versioned static struct of plain C function pointers, which `Core.open` passes into `libkotomo_core.so` (`core/mixed/device/api_engines.h`).

**Why.** Placing the coordinator in Kotlin would require multiple JNI crossings and managed-heap allocations per keystroke; merging all C++ engines into one `.so` would break ADR-003 and ADR-004. Passing versioned C function pointers preserves strict symbol isolation, achieves one JNI crossing per key, works identically in the host JVM conversion corpus, and degrades gracefully if an engine library is omitted.

**Reopens when.** Cross-library indirect C calls ever encounter platform CFI/linker restrictions on future Android releases.

## ADR-009 The snapshot format

**Decision.** Requests (`"KR"`) and snapshots (`"KS"`) cross JNI as a hand-written, bounds-checked little-endian binary wire format ([engine-contract.md](engine-contract.md)), tagged with monotonic `generation` and `stage` numbers.

**Why.** Eliminates per-key JSON serialization overhead and avoids linking a second copy of `protobuf-lite` alongside the private copy inside `libkotomo_mozc.so`, while keeping the codec under a couple hundred lines of verified C++ and Kotlin.

**Reopens when.** Schema complexity outgrows flat fixed-order records, at which point a zero-copy or schema-compiled binary format can replace the wire body behind a bumped `kContractVersion`.

## ADR-010 Basic Mixed mode, the space key and Enter

**Decision.** Mixed mode runs directly on the native C++ whole-sentence coordinator rather than a Kotlin word-level merger, and composing-time **Space**, **Enter**, and **Long-press Enter** behaviors are independently configurable per mode (`mixed`, `chinese`, `japanese`):

| Mode | Default Space (`<mode>.space`) | Default Enter (`<mode>.enter`) | Default Long-Press Enter (`<mode>.enter_long_press`) |
|---|---|---|---|
| Chinese | `commit_first` (also `next`) | `shown` (also `first`) | `first` (also `shown`, `off`) |
| Japanese | `next` (also `commit_first`) | `shown` (also `first`) | `first` (also `shown`, `off`) |
| Mixed | `separate` (also `commit_first`, `next`) | `first` (also `shown`) | `shown` (also `first`, `off`) |

**Why.** Mixed-sentence typing (`chidai ni kai ni ikou`) requires Space to mark word boundaries without prematurely committing partial words, whereas traditional Chinese and Japanese users expect `commit_first` and `next` respectively. Pairing short-press and long-press Enter gives one-gesture access to both top-candidate conversion and literal raw letters.

**Reopens when.** Japanese single-language mode migrates onto the coordinator and gains internal space-separated boundary hints.

## ADR-011 Dictionaries straight from their sources

**Decision.** Kotomo fetches dictionary releases and raw files directly from publishers over HTTPS. It checks published GitHub digests and pinned file hashes, then converts data locally. Large Chinese packs compile in `:deploy`. English and Japanese packs use separate memory-mapped indexes. A persisted Android job checks eligible installed dictionaries only after the user accepts a notice that covers scheduled updates.

**Why.** Requires zero server infrastructure, keeps downloadable dictionaries as fresh as upstream releases, and runs the exact same Kotlin conversion and validation pipeline exercised by host tests.

**Reopens when.** Upstream repository layouts change or Japanese/English runtime user tables require precompiled binary dictionary formats too expensive to build on mobile hardware.

## ADR-012 Password protection of the person's dictionary

**Decision.** An optional password-protection switch seals `user.kenc`, `user.prev.kenc`, and exported dictionary files using `PBKDF2-HMAC-SHA256` (600,000 iterations, 16-byte salt) and `AES-256-GCM` (`KDIC` container v1). After an IME process restart, the Settings dictionary view starts locked while plain `librime` runtime tables (`custom_phrase.txt`, `kotomo_low.txt`) from the last unlock stay in private storage so typing continues; tapping **Lock now** wipes those runtime tables immediately until the next password unlock.

**Why.** Protects backups, exports, and full metadata at rest without forcing the user to type a master password every time Android recycles the background `InputMethodService` process.

**Reopens when.** Users request a strict "lock runtime typing on every process restart" option or hardware Keystore sealing alongside password exports.

## ADR-013 Optional encryption of the learned readings

**Decision.** An optional switch (`privacy.learned_encrypted`) seals Mixed mode's learned readings at rest in `files/keyboard/learned.kenc` (`KLRN` container v1) using the non-exportable Android Keystore `AES-256-GCM` key `kotomo_learned`, while still allowing explicit plain-JSON export and merge-validated import from **Settings › Privacy › See what was learned**.

**Why.** Learned readings are read and updated automatically during everyday typing, so a hardware-backed Keystore key encrypts data at rest transparently across IME restarts without interactive password prompts.

**Reopens when.** An additional password-encrypted export option for standalone learned-reading files is requested (full `.kbak` backups already support password encryption).

## ADR-014 Handwriting with ML Kit's digital ink recognition

**Decision.** Chinese (`zh-Hani-CN`, `zh-Hani-TW`, `zh-Hani-HK`) and Japanese (`ja`) handwriting — both in the keyboard's Handwriting panel and via Android 14+ direct-in-field stylus handwriting — uses ML Kit's on-device `digital-ink-recognition` library, downloading ~20 MB per-language models only upon explicit user request.

**Why.** Provides multi-character line recognition with preceding-character context (`RecognitionContext`) without bundling 20+ MB of static model weights into every base APK or introducing unverified model licenses.

**Reopens when.** An open-source CJK stroke recognizer with permissively licensed, high-accuracy multi-character models becomes available (or for an ML-Kit-free build variant).

## ADR-015 Voice typing through Android's on-device speech recognition

**Decision.** Voice typing uses Android 12+'s `SpeechRecognizer.createOnDeviceSpeechRecognizer` exclusively, requesting `RECORD_AUDIO` only when the user opens the Voice panel and triggering system offline model downloads (`triggerModelDownload` on Android 13+) only after user confirmation. Cloud-streaming speech recognizers are never called.

**Why.** Keeps audio strictly on the device inside the OS speech service without adding 100+ MB of bundled acoustic models to the APK.

**Reopens when.** An optional bundled open-source offline recognizer (such as `sherpa-onnx` or `whisper.cpp`) with audited model licensing is chosen for devices lacking system on-device speech support.

## ADR-016 Chinese mode corrects neighbouring keys with librime's search, not by touch position

**Decision.** Full-pinyin Chinese mode enables `librime`'s built-in QWERTY neighbour search (`translator/enable_correction`, controlled by `chinese.key_correction`, default `true` and baked into prebuilt shared data via `core/rime/data/kotomo_fuzzy.yaml`), listing up to four corrected readings after exact syllable matches of the same length, whereas Mixed mode performs touch-coordinate proximity correction in the coordinator.

**Why.** Chinese mode dispatches keys directly to `librime` and benefits from correcting centered neighbouring-key slips (`nohao` → `你好`) with zero extra engine passes and zero corpus regressions.

**Reopens when.** Standalone Chinese mode migrates behind the mixed-input coordinator or gains geometry-aware touch proximity.

## ADR-017 On-device Japanese word explanation through Gemini Nano Prompt API

**Decision.** When `ai.enabled` is turned on outside sensitive, direct-typing, locked, and incognito contexts, the Japanese Dictionary view (`FormsPanel` → `Dict`) offers an inline `AI Explain` pill that opens foreground `AiActivity` (`AiExplainScreen`) and queries Gemini Nano via `com.google.mlkit:genai-prompt` for meanings, usage nuances, and examples in Simplified Chinese, Traditional Chinese, English, or Japanese.

**Chinese writing.** The same foreground client handles Simplified and Traditional Chinese writing after the user selects an action. English and Japanese retain the dedicated proofreading and rewriting clients. The keyboard receives only the chosen body after confirmation.

**Why.** The dedicated APIs omit Chinese and cannot tailor explanations to the surrounding sentence. A foreground prompt can request a particular script and style without involving a network service or the typing path. Device capability checks cannot establish linguistic accuracy, so preview and undo remain essential.

**Reopens when.** Comprehensive permissively licensed Chinese–Japanese offline dictionary datasets remove the need for generative explanations, or AICore changes foreground/token constraints.
