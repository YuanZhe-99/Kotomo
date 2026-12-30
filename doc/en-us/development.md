# Development

Kotomo builds and runs verification suites across **Linux**, **macOS**, and **Windows (with WSL2)** development hosts, producing ABI-split Android APKs for `arm64-v8a` and `x86_64`.

## Requirements

- **JDK 21+**: Used by `CheckDocs.java`, the Java lexicon/dictionary pipelines, Gradle, and Mozc's Bazel build. Set `JAVA_HOME` to a full JDK distribution containing `include/` JNI headers (the embedded JetBrains Runtime inside Android Studio omits `include/`, so point `JAVA_HOME` at a standard OpenJDK/Temurin install when building native host targets).
- **Android SDK & NDK**: Platform `37.2`, Build-Tools `37.0.0`, NDK `30.0.16248370`, and CMake `4.4.5` (matching `build-lock.json`), discovered via `ANDROID_HOME` (or `sdk.dir` in an ignored `local.properties`). The Gradle Wrapper (`./gradlew` / `gradlew.bat`) downloads and SHA-256-verifies Gradle `9.9.4` automatically.
- **Host C++ & data build tools**: CMake, Ninja, a C++17/C++20 compiler (`gcc` or `clang`), Python 3, `rsync`, `curl`, `tar`, and `sha256sum` (natively on Linux/macOS, or inside WSL2 Linux on Windows).
  - **Mozc Android cross-builds**: `scripts/build-mozc.sh` downloads its pinned Bazelisk (`v1.31.0`) and Android NDK r29 into `build/mozc/` without installing anything system-wide. Building Android `libkotomo_mozc.so` (`--abi arm64-v8a --abi x86_64`) requires an `x86_64` Linux or macOS host because upstream NDK r29 provides host toolchains for those platforms only; `--abi host` also runs on `aarch64` Linux (including Windows ARM64 WSL2).
- **Android Emulator & physical devices**: An API 36/37 `arm64-v8a` or `x86_64` (16 KB page size) emulator image for UI layout and instrumentation suites, and a physical Android device for input latency, memory, and AICore hardware checks.

## Commands

The Gradle wrapper and version catalog select Gradle, plugins and Android libraries. `build-lock.json` records the compatible SDK, app NDK, CMake, Java, Bazelisk, native sources and dictionary inputs. Mozc uses its own NDK revision. Dependency maintenance uses Python 3.11 or later. `check` discovers stable candidates without editing the checkout. `verify --offline` checks the wrapper, catalog, submodules and verified caches. `update` previews a selected change and requires `--apply` to write it. Review the diff, licenses and compatibility before accepting the change and rerun the complete corpus. Rolling downloads must still match the recorded digest.

```bash
python3 scripts/deps.py check
python3 scripts/deps.py verify --offline
python3 scripts/deps.py update --source coreKtx
python3 scripts/deps.py update --source coreKtx --apply
```

`verify --offline --build-only` checks inputs used by the build generators. Omit `--build-only` to include the downloadable pack fixtures and reference extracts. The updater edits Maven aliases, the Gradle distribution and digest, and app NDK, Build Tools or CMake revisions. Engine commits, data archives, codec hashes and Android API levels require a separate review. The proofreading and rewriting artifacts use their shared preview until both publish a compatible stable version. The check also compares the Wanxiang archive digest and the publication dates of both Kaikki extracts.

`scripts/fetch-mozc.sh` verifies the three pinned local files before any download. When rebuilding locally is impractical, it can use a successful main build with matching Mozc inputs and expected file hashes. A missing or unverified artifact requires a fresh build on a supported host. CI authenticates its own same-run outputs separately from older local binary hashes.

### Full Build from a Fresh Clone

Run the steps below in order from the repository root so every prebuilt engine library and uncompressed binary asset is staged before assembling APKs:

