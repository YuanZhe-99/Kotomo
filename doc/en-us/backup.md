# Backup and sync

Kotomo exports and restores user configuration and personal data module by module, and optionally synchronizes selected modules through a shared folder or an HTTPS WebDAV server. Every persisted data format carries an explicit `format_version`, preserves unknown fields from newer versions, records UTC millisecond timestamps, and protects newer local data during restores.

## What a backup holds

| Module | Entries inside `.kbak` | Export and Restore Path |
|---|---|---|
| Settings | `settings/settings.json` (typed key–value dump of Preferences DataStore) | `SettingsStore.exportRaw` / `importRaw`: validates `format_version`, `values` structure, wire types, enum domains, and numeric ranges (`SettingsFormat.validateRawEntry`) *before* mutating DataStore; any invalid entry aborts the import without altering existing settings |
| Themes | `themes/current.json`, `themes/library.json`, `themes/images/<name>.png` | Single theme, light and dark copies, automatic switching, saved themes, per-mode assignments and all referenced PNG backgrounds ([settings-format.md](settings-format.md)) |
| Your dictionary | `dictionary/user.json` | `DictionaryStore.exportUser` / `restoreUser`: validates all entries and rotates the previous dictionary into `user.prev.json` for rollback. Omitted when password protection is currently locked; included when unlocked (and encrypted if the backup itself is password-protected) |
| Learned readings | `learned/learned.json` | `MixedLearning.export` / `import`: strictly validated and merged by independent usage (`used_utc_ms`) and manual-rank (`rank_utc_ms`) timestamps so newer local readings are preserved while unverified recall provenance is stripped |
| Keyboard memory | `memory/memory.json` | `MemoryFormat`: per-app modes, scripts, per-app privacy/code toggles, emoji usage history, and per-screen one-handed dimensions |

**Never included in backups**: Clipboard history (encrypted with a non-exportable hardware-backed Keystore key and excluded as the most sensitive transient data) and downloadable dictionary packs or ML Kit models (which can be re-downloaded on demand).

## The file

A `.kbak` backup is a ZIP archive containing `manifest.json` and the selected module files. When the user sets a backup password, the entire ZIP is sealed inside Kotomo's authenticated encryption container (`AES-256-GCM` with a key derived via `PBKDF2-HMAC-SHA256`, 600,000 iterations, content kind `"backup"` — see [dictionaries.md](dictionaries.md#password-protection)). Passwords are never stored and cannot be recovered if forgotten.

| Manifest Member | Type | Meaning |
|---|---|---|
| `format_version` | int | Container manifest schema version (`1`; newer versions are refused cleanly) |
| `created_utc_ms` | long | Backup creation timestamp in UTC milliseconds |
| `app_version` | string | Kotomo `versionName` that produced the archive |
| `modules` | object | Per-module metadata (`settings`, `themes`, `dictionary`, `learned`, `memory`): `updated_utc_ms`, `files`, and `bytes` |

Reading a `.kbak` archive is enforced as a strict trust boundary: archive size and uncompressed payload are capped at 64 MB and 2,000 entries, entry paths must match `<module>/<name>` or `<module>/<folder>/<name>` with no `..` traversal, and every module's payload is re-validated by its owning store before commit.

## Restoring

1. **Select & decrypt**: The user chooses a `.kbak` file and enters its password if sealed.
2. **Preview & newer-data protection**: The restore preview displays the backup's timestamp, app version, and per-module sizes. Any module whose local data has a newer `updated_utc_ms` than the backup is badged **"This device has newer data"** and starts unchecked by default so newer local state is never overwritten silently.
3. **Keystore-sealed pre-restore undo copy**: Before modifying any module, `Backups.restore` snapshots current local modules into `files/backup/before-restore.kbak`, encrypted with `AES-256-GCM` under the Android Keystore key `kotomo_backup_undo` (magic `"KUND"`, container version `1`). If creating or sealing the undo snapshot fails, the restore aborts immediately with zero changes to user data.
4. **Pause automatic sync**: Restoring automatically disables scheduled background sync so newly restored data is neither overwritten by remote state nor uploaded before the user reviews it.
5. **Undo & learning-clear hygiene**: Tapping **Undo** (`Backups.undo`) restores snapshotted modules — applying exact replacement (`MixedLearning.restoreExact`) for learned readings so imported entries are removed cleanly while preserving commits or manual rank edits made after the restore. If any module fails during undo, only failed modules remain in `before-restore.kbak` for retry. Running **Clear learning data** synchronously scrubs the `learned` module from `before-restore.kbak` (deleting the file if no other module remains).

## Automatic backups

**Settings › Backup and sync › Automatic backups** writes periodic full `.kbak` snapshots of all unlocked modules into a user-granted SAF document folder (`content://`), either daily or weekly, pruning older `kotomo-auto-*` archives beyond the retention count (5 by default). Automatic backups are unencrypted because unattended jobs cannot prompt for a password; the UI discloses this before activation. Configuration lives in `files/backup/config.json`:

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | Schema version (`1`) |
| `folder` | string | Granted SAF document tree `content://` URI |
| `interval_days` | int (`0`, `1`, `7`) | Backup interval in days (`0` disables automatic backups) |
| `keep` | int (`1`–`30`) | Number of recent `kotomo-auto-*` archives retained |
| `last_utc_ms` | long | UTC timestamp of the last completed automatic backup |

A `JobScheduler` task runs automatic backups when battery is not low. Because Kotomo intentionally declares no boot-completed permission, the keyboard service and Settings app re-register the job on startup.

## Sync

Sync (`backup/Sync.kt`) keeps selected modules synchronized across devices through either a shared document folder or a user-controlled HTTPS WebDAV directory:

| Rule | Implementation |
|---|---|
| Off by default | `kind` starts as `off`; no network or folder sync runs until the user configures a destination and taps **Sync now** or enables daily sync |
| Supported destinations | A user-granted SAF folder (`folder`) or an existing **HTTPS WebDAV** collection (`webdav`, using `GET`, `PUT`, and `DELETE` only) |
| Explicit host confirmation | Before the first WebDAV connection, an in-app disclosure names the exact hostname; requests go exclusively to `confirmed_host` over `https://` and never follow HTTP redirects |
| Selective modules | **Settings**, **Themes**, and **Your dictionary** are selected by default; **Learned readings** and **Keyboard memory** are opt-in; **Clipboard** is never synced |
| Per-module containers & atomic batching | Each module is stored remotely as `kotomo-sync-<module>.kbak`. Upload timestamps are sampled when local data is collected (`collect`) so concurrent local edits remain queued for the next run, and multi-module downloads apply in a single `Backups.restore` batch covered by one atomic undo snapshot |
| Explicit conflict resolution | `files/sync/state.json` tracks each module's `local_utc_ms` and `remote_sha256`. One-sided changes upload or download automatically; if both sides changed (or both hold data on first sync), Sync records a conflict and waits for the user to choose **Keep this device's** or **Use the synced copy** |
| Best-effort advisory lock | Writes `kotomo-sync-lock.json` with a random device ID and a 5-minute TTL, retrying after 2 s, 4 s, and 8 s before reporting busy, and deleting the lock on completion |
| Hardware-backed credential storage | The WebDAV password is sealed on device in `files/sync/password.kenc` (`AES-256-GCM` via Android Keystore) and is never included in backups or synced files |
