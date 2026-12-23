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

Untrusted vocabulary is isolated structurally: imported and LLM-generated entries never enter `custom_phrase.txt` regardless of any source field inside an external file. Runtime `librime` plain tables use `word<TAB>unspaced_pinyin<TAB>weight` lines. Currently, Chinese entries feed both Chinese mode and Mixed mode; custom Japanese and English user-dictionary entries are validated and persisted in `user.json` for forward compatibility while Mozc and LatinIME custom user tables remain unwired.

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
| `files/dictionaries/packs/<id>/` | Installed pack directory (`entries.tsv`, unspaced `table.txt`, spaced `dict.txt`, `pack.json`) plus `<id>.prev/` rollback copy |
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
| `zh-thuocl-it`, `-animal`, `-finance`, `-car`, `-idioms`, `-places`, `-food`, `-law`, `-people`, `-medical`, `-poetry` | `thunlp/THUOCL` (`THUOCL_<domain>.txt`) + `rime-ice` `8105.dict.yaml` character readings | HTTPS transport (`raw.githubusercontent.com` publishes no file digest) | Plain `kotomo_packs.txt` (polyphones without a `≥ 10×` dominant reading are dropped rather than misread) |
| `en-ice-tech` | `iDvel/rime-ice` release `en_dicts.zip` (`en_ext.dict.yaml`) | GitHub release SHA-256 digest & byte size | Stored in pack format (pending English user-table integration) |

### Evaluation

Upstream datasets evaluated for on-device conversion:

| Dataset | Upstream Format & Size | Checksum Published | On-Device Conversion Assessment | Offered |
|---|---|---|---|---|
| `rime-ice` `base`, `ext` | `cn_dicts.zip` (~14.7 MB) | GitHub SHA-256 | Stream-converted within standard Android heap limits and compiled via `:deploy` into `kotomo_packs_bin.table.bin` for instant schema loading | Yes (`zh-ice-base`, `zh-ice-ext`) |
| `rime-ice` `en_ext`, `8105` | `en_dicts.zip` (~0.2 MB), `8105.dict.yaml` (~0.1 MB) | `en_dicts.zip`: SHA-256; `8105`: HTTPS | Sub-second conversion | Yes (`en-ice-tech`; `8105` powers THUOCL pinyin derivation) |
| `fcitx5-pinyin-zhwiki` `web-slang` / `zhwiki` | `web-slang` (~9 KB) / `zhwiki` (~58 MB, 1.7M rows) | GitHub SHA-256 | `web-slang` converts instantly; full `zhwiki` exceeds mobile memory/storage budgets | `web-slang` Yes; `zhwiki` No |
| `THUOCL` (11 domains) | `0.1`–`1 MB` TSV files | HTTPS only | Under 5 s for the largest 43k-word place-name pack | Yes |
| `rime-frost` | `44`–`88 MB` release bundles | Bundle SHA-256 | Overlaps `rime-ice` | No |
| `SudachiDict`, `mozcdic-ut`, `neologd`, `SCOWLv2` | S3 zips / `.bz2` / `.xz` / Python+SQLite sources | None | Require external compression codecs/build tools or await Japanese/English user-dictionary runtime wiring | No |

### Download and checks

- **HTTPS-only & size caps**: Plain `http://` URLs and downgrading redirects are rejected. Downloads are bounded to 64 MB compressed and 256 MB unpacked (counted while streaming), and GitHub release assets must match both exact byte length and published `sha256:` digest.
- **Explicit disclosure & atomic swap**: Before the first download, an in-app notice names the exact GitHub domains (`api.github.com`, `github.com`, `release-assets.githubusercontent.com`, `raw.githubusercontent.com`) and confirms zero user text is sent. Cancellations or errors clean up cache files and leave any previously installed pack version untouched; successful updates rotate the prior pack to `<id>.prev/` and record license and attribution metadata in `pack.json`.

## The keyboard

`KotomoService` and Settings share a singleton `DictionaryStore`. On every dictionary mutation, `DictionaryStore` concatenates enabled plain packs into `kotomo_packs.txt`, updates or removes `kotomo_packs_bin.dict.yaml` for enabled compiled packs, increments its generation counter, reloads `librime`'s active session tables, and triggers `KotomoService.syncRimeBuild` when `:deploy` compilation is needed. In sensitive fields (`luna_pinyin_simp_private`), user and downloaded tables remain readable while user-dictionary learning stays completely disabled.

## Tests

Automated coverage spans `FormatsTest` (readings, encodings, TSV/CSV/JSON/Rime parsing, log-weight scaling, previews, exports), `DictionaryStoreTest` (versioning, rollback, pack state), `ProtectionTest` (`KDIC` sealing, wrong passwords, tampering, lock/unlock lifecycle), `SourcesTest` (converter rules), `DownloadsTest` (local TLS server testing digests, redirects, truncation, and cancellation), host `librime` integration (`DictionaryRimeTest`, `DictionaryPacksTest` with `KOTOMO_PACKS=1`), emulator end-to-end suites (`DictionaryKeyboardTest`, `DictionaryDownloadTest`), and Japanese reference suites (`JapaneseDictTest`, `JpRefDictTest`, `JapaneseResolverTest`, `PitchAccentTest`, `VocabStoreTest`, `GrammarPatternsTest`).

## Built-in Japanese dictionary & layered reference packs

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
- **Verified downloads (`JpRefSources`)**: Streams **JMdict Common** and **JMdict Full** from `scriptin/jmdict-simplified` GitHub releases (`CC BY-SA 4.0`, verified against GitHub's SHA-256 digest) into disk-backed `.kdic` files (`StreamJsonReader` + `KdicWriter`).
- **Local imports (`JpRefCompiler`)**: Compiles **Yomitan / Yomichan** `.zip` archives (`index.json` v1–v3, `term_bank_*.json` plain and structured-content glosses, and `term_meta_bank_*.json` pitch-accent banks), `jmdict-simplified` JSON archives, or prebuilt `.kdic` files (enforcing 128 MB archive / 512 MB unpacked / 2,048-file limits and zip-slip rejection).
- **Priority stacking (`JapaneseDictStack`)**: Layers are queried in user-defined priority order above `assets/jp_dict.kdic` off the typing key path, merging pitch-accent metadata across layers onto gloss-bearing entries and preserving the base lemma on long-press lookups.

## Known gaps

- Custom user-dictionary entries (`user.json`) and `en-ice-tech` currently apply to Chinese (`librime`) and Mixed-mode Chinese lookup only; Japanese and English user-dictionary entries await Mozc and LatinIME runtime user-table integration.
- Raw `raw.githubusercontent.com` sources (`THUOCL` and `rime-ice` `8105.dict.yaml`) publish no upstream file digest and rely on HTTPS transport validation plus strict row-level schema checks.
- While password protection is unlocked (or after restart prior to tapping **Lock now**), plain Chinese runtime tables (`custom_phrase.txt`, `kotomo_low.txt`) remain present inside the app's private credential-protected directory so `librime` can read them without prompting on every IME process restart.
