# Engine ↔ app contract

How the app and the native engine talk: what goes in, what comes out, and how the mixed-input
coordinator (`core/mixed/`) reaches the three engines. This is **contract version 12**
(`kContractVersion` in `core/mixed/snapshot.h`, `Snapshot.VERSION` in `engine/Snapshot.kt`). Both
sides exist: the engine side is `libkotomo_core.so` (`core/mixed/session.h`, `jni/core_jni.cc`),
the app side is the facade `engine/Core.kt` with the decoder `engine/Snapshot.kt`. Mixed mode
runs on it; Chinese, Japanese and English mode still call their engine's own facade
(`engine/Rime.kt`, `Mozc.kt`, `English.kt`). The decisions behind it are ADR-008 and ADR-009
(`decisions.md`).

## Shape

- One Kotlin facade over one native library, called only on the engine thread. The coordinator is
  that library; it reaches librime, Mozc and the English core through plain C functions of those
  libraries, so one key is one JNI crossing whatever the number of engines it asks.
- In: one request, a key or a command with the generation the app counts, encoded as bytes. Out:
  one snapshot, encoded as bytes. No JSON and no per-candidate JNI calls.
- The engine holds the composition between requests: the letters and delimiters typed, where each
  key was touched, the options and the context.
- Nothing in the contract learns. A selection only says what to commit; learning happens on
  commit, in a later call, and never for a sensitive field.

## Input: the request

All integers are little-endian. A string is a `u16` byte length followed by UTF-8 bytes.

| Field | Type | Meaning |
|---|---|---|
| magic | 2 bytes | `KR` |
| version | u16 | the contract version; the engine refuses any other |
| generation | u64 | the app's count of keys and commands; the snapshot returns it |
| command | u8 | one of the codes below |
| fields | | the command's own, in the order listed |

