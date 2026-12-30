# Dictionaries

Kotomo combines built-in language dictionaries with user-added vocabulary, validated file imports, on-device open-source dictionary pack downloads, and a layered binary Japanese reference dictionary stack. Implementation resides in `app/src/main/java/com/yuanzhe/kotomo/dictionary/`, `ime/JapaneseDict.kt`, `settings/DictionariesPage.kt`, and `core/rime/data/luna_pinyin_simp.custom.yaml`.

## Sources and priority

| Tier / Source | Contents | `librime` Runtime Target | `librime` Quality | User Toggle |
|---|---|---|---|---|
| Built-in | `luna_pinyin` (augmented at build time with `rime-ice` `8105`/`base`/`ext` words of `weight ≥ 100` via `tool/BuildRimeDict.java`), Mozc `mozc.data`, and AOSP LatinIME `main_en_us.dict` | Schema prism & core table | Baseline | Always enabled |
| Manual (`manual`) | Entries added directly by the user in **Settings › Dictionaries** | `custom_phrase.txt` | `1` (highest user tier) | **Your dictionary** |
| Downloaded (`download`) | Open-source packs fetched over HTTPS and converted on device | `kotomo_packs.txt` (plain packs) or `kotomo_packs_bin.table.bin` (large compiled packs) | `0` (`kotomo_packs.txt`), `1` via `script_translator` (`kotomo_packs_bin`) | **Downloaded dictionaries** + per-pack switch |
| Imported (`import`) | Entries imported from local TSV, CSV, JSON, or Rime files | `kotomo_low.txt` | `−1` (low-priority tier) | **Your dictionary** |
| AI-generated (`generated`) | Entries imported with **Made with an AI model** selected | `kotomo_low.txt` (weight capped at `20`) | `−1` (lowest weight ceiling) | **Your dictionary** |

Imported and generated entries never enter `custom_phrase.txt`. Chinese tables use `word<TAB>unspaced_pinyin<TAB>weight` lines. Japanese readings and English spellings use a separate exact-match index. Their suggestions follow native candidates. For the same lookup key, manual words come first, then downloaded words, then imports and generated words. A result for an older composition, field or dictionary generation is discarded.

## Entries and readings

Each `Entry` stores `language` (`zh`, `ja`, `en`), `text`, `reading`, `weight` (`0..100`), `source`, and any unknown extra JSON members (such as tags or notes) for lossless round-tripping. Identity is `(language, text, reading)`.

- **Surface text**: Trimmed and NFC-normalized; rejected if empty, longer than 64 characters, or containing control characters, newlines, or `U+FFFD`.
- **Chinese readings**: Lowercase toneless pinyin (tone marks and digits stripped, `ü`/`u:` normalized to `v`, spaces and apostrophes treated as syllable separators). Every token must segment cleanly into valid `luna_pinyin` syllables (minimum-syllable segmentation wins: `xian` → 1 syllable, `xi'an` → 2 syllables), and pure-Han words must match one syllable per character. Stored canonically with single spaces (`ni hao`).
- **Japanese readings**: Kana only; katakana folds to hiragana while preserving prolonged sound marks (`ー`).
- **English entries**: Stored with an empty reading.

## Import

| Format | Schema |
|---|---|
| TSV | One entry per line; optional header (`language`, `text` or `word`, `reading`, `weight`, plus preserved extra columns); headerless rows default to `language, text, reading, weight` |
| CSV | RFC 4180 compliant (quoted commas, escaped `""`, multiline fields) using the same column model |
| JSON | Object with optional `format_version` (`1`; newer versions rejected) and `entries` array matching the built-in LLM dictionary prompt (`lexicon/llm-dictionary-prompt.txt`) |
| Rime `*.dict.yaml` | Tab-separated rows following the YAML `...` document end marker: `word<TAB>spaced_pinyin[<TAB>weight]` (`zh`) |