```bash
git submodule update --init --recursive

# 1. Fetch Boost headers, precompile librime Chinese schemas, and build Mozc for Android
scripts/fetch-boost.sh
scripts/prebuild-rime.sh
scripts/build-mozc.sh --abi arm64-v8a --abi x86_64

# 2. Generate and compile the cross-language lexicon (cross.klx) and collocation index (collocations.kcol)
java -Xmx4g lexicon/CrossLexicon.java
java lexicon/CheckSamples.java
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol

# 3. Run unit tests, lint, and assemble debug + R8 release APKs (enforcing all prebuilt assets)
KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 KOTOMO_REQUIRE_LEXICON=1 \
  ./gradlew check assembleDebug assembleRelease
```

`BuildEnglishDict.java`, `EmojiData.java`, `BuildJpDict.java` and `StudyData.java` run automatically as Gradle tasks during `assembleDebug` and `assembleRelease` (using cached, SHA-256-verified downloads under `.deps/`). The study indexes use `lexicon/study.tsv` and the same pinned CC-CEDICT file as emoji generation. To regenerate the compact TSV, follow the extraction instructions in `lexicon/StudyData.java` with the exact local source versions in `build-lock.json`. Ordinary builds do not download Wiktionary dumps. When `KOTOMO_REQUIRE_*` environment variables are omitted, Gradle warns and continues if `build/mozc-prebuilt`, `build/rime-prebuilt`, or `build/lexicon/*.{klx,kcol}` is absent, allowing quick UI development without full native prebuilds.

### Verification and Host Testing Commands

```bash
java tool/CheckDocs.java                                # verify doc/en-us and doc/zh-cn parity and links
./gradlew check                                         # run JVM unit tests and Android Lint
./gradlew connectedDebugAndroidTest                     # run instrumentation tests on an attached emulator/device

# Standalone Java asset & lexicon tools (--offline reuses verified .deps/ archives only)
java tool/BuildEnglishDict.java                         # build main_en_us.dict via AOSP dicttool
java lexicon/EmojiData.java                             # build trilingual emoji.tsv
java lexicon/BuildJpDict.java                           # build bundled Japanese dictionary jp_dict.kdic
java -Xmx4g lexicon/CrossLexicon.java                   # build pinyin-ja.tsv and en-ja.tsv
java lexicon/CheckSamples.java                          # verify positive and negative cross-language samples
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol

# Native host engine tests
cmake -S core/rime -B build/host/rime -G Ninja && cmake --build build/host/rime && ctest --test-dir build/host/rime -V
sh core/english/tests/run-host.sh
scripts/build-mozc.sh --abi host
cmake -S core/mixed -B build/host/mixed -G Ninja && cmake --build build/host/mixed && ctest --test-dir build/host/mixed

# Inspect one Mixed-mode sentence conversion with piece breakdown and calibrated costs
build/host/mixed/kotomo_mixed_corpus . --convert "chidai ni kai ni ikou"

# Run the full conversion corpus, sequence replay, and calibration/holdout checks
tests/conversion/run.sh                                 # compare against committed baselines (--update accepts new baselines)
KOTOMO_PACKS=1 tests/conversion/run.sh                  # also convert every downloadable dictionary pack from .deps/
```

For the optional pack run, place the files named in `build-lock.json` under `.deps/<source>/` using the final filename of each path. Use `.deps/catalog/` for the shared archives and reference exports. `DictionaryPacksTest` checks the SHA-256 digests, converts each input pack and queries the English and Japanese indexes. `JpRefDictTest` covers KANJIDIC2, Kanjium and both Japanese headings from Chinese Wiktionary. `StudyLexiconTest` checks the other four Kaikki downloads and all six bundled lookup directions. These tests use the cached public data offline.

Tomoshi uses Android SQLite. On a test device with the debug app and instrumentation APK installed, copy the verified `tomoshi-dict-open.db.zst` to the app's private cache as `catalog-test-tomoshi.db.zst` using `adb shell run-as com.yuanzhe.kotomo`. Run `com.yuanzhe.kotomo.dictionary.CatalogDeviceTest` and delete the staged file afterwards. Without this fixture the Tomoshi test skips. The scheduling test checks Android's persisted job and restores its previous configuration.

### Conversion Corpus and Holdout Architecture