| Code | Command | Fields | Effect |
|---|---|---|---|
| 0 | set | string: the composition | replaces the whole composition (a mode switch hands its letters over); cut at 256 bytes |
| 1 | key | u32 code point; i16 x, i16 y: the touch in the English engine's 1000 × 600 layout space, −1 for none | appends a letter, or a space or apostrophe as a boundary hint; any other character and a key past 256 bytes change nothing |
| 2 | backspace | — | deletes the last character |
| 3 | clear | — | drops the composition without committing |
| 4 | options | u8 level (0 conservative, 1 balanced, 2 aggressive); u8 switches; u8 targets; i8 × 3 weights for Chinese, Japanese, English; u16 Japanese fuzzy rules | the switches' bits: 0 pinyin → Japanese, 1 English → Japanese kanji words, 2 English → katakana, 3 cross-language words inside a longer composition (off: only as the whole composition), 4 the field must leave no trace (Mozc converts incognito), 5 abbreviated pinyin: a syllable may be typed by its initial alone anywhere in the composition (version 7). The targets' bits name the languages candidates may be written in: 0 Chinese, 1 Japanese, 2 English; Mixed mode sets all three, Japanese mode only Japanese and takes the cross-language candidates (version 3). A weight says how far the person moved that language's weight from its default, −100…100; each point is worth 40 cost units for that language's candidates. The Japanese fuzzy rules' bits (version 8, all clear by default; an unknown bit is refused): 0 long vowel, 1 small っ, 2 ん, 3 voiced (か/が, さ/ざ, た/だ, は/ば), 4 semi-voiced (は/ぱ, ば/ぱ), 5 small ゃ ゅ ょ, 6 じ/ぢ and ず/づ, 7 ら行 for な行 or だ で ど, 8 ひ/し, 9 loanword spellings, 10 romaji l for r, 11 romaji cu for つ |
| 5 | context | string of text before the composition | Updates the session's in-memory context window (preserving locks and undo). `AnalyzeContextBias` runs a decayed token-level language estimator (decay 0.65, comma 0.45, prior 0.6, cap 2600, conservative scale 0.35; trailing spaces preserve the window, sentence-ending punctuation resets it, short uppercase acronyms are down-weighted by 0.25). `Coordinator` scales that bias by non-cross whole-sentence ambiguity (tapering off at cost gap 4500–7500) so unambiguous inputs stay in their original language, and adds static collocation lift (`collocations.kcol`, up to 6500) or English bigram lift (up to 2000) on the first unlocked piece. Never sets `kLearned` and never overwrites saved manual weights. Ignored and cleared while incognito. |
| 6 | select | u64: the generation of the snapshot on screen; u8: the stage (0 or 1, version 11); u16: a candidate's index in it | commits that candidate: the snapshot's commit field holds its text and the composition empties when it covers the whole composition (bit 3 of flags set). For a prefix candidate with bit 3 clear (version 9), only the consumed prefix is dropped and the remaining composition converts afresh. When the engine's last generation is another one, that stage was not retained, or the stage has no such candidate, nothing is committed |
| 7 | alternatives | u16 begin, u16 end: a byte range of the composition | changes nothing; the snapshot's candidates stand for that span alone, in every language, and its focus fields name the span. A span that is empty, runs past the composition or cuts a locked piece gets the ordinary snapshot |
| 8 | lock | u64: the generation of the alternatives snapshot; u16: a candidate's index in it, or 0xffff for the letters as typed | locks the span to that reading: the rest converts around it, every candidate holds the locked piece and no later conversion rewrites it. When the engine's last snapshot is another one, is not an alternatives snapshot or has no such candidate, nothing is locked |
| 9 | restore | — | drops every lock; the raw input converts afresh |
| 10 | commit prefix | u64: the generation of the snapshot on screen; u8: the stage (0 or 1, version 11); u16: a candidate's index in it; u16 end: a byte offset of the composition | commits that candidate's pieces that end at or before the offset, which must be a piece boundary inside the composition; the rest stays composed and keeps its locks, moved to the new offsets. Otherwise nothing is committed |
| 11 | undo | — | takes back the last commit (select or commit prefix): the composition and its locks return. One level only, and a key or a set after the commit ends it. The app removes the committed text from the field |
| 12 | learn | string: letters typed, lower case, without delimiters; string: the text they were read as; i16 adjust | sets what the person's history adds to that reading's cost: negative for a reading chosen before, positive for a demoted one, 32767 for one that is never offered, 0 to forget it; both strings empty forgets everything. A candidate's cost moves by its whole input's reading and, when it has several pieces, by each piece's that is not locked. The engine keeps the table in memory only (the app owns the versioned file, `settings-format.md`) and ignores it while the incognito switch is set |
| 13 | refine | — (the generation is that of the snapshot to refine) | changes nothing; answers with the full list for the composition as stage 1 of that generation. Asked after a snapshot that set `more` |
| 14 | lock text | u16 begin, u16 end: a byte range on whole-letter boundaries inside the composition; string: the locked surface text; string: optional hiragana reading; u8 target language (0, 1, 2) | locks the span `[begin, end)` to the supplied surface text, optional hiragana reading, and target language (version 10); the remaining composition converts around it without rewriting the locked piece. Ignores partial overlaps with existing locks or non-letter boundaries |
| 15 | learn batch | u8 `clear_first` (0 or 1); u16 `count` (≤ 4096); then `count` entries: string `input`, string `chosen`, i16 `adjust`, u8 `flags` (bit 0 recallable, bit 1 pinned, bit 2 `raw_pattern` active), i8 `target` (−1..2), i8 `typed` (−1..2), i8 `origin` (−1..5), string `raw_pattern`, string `reading` | applies a batch of learned-reading updates to the sorted `PersonalIndex` in one JNI crossing (version 12, `T15-L01`). `adjust == 0` removes an entry; `clear_first == 1` wipes the index first. When the composition is empty, both `learn` and `learn batch` return an empty snapshot immediately without calling any engine |