- **Strict validation & preview**: Files must be valid UTF-8 (optional BOM stripped; invalid byte sequences, `U+FFFD`, or files `> 16 MB` reject the entire import). Invalid rows are counted with the first five line numbers shown; duplicate rows in the file are skipped; collisions against existing `user.json` entries are reported as conflicts (keeping existing entries unless the user chooses overwrite).
- **Weight normalization**: Missing weights default to `50`; when a file's maximum weight exceeds `100`, all weights are log-scaled against that maximum into `0..100`; imports marked **Made with an AI model** (default on for JSON, off for other formats) clamp weights to at most `20`. Nothing is written to disk until the user confirms the preview.

## Export

Exports support TSV, CSV, JSON, and Rime `.dict.yaml` (Chinese entries). Exported files intentionally omit internal trust `source` tags so re-importing an exported file goes through standard `import` validation.

## Files

All dictionary files reside inside credential-protected storage and update via temporary files + atomic rename on `Dispatchers.IO` under a single process-wide mutex:

| Path | Purpose |
|---|---|
| `files/dictionaries/user.json` | Active user dictionary (`format_version: 1`, `updated_utc_ms`, `entries`; newer versions open read-only without overwriting) |
| `files/dictionaries/user.prev.json` | Snapshot prior to the latest mutation, enabling one-tap **Restore the previous version** |
| `files/dictionaries/user.kenc`, `user.prev.kenc` | Password-sealed counterparts replacing plain `.json` files when password protection is enabled |
| `files/dictionaries/state.json` | Master & per-pack switches (`custom_enabled`, `downloads_enabled`, `packs`), `online_accepted` disclosure version, and optional `protection` KDF parameters |
| `files/dictionaries/packs/<id>/` | Normalized `entries.tsv`, Chinese `table.txt` and `dict.txt`, English or Japanese `input.kdic` and `pack.json`. The displayed pack size includes the `<id>.prev/` rollback copy. |
| `files/rime/user/custom_phrase.txt`, `kotomo_packs.txt`, `kotomo_packs_bin.dict.yaml`, `kotomo_low.txt` | Generated `librime` runtime inputs; `:deploy` compiles `kotomo_packs_bin.dict.yaml` into `build/kotomo_packs_bin.table.bin` |

## Password protection

