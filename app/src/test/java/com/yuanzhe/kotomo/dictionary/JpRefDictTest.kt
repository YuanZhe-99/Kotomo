package com.yuanzhe.kotomo.dictionary

import com.yuanzhe.kotomo.ime.JapaneseDict
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Unit tests for layered Japanese reference dictionary compilation, validation, stacking, and
 * persistent ordering (`JpRefDict.kt` & `JapaneseDict.JapaneseDictStack`).
 */
class JpRefDictTest {
    @Rule
    @JvmField
    val temp = TemporaryFolder()

    /** T17: streaming reference formats compile with the same reader used by the IME. */
    @Test
    fun referenceCatalogExamples() = runBlocking {
        val source = JpRefSources.of(JpRefSources.ACCENTS)!!
        val file = temp.newFile("accents.txt").apply { writeText("東京\tとうきょう\t0\ninvalid\tbroken\t12\n") }
        val output = temp.newFile("sample.kdic")
        ReferenceSources.compile(source, file, output, temp.newFolder("pitch"), "test")
        val result = JapaneseDict.open(output)!!
        assertEquals(listOf(0), result.lookupExact("東京").single().readings.single().pitches)
        assertTrue(result.lookupExact("invalid").isEmpty())
        val work = temp.newFolder("gloss")
        val gloss = temp.newFile("gloss.kdic")
        KdicWriter(work).use { writer ->
            ReferenceSources.tomoshiEntry(jsonRecord("""{"kanji":[{"text":"空"}],"kana":[{"text":"そら"}],"senses":[{"glosses":[{"text":"天空","lang":"zho"},{"text":"sky","lang":"eng"}]}]}""")!!, writer)
            writer.finish(gloss)
        }
        assertEquals("天空", JapaneseDict.open(gloss)!!.lookupExact("そら").single().senses.single().zh)
    }

    /** T17-packs: parses publisher exports only when the host's verified catalog cache is requested. */
    @Test
    fun verifiedReferenceArchives() = runBlocking {
        org.junit.Assume.assumeTrue(System.getProperty("kotomo.packs") == "1")
        val root = File(System.getProperty("kotomo.corpus.root"))
        val dir = root.resolve(".deps/catalog")
        val lock = Json.parse(root.resolve("build-lock.json").readText()) as Map<*, *>
        val catalog = (lock["dataSources"] as Map<*, *>)["catalog"] as Map<*, *>
        val hashes = catalog["sha256"] as Map<*, *>
        val cases = mapOf(JpRefSources.KANJI to "kanjidic2-en-", JpRefSources.ACCENTS to "accents.txt",
            "jp-ref-kaikki-sc" to "kaikki-sc.jsonl", "jp-ref-kaikki-tc" to "kaikki-tc.jsonl")
        for ((id, prefix) in cases) {
            val work = temp.newFolder(id)
            val raw = dir.resolve(hashes.keys.filterIsInstance<String>().single { it.startsWith(prefix) })
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            raw.inputStream().use { java.security.DigestInputStream(it, digest).copyTo(java.io.OutputStream.nullOutputStream()) }
            assertEquals(hashes[raw.name], digest.digest().joinToString("") { "%02x".format(it) })
            val output = work.resolve("reference.kdic")
            val result = ReferenceSources.compile(JpRefSources.of(id)!!, raw, output, work, id)
            println("reference: $id entries=${result.entryCount}")
            assertTrue(result.entryCount > 1000)
            assertEquals(result.entryCount, JapaneseDict.open(output)!!.size)
        }
    }

    /** T17: an invalid or unwritable replacement must leave Common in place, including its priority. */
    @Test
    fun fullEditionReplacesCommonOnlyAfterSuccessfulPublication() = runBlocking {
        val dir = temp.newFolder("editions")
        val store = JpRefStore(dir)
        val kdic = temp.newFile("one.kdic")
        KdicWriter(temp.newFolder("compile")).use { w ->
            w.addEntry("駅", "", "", listOf(JapaneseDict.Reading("えき", emptyList(), true)), emptyList())
            w.finish(kdic)
        }
        val common = JpRefMeta(JpRefSources.COMMON, "Common", "download", "1", "CC BY-SA 4.0", "EDRDG", 1, false)
        val full = common.copy(id = JpRefSources.FULL, title = "Full", enabled = true)
        assertTrue(store.installCompiled(common, kdic))
        assertTrue(store.installCompiled(common.copy(id = "import-1", sourceKind = "import"), kdic))
        assertFalse(store.installCompiled(full, temp.newFile("empty.kdic")))
        val blocker = dir.resolve("state.json.tmp").apply { mkdir() }
        assertFalse(store.installCompiled(full, kdic))
        assertTrue(blocker.delete())
        assertTrue(dir.resolve("packs/${common.id}").isDirectory)
        assertTrue(store.installCompiled(full, kdic))
        val reloaded = JpRefStore(dir).also { it.load() }.state.value.packs
        assertEquals(listOf(full.id, "import-1"), reloaded.map { it.id })
        assertEquals(kdic.length(), reloaded.first().bytes)
        assertFalse(reloaded.first().enabled)
        assertFalse(dir.resolve("packs/${common.id}").exists())
    }

