package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.ime.GrammarPatterns.JlptLevel
import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit tests for [GrammarPatterns] covering the bundled `jp_grammar_patterns.json` schema,
 * coverage across base conjugation forms and JLPT levels, filtering, and morphological joining.
 */
class GrammarPatternsTest {
    private fun loadBundledPatterns(): List<GrammarPatterns.Pattern> {
        val candidates = listOf(
            File("src/main/assets/jp_grammar_patterns.json"),
            File("app/src/main/assets/jp_grammar_patterns.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate jp_grammar_patterns.json from ${File("").absolutePath}")
        return GrammarPatterns.parse(file.readText(Charsets.UTF_8))
    }

    @Test
    fun bundledConfigCoversEveryBaseFormAndHasValidVariants() {
        val patterns = loadBundledPatterns()
        assertTrue("Expected at least 40 patterns, got ${patterns.size}", patterns.size >= 40)
        for (form in GrammarPatterns.BASE_FORMS) {
            val count = patterns.count { it.requiredForm == form }
            assertTrue("Expected >= 5 patterns for ${form.key}, got $count", count >= 5)
        }
        for (p in patterns) {
            assertTrue("Pattern ${p.id} must have 2..6 variants, got ${p.variants.size}", p.variants.size in 2..6)
            assertTrue("Pattern ${p.id} missing meaningZh", p.meaningZh.isNotBlank())
        }
        // Negative: malformed JSON parses safely to empty list.
        assertEquals(emptyList<GrammarPatterns.Pattern>(), GrammarPatterns.parse("{broken"))
    }

    @Test
    fun filtersByFormJlptAndPos() {
        val patterns = loadBundledPatterns()
        val narau = checkNotNull(Inflection.word("習う", "ならう", "動詞,自立,*,*,五段・ワ行促音便,基本形"))
        val shizuka = checkNotNull(Inflection.word("静か", "しずか", "名詞,形容動詞語幹,*,*,*,*"))

        val verbN5Dict = GrammarPatterns.filter(patterns, narau, ConjugationForm.DICTIONARY, JlptLevel.N5)
        assertTrue(verbN5Dict.any { it.id == "deshou" })
        assertTrue(verbN5Dict.any { it.id == "kotogadekiru" })
        assertFalse(verbN5Dict.any { it.id == "wakeganai" })

        val naDict = GrammarPatterns.filter(patterns, shizuka, ConjugationForm.DICTIONARY, JlptLevel.ALL)
        assertTrue(naDict.any { it.id == "deshou" })
        assertTrue(naDict.any { it.id == "node" })
        assertFalse(naDict.any { it.id == "kotogadekiru" })

        // Negative: lexical expressions have no grammar base forms.
        val thanks = checkNotNull(Inflection.lexical("ありがとう", "ありがとう"))
        assertTrue(GrammarPatterns.availableBaseForms(thanks).isEmpty())
        assertTrue(GrammarPatterns.filter(patterns, thanks, ConjugationForm.DICTIONARY).isEmpty())
    }

    @Test
    fun joinsVerbAndAdjectiveVariantsAccurately() {
        val patterns = loadBundledPatterns().associateBy { it.id }
        val narau = checkNotNull(Inflection.word("習う", "ならう", "動詞,自立,*,*,五段・ワ行促音便,基本形"))
        val iku = checkNotNull(Inflection.word("行く", "いく", "動詞,非自立,*,*,五段・カ行促音便,基本形"))
        val nomu = checkNotNull(Inflection.word("飲む", "のむ", "動詞,自立,*,*,五段・マ行,基本形"))
        val suru = checkNotNull(Inflection.word("する", "する", "動詞,自立,*,*,サ変・スル,基本形"))
        val takai = checkNotNull(Inflection.word("高い", "たかい", "形容詞,自立,*,*,形容詞・アウオ段,基本形"))
        val shizuka = checkNotNull(Inflection.word("静か", "しずか", "名詞,形容動詞語幹,*,*,*,*"))

        fun joined(word: Inflection.Word, id: String): Map<String, String> {
            val p = checkNotNull(patterns[id])
            return p.variants.associate { v -> v.register to checkNotNull(GrammarPatterns.join(word, p, v)).first }
        }

        val deshouNarau = joined(narau, "deshou")
        assertEquals("習うでしょう", deshouNarau["丁寧"])
        assertEquals("習うだろう", deshouNarau["普通"])
        assertEquals("習うでしょうか", deshouNarau["疑問"])
        assertEquals("習うだろうか", deshouNarau["普通・疑問"])
        assertEquals("習うでしょ", deshouNarau["口語"])
        assertEquals("習うじゃん", deshouNarau["口語・確認"])

        assertEquals("習いたい", joined(narau, "tai")["普通"])
        assertEquals("習いたいです", joined(narau, "tai")["丁寧"])
        assertEquals("習うことができる", joined(narau, "kotogadekiru")["普通"])
        assertEquals("習わなければならない", joined(narau, "nakerebanaranai")["書面"])
        assertEquals("習わずに", joined(narau, "naide_zuni")["書面"])

        // Phonological te/ta rules: 行く -> 行って, 飲む -> 飲んで -> 飲んじゃう / 飲んどく.
        assertEquals("行っている", joined(iku, "teiru")["普通"])
        assertEquals("行ったことがある", joined(iku, "takotogaaru")["普通"])
        assertEquals("飲んでいる", joined(nomu, "teiru")["普通"])
        assertEquals("飲んじゃう", joined(nomu, "teshimau")["口語"])
        assertEquals("飲んじゃった", joined(nomu, "teshimau")["口語・過去"])
        assertEquals("飲んどく", joined(nomu, "teoku")["口語"])

        // Suru irregulars: すべきだ & せずに.
        assertEquals("すべきだ", joined(suru, "bekida")["普通"])
        assertEquals("せずに", joined(suru, "naide_zuni")["書面"])

        // Adjectives: i-adj & na-adj na-insertion / da-dropping / stems.
        assertEquals("高すぎる", joined(takai, "sugiru")["普通"])
        assertEquals("高くないほうがいい", joined(takai, "naihougaii")["普通"])
        assertEquals("静かでしょう", joined(shizuka, "deshou")["丁寧"])
        assertEquals("静かなので", joined(shizuka, "node")["標準"])
        assertEquals("静かだから", joined(shizuka, "node")["普通"])
        assertEquals("静かなんです", joined(shizuka, "noda")["丁寧"])
        assertEquals("静かすぎる", joined(shizuka, "sugiru")["普通"])
        assertNotNull(joined(narau, "pass_teiru")["丁寧"])

        // Suru-noun `勉強` preserves `する` when joining grammar patterns.
        val benkyou = checkNotNull(Inflection.word("勉強", "べんきょう", "名詞,サ変接続,*,*,*,*"))
        assertEquals("勉強するでしょう", joined(benkyou, "deshou")["丁寧"])
        assertEquals("勉強するから", joined(benkyou, "node")["普通"])
        assertEquals("勉強するので", joined(benkyou, "node")["標準"])
    }
}
