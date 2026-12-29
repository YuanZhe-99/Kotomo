# The compiled cross-language lexicon

Kotomo ships two read-only uncompressed binary indexes mapped directly from the APK by the mixed-input coordinator and app-side rankers:
1. **`cross.klx`** (**`KOLX` format version 2**, `core/mixed/cross_lexicon.h`) maps Chinese pinyin and English words to Japanese kanji words, katakana loanwords and semantic equivalents.
2. **`collocations.kcol`** (**`KCOL` format version 1**, `core/mixed/collocations.h` and `ime/Collocations.kt`): Stores static Chinese and Japanese adjacent-word collocations for context-aware homophone disambiguation and high-confidence idle next-word suggestions.

Both files are reproducible build outputs (never committed to git) and inherit the open-source licenses of their upstream input datasets ([third-party.md](third-party.md)).

## Build

```bash
java -Xmx4g lexicon/CrossLexicon.java    # build/lexicon/pinyin-ja.tsv and en-ja.tsv
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
```

`CrossLexicon.java` downloads (or reuses SHA-256-verified `.deps/` copies of) Mozc `dictionary_oss`, Unihan, CC-CEDICT, OpenCC Japanese Shinjitai tables, and JMdict (`jmdict-simplified`), emitting 10-column TSV tables with Mozc word costs, part-of-speech classes, commonness tiers, derivation confidence, and sentence-eligibility flags.

For Chinese words with a different Japanese equivalent, the generator also joins the two directions of `lexicon/study.tsv`. The Chinese entry must name the Japanese word and the Japanese entry must list the Chinese word or its spelling variant as a complete gloss. Only the comparison ignores a final `ー`. The Japanese headword supplies the spelling, so `电脑` (`電腦`) yields `コンピューター` and `冰箱` yields `冷蔵庫`. The Chinese word needs a unique CC-CEDICT reading with at least two syllables, one per character. Mozc must attest the Japanese spelling and reading together. Both scripts use pinyin class `0` and the existing cost and sentence flags. The keyboard does no reverse dictionary search.

`kotomo_lexicon_compile` accepts 10-column v2 tables (as well as 8-column synthetic test tables), rejects any malformed row with file and line diagnostics (wrong column count, empty key/surface/reading, UTF-8 string exceeding 255 bytes, `cost` or `base_cost` outside `0..65535`, unknown entry class, or out-of-range metadata nibbles), writes `cross.klx`, and memory-maps its own output back through `CrossLexicon` verification before succeeding.

`app/build.gradle.kts` packages `build/lexicon/cross.klx` uncompressed (`noCompress += "klx"`, ~44.1 MiB) so the OS maps pages directly from the APK without extracting a duplicate file. Setting `KOTOMO_REQUIRE_LEXICON=1` makes a missing `cross.klx` or `collocations.kcol` a hard build error.

## Layout

All integer fields in `cross.klx` are little-endian and packed contiguously without padding:

| Section | Content |
|---|---|
| Header (`32` bytes) | Magic `"KOLX"` (4 B); `u32` version (`2`); `u32` pinyin key count; `u32` English key count; `u32` total entry count; `u32` string-pool byte length; `u32` maximum key length; `u32` reserved (`0`) |
| Pinyin key directory | `(pinyin_keys + 1)` records of `8` bytes (`u32` string-pool key offset, `u32` first entry index); a key's entries span `[record[i].first, record[i+1].first)` |
| English key directory | `(english_keys + 1)` records of `8` bytes in the same format |
| Entry table (`16` bytes each) | `u32` surface offset; `u32` reading offset; `u16` `cost`; `u16` `base_cost`; `u8` `syllables`; `u8` `class`; `u8` `pos_common`; `u8` `deriv_flags` |
| String pool | Deduplicated length-prefixed UTF-8 strings (`u8` byte length followed by UTF-8 bytes) |

Keys are sorted lexicographically by raw UTF-8 bytes within each directory for `O(log K)` binary search; entries under each key are ordered by ascending `cost`, then `surface`. Pinyin entries precede English entries.

