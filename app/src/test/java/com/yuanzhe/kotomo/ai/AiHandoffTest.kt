package com.yuanzhe.kotomo.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks that the AI hand-off keeps requested text/word in memory only as long as needed (PLAN §14). */
class AiHandoffTest {
    private val request = AiRequest("app", 1, "Teh text", 0, 8, AiLanguage.ENGLISH)
    private val explain = AiExplainRequest("紹介", "しょうかい", "Suru", "友達を紹介する", ExplainLanguage.ZH_CN)

    @After
    fun reset() = AiHandoff.clear()

    @Test
    fun closingTheScreenWithoutReplaceDropsTheText() { // AI-01
        AiHandoff.begin(request)
        AiHandoff.dropUnconfirmed()
        assertNull(AiHandoff.request)
        assertNull(AiHandoff.take())
    }

    @Test
    fun aConfirmedResultStillReachesTheKeyboard() { // AI-02 (negative)
        AiHandoff.begin(request)
        AiHandoff.confirm("The text")
        AiHandoff.dropUnconfirmed()
        assertEquals(request to "The text", AiHandoff.take())
        assertNull(AiHandoff.request)
    }

    @Test
    fun wordExplanationHandoffIsMutuallyExclusiveAndClearedOnClose() {
        AiHandoff.begin(request)
        AiHandoff.beginExplain(explain)
        assertNull(AiHandoff.request)
        assertEquals(explain, AiHandoff.explainRequest)

        AiHandoff.dropUnconfirmed()
        assertNull(AiHandoff.explainRequest)

        AiHandoff.beginExplain(explain)
        AiHandoff.begin(request)
        assertNull(AiHandoff.explainRequest)
        assertNotNull(AiHandoff.request)
    }

    @Test
    fun buildsWordExplainPromptForEveryLanguage() {
        val cn = buildExplainPrompt(explain)
        assertTrue(cn.contains("Simplified Chinese"))
        assertTrue(cn.contains("紹介"))
        assertTrue(cn.contains("しょうかい"))
        assertTrue(cn.contains("友達を紹介する"))

        val tw = buildExplainPrompt(explain.copy(outputLanguage = ExplainLanguage.ZH_TW, context = ""))
        assertTrue(tw.contains("Traditional Chinese"))
        assertFalse(tw.contains("Sentence context:"))

        val en = buildExplainPrompt(explain.copy(outputLanguage = ExplainLanguage.ENGLISH))
        assertTrue(en.contains("English"))

        val ja = buildExplainPrompt(explain.copy(outputLanguage = ExplainLanguage.JAPANESE))
        assertTrue(ja.contains("simple Japanese"))
    }
}
