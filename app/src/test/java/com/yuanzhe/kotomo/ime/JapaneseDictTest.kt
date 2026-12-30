package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Unit tests for [JapaneseDict] verifying binary compilation via `BuildJpDict.java`, memory-mapped
 * O(log N) lookup, dual reading prioritization (`行く`: `いく` vs `ゆく`), katakana normalization,
 * reading-scoped definitions, and graceful handling of missing/corrupt files.
 */
class JapaneseDictTest {
    @Rule
    @JvmField
    val temp = TemporaryFolder()

    private fun resolveRepoFile(relative: String): File = listOf(
        File(relative),
        File("..", relative),
    ).firstOrNull { it.exists() }
        ?: error("Cannot locate $relative from ${File("").absolutePath}")

    private fun compileSeedDict(): JapaneseDict {
        val buildTool = resolveRepoFile("lexicon/BuildJpDict.java")
        val seedJson = resolveRepoFile("lexicon/jp-dict-seed.json")
        val outFile = File(temp.root, "jp_dict.kdic")
        val exeName = if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) "java.exe" else "java"
        val javaBin = File(System.getProperty("java.home"), "bin/$exeName")
        val proc = ProcessBuilder(
            javaBin.absolutePath,
            buildTool.absolutePath,
            outFile.absolutePath,
            "--seed",
            seedJson.absolutePath,
        ).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        val exit = proc.waitFor()
        assertEquals("BuildJpDict failed: $output", 0, exit)
        val dict = JapaneseDict.open(outFile)
        assertNotNull("Expected valid mapped JapaneseDict", dict)
        return dict!!
    }

    @Test
    fun compilesAndLooksUpCoreSeedEntries() {
        val dict = compileSeedDict()
        assertTrue(dict.size >= 100)

        // 習う: pitch 2, Godan
        val narau = dict.lookup("習う").firstOrNull()
        assertNotNull(narau)
        assertEquals("ならう", narau!!.preferredReading()?.kana)
        assertEquals(listOf(2), narau.preferredReading()?.pitches)
        assertTrue(narau.summaryZh().contains("学"))

        // 行く: dual reading いく and ゆく with reading-scoped archaic/poetic 4th sense for ゆく
        val ikuEntry = dict.lookup("行く", "ゆく").firstOrNull()
        assertNotNull(ikuEntry)
        assertEquals(listOf("いく", "ゆく"), ikuEntry!!.readings.map { it.kana })
        assertEquals("ゆく", ikuEntry.preferredReading("ゆく")?.kana)
        val yukuSenses = ikuEntry.sensesFor("ゆく")
        assertTrue(yukuSenses.any { it.zh.contains("逝去") || it.en.contains("pass away") })
        val ikuSenses = ikuEntry.sensesFor("いく")
        assertTrue(ikuSenses.size <= yukuSenses.size)

        // Katakana entry & reading normalization: コーヒー and カタカナ query against hiragana key
        val coffee = dict.lookup("コーヒー").firstOrNull()
        assertNotNull(coffee)
        assertEquals("コーヒー", coffee!!.lemma)
        assertEquals(listOf(3), coffee.preferredReading()?.pitches)
        val byKata = dict.lookup("ナラウ").firstOrNull()
        assertNotNull(byKata)
        assertEquals("習う", byKata!!.lemma)

        // Non-verb noun lookup: 池袋, 天気
        assertTrue(dict.lookup("池袋").any { it.lemma == "池袋" })
        assertTrue(dict.lookup("天気").any { it.lemma == "天気" })

        // Negative: unknown / non-Japanese word returns empty list cleanly.
        assertEquals(emptyList<JapaneseDict.Entry>(), dict.lookup("不存在的中文词"))
        assertEquals(emptyList<JapaneseDict.Entry>(), dict.lookup(""))

        // Word inspection: a kana hit alone must not lend its definitions to a different kanji spelling.
        val stack = JapaneseDict.JapaneseDictStack.single(dict)
        assertTrue(stack.lookup("来る", "くる").any { it.entry.lemma == "来る" })
        assertTrue(stack.lookup("刳る", "くる").none { it.entry.lemma == "来る" })
        assertTrue(stack.lookup("来て", "きて").any { it.entry.lemma == "来る" })
        assertTrue(stack.lookup("クル").any { it.entry.lemma == "来る" })
    }

    @Test
    fun rejectsCorruptOrMissingDictSafely() {
        assertNull(JapaneseDict.open(File(temp.root, "missing.kdic")))
        assertNull(JapaneseDict.openBytes("NOT_KJPD_HEADER_DATA_INVALID".toByteArray()))
        val badMagic = ByteArray(64)
        assertNull(JapaneseDict.openBytes(badMagic))
    }
}
