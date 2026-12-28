package com.yuanzhe.kotomo.dictionary

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Checks the dictionary store (T17, PLAN §10.5): the versioned `user.json` (unknown members kept,
 * the previous version for rollback, a newer file never overwritten), the switches, and the three
 * librime tables, where untrusted entries only ever reach the low-priority one.
 */
class DictionaryStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val dir get() = File(folder.root, "dictionaries")
    private val rime get() = File(folder.root, "rime")
    private fun store() = DictionaryStore(dir, rime, Dispatchers.Unconfined) { NOW }

    /** T17: manual-only consent never enables a scheduled request. Unrelated settings do not rebuild tables. */
    @Test
    fun updatePolicyRequiresNewConsentAndPersistsWithoutChangingInputTables() = runBlocking {
        val store = store()
        assertTrue(store.load())
        val generation = store.state.value.generation
        val defaults = store.state.value.updates
        assertTrue(defaults.automatic && defaults.unmetered && defaults.battery && defaults.storage)
        assertFalse(defaults.permits("a", true, 0))
        assertFalse(defaults.permits("a", true, 1))
        assertTrue(store.acceptOnline(DictionaryUpdates.NOTICE, false))
        assertFalse(store.state.value.updates.permits("a", true, DictionaryUpdates.NOTICE))
        assertTrue(store.changeOptions { it.copy(automatic = true, days = 7, excluded = setOf("b")) })
        assertEquals(generation, store.state.value.generation)
        val d = this@DictionaryStoreTest.store().also { it.load() }.state.value
        assertEquals(7, d.updates.days)
        assertTrue(d.updates.permits("a", true, d.onlineAccepted))
        assertFalse(d.updates.permits("a", false, d.onlineAccepted))
        assertFalse(d.updates.permits("b", true, d.onlineAccepted))
    }

    /** T17: personal input is isolated from protected contexts and downloaded indexes honor switches. */
    @Test
    fun supplementalSuggestionsHonorPrivacyLanguageAndPackSwitches() = runBlocking {
        val s = store()
        val entry = Entry(Lang.JA, "枝豆", "えだまめ", 80, Source.MANUAL)
        assertTrue(s.put(entry))
        fun matches(index: InputWords, enabled: Boolean) = index.find("edamame", "えだまめ", true, true, false, false, enabled).map { it.text }
        assertEquals(listOf(entry.text), matches(s.inputWords(), true))
        assertTrue(matches(s.inputWords(), false).isEmpty())
        val pack = PackInfo("en-ice-tech", mapOf("en" to "Tech"), Lang.EN, "tech", "GPL-3.0", "iDvel", "v1", true)
        assertTrue(s.install(pack, sequenceOf(Entry(Lang.EN, "Edamame", null, 50, Source.DOWNLOAD))))
        assertEquals(listOf("Edamame"), matches(s.inputWords(), false))
        assertEquals("Edamame", s.inputWords().find("eda", "", true, false, false, false, false).single().text)
        assertTrue(s.inputWords().find("ed", "", true, false, false, false, false).isEmpty())
        assertTrue(s.inputWords().find("edo", "", true, false, false, false, false).isEmpty())
        assertTrue(s.inputWords().find("edamame", "", false, true, false, false, false).isEmpty())
        assertTrue(s.setPack(pack.id, false))
        assertTrue(matches(s.inputWords(), false).isEmpty())
        assertTrue(s.setSources(custom = false))
        assertTrue(matches(s.inputWords(), true).isEmpty())
    }
    /** T17: untrusted imports cannot displace manual or downloaded words with the same reading. */
    @Test
    fun supplementalWordsKeepTheTrustOrder() = runBlocking {
        val s = store()
        val pack = PackInfo("test-ja", mapOf("en" to "Fixture"), Lang.JA, "test", "", "", "1", true)
        val manual = Entry(Lang.JA, "橋", "はし", 1, Source.MANUAL)
        assertTrue(s.put(manual))
        assertTrue(s.put(manual.copy(text = "箸", source = Source.IMPORT, weight = 100)))
        assertTrue(s.install(pack, sequenceOf(manual.copy(text = "端", source = Source.DOWNLOAD))))
        val words = s.inputWords()
        assertEquals(listOf("橋", "端", "箸"), words.find("hashi", "はし", false, true, false, false, true).map { it.text })
        assertEquals("端", words.find("hashi", "はし", false, true, false, false, false).single().text)
    }

    /** T17: JMnedict aliases follow their individual switches, independently of kana input. */
    @Test
    fun nameAliasesRequireTheCorrespondingConversionDirection() = runBlocking {
        val source = Sources.of("ja-names")!!
        val pack = PackInfo(source.id, source.titles, source.lang, source.category, source.license, source.attribution, "1", true)
        val entry = Entry(Lang.JA, "東京", "とうきょう", 50, Source.DOWNLOAD)
        val aliases = folder.newFile("aliases.tsv").apply { writeText("etokyo\t東京\tとうきょう\npdongjing\t東京\tとうきょう\n") }
        val store = store()
        assertTrue(store.install(pack, sequenceOf(entry), aliases))
        val index = store.inputWords()
        fun lookup(raw: String, pinyin: Boolean, english: Boolean) = index.find(raw, "", false, false, pinyin, english, false)
        assertEquals(entry.text, lookup("Tokyo", false, true).single().text)
        assertEquals(entry.reading, lookup("dongjing", true, false).single().reading)
        assertTrue(lookup("tokyo", true, false).isEmpty())
        assertTrue(lookup("dongjing", false, true).isEmpty())
        assertTrue(lookup("toky", true, true).isEmpty())
        assertTrue(store.setPack(pack.id, false))
        assertTrue(store.inputWords().find("tokyo", entry.reading!!, true, true, true, true, true).isEmpty())
    }

    /** T17: cancellation in the final batch leaves the active version and no staging files. */
    @Test
    fun interruptedInstallPreservesTheActivePack() = runBlocking {
        val s = store()
        val pack = PackInfo("test", mapOf("en" to "Fixture"), Lang.EN, "test", "", "", "1", true)
        val entry = Entry(Lang.EN, "Edamame", null, 50, Source.DOWNLOAD)
        assertTrue(s.install(pack, sequenceOf(entry)))
        val original = s.state.value.packs.single()
        assertTrue(original.bytes > 0)
        val task = launch {
            val job = this
            s.install(pack.copy(version = "2"), sequence {
                yield(entry.copy(text = "Other"))
                job.cancel()
            }, replacing = original.meta)
        }
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(File(dir, "packs/test.new").exists())
        assertTrue(s.load())
        assertEquals(original, s.state.value.packs.single())
        assertTrue(s.uninstall(pack.id))
        assertFalse(s.install(pack.copy(version = "2"), sequenceOf(entry), replacing = original.meta))
        assertTrue(s.state.value.packs.isEmpty())
    }

    private fun table(name: String) = File(rime, name).readText()

    private val manual = Entry(Lang.ZH, "考拓莫", "kao tuo mo", 90, Source.MANUAL)
    private val imported = Entry(Lang.ZH, "泥好", "ni hao", 40, Source.IMPORT)
    private val generated = Entry(Lang.ZH, "尼好", "ni hao", 20, Source.GENERATED)
    private val japanese = Entry(Lang.JA, "東京", "とうきょう", 70, Source.MANUAL)

    @Test
    fun emptyTablesAreEmptyFiles() = runBlocking {
        store().load()
        for (name in listOf(DictionaryFormat.CUSTOM_TABLE, DictionaryFormat.PACKS_TABLE, DictionaryFormat.LOW_TABLE)) {
            assertEquals(name, "", table(name))
        }
    }

    @Test
    fun entriesGoToTheTableOfTheirSource() = runBlocking {
        val s = store()
        assertTrue(s.put(manual))
        assertTrue(s.put(japanese))
        assertTrue(s.import(ImportPreview(listOf(imported, generated), 0, emptyList(), 0)))
        assertEquals("考拓莫\tkaotuomo\t90\n", table(DictionaryFormat.CUSTOM_TABLE))
        // Untrusted entries rank low: only the quality −1 table, never the hand-added one.
        assertEquals("泥好\tnihao\t40\n尼好\tnihao\t20\n", table(DictionaryFormat.LOW_TABLE))
        assertEquals("", table(DictionaryFormat.PACKS_TABLE))
        // Japanese entries stay outside the Chinese tables.
        assertTrue(japanese in s.state.value.entries)
        assertEquals(null, japanese.rimeCode)
    }

    @Test
    fun theCustomSwitchEmptiesBothOfItsTables() = runBlocking {
        val s = store()
        s.put(manual)
        s.import(ImportPreview(listOf(imported), 0, emptyList(), 0))
        assertTrue(s.setSources(custom = false))
        assertEquals("", table(DictionaryFormat.CUSTOM_TABLE))
        assertEquals("", table(DictionaryFormat.LOW_TABLE))
        // The switch is kept across restarts.
        val again = store().apply { load() }
        assertFalse(again.state.value.customEnabled)
        assertEquals(2, again.state.value.entries.size)
    }

    @Test
    fun userFileIsVersionedAndKeepsUnknownMembers() = runBlocking {
        dir.mkdirs()
        File(dir, "user.json").writeText(
            """{"format_version": 1, "future": {"x": 1}, "entries": [
                 {"language": "zh", "text": "你好", "reading": "ni hao", "weight": 60, "source": "manual", "tags": ["greeting"]},
                 {"language": "zh", "text": "坏", "reading": "???", "weight": 60, "source": "manual"}
               ]}""",
        )
        val s = store()
        s.load()
        assertEquals(listOf("greeting"), s.state.value.entries.single().extra["tags"])
        s.put(manual)
        @Suppress("UNCHECKED_CAST")
        val written = Json.parse(File(dir, "user.json").readText()) as Map<String, Any?>
        assertEquals(1L, written["format_version"])
        assertEquals(NOW, written["updated_utc_ms"])
        assertEquals(mapOf("x" to 1L), written["future"])
        // The damaged entry is kept verbatim, the good one with its unknown field.
        val texts = written.list("entries")!!.map { (it as Map<*, *>)["text"] }
        assertEquals(listOf("你好", "考拓莫", "坏"), texts)
        assertTrue(File(dir, "user.prev.json").isFile)
    }

    @Test
    fun rollBackRestoresThePreviousVersion() = runBlocking {
        val s = store()
        s.put(manual)
        s.delete(manual)
        assertTrue(s.state.value.canRollBack)
        assertTrue(s.rollBack())
        assertEquals(listOf(manual), s.state.value.entries)
        assertEquals("考拓莫\tkaotuomo\t90\n", table(DictionaryFormat.CUSTOM_TABLE))
        // A second rollback undoes the first.
        assertTrue(s.rollBack())
        assertTrue(s.state.value.entries.isEmpty())
    }

    @Test
    fun aNewerFileIsNeverOverwritten() = runBlocking {
        dir.mkdirs()
        val newer = """{"format_version": 2, "entries": [{"language": "zh", "text": "你好", "reading": "ni hao", "weight": 60, "source": "manual"}]}"""
        File(dir, "user.json").writeText(newer)
        val s = store()
        s.load()
        assertTrue(s.state.value.readOnly)
        assertFalse(s.put(manual))
        assertFalse(s.import(ImportPreview(listOf(imported), 0, emptyList(), 0)))
        assertEquals(newer, File(dir, "user.json").readText())
        // It is still used.
        assertEquals("你好\tnihao\t60\n", table(DictionaryFormat.CUSTOM_TABLE))
    }

    @Test
    fun importKeepsExistingEntriesUnlessAskedToReplace() = runBlocking {
        val s = store()
        val mine = Entry(Lang.ZH, "泥好", "ni hao", 70, Source.MANUAL)
        s.put(mine)
        s.import(ImportPreview(listOf(imported), 0, emptyList(), 0))
        assertEquals(listOf(mine), s.state.value.entries)
        s.import(ImportPreview(listOf(imported), 0, emptyList(), 0), replace = true)
        assertEquals(listOf(imported), s.state.value.entries)
    }

    @Test
    fun putRefusesASecondEntryWithTheSameKey() = runBlocking {
        val s = store()
        assertTrue(s.put(manual))
        assertFalse(s.put(manual.copy(weight = 10)))
        assertTrue(s.put(manual.copy(weight = 10), old = manual))
        assertEquals(listOf(10), s.state.value.entries.map { it.weight })
    }

    @Test
    fun packsInstallRollBackAndUninstall() = runBlocking {
        val s = store()
        val pack = PackInfo("sample-zh", mapOf("en" to "Sample"), Lang.ZH, "test", "GPL-3.0", "test", "1", checked = false)
        val v1 = listOf(Entry(Lang.ZH, "蔻拓摩", "kou tuo mo", 50, Source.DOWNLOAD))
        val v2 = listOf(Entry(Lang.ZH, "寇拓摩", "kou tuo mo", 60, Source.DOWNLOAD))
        assertTrue(s.install(pack, v1.asSequence()))
        assertEquals("蔻拓摩\tkoutuomo\t50\n", table(DictionaryFormat.PACKS_TABLE))
        assertTrue(s.install(pack.copy(version = "2"), v2.asSequence()))
        assertEquals("寇拓摩\tkoutuomo\t60\n", table(DictionaryFormat.PACKS_TABLE))
        assertTrue(s.state.value.packs.single().hasPrevious)
        assertTrue(s.rollBackPack(pack.id))
        assertEquals("蔻拓摩\tkoutuomo\t50\n", table(DictionaryFormat.PACKS_TABLE))
        assertTrue(s.setPack(pack.id, false))
        assertEquals("", table(DictionaryFormat.PACKS_TABLE))
        assertTrue(s.setPack(pack.id, true))
        assertTrue(s.setSources(downloads = false))
        assertEquals("", table(DictionaryFormat.PACKS_TABLE))
        assertTrue(s.uninstall(pack.id))
        assertTrue(s.state.value.packs.isEmpty())
    }

    @Test
    fun compiledPacksWriteSpacedDictYamlWithoutEnteringPlainTable() = runBlocking {
        val s = store()
        val compiled = PackInfo(
            "zh-ice-base", mapOf("en" to "Ice Base"), Lang.ZH, "general", "GPL-3.0", "test", "1",
            checked = true, extra = mapOf("compiled" to true),
        )
        val entries = listOf(Entry(Lang.ZH, "蔻拓摩", "kou tuo mo", 80, Source.DOWNLOAD))
        assertTrue(s.install(compiled, entries.asSequence()))
        assertEquals("", table(DictionaryFormat.PACKS_TABLE))
        val dictYaml = table(DictionaryFormat.PACKS_BIN_DICT)
        assertTrue(dictYaml.startsWith(DictionaryFormat.PACKS_BIN_HEADER))
        assertTrue(dictYaml.endsWith("蔻拓摩\tkou tuo mo\t80\n"))
        assertTrue(s.setPack(compiled.id, false))
        assertFalse(File(rime, DictionaryFormat.PACKS_BIN_DICT).exists())
        // Fallback when dict.txt is absent: rebuilds kotomo_packs_bin.dict.yaml from entries.tsv.
        File(dir, "packs/${compiled.id}/dict.txt").delete()
        assertTrue(s.setPack(compiled.id, true))
        assertEquals(dictYaml, table(DictionaryFormat.PACKS_BIN_DICT))
    }

    @Test
    fun packInfoSurvivesAndBrokenOnesAreIgnored() = runBlocking {
        val s = store()
        val pack = PackInfo("sample-zh", mapOf("en" to "Sample"), Lang.ZH, "test", "GPL-3.0", "test", "2026-11-11", checked = true, extra = mapOf("future" to "kept"))
        assertTrue(s.install(pack, listOf(Entry(Lang.ZH, "蔻拓摩", "kou tuo mo", 50, Source.DOWNLOAD)).asSequence()))
        val again = store().also { it.load() }.state.value.packs.single()
        assertEquals(pack.copy(extra = pack.extra + ("count" to 1L)), again.meta)
        assertEquals(1, again.count)
        File(dir, "packs/bad").mkdirs()
        File(dir, "packs/bad/pack.json").writeText("""{"id": "bad"}""")
        assertEquals(listOf("sample-zh"), store().also { it.load() }.state.value.packs.map { it.meta.id })
    }

    @Test
    fun theDownloadNoticeIsRememberedWithItsVersion() = runBlocking {
        val s = store()
        s.load()
        assertEquals(0, s.state.value.onlineAccepted)
        assertTrue(s.acceptOnline(1))
        assertEquals(1, store().also { it.load() }.state.value.onlineAccepted)
        assertTrue(File(dir, "state.json").readText().contains("\"online_accepted\": 1"))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
