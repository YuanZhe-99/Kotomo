# AGENTS.md

Operating guide for agents working on **Kotomo**. This file holds **only** rules about how to work
in this repository. Everything describing what the product *is* or *does* belongs in `doc/en-us/` —
see [Where to read what](#where-to-read-what).

Kotomo is a local-first Android input method for Chinese, English, and Japanese. Chinese pinyin,
English, and Japanese romaji share one keyboard, and in Mixed mode one continuous string may hold
all three (`chidai ni kai ni ikou` → `池袋に買いに行こう`) and convert as a whole sentence. Kotlin
implements the input method service, custom-drawn keyboard, candidate bar, panels, and Jetpack
Compose settings app; C++ reached through JNI implements the mixed-input coordinator over librime
(Chinese), Mozc (Japanese), AOSP LatinIME's suggestion engine (English), and OpenCC. On-device
Gemini Nano and ML Kit models are optional and run only when the user asks. Treat the user's
message as the change request: plan, implement, verify, report.

## Required workflow

1. **Treat the user's message as the modification request.**
2. **Before any edit, run both pre-flight checks — every time, not only for releases:**
   - `git fetch` every remote (`origin` and `github`) and check whether the local branch is behind
     or diverged. Resolve any divergence before starting.
   - Check all upstream engines, toolchain components, libraries, and data sources per
     [Upstream versions](#upstream-versions). If any moved, update and verify them in a dedicated
     commit first, before making the requested change.
   - Repeat both checks right before a release commit.
3. **Read in order** per [Reading order](#reading-order). While `PLAN.md` is active, identify the
   phase and gate (`PLAN.md` §6) the change belongs to; do not start work whose dependencies are
   incomplete, except where §6 allows it.
4. **Keep changes scoped.** Do not revert or disturb unrelated work in the tree.
5. **Update documentation in the same change set** per
   [Documentation standards and maintenance](#documentation-standards-and-maintenance).
6. **Verify** per [Verification](#verification).
7. **Report briefly, in English and Chinese,** with everything `PLAN.md` §13 asks: what changed,
   the commands run, each spike, gate, and corpus result as `PASS / FAIL / BLOCKED / NOT_RUN` with
   concrete evidence (device, Android version, build type), what remains unverified, the next
   blocking issue, any deviation from the plan, the current version, and the configured remotes
   (masked per [Remotes, secrets, and licensing](#remotes-secrets-and-licensing)).
8. **Ask before pushing.** The user decides when to commit for release, tag, and push.

## Reading order

When you need to understand code, read in this order and stop as soon as you have what you need:

1. **`doc/en-us/`** — start here, always: `README.md` for the documentation map,
   `functions/INDEX.md` to locate the right package or module, and the concept docs for behavior.
2. **`PLAN.md`** — while it is active, for anything not yet implemented: §0 first (current state
   and the single work queue), then architecture, composition engine, phases P0–P5, spikes S1–S8,
   gates G0–G5, conversion corpus, and acceptance.
3. **Comments in the source** — the Function Explanation Layer on each declaration.
4. **The implementation** — only when the docs and comments are insufficient, or when you must
   confirm actual behavior before changing it.

Do not jump straight to reading source bodies. Where docs and code disagree on something you are
about to change, verify against the code, then fix the docs in the same commit.

## Where to read what

| Question | Read |
|---|---|
| Current state, single work queue, and open decisions (while the plan is active) | `PLAN.md` §0, §2.5 |
| Unimplemented phases, spikes, gates, corpus targets, and acceptance criteria (while active) | `PLAN.md` |
| Documentation map and pinned upstream versions | `doc/en-us/README.md` |
| End-user installation, typing modes, Japanese tools, dictionaries, clipboard, AI, and backups | `doc/en-us/user-guide.md` |
| Package-by-package and module-by-module directory of responsibilities and entry declarations | `doc/en-us/functions/INDEX.md` |
| Engine ↔ app binary contract: request commands, versioned snapshot, stale updates, C tables | `doc/en-us/engine-contract.md` |
| Compiled cross-language lexicon (`cross.klx`) and collocation index (`collocations.kcol`) | `doc/en-us/lexicon-format.md` |
| Dictionaries: priority tiers, readings, import/export, password sealing, packs, `.kdic` stack | `doc/en-us/dictionaries.md` |
| Settings DataStore keys, defaults, themes, emoji styles, keyboard memory, bookmarks, learning | `doc/en-us/settings-format.md` |
| Clipboard history: recording rules, Keystore encryption (`KCLP`/`KCLI`), OTP codes, quick paste | `doc/en-us/clipboard.md` |
| Backups and sync: `.kbak` container, restore preview & undo (`KUND`), auto-backup, WebDAV sync | `doc/en-us/backup.md` |
| On-device AI & translation: rules, foreground `AiActivity` hand-off, word explanation, failures | `doc/en-us/ai.md` |
| Architecture decision records (ADRs): engines, builds, libraries, UI toolkit, permissions, data | `doc/en-us/decisions.md` |
| Verified upstream contracts and quirks (librime, Mozc, OpenCC, LatinIME, Android IME, ML Kit) | `doc/en-us/upstream.md` |
| Third-party code, dictionary datasets, fonts, license obligations, source audit, design credits | `doc/en-us/third-party.md`, `THIRD_PARTY_NOTICES.md` |
| Supported Android environments, OS integration, build hosts, verification scope, limitations | `doc/en-us/platform-notes.md` |
| Build prerequisites, native/data pipelines, verification commands, emulator, signing, CI | `doc/en-us/development.md` |
| Structural mirror rules and English→Chinese glossary | `doc/en-us/translation-guide.md` |
| Release changelog and historical upstream version pins | `doc/en-us/version-history.md` |
| What the released app stores, learns, and sends | `PRIVACY_POLICY.md` |
| Exact toolchain, upstream commits, data-source versions, and SHA-256 hashes each build uses | `build-lock.json` |
| Standalone UI artboards, wording, and tokens (keyboard, candidate bar, panels, settings) | `design/` (start at `design/README.md`) |

New long-lived concept docs added during development get their row in this table and in
`doc/*/README.md` in the same commit that creates them.

## Division of work

Three kinds of agents work here, following `PLAN.md` §6; a single agent may also perform all roles
in the same dependency order:

- The **engine agent** owns the C++ core (`core/`): composition, candidate lattice, decoder,
  cross-language lexicon and collocation readers, and JNI layers; upstream engines (`third_party/`,
  `patches/`) and their builds; the lexicon and data pipelines (`lexicon/`, `tool/`); the
  conversion corpus (`tests/conversion/`); and `build-lock.json` (starting with spikes S2–S6 and
  S8).
- The **app agent** owns the Android app (`app/`): the input method service, keyboard views and
  layouts, candidate bar and panels, settings, storage, clipboard, backup and sync, AI manager, and
  instrumentation and benchmark suites (starting with spikes S1 and S7).
- The **design agent** designs the keyboard, candidate bar, panels, and settings app as standalone
  screens in `design/`, using Gboard's interaction model as the keyboard reference and MyApps-UI's
  settings presentation as the settings reference. It delivers screens and wording; it never writes
  product code.
- **Boundary:** The app reaches the native engine strictly through the engine ↔ app contract (a
  Kotlin facade over `core/*/jni`: key events and commands in, versioned composition and candidate
  snapshots out), defined jointly and recorded in `doc/en-us/engine-contract.md` before the app
  depends on it. Any change to the contract updates both sides and their tests in one change set.

## Documentation standards and maintenance

**Docs are the primary artifact. Update them first, and never let them drift.** Put product and
architecture explanations in `doc/`, never in `AGENTS.md`.

### Audience, tone, and platform neutrality

- **Write for general users and external developers — never as progress reports to the
  maintainer.** Do not write status-report banners, debugging diaries, QA run transcripts, dated
  lab-notebook entries, or references to "the maintainer's machine/phone" in `README.md` or `doc/`.
- **Objective platform and host coverage.** Describe every supported Android form factor (phones,
  tablets, foldables, ChromeOS/emulators) and every development/build host (Linux, macOS, Windows
  with WSL2) objectively by its concrete OS or toolchain mechanisms and real limitations (for
  example, upstream Android NDK r29 shipping host toolchains only for `x86_64` Linux and macOS).
  Never describe one host OS as "the primary platform" or label others "experimental backends".

### Document roles and hygiene

- **Root `README.md`**: Public landing page for users and contributors — clear product summary,
  supported platforms table, grouped capabilities, installation & quick start, concise usage & CLI
  reference, source build instructions, network & privacy transparency, documentation navigation,
  acknowledgements, and license. Never paste release notes, engineering roadmaps, QA transcripts,
  or `PLAN.md` task codes into `README.md`.
- **`doc/*/user-guide.md`**: Task-oriented end-user documentation (installation, input modes &
  Mixed typing, segment editing & Japanese dictionary/conjugations, Chinese/Japanese/English tools,
  layouts/gestures/themes/hardware keyboards, dictionaries & personal learning, clipboard/AI/backup
  & troubleshooting). Update it whenever user-facing workflows or settings change.
- **Concept, architecture, and developer docs**: Authoritative, timeless specifications of
  **current** design and behavior.
  - **Integrate edits into their proper sections.** Never prepend or append raw commit or patch
    summaries to the top or bottom of a file.
  - **No inline changelog accumulation.** Do not narrate version history inside concept docs (avoid
    `"In 0.2.2..."`, `"From 0.3.0..."`, `"Upgraded in Q12..."`); historical progression belongs
    solely in `version-history.md`.
  - **`platform-notes.md`** summarizes supported Android environments, OS and form-factor
    integration details, build host specifics, automated/device verification coverage, and current
    known limitations — never dated QA run logs or historical regression diaries.
- **`doc/*/functions/INDEX.md`**: Strictly **one row per package or module** (`app/.../ime`,
  `ime/clipboard`, `engine`, `dictionary`, `backup`, `ai`, `settings`, `fieldtest`, `androidTest`,
  `core/*`, `lexicon`, `tool`, `scripts`, `tests/conversion`, `design`), stating its responsibility
  and primary entry declarations. Never add per-file rows inside a Kotlin package, multi-package
  rows, or PR/commit-scoped rows; merge new declarations into their owning package's row.
- **`PLAN.md`**: The active Chinese implementation plan lives **only** in `PLAN.md` — never copied
  into `doc/` or `README.md`, and `doc/` and `README.md` must never cite internal `PLAN.md`
  section, queue, phase, spike, gate, or test IDs (`PLAN §9.11`, `Q12-A`, `P1`, `S5`, `G1`,
  `T10-Q01`). Design decisions in `PLAN.md` change only when the user decides; record any needed
  deviation as a question to the user or as an ADR in `doc/en-us/decisions.md` where asked. When a
  phase finishes, move its long-lived contracts (engine contract, binary formats, ranking rules,
  data schemas) into `doc/` and shrink the finished `PLAN.md` sections to pointers; delete
  `PLAN.md` once the entire plan is complete.
- **`PRIVACY_POLICY.md`**: Describes what the released app stores, learns, and sends; update it in
  the same commit as anything that changes those.
- **`doc/*/version-history.md`**: Add a concise, reader-facing release entry (naming user/developer
  changes and checked upstream versions, including `"checked, unchanged"`) for each release.
  Documentation-only commits do not bump versions or create tags.

### Synchronization, anchors, and bilingual parity

- Any change to behavior, a data format (user dictionary, learning data, lexicons, themes,
  backups), the engine ↔ app contract, a ranking rule, a privacy rule, an upstream or data source,
  or a user-visible feature updates, in the **same commit**, the affected docs and the owning
  `functions/INDEX.md` row.
- Preserve existing section heading anchors referenced across docs, `version-history.md`, or source
  comments (or update all incoming links in the same commit).
- Every language directory under `doc/` (currently `en-us` and `zh-cn`) mirrors the others
  file-for-file: identical file names, heading levels in the same order, table row counts, and
  byte-identical fenced code blocks. `doc/en-us/` is authoritative; translate updates into natural,
  idiomatic Simplified Chinese in every language directory in the same commit per
  `doc/en-us/translation-guide.md`, adding new domain terms to its glossary.
  `java tool/CheckDocs.java` must pass.

## Code and UI authoring rules

**Function Explanation Layer.** Every function, method, and significant type carries a doc comment
(KDoc in Kotlin; `///` on C++ declarations in headers; Javadoc in Java) whose first sentence states
its purpose (`"Maps …"`). Non-trivial declarations add short lines as needed:

- `Inputs:` important parameters only
- `Returns:` what the caller receives
- `Side effects:` state, file, database, `InputConnection`, process, or UI effects
- `Notes:` assumptions, edge cases, the thread it runs on (main or engine), invariants enforced

Keep doc comments accurate in the same change as the code: they are the third layer of the reading
order, and a stale comment leads to a wrong change. Upstream code keeps its own comment style.

**Code guidelines** (shared across MyApps projects):

- **Do not over-scope:** Make only the changes requested or clearly necessary — no speculative
  features, flags, or configurability, and no empty modules or directories waiting for future work.
  The switches `PLAN.md` requires (each gesture, each cross-language conversion) are product
  requirements, not speculation.
- **Do not over-abstract:** No single-implementation interfaces, no builders for simple objects, no
  one-off wrapper helpers; fewer cohesive files beat many thin wrappers; keep implementation
  details private. The engine ↔ app contract is the architectural boundary required by the design;
  module maps list responsibilities, not mandatory class hierarchies.
- **Do not over-defend:** Validate strictly at true trust boundaries — JNI entry points,
  `EditorInfo` and `InputConnection` data from host apps, imported dictionaries/themes/backups,
  downloaded packages, files read from disk, and AI responses — and trust internal callers.
- **Use current language idioms:** Latest stable Kotlin (sealed types, exhaustive `when`, data
  classes, coroutines, `Flow`); C++ at the modern standard supported by the upstream engines; Java
  only for standalone build/verification tools.
- **Name concisely;** reuse existing helpers and conventions; when removing code, remove it
  completely.
- **Match data structures to read/write ratios:** Lexicons and collocation tables are read-mostly
  and compiled ahead of time (tries, sorted arrays, memory-mapped indexes); nothing on the key path
  scans a dictionary linearly or allocates per key without need.

**Upstream code.** `librime`, Mozc, OpenCC, and HeliBoard's AOSP LatinIME native core (plus any
future engine) are git submodules under `third_party/`, pinned by commit and never edited in place.
Required modifications live as numbered patch files under `patches/<upstream>/`, each stating its
reason and applied at build time. Keep patches minimal; proposing changes upstream is the user's
call. Never rename, reformat, or reorganize upstream code.

**The key path.** Touch → engine → candidate drawing never waits for disk I/O, the network, AI, a
database, or a lock held by background work. A single engine thread owns the native engines and
nothing else calls into them. Stage-0 first candidates and Stage-1 refined candidates are separate
updates, and a stale update never replaces a newer one. Latency and memory budgets (`PLAN.md` §13)
are measured on real hardware, never assumed.

**Tests.** Kotomo requires automated unit/host tests and a conversion corpus (`PLAN.md` §13),
overriding the MyApps default of writing tests only on request. Every corpus line carries an ID,
mode, input, acceptable outputs, and required rank; every fixed conversion bug adds a corpus line;
every capability includes both positive and negative cases (inputs that must *not* convert). Name
the test ID or gate covered in test comments. Do not write brittle tests for UI wording or internal
private state. Never tune the engine to pass one corpus line at the expense of others: run the full
corpus before and after every engine, lexicon, or ranking change.

**UI, localization, and branding conventions:**

- Interface copy is written in plain language for the person typing. Never surface internal engine
  codes, raw costs, internal IDs, or file paths in the keyboard or Settings (except on the
  Diagnostics page).
- All user-interface strings go through Android string resources in four languages (English,
  Simplified Chinese, Traditional Chinese, and Japanese); never scatter string literals in views.
- Layout dimensions and colors use named theme tokens rather than scattered magic numbers.
- The product name is **Kotomo** everywhere (launcher, system keyboard list, About, release
  artifacts). Reference input methods (Madamada, Gboard, Microsoft Pinyin, Sogou Pinyin, Microsoft
  SwiftKey, Google Japanese Input) inspire interaction design only: never copy their code,
  dictionaries, icons, sounds, images, or themes, and never imply affiliation or endorsement.

## Behavior contract

Do not change any of these invariants without an explicit decision from the user (`PLAN.md` §1,
§14, §15):

- **Typing works offline.** Every input mode, conversion, correction, prediction, Japanese
  dictionary lookup, and emoji suggestion works without network access, and nothing on the key path
  touches the network.
- **What is typed stays on the device.** No telemetry, analytics, or crash upload carries typed
  text, candidates, compositions, clipboard contents, or AI prompts, and logs never record them
  (lengths and timings only). Network connections happen solely for downloads the user initiates
  (dictionaries, emoji font packs, ML Kit / AICore models), sync the user enabled, or an online AI
  source explicitly enabled in the future — each disclosed before first use.
- **Sensitive fields learn nothing.** In password and other sensitive input types, in fields with
  `IME_FLAG_NO_PERSONALIZED_LEARNING`, for clips marked sensitive, in per-app no-learning mode, and
  in incognito mode: no learning, no history, no clipboard recording, no AI, and no personalized
  predictions.
- **AI is optional and never on the key path.** It is off by default and runs only when the user
  asks; every result is previewed and replaces field text only upon explicit confirmation, with
  undo. Devices without Gemini Nano retain every input feature. Any future online AI source is used
  only after explicit user opt-in and a provider-naming disclosure — never as an automatic
  fallback.
- **Original language first.** In Mixed mode, candidates in the language the input was typed in
  rank ahead of cross-language candidates unless the chosen Mixed-mode level or the user's explicit
  learning history says otherwise. Preceding context may adjust ordering on ambiguous inputs, but
  never decides alone (`ai` keeps `爱`, `AI`, `愛`, and `あい` reachable).
- **The person stays in control.** Every gesture and every cross-language conversion direction has
  its own switch. Autocorrect suggests first and replaces only where turned on, and Backspace
  immediately after a replacement undoes it. Learned items can be searched, pinned, demoted,
  blocked, deleted, or cleared synchronously. Editing one segment never silently rewrites segments
  the user already confirmed.
- **Untrusted dictionaries rank low.** Imported and LLM-generated dictionaries are strictly
  validated (schema, readings, syllable counts, duplicates, UTF-8 encoding, weights) and previewed
  before activation, and never enter high-priority ranking tables.
- **Data formats are versioned.** The user dictionary, learning data, vocabulary bookmarks,
  settings, keyboard memory, themes, and backups carry a `format_version`, preserve unknown fields,
  use UTC millisecond timestamps, and migrate reversibly; a restore never silently overwrites newer
  device data and always seals a local pre-restore undo copy first.
- **Licenses before assets.** Nothing ships without a verified license recorded in
  `THIRD_PARTY_NOTICES.md`, `doc/en-us/third-party.md`, and the in-app licenses/sources pages.
  Apple's emoji images never ship. Reference input methods are credited as design inspiration only.
- **Never claim more than was verified.** Report each verification layer and milestone gate on its
  own with the exact environment where it ran; an emulator or host benchmark never stands in for
  physical-device latency, memory, or on-device AI hardware behavior.

## Upstream versions

**Kotomo tracks the latest stable releases of its upstreams, pinned by commit and hash.** Every
change set checks:

- **Native engines and build dependencies:** `librime`, Mozc (latest tag), OpenCC, HeliBoard
  (AOSP LatinIME native core), LevelDB, `marisa-trie`, `yaml-cpp`, Boost headers, and Bazelisk —
  moved by checking out the new submodule commit (rebasing any patches in `patches/<upstream>/`) or
  updating the verified archive pin;
- **Android toolchain and libraries:** Android Gradle Plugin, Gradle, Kotlin, NDK, the newest
  stable Android platform as `compileSdk` and `targetSdk`, AndroidX / Jetpack Compose libraries,
  and ML Kit artifacts (`gradle/libs.versions.toml`, `app/build.gradle.kts`);
- **Lexicon and dictionary data sources:** JMdict (`jmdict-simplified`), Unihan, Unicode Emoji,
  CLDR (`cldr-json`), CC-CEDICT, `rime-luna-pinyin`/`rime-prelude`/`rime-essay`/`rime-stroke`,
  `rime-ice`, `rime-frost`, `fcitx5-pinyin-zhwiki`, THUOCL, SudachiDict, `mozcdic-ut`, SCOWLv2,
  Noto Emoji, Twemoji, and the Leipzig/AOSP English word list.

Moving an engine, lexicon, toolchain component, or data source must be done in its own dedicated
commit: update `build-lock.json` (and `About.kt` / `doc/*/README.md` / `doc/*/third-party.md` where
versions are listed), re-run `CheckSamples`, the full conversion corpus, and all affected tests,
and never fall back to an older upstream. At release time, record all checked versions (including
`"checked, unchanged"`) in `version-history.md`.

## Verification

```bash
java tool/CheckDocs.java
./gradlew check assembleDebug assembleRelease
cmake -S core/rime -B build/host/rime -G Ninja && cmake --build build/host/rime && ctest --test-dir build/host/rime --output-on-failure
sh core/english/tests/run-host.sh
scripts/build-mozc.sh --abi host
cmake -S core/mixed -B build/host/mixed -G Ninja && cmake --build build/host/mixed && ctest --test-dir build/host/mixed --output-on-failure
java lexicon/CheckSamples.java
tests/conversion/run.sh
```

- `"No tests executed"` is never a pass. See `doc/en-us/development.md` for full fresh-clone data
  preparation (`KOTOMO_REQUIRE_MOZC=1`, `KOTOMO_REQUIRE_RIME_PREBUILT=1`,
  `KOTOMO_REQUIRE_LEXICON=1`) and `./gradlew connectedDebugAndroidTest`.
- Run on a **physical Android device** whenever a change touches `InputMethodService`,
  `InputConnection` handling, the key path, input latency, memory, native engines, or on-device AI,
  and record the device model, Android version, and build type. An emulator covers layouts and
  functional logic only.
- Run the **entire conversion corpus** (`tests/conversion/run.sh`) whenever a change touches an
  engine, lexicon, collocation table, ranking rule, or upstream dependency; compare against the
  baselines and report any regression line by line.
- Test an **R8-minified release build** (`assembleRelease`) on an emulator or device before a
  release; JNI entry points and ML Kit classes are prime R8 failure surfaces.
- Inspect rendered **screenshots** of the keyboard and Settings whenever a change touches layout or
  theming: light and dark themes, all four UI languages (`en-US`, `zh-CN`, `zh-TW`, `ja-JP`), and
  the largest font scale (`2.0x`). Screenshots supplement, never replace, behavioral assertions.
- **Never claim "verified" without executing the check;** report using `PLAN.md` §13's structure.

## Release, versioning, and git policy

### Version bumps and release sequence

The single product version lives in `app/build.gradle.kts` (`versionName`; `versionCode` increments
with every release). The About page reads `versionName` dynamically from `PackageManager`, never
from a hardcoded string literal.

- **MyApps milestone releases:** Increment the patch version by `0.0.1` for each completed gate
  (`G0`–`G5`) or bug-fix/incremental release, or propose a minor bump (`0.1.0`) for major new
  capability milestones; the user confirms the version and decides when to release.
- **Documentation-only commits** do not bump `versionName` / `versionCode` or create git tags.
- **Atomic commits (`PLAN.md` §18):** One capability per commit with its verification results;
  never mix an upstream dependency bump, a structural refactoring, and new product behavior in a
  single commit.

Do not bump versions or create tags during ordinary work until the user confirms the release
version and pushing. Once confirmed:

1. Set `versionName` and `versionCode` in `app/build.gradle.kts`.
2. Re-check `git fetch` (`origin` and `github`) and all [Upstream versions](#upstream-versions),
   bring upstreams current if needed, and re-run full [Verification](#verification) including the
   conversion corpus and an R8 release build on a device.
3. Commit, including the new `doc/en-us/version-history.md` entry and its `doc/zh-cn/` mirror.
4. Create an annotated git tag `vX.Y.Z`.
5. Push **the commit first**, then the tag, to every configured remote (`origin` and `github`).

Local release signing reads the ignored root `key.properties` (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`); without it, `assembleRelease` leaves the APK unsigned rather than
falling back to a debug key.

### Agent co-author attribution

An agent that made a real, material contribution to a commit may add its own accurate
`Co-authored-by:` trailer. Attribution is strictly per commit: do not add an agent merely because
it reviewed, observed, or continued another agent's work, and never copy a trailer automatically
from an earlier commit. When multiple agents materially contributed to the same commit, include one
accurate trailer for each. Use the agent's actual documented identity — never invent a provider,
model, name, or email (approved examples: `Co-authored-by: Codex <noreply@openai.com>`, and for
Claude Code `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` with the actual model name
that performed the work).

### Remotes, secrets, and licensing

- `origin` → `<local_gitea_address>` (private Gitea)
- `github` → `https://github.com/YuanZhe-99/Kotomo` (public; GitHub Actions CI & Releases)

Both remotes carry `main` and stay identical: push the exact same commits to each, and never
force-push. GitHub Actions (`.github/workflows/build.yml`, calling `mozc.yml`) runs on `github`,
where signing secrets `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` live as
repository secrets; agents never read, print, or modify them. Determine the repository path
dynamically from the runtime workspace; never hardcode a machine-specific absolute path here or in
committed files.

- **Masking rule:** Always write the `origin` URL literally as `<local_gitea_address>` in every
  committed file (including `.gitmodules`) and commit message; `github` is public and may be named.
  Never write the underlying private hostname, IP address, port, server name, account, or key
  storage path anywhere in the repository.
- **Never commit:** secrets, signing keys, `key.properties`, `local.properties`, `.dev/`, `build/`,
  downloaded toolchains, upstream archives and raw data-source downloads (`.deps/`), generated
  binary lexicons/assets (`cross.klx`, `collocations.kcol`, `jp_dict.kdic`, `main_en_us.dict`,
  `emoji.tsv`), anything typed during testing (logs, learning databases, clipboard dumps), or
  screenshots and assets of third-party keyboards (keep reference material strictly inside
  `.dev/`).
- **Licensing:** Kotomo is licensed under **GPL-3.0** (`LICENSE`). Upstream engines, libraries,
  dictionary datasets, and fonts retain their own licenses and notices (`THIRD_PARTY_NOTICES.md`,
  `doc/en-us/third-party.md`, and `About.kt`); release distributions include all required license
  texts and complete corresponding source. Generated lexicons inherit the licenses of the data
  sources they derive from.
