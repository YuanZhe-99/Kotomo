# Clipboard

Kotomo maintains an encrypted on-device clipboard history for text and images because Android 13+ clears the system clipboard after at most 60 minutes and holds only a single primary clip. Implementation lives in `app/src/main/java/com/yuanzhe/kotomo/ime/clipboard/` (`ClipboardHistory.kt`, `VerificationCodes.kt`, `ClipboardPanel.kt`, `QuickPaste.kt`) and `settings/ClipboardPage.kt`.

## What is recorded

`KotomoService` listens via `ClipboardManager.OnPrimaryClipChangedListener` (on Android 10+, only the active default IME and the focused app can read the system clipboard) and passes incoming clips to `ClipboardHistory.onPrimaryClip` gated by `ClipboardHistory.allowedIn(field, settings)`.

| Context / Condition | Persistent History | Quick-Paste Strip |
|---|---|---|
| Global incognito mode or per-app "Don't learn in this app" | Nothing | Nothing |
| Password fields (`TYPE_*_VARIATION_*PASSWORD`) and `IME_FLAG_NO_PERSONALIZED_LEARNING` fields | Nothing | Nothing |
| Focused app listed in `clipboard.excluded_apps` | Nothing | Nothing |
| Clip carrying `ClipDescription.EXTRA_IS_SENSITIVE` (`android.content.extra.IS_SENSITIVE`) | Never | Never |
| History disabled (`clipboard.history = false`) | Nothing | Offered (in memory only) |
| Quick paste disabled (`clipboard.quick_paste = false`) | Recorded | Nothing |
| Standard, URL, and e-mail fields | Recorded | Offered |

- **Evaluated against the active target field**: Android does not reveal which app placed a clip on the system clipboard, so eligibility is determined by the field Kotomo is attached to when it observes the clip (and re-checked whenever focus moves to a new field). Likewise, **Not in this app** (`clipboard.excluded_apps`) excludes clips observed while typing in that app.
- **Sticky refusal across restarts**: Any clip first observed while recording is forbidden (sensitive field, incognito mode, excluded app) is permanently refused for its timestamp: only its numeric UTC timestamp is written to `files/clipboard/refused` (never the text or image), ensuring it is neither recorded nor offered later if the user moves to an ordinary text box or restarts the IME process. Turning `clipboard.history` off does not delete existing history items; saved clips remain until they expire or are cleared manually.
- **Text & image bounds**:
  - Text clips inspect the first item's plain text; blank strings and strings exceeding 20,000 characters are ignored.
  - Image clips (`image/png`, `image/jpeg`, `image/webp`, `image/gif`) resolve the first item's `content://` URI on `Dispatchers.IO`: files over 10 MB are ignored, and static images wider or taller than 4,096 px are downscaled proportionally to fit within 2,048 px as PNG. Arbitrary `Intent` and non-image URIs are ignored.
- **Deduplication**: Clips use `ClipDescription.getTimestamp` (UTC milliseconds). Re-copying identical text or an image with the same SHA-256 digest promotes the existing entry to the top while preserving its pin and quick-phrase flags.

## Pins, quick phrases, expiry and the cap

- **Pinned items and quick phrases** never expire and remain until the user unpins or deletes them.
- **Retention & capacity limits**: Unpinned clips expire after `clipboard.retention_days` (default `7`, configurable `1`–`90`), capped at **200 items** overall and **30 unpinned images**, newest first.
- **Proactive pruning**: Expiration runs on load, on every write, when opening `ClipboardPanel`, and on an in-process timer scheduled for the exact expiry timestamp of the oldest unpinned clip. Expired entries and unreferenced encrypted image files are purged from disk immediately; when no items remain, `history.kcb` and `images/` are removed completely.
- **Clear unpinned**: `ClipboardHistory.clearUnpinned()` (invoked from **Settings › Privacy**) removes all entries that are neither pinned nor quick phrases and deletes their encrypted image payloads.

## Keyboard clipboard

The category row replaces the idle toolbar. The grid uses the remaining keyboard height, with extra columns on unfolded screens and fewer columns at large text sizes. When the tabs do not fit, the current category opens a list. A tap pastes, while a long press offers pinning, deletion and the full text of a verification message.

The shield opens retention details, the current app exclusion and a direct link to clipboard management. When recording is paused, tap the indicator for the reason. This panel does not change the lifetime or scope of the quick-paste strip.

## The history page

Open **Clipboard** on the settings home screen or follow the history link from **Privacy** to see recent clips first. When Kotomo is the selected keyboard and history is enabled, opening or returning to this page or opening the keyboard panel asks the input method to check Android’s current clip. This covers a missed change notification after reconnecting. The same privacy checks apply and a repeated visit does not add a duplicate. Android cannot supply earlier clips that were already cleared or replaced. The keyboard's clipboard tabs and selected tags follow the active keyboard theme.

- **Search & category filters**: Filter case-insensitively by text across `All`, `Pinned`, `Phrases`, `Codes`, `Links`, `Phone numbers`, `Addresses`, `Images`, and `Text` (`ClipFilter`).
- **Inline editing & image preview**: Tap a text clip to edit its body (automatically re-classifying its tag and merging duplicates while preserving pins/phrase flags), toggle **Pin**, or mark it as a **Quick phrase**; tap an image clip to preview, pin/unpin, or delete it.
- **Batch deletion & excluded apps**: Multi-select or **Select all** visible items to delete in one action, create standalone quick phrases, and review or remove apps from the `clipboard.excluded_apps` exclusion list.

## Classification

