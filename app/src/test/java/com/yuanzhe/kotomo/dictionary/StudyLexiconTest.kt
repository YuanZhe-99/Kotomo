package com.yuanzhe.kotomo.dictionary

import com.yuanzhe.kotomo.ime.JapaneseDict
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** G3 references preserve candidate language, pronunciation and individual sense provenance. */
class StudyLexiconTest {
    @get:Rule val temp = TemporaryFolder()

    /** Compiles an isolated publisher fixture through the same streaming converter as the app. */
    private suspend fun layer(id: String, body: String): JapaneseDict.DictLayer {
        val file = temp.newFile().apply { writeText(body.trimIndent()) }
        val output = temp.newFile()
        ReferenceSources.compile(JpRefSources.of(id)!!, file, output, temp.newFolder(), id)
        return JapaneseDict.DictLayer(id, id, JapaneseDict.openBytes(output.readBytes())!!)
    }

    /** G3: entries sharing an English form stay in their source and keep paired examples only. */
    @Test fun inflectionsAndExamples() = runBlocking {
        val zh = layer("study-en-zh-sc", """
            {"word":"read","lang_code":"en","pos":"verb","forms":[{"form":"reading","tags":["participle"]}],"sounds":[{"ipa":"/riːd/","audio":"ignored.ogg"}],"senses":[{"glosses":["讀"],"examples":[{"text":"I read.","translation":"我讀。"}]},{"glosses":["看懂"]}]}
            {"word":"read","lang_code":"ja","senses":[{"glosses":["wrong language"]}]}
            {"word":"read","lang_code":"en","senses":[{"glosses":["invalid\ttext"]}]}
            {"word":"read","lang_code":"en","senses":[{"glosses":["{{template}}"]},{"glosses":["https://example.invalid/"]}]}
        """)
        val ja = layer("study-en-ja", """{"word":"reading","lang_code":"en","senses":[{"glosses":["読書"]}]}""")
        val hits = StudyLexicon.find(listOf(ja, zh), Lang.EN, "READING")
        assertEquals(listOf("ja", "zh", "zh"), hits.map { it.target })
        assertEquals(listOf("読書", "讀", "看懂"), hits.map { it.gloss })
        assertEquals(listOf("", "我讀。", ""), hits.map { it.translation })
        assertEquals("/riːd/", hits[1].reading)
        assertEquals("read", hits[1].lemma)
        assertEquals("reading", hits[1].forms)
        assertEquals("verb", hits[1].pos)
        assertTrue(StudyLexicon.find(listOf(zh), Lang.EN, "/riːd/").isEmpty())
        assertTrue(StudyLexicon.find(listOf(zh), Lang.ZH, "read").isEmpty())
    }

    /** G3: simplified and traditional aliases share Mandarin readings and exclude homographs. */
    @Test fun scriptAliasesAndReading() = runBlocking {
        val ja = layer("study-zh-ja", """
            {"word":"銀行","lang_code":"zh","forms":[{"form":"银行","tags":["Simplified-Chinese"]}],"sounds":[{"zh_pron":"yin","raw_tags":["中古音"]},{"zh_pron":"yínháng","raw_tags":["官話","拼音"]}],"senses":[{"glosses":["銀行。"]}]}
        """)
        val layers = listOf(ja)
        val a = StudyLexicon.find(layers, Lang.ZH, "银行", "yin2 hang2").single()
        assertEquals("yínháng", a.reading)
        assertEquals(a, StudyLexicon.find(layers, Lang.ZH, "銀行", "yinhang").single())
        assertTrue(StudyLexicon.find(layers, Lang.ZH, "银行", "yinxing").isEmpty())
        assertTrue(StudyLexicon.find(layers, Lang.JA, "銀行").isEmpty())
        assertTrue(StudyLexicon.find(layers, Lang.ZH, "yínháng").isEmpty())
    }

    /** G3 keeps subject-tagged everyday meanings ahead of slang and retains examples with their senses. */
    @Test fun usageLabelsPreserveGeneralMeanings() = runBlocking {
        val layer = layer("study-en-ja", """
            {"word":"leaf","lang_code":"en","senses":[{"glosses":["俗語"],"tags":["slang"]},{"glosses":["植物の葉"],"raw_tags":["植物"],"examples":[{"text":"a green leaf"}]},{"glosses":["一枚" ]},{"glosses":["ページ"]}]}
        """)
        val hits = StudyLexicon.find(listOf(layer), Lang.EN, "leaf")
        assertEquals(listOf("一枚", "ページ", "植物の葉", "俗語"), hits.map { it.gloss })
        assertEquals("a green leaf", hits[2].example)
    }

    /** G3: ruby leaves trailing kana intact and an archaic sense cannot displace a modern meaning. */
    @Test fun contemporarySensesAndRuby() = runBlocking {
        val layer = layer("jp-ref-kaikki-sc", """
            {"word":"食べる","lang_code":"ja","forms":[{"form":"食べる","ruby":[["食","た"]]}],"senses":[{"glosses":["吃"]},{"tags":["archaic"],"glosses":["obsolete"]}]}
        """)
        assertEquals("吃", layer.dict.lookupExact("たべる").single().senses.single().zh)
        assertTrue(layer.dict.lookupExact("た").isEmpty())
    }