Every request is answered with a snapshot of the composition it leaves. A request the engine
cannot decode (another version, an unknown command, level or switch bit, a weight out of range, a
truncated or overlong buffer) gets no snapshot and changes nothing. A composition the coordinator
cannot convert (no letters, or characters other than letters and delimiters) gets a snapshot with
the composition and no candidates.

The app tracks up to 32 UTF-16 units before the cursor in memory (`ContextTracker`, seeded once
from `EditorInfoCompat.getInitialTextBeforeCursor` on `onStartInputView`, updated on commit and
undo, and wiped on cursor jumps, field changes, or when `mayPersonalize` is false) with zero
per-key `getTextBeforeCursor` IPC calls (`T09-C01`). Prefix commits push the updated context so the
remaining composition immediately reflects it; `clear` leaves the prior field context in the session
until replaced or reset. `Coordinator::Convert` looks up `PersonalIndex::ForInput` in `O(log N + k)` before Stage-0
truncation, recalls up to 4 verified whole-word entries (`kLearnRecallable` / `kLearnPinned`) that
pass target, cross-language, `raw_pattern`, and lock checks, anchors their cost to the best
same-language whole sentence (so linear rank penalties cannot bury them), and applies the same
anchor in Stage 1 so Stage 0 and Stage 1 stay aligned (`T10-L02`).

**Privacy isolation (T12-C01, T12-C02).** The app computes one `mayPersonalize` gate
(`!sensitive && !incognito && !direct && !locked`, where `incognito` includes per-app opt-out
`appSettings.value.incognito`). Both `mixedOptions` and `japaneseOptions` pass that effective
`incognito` flag to the coordinator. In the native `Session`, `options` with `incognito` set
clears both the stored context and the pending undo state, `context` requests received while
incognito are discarded, `Biased()` ignores `context_` while incognito, and exiting incognito
never reuses a previous context.

Locks belong to the composition. Typing on keeps them, set and clear drop them, and a backspace
that reaches into the last locked piece drops that lock alone. One level of undo is supported.
Both `clear` and switching to incognito drop the native undo record (`T12-C03`), and the app
binds its undo record to the current field serial so Backspace in a new field never restores a
previous field's composition.

A composition of sixteen letters or more is answered in two stages. The snapshot of a key, a
backspace or a set holds only the best sentence of each target language, without key
corrections, and sets `more`; a refine request then returns the full list for the same
generation as stage 1, which replaces stage 0 by the rule under "Stale updates". The app asks for
it as a separate job on the engine thread and skips it when a newer key is already waiting, so
typing never waits for the later stage. A shorter composition is answered with its candidates
at once, at most twenty of them and the six best conversions librime has for a whole-input
pinyin run; when that list was cut short the snapshot sets `more` too, and the refine request
returns every candidate found: all of librime's conversions of the run in librime's order (up
to 1500, each 2500 units dearer than the one before, so the other languages' candidates stand
among the first of them), up to 2000 candidates in all. `yu` lists six Chinese characters at
once and some six hundred after the refine request, the ones Chinese mode pages through. Whole
candidates must reach the run's end; when Chinese is a target language, leading non-fuzzy
complete pinyin syllables (without locks, outside the 16-letter Stage 0 fast path) also add
syllable-aligned prefix candidates (`flags` bit 3 clear, covering 2–3 syllable non-composed phrases
and 1st-syllable characters). A prefix never cuts inside a syllable (`shijian` never yields 实际).
The starting cost puts prefixes after the best whole candidates, and after personal adjustments are
applied every prefix candidate is clamped to at least the best whole-input candidate's cost plus
`chinese_prefix_margin` so a learned or pinned prefix cannot overtake a whole sentence (`T09-P01`). Explicit
selection commits the prefix and keeps the remainder composing. Committing with punctuation when
only a prefix matched appends the unconsumed remainder before the punctuation so no letters are lost.
The remainder can request refinement through `more`. A span lookup always clears `more`. With an
English multi-word candidate, `commit prefix` preserves the spaces inserted by `FinishEnglish`
between committed pieces and before the remaining piece, so staged commits match a single whole
commit (`T09-P02`). While one composition is typed the engine caches both span engine answers
(`CachedEngines`) and invariant prefix lattice edges (`LatticeCache`, `T15-Q01`): appending a key
reuses prefix edges and proposes only spans touching the new tail, backspace truncates without
re-proposing the prefix, and Stage-1 `refine` reuses Stage 0's unlocked lattice with zero proposer
calls. Both caches drop once the composition is empty. When a newer key arrives while a Stage-1
`refine` pass is already running on the engine thread, the app signals `Core.cancel()`
(`nativeCancel`, a lock-free atomic epoch bump synchronized only against `close()`) so `refine`
aborts cooperatively between paths and engine calls and returns an empty sentinel (`stage = 1`,
`more = true`) without mutating Stage-0 state.