    @Test
    fun compilesJmdictJsonAndZipAndMergesPitchAcrossLayers() {
        val jmdictJson = """
            {
              "version": "3.6.2",
              "dictDate": "2026-12-01",
              "words": [
                {
                  "id": "1001",
                  "kanji": [{ "common": true, "text": "紹介" }, { "common": false, "text": "招介" }],
                  "kana": [{ "common": true, "text": "しょうかい", "appliesToKanji": ["*"] }],
                  "sense": [
                    {
                      "partOfSpeech": ["n", "vs", "vt"],
                      "appliesToKana": ["*"],
                      "gloss": [{ "lang": "eng", "text": "introduction" }, { "lang": "eng", "text": "referral" }]
                    }
                  ]
                },
                {
                  "id": "1002",
                  "kanji": [{ "common": true, "text": "食べる" }],
                  "kana": [{ "common": true, "text": "たべる", "appliesToKanji": ["*"] }],
                  "sense": [
                    {
                      "partOfSpeech": ["v1", "vt"],
                      "appliesToKana": ["*"],
                      "gloss": [{ "lang": "eng", "text": "to eat" }]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val jsonFile = temp.newFile("jmdict.json").apply { writeText(jmdictJson, Charsets.UTF_8) }
        val kdicJmdict = File(temp.root, "jmdict.kdic")
        val compiled = JpRefCompiler.compileJmdict(jsonFile, kdicJmdict, temp.newFolder("w-jmdict"), "JMdict Common")
        assertEquals(2, compiled.entryCount)
        assertEquals("2026-12-01", compiled.version)

        val jm = checkNotNull(JapaneseDict.open(kdicJmdict))
        val shoukai = jm.lookup("紹介", "しょうかい").firstOrNull()
        assertNotNull(shoukai)
        assertEquals("紹介", shoukai!!.lemma)
        assertEquals("サ変", shoukai.pos)
        assertEquals("他動詞", shoukai.transitivity)
        assertTrue(shoukai.summaryEn("しょうかい").contains("introduction"))
        assertEquals("紹介", jm.lookup("招介").firstOrNull()?.lemma)
        assertEquals("紹介", jm.lookup("ショウカイ").firstOrNull()?.lemma)

        // Also test .json.zip streaming path.
        val jmZip = temp.newFile("jmdict.json.zip")
        writeZip(jmZip, "jmdict-eng-common.json" to jmdictJson.toByteArray(Charsets.UTF_8))
        val kdicZip = File(temp.root, "jmdict-zip.kdic")
        val compiledZip = JpRefCompiler.compileAuto(jmZip, kdicZip, temp.newFolder("w-zip"), "JMdict Zip")
        assertEquals(2, compiledZip.entryCount)

        // Yomitan zip with structured-content v3 + term_meta_bank pitch accent.
        val pitchZip = temp.newFile("kanjium.zip")
        writeZip(
            pitchZip,
            "index.json" to """{"title":"Kanjium Pitch","format":3,"revision":"pitch.1"}""".toByteArray(Charsets.UTF_8),
            "term_meta_bank_1.json" to """[["紹介","pitch",{"reading":"しょうかい","pitches":[{"position":0}]}]]""".toByteArray(Charsets.UTF_8),
        )
        val kdicPitch = File(temp.root, "pitch.kdic")
        val compiledPitch = JpRefCompiler.compileYomitanZip(pitchZip, kdicPitch, temp.newFolder("w-pitch"))
        assertEquals("Kanjium Pitch", compiledPitch.title)
        assertEquals(1, compiledPitch.entryCount)

        val pitchDict = checkNotNull(JapaneseDict.open(kdicPitch))
        val stack = JapaneseDict.JapaneseDictStack(
            listOf(
                JapaneseDict.DictLayer("pitch", "Kanjium Pitch", pitchDict),
                JapaneseDict.DictLayer("jmdict", "JMdict Common", jm),
            ),
        )
        // Cross-layer pitch merging fills JMdict's empty pitch list and omits the pitch-only row.
        val hits = stack.lookup("紹介", "しょうかい")
        assertEquals(1, hits.size)
        assertEquals("JMdict Common", hits[0].sourceTitle)
        assertEquals(listOf(0), hits[0].entry.preferredReading("しょうかい")?.pitches)

        // Word inspection: a high-priority homophone must not displace a lower layer's exact spelling.
        val otherZip = temp.newFile("homophone.zip")
        writeZip(otherZip,
            "index.json" to """{"title":"Other","format":3,"revision":"1"}""".toByteArray(),
            "term_bank_1.json" to """[["照会","しょうかい","n","",1,["inquiry"],1,""]]""".toByteArray())
        val otherFile = File(temp.root, "other.kdic")
        JpRefCompiler.compileYomitanZip(otherZip, otherFile, temp.newFolder("w-other"))
        val other = JapaneseDict.DictLayer("other", "Other", checkNotNull(JapaneseDict.open(otherFile)))
        val layered = JapaneseDict.JapaneseDictStack(listOf(other) + stack.layers)
        assertEquals(listOf("紹介"), layered.lookup("紹介", "しょうかい").map { it.entry.lemma })
        assertEquals(listOf("紹介"), layered.lookup("招介", "しょうかい").map { it.entry.lemma })
        assertEquals("照会", layered.lookup("しょうかい").first().entry.lemma)
    }

    @Test
    fun compilesYomitanStructuredContentAndRejectsUnsafeArchives() {
        val yomiZip = temp.newFile("yomitan-zh-en.zip")
        writeZip(
            yomiZip,
            "index.json" to """{"title":"日中词典","format":3,"revision":"2026.1","author":"TestAuthor"}""".toByteArray(Charsets.UTF_8),
            "term_bank_1.json" to """
                [
                  [
                    "勉強",
                    "べんきょう",
                    "n vs",
                    "vs",
                    100,
                    [
                      {"type":"structured-content","content":{"tag":"div","content":"学习；研究"}},
                      {"type":"text","text":"study"}
                    ],
                    1,
                    ""
                  ]
                ]
            """.trimIndent().toByteArray(Charsets.UTF_8),
        )
        val out = File(temp.root, "yomi.kdic")
        val compiled = JpRefCompiler.compileAuto(yomiZip, out, temp.newFolder("w-yomi"), "Fallback")
        assertEquals("日中词典", compiled.title)
        assertEquals("2026.1", compiled.version)
        assertEquals("TestAuthor", compiled.attribution)
        assertEquals(1, compiled.entryCount)

        val dict = checkNotNull(JapaneseDict.open(out))
        val benkyou = checkNotNull(dict.lookup("勉強").firstOrNull())
        assertTrue(benkyou.summaryZh().contains("学习"))
        assertTrue(benkyou.summaryEn().contains("study"))

        // Zip-slip rejection.
        val evilZip = temp.newFile("evil.zip")
        writeZip(evilZip, "../escape.json" to "{}".toByteArray())
        val err = runCatching {
            JpRefCompiler.compileAuto(evilZip, File(temp.root, "evil.kdic"), temp.newFolder("w-evil"), "evil")
        }.exceptionOrNull() as? JpRefException
        assertEquals(JpRefProblem.UNSAFE_ARCHIVE, err?.problem)

        // Corrupt kdic rejection.
        val badKdic = temp.newFile("bad.kdic").apply { writeBytes("KJPD\u0000\u0000\u0000\u0009bad".toByteArray()) }
        val badErr = runCatching {
            JpRefCompiler.compileAuto(badKdic, File(temp.root, "bad2.kdic"), temp.newFolder("w-bad"), "bad")
        }.exceptionOrNull() as? JpRefException
        assertNotNull(badErr)
    }

    @Test
    fun storePersistsPriorityOrderToggleAndUnknownFields() = runBlocking {
        val dir = temp.newFolder("store")
        val store = JpRefStore(dir) { 1733530000000L }

        val k1 = File(temp.root, "s1.kdic")
        val k2 = File(temp.root, "s2.kdic")
        KdicWriter(temp.newFolder("wk1")).use { w ->
            w.addEntry("猫", "名詞", "", listOf(JapaneseDict.Reading("ねこ", listOf(1), true)), listOf(JapaneseDict.Sense("猫", "cat", emptyList())))
            w.finish(k1)
        }
        KdicWriter(temp.newFolder("wk2")).use { w ->
            w.addEntry("犬", "名詞", "", listOf(JapaneseDict.Reading("いぬ", listOf(2), true)), listOf(JapaneseDict.Sense("狗", "dog", emptyList())))
            w.finish(k2)
        }

        assertTrue(store.installCompiled(JpRefMeta("dict-a", "Dict A", "download", "v1", "CC BY-SA 4.0", "A", 1, true), k1))
        assertTrue(store.installCompiled(JpRefMeta("dict-b", "Dict B", "import", "v1", "", "B", 1, true), k2))
        assertEquals(listOf("dict-a", "dict-b"), store.state.value.packs.map { it.id })

        // Reorder dict-b above dict-a and disable dict-a.
        assertTrue(store.move("dict-b", -1))
        assertTrue(store.setEnabled("dict-a", false))
        assertEquals(listOf("dict-b", "dict-a"), store.state.value.packs.map { it.id })
        assertEquals(listOf("dict-b"), store.openLayers().map { it.id })

        // Unknown fields survive round-trip; remove deletes file.
        val reloaded = JpRefStore(dir)
        reloaded.load()
        assertEquals(listOf("dict-b", "dict-a"), reloaded.state.value.packs.map { it.id })
        assertFalse(reloaded.state.value.packs[1].enabled)
        assertTrue(reloaded.remove("dict-a"))
        assertFalse(File(dir, "packs/dict-a/dict.kdic").exists())
    }

    private fun writeZip(file: File, vararg entries: Pair<String, ByteArray>) {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        FileOutputStream(file).use { it.write(baos.toByteArray()) }
    }
}