`tests/conversion/run.sh` builds the host native libraries (`libkotomo_rime.so`, `libkotomo_english.so`, `libkotomo_core.so`), compiles `cross.klx` and `collocations.kcol`, and evaluates conversions through two complementary paths:
1. **App JVM route (`ConversionCorpusTest`).** The JVM loads all four host libraries and types Mixed inputs key by key through `engine/Core.kt` and `ime/Candidates.kt`. It compares every row against `tests/conversion/baseline.tsv`, including fuzzy and double pinyin, regional scripts, nine-key layouts and emoji placement. `SequenceReplayTest` checks learning, decay, first-stage recall and both stages of `tests/conversion/context.tsv` with empty, sentence-ended and private controls. The suite also runs `FuzzyRimeTest`, `DictionaryRimeTest` and `DictionaryPacksTest`.
2. **Standalone coordinator route (`kotomo_mixed_corpus`)**: Evaluates `corpus.tsv` against `tests/conversion/baseline-mixed.tsv`, verifies strict physical isolation and the SHA-256 lock (`holdout.sha256`) between `calibration.tsv` and `holdout.tsv`, runs `calibration.tsv` with five-category mechanistic failure attribution (`lattice_missing_edge`, `beam_pruned`, `finish_truncated`, `ranked_too_low`, `display_reranked`, plus `negative_too_high`), and evaluates `holdout.tsv` in `--summary-only` mode so individual holdout rows are never tuned by hand.

`replay.tsv` contains public synthetic examples. The host compares typing, deleting and retyping against a fresh conversion of every prefix, including the initial and refined lists. `build/conversion/replay-metrics.tsv` reports the first key count that reaches the top three, later exits, top-choice changes, and engine and displayed ranks. `--explain` on `kotomo_mixed_corpus` also shows the input ranges, origins and costs. Host ranks describe the logical list. Only device tests can establish which entries fit on screen. `unseen.tsv` is a separate checksum-locked evaluation split with disjoint inputs, stems and patterns. Its report gives aggregate metrics by mode. Keep it out of calibration.

Any baseline `PASS` regressing or any newly added corpus row failing terminates `run.sh` with a non-zero exit code. `tests/conversion/calibrate.sh --fit` (`fit_calibration.py`) fits L2-regularized `CalibrationTable` weights exclusively on `calibration.tsv` and refuses `holdout.tsv`.

`build/host/mixed/kotomo_mixed_corpus "$PWD" --bench-stages` replays synthetic typing and deletions at zero and 2,000 learned entries. It reports queries, decoding, language-specific finishing, ranking and total time by input length and stage. These timings describe the host. `LatencyTest` measures queued work, completed and superseded refinement, and actual candidate drawing separately. `NativeStressTest` runs with an inactive test keyboard and accepts `-e longReplay true` for a 30-minute run without an editor.

## Emulator

```bash
emulator -avd <avd> -no-snapshot &
adb install -r app/build/outputs/apk/release/app-x86_64-release.apk
adb shell ime enable com.yuanzhe.kotomo/.ime.KotomoService
adb shell ime set com.yuanzhe.kotomo/.ime.KotomoService
adb shell settings put secure show_ime_with_hard_keyboard 1
```

Many emulator profiles report an attached hardware keyboard by default, which causes Android to hide soft keyboards until `show_ime_with_hard_keyboard` is set to `1`. Emulator runs validate layouts, UI flows, and functional logic; physical devices are required for latency, memory, and on-device AI hardware verification.

`FieldTypingTest#rotationPreservesJapaneseInspection` opens the Japanese word panel, changes the display, checks the composing span and selected expression, then inserts once. It rotates by default. On a dedicated emulator, pass `-e resizeTo 2200x1850` to test a round trip through a wider window. On a foldable with no active state override, use `adb shell cmd device_state print-states` to find the other display state and pass its numeric ID as `-e foldState <id>`. The test resets the emulated state on exit. Only physically folding the device exercises its hinge and cover-screen policies.

`PanelDeviceTest` accepts the same display arguments. It checks the selected translation direction, current-app section and clipboard privacy sheet across the transition. Moving the selection must dismiss the old translation. The tests disable clipboard capture in their test profile and use no model downloads. Run `TranslateTest` separately on a disposable profile to exercise download consent, replacement and undo.

