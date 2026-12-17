package com.yuanzhe.kotomo.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.InterProcessCoordinator
import androidx.datastore.core.ReadScope
import androidx.datastore.core.Storage
import androidx.datastore.core.StorageConnection
import androidx.datastore.core.WriteScope
import androidx.datastore.core.createSingleProcessCoordinator
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Provides a [DataStore] backed by real [PreferencesFileSerializer] bytes on disk whose commit
 * uses [Files.move] with [StandardCopyOption.REPLACE_EXISTING] (T19-S01).
 *
 * Notes: DataStore's `FileStorage` falls back to `File.renameTo` in JVM unit tests without
 * `Build.VERSION.SDK_INT >= 26`, which fails on Windows when replacing an existing file.
 */
internal fun testPreferencesDataStore(file: File, scope: CoroutineScope): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(storage = ReplacingFilePreferencesStorage(file), scope = scope)

/** File-backed [Storage] that atomically replaces [file] on Windows and POSIX hosts alike. */
private class ReplacingFilePreferencesStorage(private val file: File) : Storage<Preferences> {
    private val coordinator: InterProcessCoordinator = createSingleProcessCoordinator(file.canonicalPath)
    private val transaction = Mutex()

    override fun createConnection(): StorageConnection<Preferences> = object : StorageConnection<Preferences> {
        private val closed = AtomicBoolean(false)
        override val coordinator: InterProcessCoordinator get() = this@ReplacingFilePreferencesStorage.coordinator

        override suspend fun <R> readScope(block: suspend ReadScope<Preferences>.(locked: Boolean) -> R): R {
            check(!closed.get()) { "StorageConnection has already been disposed." }
            val locked = transaction.tryLock()
            val scope = object : ReadScope<Preferences> {
                private val scopeClosed = AtomicBoolean(false)
                override suspend fun readData(): Preferences {
                    check(!scopeClosed.get()) { "ReadScope has already been closed." }
                    if (!file.exists()) return PreferencesFileSerializer.defaultValue
                    return file.inputStream().use { PreferencesFileSerializer.readFrom(it) }
                }
                override fun close() { scopeClosed.set(true) }
            }
            return try {
                scope.block(locked)
            } finally {
                scope.close()
                if (locked) transaction.unlock()
            }
        }

        override suspend fun writeScope(block: suspend WriteScope<Preferences>.() -> Unit) {
            check(!closed.get()) { "StorageConnection has already been disposed." }
            transaction.withLock {
                file.parentFile?.mkdirs()
                val scope = object : WriteScope<Preferences> {
                    private val scopeClosed = AtomicBoolean(false)
                    override suspend fun readData(): Preferences {
                        check(!scopeClosed.get()) { "WriteScope has already been closed." }
                        if (!file.exists()) return PreferencesFileSerializer.defaultValue
                        return file.inputStream().use { PreferencesFileSerializer.readFrom(it) }
                    }
                    override suspend fun writeData(value: Preferences) {
                        check(!scopeClosed.get()) { "WriteScope has already been closed." }
                        val tmp = File(file.parentFile, "${file.name}.tmp")
                        try {
                            tmp.outputStream().use { PreferencesFileSerializer.writeTo(value, it) }
                            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        } catch (e: Throwable) {
                            tmp.delete()
                            throw e
                        }
                    }
                    override fun close() { scopeClosed.set(true) }
                }
                try {
                    scope.block()
                } finally {
                    scope.close()
                }
            }
        }

        override fun close() { closed.set(true) }
    }
}
