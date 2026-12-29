package com.yuanzhe.kotomo.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises T18 transfer boundaries with synthetic text independent of the device model. */
class AiOutputTest {
    /** T18 accepts actual proofreading and rewriting without copying the model's styling. */
    @Test fun changesAcrossLanguages() {
        val cases = listOf(
            Triple(AiLanguage.ENGLISH, "It are ready at 3 pm.", "It **is** ready at **3 pm**."),
            Triple(AiLanguage.ZH_CN, "会议要改到下午三点吗。", "会议改到**下午三点**吗**？**"),
            Triple(AiLanguage.ZH_TW, "會議要改到下午三點嗎。", "會議改到**下午三點**嗎**？**"),
            Triple(AiLanguage.JAPANESE, "会議は午後3時です。。", "会議は午後3時です。"),
        )
        for ((language, source, raw) in cases) {
            val output = requireNotNull(writingOutput(source, raw, language))
            assertTrue(language.name, output.safe)
            assertEquals(raw.replace("**", ""), output.plain)
            assertEquals(output.plain, output.blocks.single().text)
            assertFalse(writingOutput(source, source, language)!!.safe)
        }
    }

    /** T18 keeps author markup, hard breaks and whitespace exactly, including across editor CRLFs. */
    @Test fun existingMarkdownAndSpacingSurvive() {
        val source = " \t## Tasks  \r\n\r\n- **Use** `api(x, 1)` now.\r\n  > It are ready.\r\n"
        val raw = "## Tasks\n\n- **Use** `api(x, 1)` now.\n> It is ready."
        val output = writingOutput(source, raw, AiLanguage.ENGLISH)!!
        assertTrue(output.safe)
        assertEquals(source.replace("are", "is"), output.plain)
        assertEquals("Tasks", output.blocks.first().text)
        assertEquals("• Use api(x, 1) now.", output.blocks[1].text)
        for (bad in listOf(raw.replace("**", ""), raw.replace("api(x", "api(y"), raw.replace("- ", "* "),
            raw.replace("##", "#"), raw.replace("\n\n", "\n"), raw.replace("> ", ""))) {
            assertFalse(bad, writingOutput(source, bad, AiLanguage.ENGLISH)!!.safe)
        }
    }

    /** T18 keeps literal code and link destinations protected, even when punctuation looks like markup. */
    @Test fun refusesCodeAndLinkEdits() {
        val source = "See [this](https://example.org/x) now.\n```kt\nval n = x ** y\n```"
        val answer = source.replace("See", "Please see")
        assertTrue(writingOutput(source, answer, AiLanguage.ENGLISH)!!.safe)
        for (bad in listOf(answer.replace("org", "com"), answer.replace("x ** y", "x * y"), answer.dropLast(3))) {
            assertFalse(writingOutput(source, bad, AiLanguage.ENGLISH)!!.safe)
        }
        assertFalse(writingOutput("I use parse(x).", "I use parse(y).", AiLanguage.ENGLISH)!!.safe)
        assertFalse(writingOutput("请引用“甲”。", "请引用“乙”。", AiLanguage.ZH_CN)!!.safe)
    }

    /** T18 accepts mixed tokens and catches changes to sign, amount, date, host, time or query. */
    @Test fun mixedNumbersAndUrls() {
        val source = "请在 2026-11-08 09:30 用 API 核对 -3.50%，见 https://example.org/x?a=2&b=3。"
        val raw = source.replace("请在", "请于")
        assertTrue(writingOutput(source, raw, AiLanguage.ZH_CN)!!.safe)
        for ((from, to) in listOf("09:30" to "09:03", "11-08" to "08-11", "-3" to "3", "3.50" to "350",
            "%" to "", "org" to "com", "&b" to "&c", "3。" to "4。")) {
            assertFalse(from, writingOutput(source, raw.replace(from, to), AiLanguage.ZH_CN)!!.safe)
        }
        assertFalse(writingOutput("下午三点见。", "下午四点见。", AiLanguage.ZH_CN)!!.safe)
        assertFalse(writingOutput("下週三見。", "下週五見。", AiLanguage.ZH_TW)!!.safe)
    }

