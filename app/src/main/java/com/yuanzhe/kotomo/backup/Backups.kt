package com.yuanzhe.kotomo.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.ime.KeyboardMemory
import com.yuanzhe.kotomo.ime.MemoryFormat
import com.yuanzhe.kotomo.ime.MixedLearning
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.Theme
import com.yuanzhe.kotomo.settings.ThemeFormat
import com.yuanzhe.kotomo.settings.ThemeLibrary
import com.yuanzhe.kotomo.settings.ThemeLibraryFormat
import com.yuanzhe.kotomo.settings.writeAtomically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals the private internal undo snapshot (`files/backup/before-restore.kbak`) with AES-256-GCM
 * (Keystore alias `kotomo_backup_undo`, magic `"KUND"`, container v1) so encrypted learned readings
 * are never left on disk as a plaintext ZIP (T19-L04).
 */
internal object BackupUndoSeal {
    const val CONTAINER = 1
    private val MAGIC = "KUND".toByteArray(Charsets.US_ASCII)
    private const val IV = 12
    private const val TAG_BITS = 128
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val KEY_ALIAS = "kotomo_backup_undo"

    /** Returns the container version if [bytes] begins with magic `"KUND"`, else null. */
    fun container(bytes: ByteArray): Int? =
        if (bytes.size > MAGIC.size + 1 + IV && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) bytes[MAGIC.size].toInt() else null

    /** Encrypts and frames [plain] with a fresh random IV and AAD over the 5-byte header. */
    fun seal(plain: ByteArray, key: SecretKey): ByteArray {
        val head = MAGIC + byteArrayOf(CONTAINER.toByte())
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        cipher.updateAAD(head)
        return head + cipher.iv + cipher.doFinal(plain)
    }

    /** Decrypts a framed container of version [CONTAINER]; throws on wrong key or tampering. */
    fun open(bytes: ByteArray, key: SecretKey): ByteArray {
        val head = MAGIC.size + 1
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, head, IV))
        cipher.updateAAD(bytes, 0, head)
        return cipher.doFinal(bytes, head + IV, bytes.size - head - IV)
    }

    /** Returns or creates the Android Keystore AES-256-GCM key for private undo snapshots. */
    fun keystoreKey(): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    /**
     * Removes [module] from the private undo file [file] while keeping all other undoable modules
     * intact and re-sealed; deletes [file] if no modules remain or if it cannot be decoded (T19-L04).
     * Returns: false only if an I/O or key error prevents writing/deleting the scrubbed file.
     */
    fun scrubModule(file: File, module: BackupModule, keyProvider: () -> SecretKey): Boolean {
        if (!file.exists()) return true
        if (!file.isFile) return false
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return false
        val plain = when (val v = container(bytes)) {
            null -> bytes // legacy unsealed undo snapshot
            CONTAINER -> runCatching { open(bytes, keyProvider()) }.getOrNull()
            else -> null
        } ?: return file.delete() || !file.exists()
        val content = runCatching { BackupFormat.unpack(plain, null) }.getOrNull()
            ?: return file.delete() || !file.exists()
        val prefix = module.key + "/"
        if (module !in content.manifest.modules && content.files.keys.none { it.startsWith(prefix) }) {
            // Re-seal legacy plaintext files on touch only if needed; already clean of [module].
            return true
        }
        val remainingModules = content.manifest.modules - module
        val remainingFiles = content.files.filterKeys { !it.startsWith(prefix) }
        if (remainingModules.isEmpty()) return file.delete() || !file.exists()
        val updated = BackupContent(content.manifest.copy(modules = remainingModules), remainingFiles)
        val sealed = runCatching { seal(BackupFormat.pack(updated, null), keyProvider()) }.getOrNull() ?: return false
        return writeAtomically(file, sealed)
    }
}

/** One module of a backup next to what this device holds, for the restore preview. */
data class ModulePreview(val module: BackupModule, val inBackup: ModuleInfo, val onDeviceUtcMs: Long?) {
    /** Whether this device's data changed after the backup's: restoring it would replace newer data. */
    val deviceIsNewer: Boolean get() = onDeviceUtcMs != null && onDeviceUtcMs > inBackup.updatedUtcMs
}

/**
 * Makes and restores Kotomo's backups (PLAN §11.6) from the stores that own the data: the settings
 * file, the theme and its library and pictures, the person's dictionary, Mixed mode's learned
 * readings and the keyboard's memory.
 *
 * Notes: IO dispatcher. Every module goes through its owner's own export and import, so the
 * keyboard, which shares the process, follows a restore at once and every check of those imports
 * applies. The clipboard history is never included ([BackupModule]). A locked password-protected
 * dictionary cannot be read, so it is left out of a backup then.
 */