Image items receive `ClipKind.IMAGE`; text clips are classified locally by `ClipKind.of` in priority order:
1. **Bare code**: 4–8 digits, hyphen/space-paired 3- or 4-digit groups (`123-456`), or 4–8 uppercase alphanumeric characters containing at least two digits.
2. **Link**: A single standalone HTTP/HTTPS URL.
3. **Phone number**: 7–15 digits with a leading `+`, standard phone separators, or 9+ contiguous digits.
4. **Verification message**: Text up to 160 characters containing a plausibly scored OTP (`≥ 70` points).
5. **Address**: Japanese prefecture/city/`丁目`/`番地` patterns, Chinese province/city/district/road patterns, or English street-number patterns without sentence-ending punctuation.
6. **Plain text**: Everything else (quick phrases always display the phrase badge regardless of content).

## Verification codes

`VerificationCodes.find` extracts one-time passcodes locally from copied text (Kotomo never reads system notifications), returning ranked candidates with ~12-character surrounding context snippets:

- **Keyword requirement**: Multi-word messages must contain a verification keyword (`code`, `verification`, `OTP`, `passcode`, `PIN`, `one-time`, `2FA`, `验证码`, `驗證碼`, `校验码`, `动态码`, `动态密码`, `确认码`, `安全码`, `认证码`, `口令`, `認証コード`, `確認コード`, `認証番号`, `暗証番号`, `ワンタイム`, `パスコード`) unless the entire clip is a bare code.
- **Candidate shapes & exclusions**: Matches 4–8 digits, two equal 3–4 digit groups separated by a space or hyphen (pasted joined), or 4–8 uppercase letters+digits (with `≥ 2` digits; full-width ASCII digits/letters normalized). Rejects dates, prices, times, ratios (`.`, `,`, `:`, `/`), 9+ digit sequences, leading `+`, currency prefixes, and measurement suffixes (`年`, `月`, `日`, `分`, `元`, `円`, `%`, `yen`, `dollars`, …).
- **Scoring**: Base 50 pts (6 digits), 40 pts (4 digits), 35 pts (5/7/8 digits), or 30 pts (alphanumeric); `+40` with a keyword within 12 chars (`+20` within 40 chars); penalties for account tails (`尾号`, `ending in`: `−30`), order IDs (`订单`, `order`, `#`: `−50`), phone labels (`−40`), and 4-digit years `1900`–`2099` (`−15`). Candidates below 30 pts are discarded; bare codes score 100.

## Quick-paste strip

`QuickPaste` surfaces a newly copied clip for **60 seconds**, once per clip, inside `barContainer` at the exact `bar_height` (`52dp`) so the keyboard never jumps vertically:

- **Layout**: Leading **More** button (keeping all toolbar tools one tap away), horizontally scrollable rounded pill chips (extracted OTP codes highlighted first, followed by the text snippet — or code pills alone in numeric fields), and a trailing **Close** button.
- **Image chips**: Shown only when the focused editor advertises matching MIME support via `EditorInfoCompat.getContentMimeTypes` and is not numeric; tapping delivers the image via `InputConnectionCompat.commitContent` backed by a short-lived `FileProvider` URI (`${applicationId}.clipboard.fileprovider`).
- **Typing suppression & field-switch safety**: Typing or committing text in a field (`suppressIn`) silences the current offer for that field so subsequent commits never bounce the banner back, while keeping the clip available if the user switches to another eligible field within the 60-second window. Every field switch and tap re-verifies `allowedIn` and active field serials (hiding the strip immediately in password, `IME_FLAG_NO_PERSONALIZED_LEARNING`, incognito, or excluded-app fields) and ignores out-of-order older clip timestamps.

## Storage format

Persistent history resides in `files/clipboard/history.kcb` inside credential-protected app storage, excluded from Android cloud backup and device transfer (`data_extraction_rules.xml`, `allowBackup="false"`):

```
offset  size  content
0       4     magic "KCLP"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the record list, 128-bit tag; AAD = bytes 0..4

record list (big-endian, java.io.DataOutputStream):
int     record count (header first, then one record per item)
per record:
  int   field count
  per field: writeUTF(key), int length, UTF-8 bytes of the value
```

- **Hardware-backed encryption**: Sealed with the non-exportable Android Keystore `AES-256-GCM` key `kotomo_clipboard`. Encrypted image payloads are stored separately under `files/clipboard/images/<sha256>.kci` using an identical envelope with magic `"KCLI"` and container version `1`.
- **Schema & forward compatibility**: Header stores `format_version` (`2`) and `updated_utc_ms`; items store `id`, `text`, `time_utc_ms`, `pinned`, `phrase`, and optional image metadata (`image`, `mime`, `width`, `height`). Unknown header/item fields are preserved verbatim; files with a newer container version are left untouched in memory-only mode; corrupted or undecryptable files are rotated to `history.kcb.unreadable` (retained at most one retention period) while orphaned `.kci` / `.tmp` files and expired `cacheDir/clipboard_share/` files (max 3 files, 5-minute TTL) are swept automatically.
- **Atomic off-main-thread writes**: Updates serialize through `history.kcb.tmp` and atomic rename on a single background writer thread; the UI reads only the lock-free in-memory `ClipboardHistory.items` snapshot.

## Privacy

- Copied text and images are never logged, transmitted over the network, included in `.kbak` backups or WebDAV sync, or fed into language-model learning.
- Sensitive fields, sensitive clips (`EXTRA_IS_SENSITIVE`), per-app exclusions, and incognito mode suppress both disk recording and quick-paste offers. Clearing the clipboard or copying a sensitive item dismisses any older offer and prevents a pending image from bringing it back.