A key that arrives with a touch position near the edge of its key (within 50 units of being as
close to a neighbouring key: the outer quarter of the key on that side) also gets the composition read with that neighbour: the best
candidate of at most two such readings is added, marked fuzzy, with a penalty starting at 2500.
`AddKeyCorrections` keeps an existing first candidate ahead of a correction, and inserts the raw
typed spelling at index 0 when the original spelling produced no candidates so a correction never
hijacks slot 0. Blocks and learned adjustments for corrections are checked under the original
composition rather than the neighboring spelling (`T08-P01`). Keys without a position convert as typed.

A last syllable that is still being typed converts too, so the candidates do not vanish between
two keys. In a Chinese sentence the last letters may be an unfinished pinyin syllable (`shur`,
`zhongg`): librime completes it as it does in Chinese mode, at 2500 units more. In a Japanese
sentence the last one to three letters that begin a kana without finishing one (`r`, `ky`) stay
as typed after the converted sentence, as a piece of origin 5 whose reading is those letters, at
3000 units; they never follow an English word and never are the whole composition. An unfinished
syllable is read only at the end of the composition. Before the end a syllable may be
abbreviated to its initial (`tq` → 天气, `woxhni` → 我喜欢你) while the abbreviated-pinyin
switch is on, at the same 2500 units per initial; an initial is not read that way where its
letters go on to spell a whole syllable (`n` of `nai`), so full pinyin never splits into
initials.

The Japanese fuzzy rules of the options request add readings a person who mistypes or mishears
a word may have meant (`core/mixed/fuzzy_kana.h`). A romaji rule respells one kana (`cu` → つ,
`la` → ら). A kana rule rewrites the reading of a span of two to six kana at one or two places
(`ときょ` → `とうきょう`, `わだし` → `わたし`) and the span becomes one more edge for every such
reading that is a key of Mozc's dictionary, so a rule never proposes what is no word. One rule
makes one reading: rules that share a kana do not chain (は/ば does not bring は/ぱ), though a
respelled romaji may be what a kana rule starts from (`lamen` → らめん → らーめん). A fuzzy
edge costs what the span costs as typed plus 1500 units, and Mozc's cost of the sentence
replaces the estimate as for any kana, so a fuzzy reading ranks among the exact ones by how
common it is; its candidate carries the fuzzy flag. A sentence read through a rule is dropped
where Mozc has no word for a segment and only echoes its kana, and on free paths unknown kana
echoed unchanged by Mozc (`cost <= 1`) pay an echo penalty per kana so they do not outrank real
words. Particles typed as they sound
(`wa`, `o`, `e`) are always read and are not one of these rules. Japanese mode takes the
candidates with the fuzzy flag from the same snapshot it takes the cross-language ones from: up
to three, those ranked before the reading as typed right after Mozc's best candidate, the others
after two of Mozc's own.

Inside a longer composition some readings are chance splits far more often than what was meant,
so only the whole composition may be one: a one-syllable pinyin key read as a Japanese word, and
an English word of two or three letters read as Japanese (`fune` is not `fun` plus へ).

