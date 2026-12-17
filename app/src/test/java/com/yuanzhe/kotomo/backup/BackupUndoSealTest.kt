package com.yuanzhe.kotomo.backup

import com.yuanzhe.kotomo.ime.Learned
import com.yuanzhe.kotomo.ime.LearnedReading
import com.yuanzhe.kotomo.ime.MixedLearning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * T19-L04 & T19-L05: private undo backup encryption, learning scrub, synchronous `clearNow`
 * failure reporting, and sync timestamp sampling invariant.
 */
class BackupUndoSealTest {
    @get:Rule val folder = TemporaryFolder()

    private fun aesKey(seed: Int): SecretKey = SecretKeySpec(ByteArray(32) { (it * seed + 7).toByte() }, "AES")

    private fun sampleContent(includeSettings: Boolean): BackupContent {
        val learnedBytes = """{"format_version":2,"readings":[{"input":"secret","text":"秘密詞","count":1,"used_utc_ms":100}]}""".toByteArray()
        val files = linkedMapOf("learned/learned.json" to learnedBytes)
        val mods = linkedMapOf(BackupModule.LEARNED to ModuleInfo(100L, 1, learnedBytes.size.toLong()))
        if (includeSettings) {
            val sBytes = """{"format_version":1,"values":{}}""".toByteArray()
            files["settings/settings.json"] = sBytes
            mods[BackupModule.SETTINGS] = ModuleInfo(100L, 1, sBytes.size.toLong())
        }
        return BackupContent(BackupManifest(BackupFormat.VERSION, 100L, "0.2.2", mods), files)
    }

    @Test
    fun undoSealEncryptsAndRejectsWrongKeyOrTamper() { // T19-L04
        val key = aesKey(3)
        val plain = BackupFormat.pack(sampleContent(includeSettings = false), null)
        val sealed = BackupUndoSeal.seal(plain, key)
        assertEquals(BackupUndoSeal.CONTAINER, BackupUndoSeal.container(sealed))
        assertFalse(String(sealed).contains("秘密詞"))
        assertFalse(String(sealed).contains("secret"))
        assertTrue(BackupUndoSeal.open(sealed, key).contentEquals(plain))
        val wrongKey = runCatching { BackupUndoSeal.open(sealed, aesKey(5)) }.exceptionOrNull()
        assertTrue(wrongKey is GeneralSecurityException)
        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }
        assertTrue(runCatching { BackupUndoSeal.open(tampered, key) }.exceptionOrNull() is GeneralSecurityException)
    }

    @Test
    fun scrubModuleRemovesLearnedKeepsSettingsAndDeletesWhenEmpty() { // T19-L04
        val key = aesKey(9)
        val file = File(folder.root, "before-restore.kbak")

        // Sealed snapshot with both LEARNED and SETTINGS: scrub removes LEARNED and preserves SETTINGS.
        file.writeBytes(BackupUndoSeal.seal(BackupFormat.pack(sampleContent(includeSettings = true), null), key))
        assertTrue(BackupUndoSeal.scrubModule(file, BackupModule.LEARNED) { key })
        assertTrue(file.isFile)
        val after = BackupFormat.unpack(BackupUndoSeal.open(file.readBytes(), key), null)
        assertNull(after.manifest.modules[BackupModule.LEARNED])
        assertNotNull(after.manifest.modules[BackupModule.SETTINGS])
        assertFalse(after.files.keys.any { it.startsWith("learned/") })

        // Sealed snapshot with only LEARNED: scrub deletes the file completely.
        file.writeBytes(BackupUndoSeal.seal(BackupFormat.pack(sampleContent(includeSettings = false), null), key))
        assertTrue(BackupUndoSeal.scrubModule(file, BackupModule.LEARNED) { key })
        assertFalse(file.exists())

        // Legacy unsealed snapshot with only LEARNED: scrub deletes the file too.
        file.writeBytes(BackupFormat.pack(sampleContent(includeSettings = false), null))
        assertTrue(BackupUndoSeal.scrubModule(file, BackupModule.LEARNED) { key })
        assertFalse(file.exists())

        // Missing file succeeds; directory at target path returns false instead of falsely succeeding.
        assertTrue(BackupUndoSeal.scrubModule(file, BackupModule.LEARNED) { key })
        val dir = File(folder.root, "not-a-file").apply { mkdirs() }
        assertFalse(BackupUndoSeal.scrubModule(dir, BackupModule.LEARNED) { key })
    }

    @Test
    fun clearNowReportsFalseWhenEncryptedSaveFails() { // T19-L04
        var failKey = false
        val key = aesKey(11)
        val plain = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        val store = MixedLearning(plain, sealed) { if (failKey) throw IllegalStateException("keystore down") else key }
        store.setEncrypted(true)
        store.update { Learned(mapOf(("shu" to "書") to LearnedReading("shu", "書", 1, 100L))) }
        store.flush()
        assertTrue(sealed.isFile)

        failKey = true
        assertFalse("clearNow must return false when sealing fails", store.clearNow())
        assertTrue("in-memory state stays consistent when disk clear fails", store.current.readings.isNotEmpty())

        failKey = false
        assertTrue(store.clearNow())
        assertTrue(store.current.readings.isEmpty())
        assertTrue(MixedLearning(plain, sealed) { key }.current.readings.isEmpty())
    }

    @Test
    fun syncDecideKeepsConcurrentLocalEditPendingWhenSampledAtCollect() { // T19-L05
        val sampledAtCollect = 100L
        val uploadedSha = SyncFormat.sha256("v1".toByteArray())
        val recorded = ModuleSync(sampledAtCollect, uploadedSha)
        // A concurrent local edit bumped local timestamp to 200 during remote.put: next sync MUST upload.
        assertEquals(SyncAction.UPLOAD, SyncFormat.decide(recorded, 200L, uploadedSha))
        // Without a concurrent edit, next sync is NONE.
        assertEquals(SyncAction.NONE, SyncFormat.decide(recorded, 100L, uploadedSha))
    }
}
