# Engine ↔ app contract

The Android app and native mixed-input coordinator use **contract version 15** (`kContractVersion` in `core/mixed/snapshot.h`, `Snapshot.VERSION` in `engine/Snapshot.kt`). `engine/Core.kt` exchanges requests and snapshots with `libkotomo_core.so` (`core/mixed/session.h`, `jni/core_jni.cc`). Mixed mode uses this contract throughout. Japanese mode also uses it for cross-language and fuzzy-kana proposals. Single-language modes use their respective facades (`engine/Rime.kt`, `Mozc.kt`, `English.kt`). See [ADR-008](decisions.md#adr-008-where-the-coordinator-lives) and [ADR-009](decisions.md#adr-009-the-snapshot-format).

## Shape

- **Single JNI crossing per key**: One Kotlin facade wraps `libkotomo_core.so` and runs exclusively on the dedicated engine thread. The coordinator queries `librime`, Mozc, and the English suggestion core in-process through plain C function tables, so a keystroke crosses JNI once regardless of how many engines participate.
- **Compact binary framing**: Every call sends one binary request (a key event or session command tagged with an app-incremented `generation`) and receives one self-contained binary snapshot. Neither JSON nor per-candidate JNI calls exist on the key path.
- **Stateful native session**: The native `Session` owns the active composition between calls — typed letters and boundary delimiters, per-key touch coordinates, mode options, preceding context, active segment locks, one-level commit undo state, and incremental caches.
- **Stateless with respect to learning writes**: Candidate selection reports what text to commit without mutating persistent learning state inside the coordinator; the app records confirmed commits only when the target field permits personalization and pushes cost adjustments via `learn` / `learn batch`.

## Input: the request

All integers are little-endian. Strings are encoded as a `u16` byte length followed by raw UTF-8 bytes.

| Field | Type | Meaning |
|---|---|---|
| `magic` | 2 bytes | `"KR"` |
| `version` | `u16` | Only contract version `15` is accepted |
| `generation` | `u64` | Monotonic request counter maintained by the app and echoed in the returned snapshot |
| `command` | `u8` | Command opcode (`0`–`15` below) |
| `fields` | variable | Command-specific payload in the exact order below |

| Code | Command | Fields | Effect |
|---|---|---|---|
| `0` | `set` | `string` composition | Replaces the entire composition (for example when switching modes mid-composition), truncated at 256 bytes; drops active locks and undo state |
| `1` | `key` | `u32` code point; `i16` `x`, `i16` `y` (`1000 × 600` QWERTY space, `−1` when absent) | Appends an ASCII letter or a boundary hint (`' '` or `'\''`); non-composable characters or inputs past 256 bytes leave the session unchanged |
| `2` | `backspace` | — | Deletes the last byte/character of the composition (dropping only the trailing lock if Backspace enters a locked span) |
| `3` | `clear` | — | Clears the composition, locks, and native undo record without committing |
| `4` | `options` | `u8` level (`0` conservative, `1` balanced, `2` aggressive), `u8` switches, `u8` targets, `i8 × 3` weights (ZH, JA, EN in `−100..100`, `40` cost units/pt), `u16` Japanese fuzzy mask | Switches use bit `0` for pinyin → Japanese kanji, `1` English → Japanese kanji, `2` English → katakana, `3` cross-language inside sentences, `4` incognito, `5` abbreviated pinyin initials, `6` one-edit pinyin recovery and `7` pinyin → katakana. Target bits `0..2` select Chinese, Japanese and English. Japanese fuzzy bits `0..11` select long vowel, small `っ`, moraic `ん`, voiced, semi-voiced, small `ゃ/ゅ/ょ`, `じ/ぢ` & `ず/づ`, `ら` for `な/だ`, `ひ/し`, loanword variants, `l` as `r`, `cu` for `つ`. Unknown bits are rejected. |
| `5` | `context` | `string` preceding text, then `u8 × 3` recent language evidence (ZH, JA, EN, each `0..100`) | Replaces the in-memory window and evidence together, preserving locks and undo. Incognito clears both and ignores updates. |
| `6` | `select` | `u64` snapshot generation; `u8` stage (`0` or `1`); `u16` candidate index | Commits the chosen candidate from the retained Stage-0 or Stage-1 snapshot of that generation: whole-input candidates (`flags` bit `3` set) empty the composition, while prefix candidates (`flags` bit `3` clear) consume only the prefix and re-convert the remainder. Mismatched generations or indices commit nothing |
| `7` | `alternatives` | `u16` `begin`, `u16` `end` | Non-mutating span query: returns cross-engine candidates covering `[begin, end)` alone and populates `focus begin` / `focus end` (invalid or lock-splitting spans return the normal whole-composition snapshot) |
| `8` | `lock` | `u64` alternatives generation; `u16` candidate index (`0xffff` = raw typed letters) | Locks the focused span from the preceding `alternatives` snapshot to the chosen piece; unlocked spans convert around it without rewriting confirmed pieces |
| `9` | `restore` | — | Clears all segment locks and re-converts the raw input |
| `10` | `commit prefix` | `u64` snapshot generation; `u8` stage (`0` or `1`); `u16` candidate index; `u16` `end` | Commits the candidate's pieces ending at or before piece boundary `end`; remaining input stays composed with surviving locks shifted to new byte offsets (preserving inter-word English spaces) |
| `11` | `undo` | — | Restores the composition and segment locks from the immediately preceding `select` or `commit prefix` (single-level; cleared by subsequent `key`, `set`, `clear`, or incognito transitions) |
| `12` | `learn` | `string` normalized input; `string` surface text; `i16` cost adjustment | Adjusts one reading in the in-memory `PersonalIndex` (negative = promoted, positive = demoted, `32767` = blocked, `0` = remove; both strings empty clears all). Ignored while incognito |
| `13` | `refine` | — (`generation` names the Stage-0 snapshot to refine) | Non-mutating Stage-1 expansion for a snapshot that returned `more = 1`; reuses Stage 0's unlocked prefix lattice and emits up to 2,000 candidates |
| `14` | `lock text` | `u16` `begin`, `u16` `end`; `string` surface; `string` hiragana reading; `u8` target (`0..2`) | Locks whole-letter span `[begin, end)` directly to an explicit surface, optional kana reading, and target language (used by Japanese inflection and `中日` script conversion) |
| `15` | `learn batch` | `u8` `clear_first` (`0`/`1`); `u16` `count` (`≤ 4096`); `count` entries of `(input, chosen, i16 adjust, u8 flags, i8 target, i8 typed, i8 origin, raw_pattern, reading)` | Applies up to 4,096 learned-reading updates to `PersonalIndex` in a single JNI crossing (`flags`: bit `0` recallable, bit `1` pinned, bit `2` `raw_pattern` active). Returns an empty snapshot immediately without querying engines when the composition is empty |

Malformed requests (wrong magic or version, unknown opcode/flags, out-of-range weights, truncated or trailing bytes) return no snapshot and mutate nothing.

### Context, Personal Recall, Privacy, and Two-Stage Refinement

- **Confirmed context.** `ContextTracker` keeps the last 32 UTF-16 units in memory. The initial text and selection come from the editor on field entry. The tracked position is the start of the composition or the caret when idle. A successful commit advances that position by the inserted length even when replacing a longer preview moves the visible caret backwards. Undo restores the previous window. Unexpected selections, external edits, field changes and privacy transitions discard it. Ranking makes no per-key text queries.
- **Language and collocations.** `AnalyzeContextBias` combines script and word evidence with decaying scores from successful commits. The chosen language can distinguish identical Han surfaces. Accepting a default has less influence than choosing an alternative. Short acronyms carry little weight, spaces preserve the trend, commas weaken it and sentence boundaries reset it. Ambiguous input receives more help than clear spellings. A bounded preference guides path retention before the final ranking. The static index and English bigrams also score the first piece and internal transitions.
- **Japanese continuations.** After a case particle, a small preference for a Mozc verb with a written volitional ending helps resolve a close tie with a noun. Locked, fuzzy and cross-language choices are excluded.
- **Japanese segment changes.** A boundary edit stops at the next pinned segment. Typing or deleting at the end preserves each complete choice in the unchanged reading prefix. Alternatives keep the reading of the segment they replace. When any segment is pinned, the keyboard offers changes to the free spans in context and suppresses whole-reading completions that could overwrite a choice. Short complete kana readings remain near the top.
- **Pinyin to Japanese.** The same origin (`3`) covers kanji and katakana. The surface script selects the switch for both dictionary proposals and learned words. Turning off sentence conversion still permits a match spanning the entire input.
- **Stage-0 personal recall**: Before Stage-0 candidate truncation, `Coordinator::Convert` queries `PersonalIndex` in `O(log N + k)` to recall up to 4 verified whole-word entries (`recallable` or `pinned`) and learned cross-sentence sub-pieces that satisfy target, cross-language, `raw_pattern`, and lock constraints, anchoring whole-word cost against the best same-language sentence across both Stage 0 and Stage 1.
- **Privacy isolation**: The app computes a single `mayPersonalize` gate (`!sensitive && !incognito && !direct && !locked`, including per-app no-learning). Whenever incognito bit `4` is active in `options`, the native session purges stored context and undo state, ignores incoming `context` commands, and bypasses `PersonalIndex`; leaving incognito starts with an empty context window and binds app-side undo strictly to the current field serial.
- **Two-stage answers, prefix candidates & cooperative cancellation**:
  - Compositions of **16 letters or longer** return a fast Stage-0 snapshot with diverse paths and no touch-proximity re-queries, followed by asynchronous refinement. Shorter compositions return up to 20 mixed candidates. The first pass usually inspects 6 whole-input Chinese readings. For an indexed prefix with strong continuations, exact pinyin can draw from up to 48 single-syllable or 16 two-syllable readings. Strong matches compete relative to the best exact Chinese reading before personal adjustments. Refinement can inspect up to 1,500 Chinese readings and return up to 2,000 candidates overall.
  - When Chinese is enabled without locks outside the 16-letter Stage-0 fast path, leading complete non-fuzzy pinyin syllables also emit syllable-aligned Chinese prefix candidates (`flags` bit `3` clear), clamped behind the best whole-input sentence by `chinese_prefix_margin` so pinned prefixes never displace full sentences.
  - `Session` caches both per-span engine queries (`CachedEngines`) and invariant prefix lattice edges (`LatticeCache`) across `key`, `backspace`, and `refine` (Stage-1 `refine` reuses Stage 0's unlocked lattice with zero proposer calls). If a new keystroke arrives while `refine` is executing, the app invokes thread-safe lock-free `Core.cancel()`, causing `refine` to abort cooperatively between paths and engine queries without mutating Stage-0 state.
- **Touch-proximity correction, trailing partial syllables & fuzzy kana**:
  - Keys touched within the outer quarter toward an adjacent QWERTY neighbour (`≤ 50` proximity units) evaluate up to two neighbour spellings marked fuzzy (`+2500` base penalty), preserving an existing top candidate (or inserting raw typed letters at slot 0 if exact input yielded nothing) and checking blocklists against the original spelling.
  - Incomplete final pinyin syllables (`zhongg`) or 1–3 trailing romaji letters beginning a kana (`ky`) stay composable at the tail so candidates never blank out mid-syllable; abbreviated pinyin initials (`tq` → `天气`) apply earlier in the string when switch bit `5` is enabled without splitting valid full syllables.
  - Enabled Japanese fuzzy bits propose non-chaining romaji (`cu` → `つ`, `la` → `ら`) and 2–6 kana rewrites (`ときょ` → `とうきょう`, `わだし` → `わたし`) verified against `MozcEngine::WordCost`, dropping unknown kana echoes on fuzzy paths and charging an echo penalty on free unknown kana (`cost ≤ 1`). Particles `wa` (`は`), `o` (`を`), and `e` (`へ`) are always proposed, and spaces/apostrophes act as segment boundaries (`ni kai` → `に` + `かい`).

## Output: the snapshot

Each snapshot encodes pending commit text, the current composition and cursor, optional `alternatives` focus bounds, and ordered candidates with their constituent pieces:

| Field | Type | Meaning |
|---|---|---|
| `magic` | 2 bytes | `"KS"` |
| `version` | `u16` | Contract version (`15`) |
| `generation` | `u64` | Echoed request generation |
| `stage` | `u8` | `0` for initial response, `1` for `refine` expansion |
| `more` | `u8` | `1` when a `refine` call can supply additional candidates, else `0` |
| `input` | `string` | Active composition string |
| `cursor` | `u16` | Cursor byte offset inside `input` |
| `focus begin`, `focus end` | `u16`, `u16` | Byte span of an `alternatives` query (`0, 0` otherwise) |
| `commit` | `string` | Text committed by this command (empty for non-committing requests) |
| `candidate count` | `u16` | Number of encoded candidates |
| `candidate.text` | `string` | Full surface text committed if chosen |
| `candidate.target` | `u8` | Target language (`0` Chinese, `1` Japanese, `2` English) |
| `candidate.cost` | `i32` | Calibrated cost (lower is better; comparable within the same snapshot) |
| `candidate.flags` | `u8` | Bit `0` cross-language, `1` fuzzy/corrected, `2` emoji, `3` covers whole composition, `4` boosted by personal learning, `5` identical surface produced in both Chinese and Japanese (`sharedZhJa`) |
| `candidate.piece count` | `u16` | Number of constituent pieces in input byte order |
| `piece.begin`, `piece.end` | `u16`, `u16` | `[begin, end)` byte range in `input` |
| `piece.text` | `string` | Surface text of this piece |
| `piece.reading` | `string` | Hiragana reading for Japanese pieces; raw typed letters otherwise |
| `piece.typed` | `u8` | Source language the span was typed in (`0..2`) |
| `piece.origin` | `u8` | `0` `librime`, `1` Mozc, `2` English dictionary, `3` pinyin → Japanese lexicon, `4` English → Japanese lexicon, `5` coordinator rule (particles `は/を/へ` or trailing partial romaji) |
| `piece.marks` | `u8` | Bit `0` entered Mozc as `FIXED_VALUE`; bit `1` locked by user |

`Snapshot.decode` validates magic, version, buffer bounds, UTF-8 well-formedness, enum ranges, piece ranges against `input`, flag masks, and zero trailing bytes, discarding any invalid buffer in full.

## Stale updates

Regional ranking operates on the displayed Chinese and Mixed lists with the original engine indexes attached. OpenCC phrase outputs have priority within the first eight slots. Hong Kong output also considers two-to-six-character Han names that CLDR lists identically for Hong Kong and Cantonese, with a different Traditional Chinese name and no matching Traditional keyword. The first suggestion is protected from this supplemental signal. The keyboard loads the sorted index on the engine thread. No regional rule invents a candidate or promotes an emoji or literal input.

The UI tracks the `(generation, stage)` pair currently rendered. A newly arrived snapshot replaces the active view if and only if `new.generation > current.generation` or (`new.generation == current.generation && new.stage > current.stage`) (`Replaces` in C++, `Snapshot.replaces` in Kotlin). Outdated responses are discarded immediately.

Display identity consists of the committed text and the end of the consumed input. Two identical whole sentences share a slot and can share the Chinese/Japanese badge. A prefix with the same text keeps its own action and shows the letters it consumes. Selection uses the existing sentence flag and last piece boundary, so the binary layout is unchanged.

In balanced and conservative Mixed mode, a close exact pinyin word can precede the translation of an exact English word while keeping the English word first. For an uninterrupted lowercase spelling led by a Chinese dictionary word, the expanded list gives more room to Chinese words and syllable prefixes after the first five entries. It interleaves the remaining interpretations in order. Context, explicit locks, learning and manual language preferences take precedence. A weak unconfirmed pinyin token can request a later pass with at most four exact two-syllable dictionary lookups. It adds at most one correction after the first choice, using the original input range.

`select` and `commit prefix` transmit the tapped snapshot’s `(generation, stage, index)`. The session retains both stages of the current whole composition. A read-only `alternatives` query keeps its own generation for `lock` and leaves both whole stages selectable. A new whole snapshot clears the focused selection. Learning updates refresh the displayed composition. A change of snapshot during a press cancels the gesture. `MixedEngine.commit` rejects a stale or mismatched selection without changing the composition. Matching by text alone cannot substitute a different selection range.

## The engines behind the coordinator

For an unknown English token of three or more letters at explicit boundaries, the coordinator maps its letter span to raw input offsets. LatinIME gets a coordinate for every letter or no coordinates if the slice is incomplete. Hard keys, delimiters and a fresh whole-string request cannot borrow an earlier tap. A preceding English word can come from confirmed context or a recognized space-separated token. Incognito mode supplies no previous word. A coordinate-bearing lookup bypasses the spelling-only cache, and the incremental lattice compares touch positions before reusing an edge.

`libkotomo_core.so` links against none of the three language engines and resolves zero cross-library dynamic symbols. Instead, `libkotomo_rime.so`, `libkotomo_mozc.so`, and `libkotomo_english.so` each expose only JNI symbols and return the address of a versioned static C function table (`Rime.api()`, `Mozc.api()`, `English.api()`), which `Core.open` hands to `core/mixed/device/api_engines.h`. If an optional engine table is absent, its queries return empty results while the remaining languages continue operating normally.

| Coordinator Query | Answered By | C Function Table |
|---|---|---|
| Prefix pinyin syllable spellings | `librime` deployed schema prism (`Prism::CommonPrefixSearch` + `QuerySpelling`), reflecting active fuzzy/double-pinyin/correction rules | `core/rime/jni/kotomo_rime_api.h` (`v3`): `spellings` |
| Convert syllable span | `librime` session over apostrophe-joined syllables (plus un-apostrophed `user_table` lookup and exact-split recovery), returning surface, quantized `weight_milli`, and `KotomoRimeSource` provenance | `kotomo_rime_api.h` (`v3`): `convert` |
| Map romaji prefix to hiragana | Mozc composer romaji table | `core/mozc/kotomo_mozc_api.h` (`v3`): `hiragana` |
| Convert kana sentence with pinned values & boundaries | `MozcEngine::PinnedConvert` — single-call converter invocation carrying cross-language Japanese words, inline English words, and locked non-kana spans as `FIXED_VALUE` segments with full left/right context and per-segment N-best alternatives | `kotomo_mozc_api.h` (`v3`): `convert` |
| Verify exact Japanese dictionary reading & word cost | `MozcEngine::WordCost` (`DictionaryInterface::LookupExact`), gating Japanese fuzzy-kana proposals | `kotomo_mozc_api.h` (`v3`): `known` |
| Exact English word lookup & unigram probability | AOSP LatinIME binary dictionary structure policy (`getWordId` / attributes) | `core/english/jni/english_api.h` (`v3`): `lookup` |
| English two-word bigram probability | LatinIME `getWordAttributesInContext` | `english_api.h` (`v3`): `bigram` |
| English proximity corrections, completions & splits | LatinIME `Dictionary::getSuggestions` over a built-in 32 × 16 QWERTY `ProximityInfo` grid (JVM-free) | `english_api.h` (`v3`): `suggest` |

On development hosts, `tests/conversion/run.sh` loads all four native libraries into a single JVM across this exact JNI and C-table boundary; the standalone `kotomo_mixed_corpus` binary links `librime` and the English engine directly and talks to Mozc's Bazel binary over a local line service (`core/mozc/kotomo_mozc_service.cc`).

## Versioning

Any change to request opcodes, field widths, flags, origins, or semantics increments `kContractVersion` and `Snapshot.VERSION` together in one atomic change set alongside C++ and Kotlin codec tests. Each engine's C function table likewise carries its own version integer (`KOTOMO_RIME_API_VERSION`, `KOTOMO_MOZC_API_VERSION`, `KOTOMO_ENGLISH_API_VERSION`), checked strictly at `Core.open`.