| Entry Field | Meaning |
|---|---|
| `surface` | Target Japanese surface form (kanji, katakana, or mixed script) |
| `reading` | Hiragana reading |
| `cost` | Total ranking cost (Mozc base word cost plus derivation or sense penalties; lower is more likely) |
| `base_cost` | Pure Mozc dictionary word cost prior to derivation penalties (`9000` when absent from Mozc) |
| `syllables` | Pinyin syllable count for pinyin keys; `0` for English keys |
| `class` | `0` pinyin → Japanese; `1` English → semantic Japanese equivalent; `2` English → attested katakana loanword; `3` English → rule-transliterated katakana |
| `pos_common` | Low nibble: Mozc POS class (`CrossPos` `0` common noun, `1` `する` noun, `2` place name, `3` person name, `4` other proper noun, `5` other content word, `6` dependent/affix/symbol); high nibble: commonness tier (`0` very common … `3` rare/archaic) |
| `deriv_flags` | Low nibble: derivation/sense confidence tier (`0` exact CC-CEDICT or primary gloss … `3` polyphone/weak/transliteration); high nibble: bit flags (`0x1` eligible inside unspaced sentences, `0x2` backed by Mozc dictionary, `0x4` JMdict `common`, `0x8` non-English loanword origin) |

Raw Mozc `lid`/`rid` integers are omitted from `cross.klx`; when a cross-language candidate enters `MozcEngine::PinnedConvert`, Mozc's glue resolves exact POS IDs by `(reading, surface)` at conversion time.

## Reading

`CrossLexicon::Map` memory-maps `cross.klx` read-only at its page-aligned APK asset offset with zero startup parsing, faulting in only pages touched during binary search. Because disk/APK files are treated as a trust boundary, open-time validation verifies the `"KOLX"` magic, exact format version `2`, and exact section byte arithmetic against total file length, while every lookup validates string offsets, entry slices, class codes, and nibble bounds before dereferencing. Damaged or version-mismatched files return empty results without out-of-bounds reads.

## Versioning

Any change to record layout, endianness, or nibble/flag semantics increments `kLexiconVersion` in both `kotomo_lexicon_compile` and `CrossLexicon` in the same commit. Because `cross.klx` ships embedded inside each APK build, no on-device migration path is needed.

## Static collocation index (`collocations.kcol`)

`tool/BuildCollocations.java` compiles `collocations.kcol` (**format version 1**, magic `"KCOL"`) for context-aware homophone disambiguation, internal Mixed-sentence piece transitions, and high-confidence idle next-word predictions:

```bash
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol
```

Chinese collocations come from `third_party/rime-essay/essay.txt`, projected to Traditional and Simplified forms via OpenCC `TSCharacters.txt`. Smoothed pointwise mutual information (PMI) filters generic continuations. A logarithmic frequency floor for well-attested two-character words preserves common combinations after productive verbs. Each prefix retains up to 128 single-character and 8 longer Chinese continuations. Japanese collocations come from 3–4 character all-Han compounds in Mozc `dictionary00–09.txt` and have an independent limit of 16 per prefix.

| Section | Content |
|---|---|
| Header (`20` bytes) | Magic `"KCOL"` (4 B); `u16` version (`1`); `u16` reserved (`0`); `u32` prefix count; `u32` entry count; `u32` string-pool byte size |
| Prefix directory (`12` bytes each) | `u32` string-pool offset; `u16` UTF-8 byte length; `u16` entry count; `u32` first entry index — sorted bytewise by UTF-8 prefix for `O(log P)` binary search |
| Entry table (`8` bytes each) | `u32` string-pool offset; `u16` UTF-8 byte length; `u8` quantized PMI weight (`1..255`); `u8` language (`0` Chinese, `1` Japanese) — sorted by descending weight per prefix |
| String pool | Deduplicated raw UTF-8 byte slices addressed by `(offset, length)` |

Both `core/mixed/collocations.h` (native `mmap` reader inside `libkotomo_core.so`) and `ime/Collocations.kt` (lock-free positional `ByteBuffer` reader on the Kotlin side) validate the header, version, section bounds, and string slices on open and lookup, degrading safely to empty results on any corrupt or mismatched asset.
