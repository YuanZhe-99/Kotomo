# The compiled cross-language lexicon

The cross-language lexicon maps what is typed in one language to Japanese words: pinyin to kanji
words, English words to loanwords and to words that mean the same. `lexicon/CrossLexicon.java`
generates it as two text tables; the app never reads those. A host tool compiles them into one
read-only file, `cross.klx`, which the mixed-input coordinator maps into memory and searches by
key. This is **format version 2** (`kLexiconVersion` in `core/mixed/cross_lexicon.h`, upgraded in
Q12-C / `T10-Q04`).

## Build

```bash
java -Xmx4g lexicon/CrossLexicon.java    # build/lexicon/pinyin-ja.tsv and en-ja.tsv
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
```

The compiler accepts both 10-column v2 tables (with `base_cost` and `pos:common:deriv:flags`
metadata) and legacy 8-column test tables, refuses any table with a bad line and names it (fewer
than eight columns, bad column count, an empty key, surface or reading, a string over 255 bytes, a
cost or `base_cost` outside 0–65535, an unknown class, or out-of-range metadata), then maps its own
output back before it reports success. The app build packs `build/lexicon/cross.klx` uncompressed as
the asset `cross.klx`; without the file the app builds with no cross-language conversion, and
`KOTOMO_REQUIRE_LEXICON=1` makes its absence an error. Stored uncompressed it adds its whole size
(44.1 MiB / 46,291,867 bytes for the v2 tables of 2026-12-23, +4.35 MiB over v1 for the 4 extra
metadata bytes per entry) to the APK, which the user accepted on 2026-11-11 for mapping it in place.
The file is build output and is never committed; it keeps the licenses of the data it derives
from (`third-party.md`).

## Layout

All integers are little-endian. The sections follow each other without padding.

| Section | Content |
|---|---|
| header, 32 bytes | `KOLX`; u32 version; u32 pinyin key count; u32 English key count; u32 entry count; u32 size of the strings section; u32 length of the longest key; u32 zero |
| pinyin keys | one record per key plus a sentinel: u32 offset of the key in the strings section, u32 index of the key's first entry. A key's entries end where the next record's begin; the sentinel holds the end of the last key's |
| English keys | the same, for the English → Japanese table |
| entries, 16 bytes each | u32 offset of the surface, u32 offset of the reading, u16 cost, u16 base_cost, u8 syllables, u8 class, u8 pos_common, u8 deriv_flags |
| strings | every distinct string once: one length byte, then that many UTF-8 bytes |

Keys are sorted bytewise within their table, so a lookup is a binary search over the key records;
a key's entries are sorted by cost, then surface. The pinyin table's entries come first, then the
English table's.

| Entry field | Meaning |
|---|---|
| surface | the Japanese word |
| reading | its reading in hiragana |
| cost | total rank cost (Mozc word cost plus derivation or sense penalties); lower is likelier |
| base_cost | pure Mozc word cost before derivation penalties (`9000` when absent from Mozc) |
| syllables | for a pinyin key, how many syllables it has; 0 otherwise |
| class | 0 pinyin → Japanese; 1 English → a Japanese word that means the same; 2 English → its katakana loanword; 3 English → a made-up katakana spelling |
| pos_common | low nibble: Mozc POS class (`CrossPos` 0 common noun, 1 suru noun, 2 place, 3 person name, 4 other proper noun, 5 other content word, 6 dependent/affix/symbol); high nibble: commonness tier (0 very common … 3 rare/archaic) |
| deriv_flags | low nibble: derivation/sense confidence tier (0 exact CC-CEDICT or primary gloss … 3 polyphone/weak/transliteration); high nibble: bit flags (`1` in-sentence eligible, `2` backed by Mozc, `4` JMdict common, `8` non-English loanword) |

The part-of-speech ids of the text tables are not in the file: when a word enters a conversion as
a pinned span, Mozc's glue looks its ids up by reading and surface.

## Reading

The coordinator maps the file read-only (from the APK in place, at the asset's offset) and
parses nothing at start; a lookup touches only the pages it reads. The file is a boundary: a
reader checks the magic, the version and that the section sizes add up to the file's size when it
opens the file, and checks every offset, range, class, POS class and tier when it follows them. A
damaged file finds nothing; it never reads outside the map. A reader refuses any other version
(including format version 1).

## Versioning

Any change to the layout or to the meaning of a field raises the version in the compiler and the
reader in one change set; the file is rebuilt with the app, so no migration exists.

## Static collocation index (`collocations.kcol`)

`tool/BuildCollocations.java` compiles a second read-only binary asset, `collocations.kcol` (**format
version 1**, magic `"KCOL"`), for context-aware homophone disambiguation, compound ranking and
high-confidence idle next-word prediction (`PLAN.md` §9.11, `T10-C01`, `T10-C04`, `T10-N01`):

```bash
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol
```

Chinese pairings are derived from `third_party/rime-essay/essay.txt` (aligned to both Traditional and
Simplified forms through OpenCC's `TSCharacters.txt`) using smoothed pointwise mutual information so
generic high-frequency suffixes do not dominate; Japanese pairings are derived from 3–4 character
all-Han compounds in Mozc's `dictionary00–09.txt` (`.deps/mozc/`). Each prefix trims its entries in
independent `(language, next-length)` buckets so multi-character compounds never crowd out
single-character collocations and Chinese entries never crowd out Japanese ones on shared kanji. Like
`cross.klx`, the file is packed uncompressed into the APK (`noCompress += "kcol"`), required when
`KOTOMO_REQUIRE_LEXICON=1`, never committed, and carries the licenses of its inputs (`third-party.md`).

| Section | Content |
|---|---|
| header, 20 bytes | `KCOL`; u16 version (1); u16 zero; u32 prefix count; u32 entry count; u32 byte size of the string pool |
| prefixes, 12 bytes each | u32 offset in the string pool; u16 byte length; u16 entry count; u32 index of the prefix's first entry. Sorted bytewise by UTF-8 prefix for `O(log P)` binary search |
| entries, 8 bytes each | u32 offset in the string pool; u16 byte length; u8 weight (1–255); u8 language (0 Chinese, 1 Japanese). Sorted by descending weight per prefix |
| string pool | deduplicated raw UTF-8 bytes referenced by `(offset, length)` |

Both readers — `core/mixed/collocations.h` (page-aligned `mmap` inside `libkotomo_core.so`) and
`ime/Collocations.kt` (lock-free positional `ByteBuffer` reads on the app side for single-language
reranking and idle next-word suggestions) — validate the header, version, section bounds and every
string range before reading, returning empty results on any damaged or mismatched file.