Optional password protection ([decisions.md](decisions.md#adr-012-password-protection-of-the-persons-dictionary), off by default) encrypts `user.kenc`, `user.prev.kenc`, and dictionary exports (`kotomo-dictionary.<format>.kenc`) with a key derived from a user-chosen password (`PBKDF2-HMAC-SHA256`, 600,000 iterations, random 16-byte salt → 256-bit `AES-256-GCM` key with fresh 12-byte IV and header AAD). Neither the password nor the derived key is persisted; forgotten passwords cannot be recovered.

```text
offset  size  content
0       4     magic "KDIC"
4       1     container version (1)
5       4     PBKDF2 iteration count (big-endian)
9       1     salt length (16), followed by 16-byte salt
26      1     kind byte length, followed by UTF-8 kind ("user", "check", or export format)
…       12    AES-GCM IV
…       n     AES-256-GCM ciphertext + 128-bit authentication tag (AAD = all bytes preceding IV)
```

After an IME process restart, a protected dictionary starts **locked** in Settings (hiding and freezing entries until **Unlock**), while the plain `librime` tables generated at the last unlock remain active so typing continues seamlessly; tapping **Lock now** empties `custom_phrase.txt` and `kotomo_low.txt` immediately until the next unlock.

## Downloaded dictionaries

Kotomo hosts no dictionary servers ([ADR-011](decisions.md#adr-011-dictionaries-straight-from-their-sources)): **Settings › Dictionaries › Get dictionaries** fetches upstream release archives and text lists directly from their authors over HTTPS and converts them on device in a single streaming pass (`DictionaryDownloads`).

### Offered

| Pack ID | Upstream Source | Integrity Verification | Runtime Form |
|---|---|---|---|
| `zh-ice-base`, `zh-ice-ext` | `iDvel/rime-ice` release `cn_dicts.zip` (`base.dict.yaml`, `ext.dict.yaml`) | GitHub release SHA-256 digest & byte size | Compiled in `:deploy` into `kotomo_packs_bin.table.bin` |
| `zh-web-slang` | `felixonmars/fcitx5-pinyin-zhwiki` release `web-slang-<date>.dict.yaml` | GitHub release SHA-256 digest & byte size | Plain `kotomo_packs.txt` |
| `zh-thuocl-it`, `-animal`, `-finance`, `-car`, `-idioms`, `-places`, `-food`, `-law`, `-people`, `-medical`, `-poetry` | `thunlp/THUOCL` (`THUOCL_<domain>.txt`) + `rime-ice` `8105.dict.yaml` character readings | HTTPS, fixed commits and SHA-256 from `build-lock.json` | Plain `kotomo_packs.txt` (polyphones require a `≥ 10×` dominant reading) |
| `en-ice-tech`, `en-wanxiang`, `en-scowl` | rime-ice, Wanxiang and SCOWL US English size 60 | GitHub SHA-256 and byte size | Local English spelling index |
| `zh-wanxiang-*` | RIME-LMDG administrative divisions, medicine, chemistry, drugs, species, dialects and poetry | GitHub SHA-256 and byte size | Validated Chinese readings |
| `zh-wiki`, `zh-wiktionary`, `zh-ice-41448`, `zh-frost-*` | Wikipedia, Wiktionary, rime-ice and rime-frost | GitHub SHA-256 and byte size | Compiled Chinese tables |
| `ja-sudachi-*`, `ja-ut-*`, `ja-rail` | SudachiDict, mozcdic-ut and MLIT station names with verified readings | Pinned SHA-256 | Local Japanese reading index |
| `ja-names` | JMnedict and rime-ice `8105` | GitHub release SHA-256 for JMnedict, fixed commit and SHA-256 for `8105` | Japanese readings, English names and unambiguous pinyin aliases subject to the conversion switches |

### Evaluation

Upstream datasets evaluated for on-device conversion:

| Dataset | Upstream Format & Size | Checksum Published | On-Device Conversion Assessment | Offered |
|---|---|---|---|---|
| `rime-ice` `base`, `ext` | `cn_dicts.zip` (~14.7 MB) | GitHub SHA-256 | Stream-converted within standard Android heap limits and compiled via `:deploy` into `kotomo_packs_bin.table.bin` for instant schema loading | Yes (`zh-ice-base`, `zh-ice-ext`) |
| `rime-ice` `en_ext`, `8105` | `en_dicts.zip` (~0.2 MB), `8105.dict.yaml` (~0.1 MB) | GitHub release digest and pinned SHA-256, respectively | Sub-second conversion | Yes (`en-ice-tech` and THUOCL pinyin derivation) |
| `fcitx5-pinyin-zhwiki` | Web slang, Wiktionary and Wikipedia (~58 MB, 1.7M rows) | GitHub SHA-256 | Large tables use external sorting on disk | Yes |
| `THUOCL` (11 domains) | `0.1`–`1 MB` TSV files | Pinned SHA-256 | Under 5 s for the largest 43k-word place-name pack | Yes |
| `rime-frost` | 44 MB release archive | Bundle SHA-256 | Base and extension overlap parts of rime-ice | Yes |
| `SudachiDict`, `mozcdic-ut`, `SCOWLv2` | CSV ZIP, bzip2 and Hunspell ZIP | Pinned or release SHA-256 | Streamed into local lookup indexes | Yes |

### Download and checks

The catalog groups compatible branches by family. Wanxiang's seven Chinese domains and English vocabulary share a single verified archive. A family download fetches each shared file once and indexes the selected branches locally. One progress bar tracks the transfer, then shows the branch being processed. The transfer estimate counts each shared archive once. Installed size includes the local converted files and retained rollback copies. The `disabled_families` list in `state.json` preserves each individual preference while an input family is off. The reference catalog stores its independent `kaikki_enabled` switch in `jp_ref/state.json`.

Input dictionaries provide typing suggestions. Reference dictionaries provide definitions, readings and other study information when a person inspects a word. A reference lookup uses the candidate language, spelling and available reading. Results from different dictionaries may describe different senses and are kept separate unless the source supplies the pairing.

- **HTTPS and size limits**: Downloads normally allow 64 MiB compressed and 256 MiB unpacked. Larger reference archives have separate limits. GitHub release assets must match both byte length and published SHA-256. Pinned raw files must match their recorded digest.
- **Automatic updates**: The network notice covers scheduled checks. Existing manual-only consent does not authorize them. Android schedules one periodic job for eligible installed sources and skips unchanged release digests. The Japanese reference store publishes the new priority list before retiring the superseded JMdict edition. Local imports and unrelated packs retain their places.
- **Disclosure and replacement**: The notice lists catalog hosts and confirms no typing is sent. An input pack keeps one previous version in `<id>.prev/`. Restoring it suppresses automatic installation of the reverted digest. A different release becomes eligible again. Reference dictionaries use generation-specific filenames so a failed metadata switch cannot overwrite the active file.
- **Update state**: `state.json` stores `online_accepted` (notice `2`), plus `updates` with `automatic`, `unmetered`, `battery` and `storage` enabled by default, `days` (1, 3 or 7), `include_disabled` (off), per-pack `excluded` and `skipped`, and `checked_utc_ms`. Policy-only writes preserve unknown fields and do not rebuild input tables. Changing a pinned raw source requires a new catalog pin. Release checks use published digests. For unpinned raw files the check downloads and hashes the file.

## The keyboard

`KotomoService` and Settings share a singleton `DictionaryStore`. On every dictionary mutation, `DictionaryStore` concatenates enabled plain packs into `kotomo_packs.txt`, updates or removes `kotomo_packs_bin.dict.yaml` for enabled compiled packs, increments its generation counter, reloads `librime`'s active session tables, and triggers `KotomoService.syncRimeBuild` when `:deploy` compilation is needed. In sensitive fields (`luna_pinyin_simp_private`), user and downloaded tables remain readable while user-dictionary learning stays completely disabled.

Only the keyboard's engine thread extracts the shared Rime assets. It writes the installation stamp after the last file is complete. The initial build check uses the latest settings and pack files, including any changes that arrived during extraction. The deployment process checks that stamp before preparing a separate working directory and never rewrites a shared table while the keyboard maps it.

## Tests

Automated coverage spans `FormatsTest` (readings, encodings, TSV/CSV/JSON/Rime parsing, log-weight scaling, previews, exports), `DictionaryStoreTest` (versioning, rollback, pack state), `ProtectionTest` (`KDIC` sealing, wrong passwords, tampering, lock/unlock lifecycle), `SourcesTest` (converter rules), `DownloadsTest` (local TLS server testing digests, redirects, truncation, and cancellation), host `librime` integration (`DictionaryRimeTest`, `DictionaryPacksTest` with `KOTOMO_PACKS=1`), emulator end-to-end suites (`DictionaryKeyboardTest`, `DictionaryDownloadTest`), and Japanese reference suites (`JapaneseDictTest`, `JpRefDictTest`, `JapaneseResolverTest`, `PitchAccentTest`, `VocabStoreTest`, `GrammarPatternsTest`).

## Offline study dictionaries

The APK contains six uncompressed `study-<source>-<target>.kdic` indexes, one for each direction between Chinese (`zh`), English (`en`) and Japanese (`ja`). CC-CEDICT supplies Chinese words, pinyin and English meanings. JMdict supplies Japanese readings and English meanings. Chinese and Japanese Wiktionary supply the other four directions. A missing translation stays empty. The dictionary never constructs translations through a third language. These indexes have no effect on typing rank.

`StudyLexicon` opens these indexes off the typing path. It looks up English forms with case folding, uses explicit Chinese spelling aliases and checks readings when available. For each Wiktionary entry, general meanings precede specialist ones, followed by slang and vulgar senses. The source order is preserved within each group. In these indexes the record's sense strings hold a gloss and an example, the optional sense list holds its translation, and the transitivity field stores inflections. The original Japanese dictionary uses its own record interpretation. The file name and layer type select the reader.

The Kaikki family includes Chinese–Japanese, English–Japanese and both headings of English–Chinese and Japanese–Chinese. Select all six or choose individual downloads by input language. A family switch preserves the individual choices. Kotomo checks each published file against a pinned digest, processes it on the device and keeps the built-in dictionary available. Changing a dictionary never uploads a lookup or bookmark.

## Built-in Japanese dictionary & layered reference packs

KANJIDIC2 contributes kanji readings and meanings. Kanjium adds accent metadata. Kaikki's two Japanese headings in Chinese Wiktionary supply Chinese glosses. Tomoshi uses only the open database's `entries` table, including machine translations. Reference downloads are limited to 128 MiB. The Tomoshi database is capped at 800 MiB during decompression and requires 1.4 GB free for conversion. The app deletes staging files after compilation. `JpRefStore` reads both the original `dict.kdic` path and generated `dict-*.kdic` filenames recorded in the optional `file` field.

Kotomo bundles an uncompressed read-only binary Japanese dictionary `assets/jp_dict.kdic` (compiled at build time by `lexicon/BuildJpDict.java` from `lexicon/jp-dict-seed.json`), memory-mapped via `ime/JapaneseDict.kt`:

```text
offset  size  content (big-endian)
0       4     magic "KJPD"
4       4     format version (1)
8       16    entryCount, indexCount, indexOffset (32), keysOffset
24      8     postingsOffset, recordsOffset
index[] 12*N  sorted unsigned UTF-8 key slots (keyRelOffset, keyByteLen, count, postingStartIndex)
```

Records encode kanji lemma, POS, transitivity, kana readings with NHK-aligned pitch-accent nuclei, and reading-scoped bilingual Chinese and English senses.

Under **Settings › Dictionaries** (`dictionary/JpRefDict.kt`), users can stack additional read-only `"KJPD"` `.kdic` reference layers under `files/dictionaries/jp_ref/`:
- **Verified downloads** include JMdict Common or Full, KANJIDIC2 kanji readings and meanings, Kanjium pitch accents, two Chinese Wiktionary extracts from Kaikki and Tomoshi Japanese–Chinese definitions. `JpRefSources` checks each release digest or pinned SHA-256 before compilation. `ReferenceSources` reads the bounded Tomoshi SQLite export in read-only mode and removes the temporary database. The compiled index size is stored as `bytes` in the layer metadata.
- **Local imports (`JpRefCompiler`)**: Compiles **Yomitan / Yomichan** `.zip` archives (`index.json` v1–v3, `term_bank_*.json` plain and structured-content glosses, and `term_meta_bank_*.json` pitch-accent banks), `jmdict-simplified` JSON archives, or prebuilt `.kdic` files (enforcing 128 MB archive / 512 MB unpacked / 2,048-file limits and zip-slip rejection).
- **Priority stacking (`JapaneseDictStack`)**: Layers are queried in user-defined priority order above `assets/jp_dict.kdic` off the typing key path. For a kanji spelling, the layer must index that spelling to supply definitions. A reading alone cannot substitute a different headword. Kana queries and pitch-only enrichment remain available.

## Known gaps

- Supplemental input packs supply exact matches and English completions from three characters onward. They do not retrain LatinIME or Mozc or contribute inflection rules.
- The app checks raw THUOCL and `rime-ice` `8105.dict.yaml` downloads against the reviewed SHA-256 values generated from `build-lock.json`. Each uses a commit URL over HTTPS. Schema validation still applies to the decoded rows.
- While password protection is unlocked (or after restart prior to tapping **Lock now**), plain Chinese runtime tables (`custom_phrase.txt`, `kotomo_low.txt`) remain present inside the app's private credential-protected directory so `librime` can read them without prompting on every IME process restart.