With another keyboard selected, run `EngineSessionTest` for native teardown and startup across service instances. `NativeStressTest` replays synthetic Chinese, English and Japanese input on an isolated profile without opening an editor. The instrumentation argument `-e longReplay true` extends the replay to 30 minutes. It reports engine time in microseconds and process PSS in KiB. `-e extendedEdits true` also measures long pinyin input, backspace, segment selection and undo with zero and 2,000 learning entries. Use `LatencyTest` for key-to-draw timing and `KeyboardPerformanceTest` for 100 visibility cycles. See [device timing and display handoff](../../tests/device/performance.md) for conditions and commands.

On a dedicated debug profile, `AiDeviceTest` exercises the preview and transfer controls with synthetic input. Use `-e expectNoNano true` on an unsupported emulator. On an unlocked device with AICore, `-e liveNano true` explicitly enables the foreground inference test. It exercises all six Chinese actions across both scripts, including literal preservation, line breaks and the length of expanded and shortened text. It checks the installed models without initiating downloads and reports status without the prompt or response. Inspect linguistic quality separately using the [device checklist](../../tests/device/checklist.md).

## Release signing

`assembleRelease` signs APKs when an ignored `key.properties` file is present at the repository root:

```properties
storeFile=/absolute/path/to/kotomo-release.p12
storePassword=…
keyAlias=…
keyPassword=…
```

Use forward slashes in `storeFile`. When `key.properties` is absent, Gradle produces `app-<abi>-release-unsigned.apk` rather than falling back to a debug key, ensuring release artifacts are never accidentally signed with a debug certificate. Never commit keystores or `key.properties`.

## Continuous integration

`.github/workflows/build.yml` checks `main` pushes, pull requests and manual runs. Only a change confined to the documented Markdown allowlist can skip compilation. Both sides of renames count. Changes to version histories, unknown paths, missing bases and manual runs require a complete build. Only superseded pull request runs are cancelled.

| Job | What it runs |
|---|---|
| `classify`, `docs` | Read the lock and change set, check documentation parity and test the workflow helpers. |
| `mozc` | Verify a cache keyed by engine, glue, compiler, tools, patches and ABI. Quarantine mismatches and rebuild. The same run supplies both host and Android consumers. |
| `data` | Generate the Chinese, English, emoji, regional and cross-language data from verified inputs. Verify the artifact digest again on receipt. |
| `native`, `host` | Start Rime and English tests independently. The host job runs the coordinator tests and verifies the application and native corpora. |
| `android` | Build both ABIs without release credentials. Record actual unit test counts, lock and output digests, version, commit, run and attempt. Archive the two unsigned R8 APKs, mapping and reports. |
| `Result` | Reject missing jobs, unexpected skips, cancelled runs and empty test suites. |

`.github/workflows/release.yml` accepts annotated version tags on the main history. It verifies both release notes, version order and the latest successful full push run for the exact commit. It waits for an early tag and can re-run an expired build. Signing receives only the verified unsigned APKs and runs separately from repository scripts. The previous release certificate, ZIP alignment, native libraries, six uncompressed study indexes and notices must match expectations. A draft may resume only with matching metadata and assets. Publication verifies the remote tag and both downloads again. A manual run produces a bilingual preview without signing or publishing. `upstream.yml` reports new versions without writing to the repository. Device tests remain local.

For local checks run `python3 -m unittest discover -s .github/scripts` and `python3 .github/scripts/release.py preview`. To preview the actual two APKs, run `python3 .github/scripts/release.py prepare` after `assembleRelease`, with `ANDROID_HOME` set and no local signing file. Retain the verified `.deps/` cache when a publisher replaces a rolling archive such as CC-CEDICT.

## Testing principles

- Write table-driven tests verifying observable product contracts, binary codecs, privacy boundaries, and error-prone state transitions.
- Every bug fix includes a regression test, and every conversion fix adds positive and negative rows to the conversion corpus.
- Do not write brittle tests coupled to exact UI copy or private internal fields.
- Report latency, memory, and hardware AI checks only from real runs, naming the device, Android version, and build type (`debug` vs. R8 `release`).
