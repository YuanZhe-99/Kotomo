package com.yuanzhe.kotomo.ai

import com.google.mlkit.genai.prompt.Candidate.FinishReason
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T18 checks the on-device Chinese edit policy with synthetic model replies and no SDK calls. */
class ChineseWritingTest {
    private val simplified = AiLanguage.ZH_CN
    private val traditional = AiLanguage.ZH_TW

    /** Supplies normally completed responses in model order. */
    private fun answers(vararg bodies: String) = bodies.map { "<body>$it</body>" to FinishReason.STOP }

    /** T18 uses examples specific to the task and keeps private literals masked on both attempts. */
    @Test fun examplesAndSecondInstructions() {
        val source = "稍后发给 Alex，见 https://example.org/a?x=33。"
        for (language in listOf(simplified, traditional)) {
            val examples = AiAction.entries.map { action ->
                val prompt = buildWritingPrompt(action, ChinesePassage(source).masked, language)
                val retry = buildWritingPrompt(action, ChinesePassage(source, repair = true).masked, language, retry = true)
                assertFalse(prompt == retry)
                for (request in listOf(prompt, retry)) {
                    assertFalse("Alex" in request || "example.org" in request || "33" in request)
                    assertTrue(if (language == simplified) "简体中文" in request else "繁體中文" in request)
                }
                prompt.substringAfter("原文：").substringBeforeLast("原文：")
            }
            assertEquals(6, examples.distinct().size)
        }
    }

    /** T18 keeps only distinct, usable alternatives and never retries when the first response suffices. */
    @Test fun acceptsFirstGoodBatch() = runBlocking {
        var calls = 0
        val edits = chineseEdits(AiAction.REPHRASE, "明天见。", simplified, { true }) {
            calls++
            answers("明天见。", "好的，明天见。", "明天再见。", "明天**再见**。", "明天见面。")
        }
        assertEquals(listOf("明天再见。", "明天见面。"), edits.map { it.plain })
        assertTrue(edits.all { it.safe })
        assertEquals(1, calls)
    }

    /** T18 proofreading may legitimately be unchanged. Rewriting gets a second chance to make an edit. */
    @Test fun unchangedIsNeverAReplacement() = runBlocking {
        for (action in AiAction.entries) {
            var calls = 0
            val result = chineseEdits(action, "明天见。", simplified, { true }) {
                calls++
                answers("明天见。")
            }
            assertTrue(result.isEmpty())
            assertEquals(if (action == AiAction.PROOFREAD) 1 else 2, calls)
        }
    }

    /** T18 retries a bare reply from the source and restores the original spacing and protected words. */
    @Test fun repairsFromOriginalWithLineBreaksAndNegation() = runBlocking {
        val source = "  明天不能去。\r\n\r\n  请告诉 Alex。\t"
        val prompts = mutableListOf<String>()
        val edits = chineseEdits(AiAction.PROFESSIONAL, source, simplified, { true }) { prompt ->
            prompts += prompt
            if (prompts.size == 1) listOf("错误的回答。" to FinishReason.STOP)
            else listOf("<body>明天不能前往。[A]烦请告知 [B]。</body>" to null)
        }
        assertEquals(2, prompts.distinct().size)
        assertTrue(prompts.none { "错误的回答" in it || "Alex" in it })
        assertTrue("明天不能去。" in prompts.last())
        assertEquals("  明天不能前往。\r\n\r\n  烦请告知 Alex。\t", edits.single().plain)
    }

    /** T18 rejects reversed length changes, including those padded with spaces or decorative emphasis. */
    @Test fun lengthChangesMustFollowTheAction() = runBlocking {
        val source = "我们明天开会。"
        for ((action, bad, good) in listOf(
            Triple(AiAction.ELABORATE, "明天   **开会**。", "我们计划在明天召开会议。"),
            Triple(AiAction.SHORTEN, "我们计划在明天召开会议。", "明天开会。"),
        )) {
            var calls = 0
            val edits = chineseEdits(action, source, simplified, { true }) { answers(if (++calls == 1) bad else good) }
            assertEquals(2, calls)
            assertEquals(good, edits.single().plain)
        }
    }