    /** T17: a study index never appears in Japanese dictionary results or survives a disable. */
    @Test fun installationIsolation() = runBlocking {
        val store = JpRefStore(temp.newFolder())
        val file = temp.newFile()
        KdicWriter(temp.newFolder()).use { writer ->
            writer.addEntry("学校", "noun", "", emptyList(), listOf(JapaneseDict.Sense("学校。", "", emptyList())))
            writer.finish(file)
        }
        val id = "study-zh-ja"
        val meta = JpRefMeta(id, "Kaikki", "download", "1", "CC BY-SA 4.0", "Wiktionary", 1, true)
        assertTrue(store.installCompiled(meta, file))
        assertTrue(store.openLayers().isEmpty())
        assertEquals(id, store.openLayers(study = true).single().id)
        assertTrue(store.setEnabled(id, false))
        assertTrue(store.openLayers(study = true).isEmpty())
        assertTrue(store.setEnabled(id, true))
        assertEquals(id, store.openLayers(study = true).single().id)
    }

    /** G3: a host build of the six APK indexes supports direct bilingual lookup in all directions. */
    @Test fun bundledIndexes() {
        val path = System.getProperty("kotomo.study")
        assumeTrue(path != null)
        val layers = StudyLexicon.bundled.map { (pair, title) ->
            val dict = JapaneseDict.open(File(path, "study-$pair.kdic"))!!
            assertTrue(dict.size > 3000)
            JapaneseDict.DictLayer("study-$pair", title, dict, true)
        }
        for ((lang, words) in mapOf(Lang.ZH to listOf("学校", "銀行", "你好", "苹果"),
            Lang.JA to listOf("学校", "東京", "食べる", "日本語", "行く", "ありがとう", "コーヒー", "こんにちは", "大好き"),
            Lang.EN to listOf("Hello", "apple", "coffee", "water"))) {
            for (word in words) {
                val reading = when (word) { "日本語" -> "にほんご"; "行く" -> "いく"; else -> "" }
                val results = StudyLexicon.find(layers, lang, word, reading)
                assertEquals(word, Lang.entries.filterNot { it == lang }.map { it.code }.toSet(), results.map { it.target }.toSet())
                assertTrue(results.all { it.source.isNotBlank() && it.gloss.isNotBlank() })
            }
        }
        assertTrue(StudyLexicon.find(layers, Lang.ZH, "銀行", "yinxing").isEmpty())
        assertTrue(StudyLexicon.find(layers, Lang.EN, "学校").isEmpty())
        assertTrue(StudyLexicon.find(layers, Lang.EN, "drinking").any { it.lemma == "drink" })
        assertTrue(StudyLexicon.find(layers, Lang.JA, "行く", "いく").any { it.example.isNotEmpty() && it.translation.isNotEmpty() })
        for (reading in listOf("にほん", "にっぽん")) {
            val country = StudyLexicon.find(layers, Lang.JA, "日本", reading).first { it.target == "zh" }
            assertTrue(country.gloss.contains("日本国"))
        }
        assertEquals("adj", StudyLexicon.find(layers, Lang.JA, "大丈夫").first { it.target == "zh" }.pos)
        assertTrue(StudyLexicon.find(layers, Lang.JA, "今日", "きょう").any { it.gloss.contains("今天") })
        assertTrue(StudyLexicon.find(layers, Lang.EN, "coffee").first { it.target == "ja" }.gloss.contains("飲料"))
        assertTrue(StudyLexicon.find(layers, Lang.EN, "apple").first { it.target == "ja" }.gloss.contains("リンゴ"))
        assertEquals("銀行", StudyLexicon.find(layers, Lang.EN, "bank").single { it.target == "zh" }.gloss)
    }

    /** T17-packs: verify the four real publisher archives and exercise their entire streamed conversion. */
    @Test fun downloadableIndexes() = runBlocking {
        assumeTrue(System.getProperty("kotomo.packs") == "1")
        val root = File(requireNotNull(System.getProperty("kotomo.corpus.root")))
        val pins = Json.parse(root.resolve("build-lock.json").readText()) as Map<*, *>
        val catalog = (pins["dataSources"] as Map<*, *>)["catalog"] as Map<*, *>
        val sources = JpRefSources.ALL.filter { it.id.startsWith("study-") }
        assertEquals(4, sources.size)
        for (source in sources) {
            val file = root.resolve(".deps/catalog/${source.id}.jsonl")
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(file.inputStream(), digest).use { it.copyTo(java.io.OutputStream.nullOutputStream()) }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            assertEquals((catalog["sha256"] as Map<*, *>)[file.name], actual)
            assertEquals(source.raw?.sha256, actual)
            val output = temp.newFile()
            val result = ReferenceSources.compile(source, file, output, temp.newFolder(), source.id)
            val dict = JapaneseDict.open(output)!!
            assertTrue(result.entryCount > 10000)
            assertEquals(result.entryCount, dict.size)
            val sample = if (source.id == "study-zh-ja") "学校" else if (source.id.endsWith("tc")) "keyboard" else "apple"
            assertFalse(source.id, dict.lookupExact(sample).isEmpty())
            println("${source.id} entries=${dict.size} bytes=${output.length()}")
        }
    }
}
