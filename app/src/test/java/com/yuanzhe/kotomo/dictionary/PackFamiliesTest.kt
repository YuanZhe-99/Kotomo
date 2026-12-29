package com.yuanzhe.kotomo.dictionary

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercises T17 family downloads, runtime switches and recovery with local release fixtures. */
class PackFamiliesTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = File(folder.root, "dict")
    private val rime get() = File(folder.root, "rime")
    private val work get() = File(folder.root, "transfer")
    private val compiled get() = File(rime, DictionaryFormat.PACKS_BIN_DICT)
    private val wanxiang = PackFamilies.groups.getValue("wanxiang")
    private val calls = mutableListOf<String>()

    /** Opens the same real files after a simulated process restart. */
    private fun store() = DictionaryStore(dir, rime, Dispatchers.Unconfined)

    /** Serves a single digest-checked archive with real catalog member names. */
    private fun release(version: Int, sources: List<DictionarySource> = wanxiang): Downloader {
        val archive = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { zip ->
                for (source in sources) {
                    val input = source.inputs.single() as Input.Release
                    zip.putNextEntry(ZipEntry(input.member!!))
                    val word = if (source.lang == Lang.ZH) "你好\tni hao\t$version" else "Edamame\t\t$version"
                    zip.write("---\n...\n$word\n".toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }
        val url = "https://example.invalid/dicts.zip"
        val info = """{"assets":[{"name":"dicts.zip","size":${archive.size},"digest":"sha256:$sha","browser_download_url":"$url"}]}""".toByteArray()
        return Downloader(Transport { address ->
            calls += address
            val bytes = if (address == url) archive else info
            Response(200, bytes.size.toLong(), null, bytes.inputStream())
        })
    }

    /** T17 checks catalog coverage, mixed-language membership and the actual shared transfer estimates. */
    @Test fun transferEstimatesCountCommonInputsOnce() {
        val groups = PackFamilies.groups
        assertEquals(setOf("wanxiang", "thuocl", "ice", "frost", "wiki", "sudachi", "ut", "scowl", "rail", "names"), groups.keys)
        assertEquals(Sources.ALL.toSet(), groups.values.flatten().toSet())
        assertEquals(8, wanxiang.size)
        assertEquals(30_659_700L, PackFamilies.bytes(wanxiang))
        assertEquals(44_261_129L, PackFamilies.bytes(groups.getValue("frost")))
        assertEquals(14_706_241L + 186_538L, PackFamilies.bytes(groups.getValue("ice")))
        val thuocl = groups.getValue("thuocl")
        assertEquals(11, thuocl.size)
        assertEquals(thuocl.sumOf { it.downloadBytes } - 10L * 114_150, PackFamilies.bytes(thuocl))
        assertEquals(Sources.of("ja-rail")!!.downloadBytes, PackFamilies.bytes(groups.getValue("rail") + groups.getValue("sudachi")))
        assertTrue(groups.getValue("sudachi").all { it.inputs.single().transferKey in PackFamilies.sharedInputs })
    }

    /** T17 checks withdrawal of automatic update consent while a previously eligible batch is converting. */
    @Test fun optOutDuringConversionCancelsPublication() = runBlocking {
        val store = store()
        val branches = wanxiang.take(2)
        release(1).installGroup(branches, store, work) {}
        store.acceptOnline(DictionaryUpdates.NOTICE)
        val before = store.state.value
        val replacing = before.packs.associate { it.meta.id to it.meta }
        val job = launch {
            release(2).installGroup(branches, store, work, replacing,
                allowed = { d -> before.packs.all { DictionaryUpdates.eligible(d, it, true) } }) {
                if (it.step == Progress.Step.STORE && it.file == 2) {
                    runBlocking { assertTrue(store.changeOptions { policy -> policy.copy(automatic = false) }) }
                }
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(before.generation, store.state.value.generation)
        assertEquals(before.packs, store.state.value.packs)
        assertFalse(store.state.value.updates.automatic)
        assertFalse(work.exists())
    }

    /** T17 checks that a check and install share one metadata request, one ZIP and one publication. */
    @Test fun oneArchiveInstallsEightBranchesAndTheirMasterIsReversible() = runBlocking {
        val store = store()
        val client = release(1)
        val revisions = wanxiang.map { client.revision(it, File(folder.root, "checks")) }
        val reports = mutableListOf<Progress>()
        val results = client.installGroup(wanxiang, store, work) { reports.add(it) }
        val converting = reports.filter { it.step == Progress.Step.CONVERT }
        assertEquals(wanxiang.map { it.id }, converting.map { it.branch })
        assertEquals(wanxiang.indices.map { if (it == 0) null else it / 8f }, converting.map { it.fraction })
        assertEquals(1, reports.filter { it.step == Progress.Step.DOWNLOAD }.map { it.files }.distinct().single())
        assertEquals(2, calls.size)
        assertEquals(revisions, results.map { it.pack.extra["revision"] })
        assertEquals(8, store.state.value.packs.size)
        assertEquals(1L, store.state.value.generation)
        assertTrue(store.state.value.packs.all { it.enabled && !it.hasPrevious })
        assertEquals(7, compiled.readLines().count { it.startsWith("你好\t") })
        assertEquals("Edamame", store.inputWords().find("eda", "", true, false, false, false, false).single().text)
        assertTrue(store.setPack(wanxiang.first().id, false))
        assertTrue(store.setFamily("wanxiang", false))
        assertFalse(compiled.exists())
        assertTrue(store.inputWords().find("eda", "", true, false, false, false, false).isEmpty())
        val reopened = store().also { it.load() }
        assertEquals(setOf("wanxiang"), reopened.state.value.disabledFamilies)
        assertEquals(7, reopened.state.value.packs.count { it.enabled })
        assertTrue(reopened.setFamily("wanxiang", true))
        assertEquals(6, compiled.readLines().count { it.startsWith("你好\t") })
        assertEquals("Edamame", reopened.inputWords().find("eda", "", true, false, false, false, false).single().text)
        assertFalse(work.exists())
    }

    /** T17 reports measured download bytes and no artificial percentage for unknown-length streams. */
    @Test fun progressKeepsUnknownSizesAndLocalWorkDistinct() {
        val request = Progress(Progress.Step.DOWNLOAD, file = 1, files = 1, done = 40)
        assertEquals(null, request.fraction)
        assertEquals(null, request.copy(total = 0).fraction)
        assertEquals(.4f, request.copy(total = 100).fraction)
        assertEquals(1f, request.copy(total = 39).fraction)
        assertEquals(null, Progress(Progress.Step.STORE).fraction)
        assertEquals(.5f, Progress(Progress.Step.CONVERT, file = 3, files = 4).fraction)
    }

    /** T17 checks a partial fill, manual replacement, scheduled opt-outs and a reverted revision. */
    @Test fun completingAndUpdatingPreserveChoicesAndRollback() = runBlocking {
        val store = store()
        val id = wanxiang.first().id
        release(1).install(wanxiang.first(), store, work) {}
        store.setPack(id, false)
        store.acceptOnline(DictionaryUpdates.NOTICE)
        store.changeOptions { it.copy(days = 7, excluded = setOf(id)) }
        val old = store.state.value.packs.single()
        release(2).installGroup(wanxiang.drop(1), store, work) {}
        assertEquals(old, store.state.value.packs.single { it.meta.id == id })
        assertEquals(7, store.state.value.packs.count { it.enabled })
        val before = store.state.value
        release(3).installGroup(wanxiang, store, work, before.packs.associate { it.meta.id to it.meta }) {}
        val after = store.state.value
        assertEquals(before.generation + 1, after.generation)
        assertEquals(before.updates, after.updates)
        assertEquals(7, after.packs.count { it.enabled })
        assertTrue(after.packs.all { it.hasPrevious })
        val updated = after.packs.single { it.meta.id == id }
        assertFalse(updated.enabled)
        assertFalse(DictionaryUpdates.eligible(after, updated, true))
        val enabled = after.packs.first { it.enabled }
        assertTrue(DictionaryUpdates.eligible(after, enabled, true))
        store.setFamily("wanxiang", false)
        assertFalse(DictionaryUpdates.eligible(store.state.value, enabled, true))
        store.changeOptions { it.copy(includeDisabled = true) }
        assertTrue(DictionaryUpdates.eligible(store.state.value, enabled, true))
        assertFalse(DictionaryUpdates.eligible(store.state.value, updated, true))
        assertTrue(store.rollBackPack(enabled.meta.id))
        val rolled = store.state.value
        val previous = rolled.packs.single { it.meta.id == enabled.meta.id }
        assertFalse(DictionaryUpdates.eligible(rolled, previous, true, enabled.meta.extra.str("revision")))
        assertTrue(DictionaryUpdates.eligible(rolled, previous, true, "different"))
        assertFalse(DictionaryUpdates.eligible(rolled, enabled, true, "different"))
        assertTrue(store.uninstallFamily("wanxiang"))
        assertTrue(store.state.value.packs.isEmpty())
        assertFalse(compiled.exists())
        assertTrue(store.state.value.disabledFamilies.isEmpty())
        assertTrue(File(dir, "packs").listFiles().orEmpty().isEmpty())
    }

    /** T17 checks shared raw readings, including reuse of the files hashed during the update pass. */
    @Test fun rawFilesCheckedOnceAndIdiomTableHonorsFamily() = runBlocking {
        val store = store()
        /** Supplies the bytes for both the synthetic catalog hashes and the simulated transport. */
        fun fixture(url: String) = (if (url.endsWith("8105.dict.yaml")) "---\n...\n你\tni\t1\n好\thao\t1\n" else "你好\t30\n").toByteArray()
        val client = Downloader(Transport { url ->
            calls += url
            val bytes = fixture(url)
            Response(200, bytes.size.toLong(), null, bytes.inputStream())
        })
        val sources = PackFamilies.groups.getValue("thuocl").map { source ->
            source.copy(inputs = source.inputs.map { input ->
                val pin = input as Input.Plain
                val hash = MessageDigest.getInstance("SHA-256").digest(fixture(pin.url))
                pin.copy(sha256 = hash.joinToString("") { "%02x".format(it) })
            })
        }
        sources.forEach { client.revision(it, File(folder.root, "checks")) }
        client.installGroup(sources, store, work) {}
        assertEquals(12, calls.size)
        assertEquals(12, calls.distinct().size)
        assertTrue(store.packTable("zh-thuocl-idioms")!!.isFile)
        assertTrue(store.setFamily("thuocl", false))
        assertEquals(null, store.packTable("zh-thuocl-idioms"))
        assertEquals("", File(rime, DictionaryFormat.PACKS_TABLE).readText())
    }

    /** T17 rejects a modified raw file before publishing any branch of the family. */
    @Test fun corruptedPlainInputCannotInstall() {
        val store = store()
        val client = Downloader(Transport { Response(200, 3, null, byteArrayOf(1, 2, 3).inputStream()) })
        val error = assertThrows(DownloadException::class.java) {
            runBlocking { client.installGroup(PackFamilies.groups.getValue("thuocl"), store, work) {} }
        }
        assertEquals(DownloadProblem.HASH, error.problem)
        assertTrue(store.state.value.packs.isEmpty())
        assertFalse(work.exists())
    }

    /** T17 checks that the Japanese supplemental index follows the family master independently. */
    @Test fun japaneseWordsFollowBothMasterSwitches() = runBlocking {
        val store = store()
        val pack = PackInfo("ja-sudachi-core", mapOf("en" to "Test"), Lang.JA, "general", "", "", "1", true)
        assertTrue(store.install(pack, sequenceOf(Entry(Lang.JA, "橋", "はし", 50, Source.DOWNLOAD))))
        /** Looks up the fixture through the same index as the IME. */
        suspend fun matches() = store.inputWords().find("hashi", "はし", false, true, false, false, false).map { it.text }
        assertEquals(listOf("橋"), matches())
        store.setFamily("sudachi", false)
        assertTrue(matches().isEmpty())
        store.setSources(downloads = false)
        store.setFamily("sudachi", true)
        assertTrue(matches().isEmpty())
        store.setSources(downloads = true)
        assertEquals(listOf("橋"), matches())
    }

    /** T17 checks cancellation, a missing member and publication failure after every branch was staged. */
    @Test fun interruptedBatchPreservesLiveAndPreviousVersions() = runBlocking {
        val store = store()
        val branches = wanxiang.take(2)
        release(1).installGroup(branches, store, work) {}
        val first = compiled.readText()
        release(2).installGroup(branches, store, work) {}
        val second = compiled.readText()
        val before = store.state.value
        val cancelled = launch {
            release(3).installGroup(branches, store, work) { if (it.step == Progress.Step.STORE && it.file == 2) cancel() }
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertEquals(DownloadProblem.UNPACK, assertThrows(DownloadException::class.java) {
            runBlocking { release(4, branches.take(1)).installGroup(branches, store, work) {} }
        }.problem)
        val blocked = File(rime, "${DictionaryFormat.PACKS_BIN_DICT}.tmp").apply { mkdir() }
        assertEquals(DownloadProblem.STORAGE, assertThrows(DownloadException::class.java) {
            runBlocking { release(5).installGroup(branches, store, work) {} }
        }.problem)
        blocked.delete()
        val plain = File(rime, DictionaryFormat.PACKS_TABLE)
        assertTrue(plain.delete())
        assertTrue(plain.mkdir())
        assertEquals(DownloadProblem.STORAGE, assertThrows(DownloadException::class.java) {
            runBlocking { release(6).installGroup(branches, store, work) {} }
        }.problem)
        assertTrue(plain.delete())
        assertEquals(before, store.state.value)
        assertEquals(second, compiled.readText())
        assertFalse(work.exists())
        assertTrue(File(dir, "packs").listFiles().orEmpty().none { it.name.startsWith(".") })
        val restored = store().also { it.load() }
        assertEquals(before.packs, restored.state.value.packs)
        branches.forEach { assertTrue(restored.rollBackPack(it.id)) }
        assertEquals(first, compiled.readText())
    }
}
