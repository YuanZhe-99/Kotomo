package com.yuanzhe.kotomo.settings

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Covers the settings part of a backup (T19-roundtrip, PLAN §11.6): every value and its type, unknown keys included. */
class SettingsRawTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun rawExportRestoresEveryValue() = runBlocking { // T19-roundtrip
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File(folder.root, "s.preferences_pb")
        val data = testPreferencesDataStore(file, scope)
        val store = SettingsStore(data, scope)
        store.update { it.copy(incognito = true, split = SplitLayout.NEVER) }
        data.updateData { it.toMutablePreferences().apply { this[stringPreferencesKey("future.key")] = "kept"; this[intPreferencesKey("future.n")] = 7 } }
        val raw = store.exportRaw()
        store.update { it.copy(incognito = false, split = SplitLayout.ALWAYS) }
        data.updateData { it.toMutablePreferences().apply { remove(stringPreferencesKey("future.key")) } }
        assert(store.importRaw(raw))
        val s = store.flow.first { it.incognito }
        assertEquals(SplitLayout.NEVER, s.split)
        val prefs = data.data.first()
        assertEquals("kept", prefs[stringPreferencesKey("future.key")])
        assertEquals(7, prefs[intPreferencesKey("future.n")])
        // Negative: text that is not an export changes nothing.
        assertFalse(store.importRaw("""{"hello":1}"""))
        assertEquals(SplitLayout.NEVER, store.current.split)
        scope.cancel()
        // Re-open the same file on a fresh DataStore to verify bytes were persisted across replaces (T19-S01).
        val reopenedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val reopened = testPreferencesDataStore(file, reopenedScope).data.first()
        assertEquals("kept", reopened[stringPreferencesKey("future.key")])
        assertEquals(7, reopened[intPreferencesKey("future.n")])
        reopenedScope.cancel()
    }

    /** T19-S02: malformed/out-of-range/wrong-version raw imports are rejected whole without clearing privacy flags. */
    @Test
    fun malformedRawImportIsRejectedWithoutClearingExistingSettings() = runBlocking { // T19-S02
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File(folder.root, "s2.preferences_pb")
        val data = testPreferencesDataStore(file, scope)
        val store = SettingsStore(data, scope)
        store.update { it.copy(incognito = true, learnedEncrypted = true, split = SplitLayout.NEVER) }
        store.flow.first { it.incognito && it.learnedEncrypted }

        val badPayloads = listOf(
            """{"format_version": 2, "values": {}}""",
            """{"values": {}}""",
            """{"format_version": 1, "values": {"layout.height_percent": {"type": "int", "value": "oops"}}}""",
            """{"format_version": 1, "values": {"layout.height_percent": {"type": "int", "value": 999}}}""",
            """{"format_version": 1, "values": {"privacy.incognito": {"type": "string", "value": "false"}}}""",
            """{"format_version": 1, "values": {"mixed.level": {"type": "string", "value": "bogus"}}}""",
            """{"format_version": 1, "values": {"future.set": {"type": "string_set", "value": ["ok", 42]}}}""",
            """{"format_version": 1, "values": {"future.bad": {"type": "bytes", "value": "AA=="}}}""",
            """{"format_version": 1, "values": {"": {"type": "boolean", "value": true}}}""",
        )
        for (payload in badPayloads) {
            assertFalse("must reject: $payload", store.importRaw(payload))
            val cur = store.flow.first()
            assert(cur.incognito && cur.learnedEncrypted && cur.split == SplitLayout.NEVER)
        }
        // Valid unknown key is accepted alongside valid settings.
        val valid = """{"format_version": 1, "values": {"privacy.incognito": {"type": "boolean", "value": true}, "future.flag": {"type": "string", "value": "v2"}}}"""
        assert(store.importRaw(valid))
        assertEquals("v2", data.data.first()[stringPreferencesKey("future.flag")])
        scope.cancel()
    }
}