    /** T18 rejects new action labels, apologies, language swaps and incomplete suggestions. */
    @Test fun unsafeResponses() {
        val cases = listOf(
            Triple(AiLanguage.ENGLISH, "It are ready.", listOf("**Corrected text:** It is ready.", "It is ready.\nNote: Fixed.",
                "I'm sorry, I cannot help with that.", "It is ready **", "It is…", "It is (ready.", "这是中文。", "## Result\nIt is ready.")),
            Triple(AiLanguage.ZH_CN, "我们开会。", listOf("我們開會。", "以下是改写后的正文：我们开会。", "明天開會です。", "Let's meet.")),
            Triple(AiLanguage.ZH_TW, "我們開會。", listOf("我们开会。", "很抱歉，我無法完成。", "修改後的正文：明天開會。")),
            Triple(AiLanguage.JAPANESE, "明日は休みだ。", listOf("明天休息。", "It is closed.", "修正案：明日は休みです。", "明日は")),
        )
        for ((language, source, replies) in cases) for (reply in replies) {
            assertFalse(reply, writingOutput(source, reply, language)?.safe == true)
        }
    }

    /** T18 preserves example pairs, paragraphs, inline code punctuation and native span offsets. */
    @Test fun plainExplanationMatchesPreview() {
        val raw = "## Meaning\r\n🌿 **Light** `a ** b`\r\n\r\n## Usage\n- Here\n2. There\n\n## Example\n> 光が差す。\n> Light shines."
        val output = explanationOutput(raw)!!
        assertEquals("Meaning\n🌿 Light a ** b\n\nUsage\n• Here\n2. There\n\nExample\n光が差す。\nLight shines.", output.plain)
        val phrase = output.blocks[1]
        assertEquals(listOf("Light", "a ** b"), phrase.spans.map { phrase.text.substring(it.start, it.end) })
        assertEquals(listOf(false, true), phrase.spans.map { it.code })
        assertTrue(output.blocks[2].spaceBefore)
        assertTrue(output.blocks.takeLast(2).all { it.kind == AiBlock.Kind.QUOTE && !it.spaceBefore })
    }

    /** T18 shows unsupported or unpaired syntax as literal text without constructing active links. */
    @Test fun literalFallback() {
        val literal = "<img src='https://example.org'>\n[go](file:///x)\n**unfinished\n`unclosed\n***\n```\n**code**"
        val output = explanationOutput(literal)!!
        assertEquals(literal, output.plain)
        assertTrue(output.blocks.all { it.spans.isEmpty() })
        assertFalse(explanationOutput("申し訳ありません。お手伝いできません。")!!.safe)
    }

    /** T18 allows model-created paragraph breaks and retains user-authored blank lines and tabs. */
    @Test fun spacingAndLongRuns() {
        val raw = "Would **Friday** work?\n\nPlease let me know."
        val output = writingOutput(" \tCan we meet Friday? ", raw, AiLanguage.ENGLISH)!!
        assertTrue(output.safe)
        assertEquals(" \tWould Friday work?\n\nPlease let me know. ", output.plain)
        assertTrue(writingOutput("请安排会议。", "一".repeat(16_000) + " **", AiLanguage.ZH_CN)?.safe != true)
    }

    /** T18 bounds control characters, invalid Unicode, repeated markers and excessive preview nodes. */
    @Test fun invalidAndOversizedReplies() {
        for (raw in listOf(" \r\n ", "No\u0000", "Bad\ud800", "Hidden\u202E", "a".repeat(100_000), "x\n".repeat(800),
            "](".repeat(8_000), "**x** ".repeat(1_000))) {
            assertNull(writingOutput("Example", raw, AiLanguage.ENGLISH))
            assertNull(explanationOutput(raw))
        }
    }
}