A space or an apostrophe is a boundary in every language. A reading that runs across one costs
2500 units more, and the Japanese conversion keeps it: the kana on both sides go to Mozc as
spans with fixed ends, so `ni kai` is に and かい and never 二階, while each span is still
converted in the context of the whole sentence. Typed boundaries do not make a Japanese
sentence dearer: it costs what the same letters cost without them when that is less.

## Output: the snapshot

One snapshot describes what the app shows after one request: text to commit first, the
composition, the cursor and the candidates, best first. A whole-input candidate (bit 3 set)
covers the entire composition; a Chinese prefix candidate (bit 3 clear) covers a single piece
at `[0, end)`. Every candidate keeps its pieces: the span of the composition each piece stands
for, its text, its reading, the language the span was typed in and where the text came from. The pieces are
what a later edit locks or changes, so the other pieces are never rewritten.

| Field | Type | Meaning |
|---|---|---|
| magic | 2 bytes | `KS` |
| version | u16 | the contract version; a decoder refuses any other |
| generation | u64 | the request's generation |
| stage | u8 | 0 for the first candidates of a generation, 1 and up for later stages |
| more | u8 | 1 when a later stage will list more (ask with refine), else 0 |
| input | string | the composition as typed |
| cursor | u16 | byte offset of the cursor in the composition |
| focus begin, focus end | u16, u16 | the span an alternatives request asked for; both 0 in every other snapshot |
| commit | string | text this request commits to the field; empty for most requests |
| candidate count | u16 | then that many candidates |
| candidate: text | string | what choosing it commits |
| candidate: target | u8 | the language it is written in: 0 Chinese, 1 Japanese, 2 English |
| candidate: cost | i32 | the engine's cost, lower first; comparable only within one snapshot |
| candidate: flags | u8 | bit 0 cross-language, bit 1 fuzzy or corrected, bit 2 emoji, bit 3 whole composition, bit 4 made cheaper by the person's history, bit 5 same whole-input surface produced in both Chinese and Japanese (version 10) |
| candidate: piece count | u16 | then that many pieces, in input order |
| piece: begin, end | u16, u16 | the byte range of the composition the piece stands for |
| piece: text | string | what the piece commits |
| piece: reading | string | hiragana for a Japanese piece, otherwise the letters typed |
| piece: typed | u8 | the language the span was typed in (0, 1, 2 as above) |
| piece: origin | u8 | 0 librime, 1 Mozc, 2 English dictionary, 3 pinyin → Japanese lexicon, 4 English → Japanese lexicon, 5 a coordinator rule (the particles は, を, へ; letters still being typed after a Japanese sentence) |
| piece: marks | u8 | bit 0: the piece entered Mozc as a fixed value; bit 1: the person locked it |

A decoder checks everything: the magic, the version, every length against the buffer, that every
string is UTF-8, the languages and origins against their ranges, the cursor, the focus and every piece range
against the composition, the marks against their two bits, `more` against 0 and 1, and that no byte is left over. A buffer that fails any check is dropped
whole.

The unified candidate of the plan maps onto it as follows: text, target language and cost are
candidate fields; the raw input range, the source language, the reading, the dictionary source
and the segmentation are the pieces; fuzzy, cross-language and emoji are flags. Match confidence
is the cost. Emoji are still added by the app (`Candidates.mixed`), after the engine's candidates
at the place the emoji weight gives; no snapshot carries one yet.

## Stale updates

The app keeps the generation and stage of the snapshot on screen. A new snapshot replaces it only
when its generation is higher, or when the generation is the same and its stage is higher
(`Replaces` in `core/mixed/snapshot.h`, `Snapshot.replaces` in the app). Anything else is dropped
unread: a slow answer to an old key never overwrites the answer to a newer one, in every language
alike. Version 11 selection and `commit prefix` carry the snapshot's generation, stage (0 or 1),
and index. The native session retains both stage 0 and stage 1 candidate lists for the current
generation so a tap against stage 0 still resolves to the exact candidate the person saw after
stage 1 refinement arrives (`T09-C01`). The app's `MixedEngine.commit` checks the tapped text
against the recorded stage first, then safely relocates it within the current snapshot of the same
input. If neither matches, it leaves the composition intact and returns a rejected result instead of
clearing the engine (`T09-P04`).

