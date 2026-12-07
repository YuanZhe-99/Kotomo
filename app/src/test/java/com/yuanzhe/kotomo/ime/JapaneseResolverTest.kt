package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import com.yuanzhe.kotomo.ime.Inflection.DescribedWord
import com.yuanzhe.kotomo.ime.Inflection.Register
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Unit tests for [JapaneseResolver] across pure Japanese and Mixed modes, covering Category A
 * conjugation resolution, Category B dictionary-only words, and Category C/D graceful skipping.
 */
class JapaneseResolverTest {
    @Rule
    @JvmField
    val temp = TemporaryFolder()

    private fun resolveRepoFile(relative: String): File = listOf(
        File(relative),
        File("..", relative),
    ).firstOrNull { it.exists() }
        ?: error("Cannot locate $relative from ${File("").absolutePath}")

    private fun loadSeedDict(): JapaneseDict {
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
        assertEquals("BuildJpDict failed: $output", 0, proc.waitFor())
        return checkNotNull(JapaneseDict.open(outFile))
    }

    @Test
    fun resolvesConjugableSingleWordAndMixedSentence() {
        val dict = loadSeedDict()
        val describe: (String, String) -> DescribedWord? = { s, r ->
            when (s) {
                "食べる" -> DescribedWord("食べる", "たべる", "動詞,自立,*,*,一段,基本形")
                "食べ" -> DescribedWord("食べ", "たべ", "動詞,自立,*,*,一段,連用形")
                "習う" -> DescribedWord("習う", "ならう", "動詞,自立,*,*,五段・ワ行促音便,基本形")
                "行く" -> DescribedWord("行く", "いく", "動詞,自立,*,*,五段・カ行促音便,基本形")
                "東京" -> DescribedWord("東京", "とうきょう", "名詞,固有名詞,地域,一般,*,*")
                "に" -> DescribedWord("に", "に", "助詞,格助詞,一般,*,*,*")
                else -> null
            }
        }

        // Japanese single conjugated verb `食べます` opens at MASU + POLITE.
        val tabemasu = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "食べます",
                reading = "たべます",
                segments = listOf("食べます" to "たべます"),
            ),
            describe = describe,
            dict = dict,
        )
        assertTrue(tabemasu is JapaneseResolver.ResolvedPanel.Conjugation)
        val conjTabe = tabemasu as JapaneseResolver.ResolvedPanel.Conjugation
        assertEquals("食べる", conjTabe.target.word.text)
        assertEquals(ConjugationForm.MASU, conjTabe.initialForm)
        assertEquals(Register.POLITE, conjTabe.initialRegister)
        assertEquals(PosBadge.ICHIDAN, conjTabe.posBadge)
        assertEquals(Transitivity.TRANSITIVE, conjTabe.transitivity)
        assertEquals(listOf(2), conjTabe.pitches)
        assertTrue(conjTabe.hasPatterns)

        // Mixed sentence `東京に行く` keeps `東京に` prefix and resolves `行く` with dictionary entry.
        val mixedSentence = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "東京に行く",
                reading = "とうきょうにいく",
                segments = listOf("東京" to "とうきょう", "に" to "に", "行く" to "いく"),
                isMixed = true,
                mixedTarget = Lang.JAPANESE,
                mixedLastTyped = Lang.JAPANESE,
            ),
            describe = describe,
            dict = dict,
        )
        assertTrue(mixedSentence is JapaneseResolver.ResolvedPanel.Conjugation)
        val conjMixed = mixedSentence as JapaneseResolver.ResolvedPanel.Conjugation
        assertEquals("東京に", conjMixed.target.prefix)
        assertEquals("行く", conjMixed.target.word.text)
        assertNotNull(conjMixed.dictEntry)
        assertEquals("いく", conjMixed.headerReading)
        assertEquals(listOf(0), conjMixed.pitches)

        // Suru noun `勉強` keeps `勉強` as baseLemma (not `勉強する`) and matches the built-in dict entry `勉強`.
        val benkyou = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "勉強",
                reading = "べんきょう",
                segments = listOf("勉強" to "べんきょう"),
            ),
            describe = { s, r ->
                if (s == "勉強" && r == "べんきょう") DescribedWord("勉強", "べんきょう", "名詞,サ変接続,*,*,*,*") else describe(s, r)
            },
            dict = dict,
        )
        assertTrue(benkyou is JapaneseResolver.ResolvedPanel.Conjugation)
        val conjBenkyou = benkyou as JapaneseResolver.ResolvedPanel.Conjugation
        assertEquals("勉強", conjBenkyou.baseLemma)
        assertEquals("べんきょう", conjBenkyou.headerReading)
        assertEquals("勉強する", conjBenkyou.target.word.text)
        assertEquals(ConjugationForm.DICTIONARY, conjBenkyou.initialForm)
        assertEquals(Register.PLAIN, conjBenkyou.initialRegister)
        assertNotNull(conjBenkyou.dictEntry)
        assertEquals("勉強する", conjBenkyou.dictEntry?.lemma)
        assertTrue(conjBenkyou.summaryZh.contains("学习"))

        // Suru noun `紹介` keeps `紹介` as baseLemma even when absent from seed dictionary.
        val shoukai = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "紹介",
                reading = "しょうかい",
                segments = listOf("紹介" to "しょうかい"),
            ),
            describe = { s, r ->
                if (s == "紹介" && r == "しょうかい") DescribedWord("紹介", "しょうかい", "名詞,サ変接続,*,*,*,*") else describe(s, r)
            },
            dict = dict,
        )
        assertTrue(shoukai is JapaneseResolver.ResolvedPanel.Conjugation)
        val conjShoukai = shoukai as JapaneseResolver.ResolvedPanel.Conjugation
        assertEquals("紹介", conjShoukai.baseLemma)
        assertEquals("しょうかい", conjShoukai.headerReading)
        assertEquals("紹介する", conjShoukai.target.word.text)
        assertEquals(ConjugationForm.DICTIONARY, conjShoukai.initialForm)
        assertEquals(Register.PLAIN, conjShoukai.initialRegister)
    }

    @Test
    fun resolvesDictionaryWordsAndSkipsNonJapaneseOrPhrases() {
        val dict = loadSeedDict()
        val describe: (String, String) -> DescribedWord? = { s, r ->
            when (s) {
                "新幹線" -> DescribedWord("新幹線", "しんかんせん", "名詞,一般,*,*,*,*")
                "は" -> DescribedWord("は", "は", "助詞,係助詞,*,*,*,*")
                "東京" -> DescribedWord("東京", "とうきょう", "名詞,固有名詞,地域,一般,*,*")
                else -> null
            }
        }

        // Category B built-in dict noun `天気` in Mixed mode carries `→ 中 天气`.
        val tenki = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "天気",
                reading = "てんき",
                segments = listOf("天気" to "てんき"),
                isMixed = true,
                mixedTarget = Lang.JAPANESE,
                chineseSwitch = "天气",
            ),
            describe = describe,
            dict = dict,
        )
        assertTrue(tenki is JapaneseResolver.ResolvedPanel.Dictionary)
        val dictTenki = tenki as JapaneseResolver.ResolvedPanel.Dictionary
        assertEquals("天気", dictTenki.lemma)
        assertEquals("てんき", dictTenki.reading)
        assertEquals(listOf(1), dictTenki.pitches)
        assertEquals("天气", dictTenki.chineseSwitch)
        assertNotNull(dictTenki.dictEntry)

        // Category B fallback word not in seed dict (`新幹線` via Mozc) still opens Dictionary gracefully.
        val shinkansen = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "新幹線",
                reading = "しんかんせん",
                segments = listOf("新幹線" to "しんかんせん"),
            ),
            describe = describe,
            dict = dict,
        )
        assertTrue(shinkansen is JapaneseResolver.ResolvedPanel.Dictionary)
        assertNull((shinkansen as JapaneseResolver.ResolvedPanel.Dictionary).dictEntry)
        assertEquals(PosBadge.NOUN, shinkansen.posBadge)

        // Category B katakana loanword `コーヒー`
        val coffee = JapaneseResolver.resolve(
            JapaneseResolver.CandidateInfo(
                text = "コーヒー",
                reading = "こーひー",
                segments = listOf("コーヒー" to "こーひー"),
                isMixed = true,
                mixedTarget = Lang.JAPANESE,
            ),
            describe = describe,
            dict = dict,
        )
        assertTrue(coffee is JapaneseResolver.ResolvedPanel.Dictionary)
        assertEquals(listOf(3), (coffee as JapaneseResolver.ResolvedPanel.Dictionary).pitches)

        // Category C/D negatives:
        // 1) Multi-segment non-conjugable phrase `東京は` returns null for CandidateDetailsBar.
        assertNull(
            JapaneseResolver.resolve(
                JapaneseResolver.CandidateInfo(
                    text = "東京は",
                    reading = "とうきょうは",
                    segments = listOf("東京" to "とうきょう", "は" to "は"),
                ),
                describe = describe,
                dict = dict,
            ),
        )
        // 2) Pure Chinese in Mixed mode returns null.
        assertNull(
            JapaneseResolver.resolve(
                JapaneseResolver.CandidateInfo(
                    text = "中国人",
                    reading = "",
                    segments = listOf("中国人" to "zhongguoren"),
                    isMixed = true,
                    mixedTarget = Lang.CHINESE,
                    mixedLastTyped = Lang.CHINESE,
                ),
                describe = describe,
                dict = dict,
            ),
        )
        // 3) Pure English in Mixed mode returns null.
        assertNull(
            JapaneseResolver.resolve(
                JapaneseResolver.CandidateInfo(
                    text = "hello",
                    reading = "",
                    segments = listOf("hello" to "hello"),
                    isMixed = true,
                    mixedTarget = Lang.ENGLISH,
                    mixedLastTyped = Lang.ENGLISH,
                ),
                describe = describe,
                dict = dict,
            ),
        )
        // 4) Emoji returns null.
        assertNull(
            JapaneseResolver.resolve(
                JapaneseResolver.CandidateInfo(
                    text = "🍎",
                    reading = "",
                    segments = emptyList(),
                    isEmoji = true,
                ),
                describe = describe,
                dict = dict,
            ),
        )
    }
}
