package com.yuanzhe.kotomo.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks that the AI hand-off keeps requested text/word in memory only as long as needed (PLAN §14). */
class AiHandoffTest {
    private val request = AiRequest("app", 1, "Teh text", 0, 8, AiLanguage.ENGLISH)
    private val explain = AiExplainRequest("紹介", "しょうかい", "Suru", "友達を紹介する", ExplainLanguage.ZH_CN)

    /** Ends each simulated editor session. */
    @After
    fun reset() = AiHandoff.clear()

    /** T18 drops a cancelled writing request before any editor can consume it. */
    @Test
    fun closingTheScreenWithoutReplaceDropsTheText() { // AI-01
        AiHandoff.begin(request)
        AiHandoff.dropUnconfirmed(request)
        assertNull(AiHandoff.request)
        assertNull(AiHandoff.take())
    }

    /** T18 delivers the first confirmation exactly once, even with duplicate taps and teardown. */
    @Test
    fun aConfirmedResultStillReachesTheKeyboard() { // AI-02 (negative)
        AiHandoff.begin(request)
        AiHandoff.confirm(request, "The text")
        AiHandoff.confirm(request, "Other text")
        AiHandoff.dropUnconfirmed(request)
        assertEquals(request to "The text", AiHandoff.take())
        assertNull(AiHandoff.request)
        assertNull(AiHandoff.take())
    }

    /** T18 rejects stale ownership even when two successive requests have equal values. */
    @Test
    fun equalRequestsDoNotShareOwnership() {
        val next = request.copy()
        AiHandoff.begin(request)
        AiHandoff.begin(next)
        AiHandoff.confirm(request, "From the first screen")
        AiHandoff.dropUnconfirmed(request)
        assertNull(AiHandoff.take())
        assertSame(next, AiHandoff.request)
        AiHandoff.confirm(next, "The text")
        assertSame(next, AiHandoff.take()?.first)

        val later = explain.copy()
        AiHandoff.beginExplain(explain)
        AiHandoff.beginExplain(later)
        AiHandoff.dropUnconfirmed(explain)
        assertSame(later, AiHandoff.explainRequest)
    }

    /** T18 removes an orphaned result without expiring a later, identical input. */
    @Test fun abandonedConfirmationHasABoundedLifetime() {
        AiHandoff.begin(request)
        val previous = AiHandoff.generation
        AiHandoff.confirm(request, "The text")
        AiHandoff.expireConfirmation(previous)
        assertNull(AiHandoff.take())
        val another = request.copy()
        AiHandoff.begin(another)
        AiHandoff.confirm(another, "More text")
        AiHandoff.expireConfirmation(previous)
        assertEquals(another to "More text", AiHandoff.take())
    }

    /** T18 notifies only the dictionary whose foreground session ended, once per session. */
    @Test
    fun dictionaryReleaseFollowsItsOwnSession() {
        var released = 0
        AiHandoff.beginExplain(explain) { released++ }
        AiHandoff.dropUnconfirmed(explain.copy())
        assertEquals(0, released)
        AiHandoff.dropUnconfirmed(explain)
        AiHandoff.dropUnconfirmed(explain)
        assertEquals(1, released)
        AiHandoff.beginExplain(explain.copy()) { released++ }
        AiHandoff.begin(request)
        assertEquals(2, released)
        assertSame(request, AiHandoff.request)
    }

    /** T18 forbids empty, unchanged and late post-cancellation transfers. */
    @Test
    fun invalidConfirmationsDoNotSurviveCancel() {
        AiHandoff.begin(request)
        AiHandoff.confirm(request, " \n")
        AiHandoff.confirm(request, request.text)
        assertNull(AiHandoff.take())
        AiHandoff.dropUnconfirmed(request)
        AiHandoff.confirm(request, "The text")
        assertNull(AiHandoff.result)
        assertNull(AiHandoff.take())
    }

    /** T18 never returns a replacement for a dictionary lookup. */
    @Test
    fun wordExplanationHandoffIsMutuallyExclusiveAndClearedOnClose() {
        AiHandoff.begin(request)
        AiHandoff.confirm(request, "The text")
        AiHandoff.beginExplain(explain)
        AiHandoff.confirm(request, "Late result")
        AiHandoff.dropUnconfirmed(request)
        assertNull(AiHandoff.result)
        assertNull(AiHandoff.take())
        assertNull(AiHandoff.request)
        assertEquals(explain, AiHandoff.explainRequest)

        AiHandoff.dropUnconfirmed(explain)
        assertNull(AiHandoff.explainRequest)

        AiHandoff.beginExplain(explain)
        AiHandoff.begin(request)
        AiHandoff.dropUnconfirmed(explain)
        assertNull(AiHandoff.explainRequest)
        assertNotNull(AiHandoff.request)
    }

    /** T18 passes dictionary context and the chosen language while omitting the source app. */
    @Test
    fun buildsWordExplainPromptForEveryLanguage() {
        val cn = buildExplainPrompt(explain.copy(app = "test.private.app"))
        assertFalse(cn.contains("test.private.app"))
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