## The engines behind the coordinator

The coordinator links no engine and resolves no symbol of another library. It asks eight
questions (`core/mixed/engines.h`). Each engine library holds a static table of plain C functions
that answer its questions and returns the table's address through a JNI getter (`Rime.api()`,
`Mozc.api()`, `English.api()`); `Core.open` passes the addresses, with Mozc's and the English
engine's handles, to the coordinator's library, which calls through them
(`core/mixed/device/api_engines.h`). Every table starts with a version, and the coordinator
refuses one it was not built for. The libraries still export nothing but their JNI entry points.
An engine that is not there (a build without Mozc) is a missing table: its questions find
nothing and the other languages keep working.

| Question | Answered by | Table |
|---|---|---|
| which pinyin syllables does the start of these letters spell | librime's spelling table (prism) of the session's schema, mapped when the session opens, so fuzzy rules and corrections apply as in Chinese mode; unfinished syllables (the schema's abbreviations, and the letters as a whole when they only begin a syllable) are listed with a mark | `core/rime/jni/kotomo_rime_api.h`: `spellings` |
| convert this run of syllables | librime's session with the syllables joined by apostrophes (also querying the un-apostrophed key for `user_table` entries in Kotomo's run-time tables, recovering an exact split if Chinese-mode key correction hijacked Poet's single sentence), emitting each candidate's quantized `rime::Phrase::weight()` (`weight_milli`) and `KotomoRimeSource` (`user_phrase`, `user_table`, `phrase`, `sentence`, `completion`; table version 3, `T10-Q02`) | `kotomo_rime_api.h`: `convert` |
| map this romaji to hiragana | Mozc's romaji table | `core/mozc/kotomo_mozc_api.h`: `hiragana` |
| convert this reading with these spans pinned, and these spans kept as one segment each | Mozc's converter (`MozcEngine::PinnedConvert`, table version 3); English words and locked non-kana spans enter the same single call as `FIXED_VALUE` spans (falling back to general-noun POS) so Mozc preserves full left/right context and returns per-segment N-best lists (`T10-Q03`) | `kotomo_mozc_api.h`: `convert` |
| is this reading a word, and how common | Mozc's dictionary, exact lookup of the key (`MozcEngine::WordCost`); asked only for the readings of the Japanese fuzzy rules (table version 3) | `kotomo_mozc_api.h`: `known` |
| is this an English word, and how common | the English dictionary, exact lookup | `core/english/jni/english_api.h`: `lookup` |
| how likely is this English word after the previous word | the English dictionary, bigram lookup (`getWordAttributesInContext`, table version 2) | `core/english/jni/english_api.h`: `bigram` |
| what English corrections, completions or splits match this token | LatinIME's full suggestion engine (`Dictionary::getSuggestions` with built-in QWERTY `ProximityInfo`, optional touch points and previous word, returning score and exact/correction/completion/split/autocorrect flags; table version 3, `T08-Q01`) | `core/english/jni/english_api.h`: `suggest` |

No answer learns, and none keeps state between calls except librime's: the coordinator converts
in librime's one session, replacing and clearing its composition, so Mixed mode keeps its
composition in the coordinator and Chinese mode's composition is never open at the same time.
On the host the conversion corpus loads the four libraries into one JVM and crosses the same
boundary (`tests/conversion/run.sh`); the coordinator's own corpus runner links librime and the
English core and reaches Mozc, which builds only inside its Bazel workspace, through a line
service (`core/mozc/kotomo_mozc_service.cc`), which is not part of this contract.

## Versioning

Any change to a field, its encoding, a command, a flag or an origin value raises the contract
version on both sides in one change set, with their tests. A side that reads another version
drops the buffer; nothing is guessed across versions. The engines' function tables carry their
own versions (`KOTOMO_RIME_API_VERSION` and its siblings), raised with any change to a table.