class Backups(context: Context) {
    private val app = context.applicationContext
    private val store = SettingsStore.get(app)
    private val library = ThemeLibrary.get(app)
    private val dictionaries = DictionaryStore.get(app)
    private val learning = MixedLearning.get(app)
    private val memory = KeyboardMemory.get(app)

    /** The modules this device can back up now (a locked dictionary cannot be read). */
    fun available(): Set<BackupModule> = BackupModule.entries.toSet() -
        if (dictionaries.state.value.locked) setOf(BackupModule.DICTIONARY) else emptySet()

    /**
     * Collects [modules] into a backup.
     * Returns: the content, with a manifest that names when each module's data last changed.
     */
    suspend fun collect(modules: Set<BackupModule>): BackupContent = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val files = LinkedHashMap<String, ByteArray>()
        val infos = LinkedHashMap<BackupModule, ModuleInfo>()
        for (m in BackupModule.entries.filter { it in modules && it in available() }) {
            val part = files(m, now)
            part.forEach { (name, bytes) -> files[m.key + "/" + name] = bytes }
            infos[m] = ModuleInfo(updated(m) ?: now, part.size, part.values.sumOf { it.size.toLong() })
        }
        BackupContent(BackupManifest(BackupFormat.VERSION, now, versionName(), infos), files)
    }

    /** Compares [content]'s modules with this device's data, for the restore preview. */
    fun preview(content: BackupContent): List<ModulePreview> =
        BackupModule.entries.mapNotNull { m -> content.manifest.modules[m]?.let { ModulePreview(m, it, updated(m)) } }

    /**
     * Restores [modules] from [content].
     * Returns: the modules that were restored (a module whose files do not read is skipped).
     * Side effects: before anything changes, the current data of the chosen modules is kept as
     * `files/backup/before-restore.kbak` so [undo] can bring it back; then each owner imports its module. The learned readings are
     * merged (a reading learned on this device since is kept); the other modules are replaced.
     */
    suspend fun restore(content: BackupContent, modules: Set<BackupModule>): Set<BackupModule> = withContext(Dispatchers.IO) {
        val chosen = modules.filter { it in content.manifest.modules }.toSet()
        if (chosen.isEmpty()) return@withContext emptySet()
        val startedAt = System.currentTimeMillis()
        val prior = collect(chosen).let { c ->
            c.copy(manifest = c.manifest.copy(extra = c.manifest.extra + (RESTORE_STARTED to startedAt)))
        }
        // T19-L03: abort restore if saving the private undo copy fails.
        if (!writeUndo(prior)) return@withContext emptySet()
        chosen.filter { restore(it, content.of(it)) }.toSet()
    }

    /** Whether a restore can be taken back. */
    fun canUndo(): Boolean = before.isFile

    /**
     * Takes the last restore back: restores every module from the copy kept before it (using exact
     * replacement for learned readings so newly imported items are removed, while preserving commits
     * made after [RESTORE_STARTED], T19-L03).
     * Returns: true only when every module succeeded; on partial failure retains only the failed
     * modules in the undo copy so the user can retry.
     */
    suspend fun undo(): Boolean = withContext(Dispatchers.IO) {
        val content = readUndo() ?: return@withContext false
        val startedAt = (content.manifest.extra[RESTORE_STARTED] as? Long) ?: content.manifest.createdUtcMs
        val failed = mutableSetOf<BackupModule>()
        for (m in content.manifest.modules.keys) {
            val ok = if (m == BackupModule.LEARNED) {
                content.of(m)[LEARNED]?.let { learning.restoreExact(it.toString(Charsets.UTF_8), startedAt) } == true
            } else {
                restore(m, content.of(m))
            }
            if (!ok) failed += m
        }
        if (failed.isEmpty()) {
            before.delete()
            true
        } else {
            val remaining = BackupContent(
                content.manifest.copy(modules = content.manifest.modules.filterKeys { it in failed }),
                content.files.filterKeys { path -> failed.any { path.startsWith(it.key + "/") } },
            )
            writeUndo(remaining)
            false
        }
    }

    /** Writes [content] sealed to the private undo snapshot file; never falls back to plaintext (T19-L04). */
    internal fun writeUndo(content: BackupContent): Boolean {
        val sealed = runCatching { BackupUndoSeal.seal(BackupFormat.pack(content, null), BackupUndoSeal.keystoreKey()) }.getOrNull()
            ?: return false
        return writeAtomically(before, sealed)
    }

    /** Reads the private undo snapshot file (sealed or legacy unsealed), or null when missing/damaged. */
    internal fun readUndo(): BackupContent? {
        val bytes = runCatching { before.readBytes() }.getOrNull() ?: return null
        val plain = when (BackupUndoSeal.container(bytes)) {
            null -> bytes // legacy pre-v0.3.0 unsealed file
            BackupUndoSeal.CONTAINER -> runCatching { BackupUndoSeal.open(bytes, BackupUndoSeal.keystoreKey()) }.getOrNull() ?: return null
            else -> return null
        }
        return runCatching { BackupFormat.unpack(plain, null) }.getOrNull()
    }

    private val before get() = File(app.filesDir, BEFORE)

    /** Reads module [m]'s files from its owner. */
    private suspend fun files(m: BackupModule, now: Long): Map<String, ByteArray> = when (m) {
        BackupModule.SETTINGS -> mapOf(SETTINGS to store.exportRaw().toByteArray())
        BackupModule.THEMES -> buildMap {
            val theme = store.themeFlow.value ?: store.current.let { Theme(it.theme, it.keyRadiusDp) }
            put(THEME, ThemeFormat.write(theme, now).toByteArray())
            put(LIBRARY, ThemeLibraryFormat.write(library.state.value, now).toByteArray())
            val used = (library.state.value.saved.map { it.theme.image } + theme.image).filterNotNull().toSet()
            library.images.listFiles()?.filter { it.name in used }?.forEach { put("images/" + it.name, it.readBytes()) }
        }
        BackupModule.DICTIONARY -> mapOf(DICTIONARY to dictionaries.exportUser().toByteArray())
        BackupModule.LEARNED -> mapOf(LEARNED to learning.export().toByteArray())
        BackupModule.MEMORY -> mapOf(MEMORY to MemoryFormat.write(memory.current, now).toByteArray())
    }

    /** Puts module [m]'s [files] back through its owner. Returns: false when they do not read. */
    private suspend fun restore(m: BackupModule, files: Map<String, ByteArray>): Boolean = when (m) {
        BackupModule.SETTINGS -> files[SETTINGS]?.let { store.importRaw(it.toString(Charsets.UTF_8)) } ?: false
        BackupModule.THEMES -> {
            val theme = files[THEME]?.let { ThemeFormat.read(it.toString(Charsets.UTF_8)) }
            val lib = files[LIBRARY]?.let { ThemeLibraryFormat.read(it.toString(Charsets.UTF_8)) }
            if (theme == null || lib == null) {
                false
            } else {
                files.filterKeys { it.startsWith("images/") }.forEach { (name, bytes) ->
                    val file = name.removePrefix("images/")
                    if (IMAGE.matches(file)) writeAtomically(File(library.images, file), bytes)
                }
                library.update { lib }
                store.replaceTheme(theme)
                true
            }
        }
        BackupModule.DICTIONARY -> files[DICTIONARY]?.let { dictionaries.restoreUser(it.toString(Charsets.UTF_8)) } ?: false
        BackupModule.LEARNED -> files[LEARNED]?.let { learning.import(it.toString(Charsets.UTF_8)) != null } ?: false
        BackupModule.MEMORY -> files[MEMORY]?.let { bytes ->
            val read = MemoryFormat.read(bytes.toString(Charsets.UTF_8)) ?: return@let false
            memory.update { read }
            true
        } ?: false
    }

    /** When module [m]'s data on this device last changed (its files' times), or null when there is none. */
    internal fun updated(m: BackupModule): Long? {
        val files = app.filesDir
        val paths = when (m) {
            BackupModule.SETTINGS -> listOf(File(files, "datastore/settings.preferences_pb"))
            BackupModule.THEMES -> listOf(File(files, "themes/current.json"), File(files, "themes/library.json"))
            BackupModule.DICTIONARY -> listOf(File(files, "dictionaries/user.json"), File(files, "dictionaries/user.kenc"))
            BackupModule.LEARNED -> listOf(File(files, "keyboard/learned.json"), File(files, "keyboard/learned.kenc"))
            BackupModule.MEMORY -> listOf(File(files, "keyboard/memory.json"))
        }
        val disk = paths.filter { it.isFile }.maxOfOrNull { it.lastModified() }
        if (m == BackupModule.LEARNED) {
            val mem = learning.updatedUtcMs.takeIf { it > 0L }
            return listOfNotNull(disk, mem).maxOrNull()
        }
        return disk
    }

    private fun versionName(): String = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()

    companion object {
        private const val SETTINGS = "settings.json"
        private const val THEME = "current.json"
        private const val LIBRARY = "library.json"
        private const val DICTIONARY = "user.json"
        private const val LEARNED = "learned.json"
        private const val MEMORY = "memory.json"
        private const val BEFORE = "backup/before-restore.kbak"
        private const val RESTORE_STARTED = "restore_started_utc_ms"
        private val IMAGE = Regex("[A-Za-z0-9_-]{1,64}\\.png")

        /** Scrubs learned readings from the private undo snapshot file without affecting other modules (T19-L04). */
        internal fun scrubLearningUndo(context: Context): Boolean =
            BackupUndoSeal.scrubModule(File(context.applicationContext.filesDir, BEFORE), BackupModule.LEARNED, BackupUndoSeal::keystoreKey)
    }
}