    /** T18 neither attempt can move, duplicate, invent or silently change a protected detail. */
    @Test fun rejectsUnsafeRepairs() = runBlocking {
        val source = "請在 09:30 通知 Alex 不要去。"
        for (bad in listOf(
            "請於 [B] 通知 [A] 不要去。", "請於 [A] 通知 [B] [B] 不要去。", "請於 [A] 通知別人不要去。",
            "請於 [A] 通知 [B] 不必去。", "請於 [A] 通知 [B] 去。", "請於 09:40 通知 [B] 不要去。",
            "请在 [A] 通知 [B] 不要去。", "請於 [A] 通知 [B] 不要去。\n說明：改寫。",
            "請於 [A] 通知 [B] 不要去，", "請於 [A] 通知 [B] 不要去。</body><body>再見。",
        )) {
            var calls = 0
            val error = runCatching {
                chineseEdits(AiAction.FRIENDLY, source, traditional, { true }) {
                    answers(if (++calls == 1) "少了標記。" else bad)
                }
            }.exceptionOrNull()
            assertEquals(2, calls)
            assertEquals(AiFailure.UNVERIFIED, (error as? AiException)?.failure)
        }
    }

    /** T18 an echoed example or template is never offered as an edit to an unrelated passage. */
    @Test fun rejectsDemonstrationWithMatchingMarkerCount() = runBlocking {
        var calls = 0
        val result = chineseEdits(AiAction.FRIENDLY, "今天找 Alex。", simplified, { true }) { prompt ->
            val echo = prompt.substringAfter("正文：<body>").substringBefore("</body>")
            if (++calls == 1) answers(echo) else answers(echo, "今天可以找一下 [A] 吗？")
        }
        assertEquals(2, calls)
        assertEquals("今天可以找一下 Alex 吗？", result.single().plain)
        val error = runCatching {
            chineseEdits(AiAction.REPHRASE, "等我", simplified, { true }) { answers("正文", "编辑后的文字") }
        }.exceptionOrNull()
        assertEquals(AiFailure.UNVERIFIED, (error as? AiException)?.failure)
    }

    /** T18 a negation cannot jump from one quantity or date to the next on the second attempt. */
    @Test fun keepsNegationsInOrderWithQuantities() = runBlocking {
        val source = "不要买 2 张，买 3 张。"
        var calls = 0
        val edits = chineseEdits(AiAction.PROFESSIONAL, source, simplified, { true }) {
            if (++calls == 1) answers("标记丢失。") else answers(
                "请购买 [A] 张，不要购买 [B] 张。",
                "请不要购买 [A] 张，请购买 [B] 张。",
            )
        }
        assertEquals(listOf("请不要购买 2 张，请购买 3 张。"), edits.map { it.plain })
    }

    /** T18 never spends a second request after an SDK failure, blocked answer or truncated generation. */
    @Test fun modelFailuresAreFinal() = runBlocking {
        for (failure in listOf(AiFailure.QUOTA, AiFailure.BUSY, AiFailure.FILTERED, AiFailure.BACKGROUND,
            AiFailure.UNAVAILABLE, AiFailure.FAILED, AiFailure.TOO_LONG)) {
            var calls = 0
            val error = runCatching {
                chineseEdits(AiAction.PROOFREAD, "明天见。", simplified, { true }) {
                    calls++
                    when (failure) {
                        AiFailure.TOO_LONG -> listOf("<body>明天再见。</body>" to FinishReason.MAX_TOKENS)
                        AiFailure.FAILED -> listOf("<body>明天再见。</body>" to FinishReason.OTHER)
                        else -> throw AiException(failure, null)
                    }
                }
            }.exceptionOrNull()
            assertEquals(failure, (error as? AiException)?.failure)
            assertEquals(1, calls)
        }
    }

    /** T18 revoking access and cancelling an uncooperative generator both stop the repair attempt. */
    @Test fun noLateRetryOrPublication() = runBlocking {
        var allowed = true
        var calls = 0
        val error = runCatching {
            chineseEdits(AiAction.PROFESSIONAL, "明天见。", simplified, { allowed }) {
                calls++
                allowed = false
                answers("明天再见。")
            }
        }.exceptionOrNull()
        assertEquals(AiFailure.BACKGROUND, (error as? AiException)?.failure)
        assertEquals(1, calls)
        var published = false
        launch {
            chineseEdits(AiAction.PROFESSIONAL, "明天见。", simplified, { true }) {
                calls++
                cancel()
                answers("明天见。")
            }
            published = true
        }.join()
        assertFalse(published)
        assertEquals(2, calls)
    }
}
