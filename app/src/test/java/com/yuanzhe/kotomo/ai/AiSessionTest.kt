package com.yuanzhe.kotomo.ai

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T18 exercises the same request lifecycle for both screens without a model or an Android editor. */
class AiSessionTest {
    private val session = AiSession()
    private val proofread = AiAction.PROOFREAD
    private val available = { true }

    /** T18 never combines a successful first edit with a silently missing second response. */
    @Test fun aLongEditIsAllOrNothing() = runBlocking {
        val parts = listOf(" A." to "", "  B.\r\n" to "", "\n" to "", "C." to "")
        assertEquals(" a.  b.\r\n\nc.", GenAi.combineEdits(parts) { it.lowercase() })
        val failure = runCatching { GenAi.combineEdits(parts) { it.takeUnless { part -> part == "B." } } }.exceptionOrNull()
        assertTrue(failure is AiException)
    }

    /** T18 never subscribes to a download before consent, even when another app started it. */
    @Test fun downloadableAndDownloadingBothWaitForConsent() = runBlocking {
        for (status in listOf(AiStatus.DOWNLOADABLE, AiStatus.DOWNLOADING, AiStatus.UNAVAILABLE)) {
            var calls = 0
            session.start(this, proofread, available) {
                runModel(false, available, { status }, { calls++ }) { calls++; emptyList() }
            }
            yield()
            assertEquals(0, calls)
            assertEquals(if (status == AiStatus.UNAVAILABLE) AiState.Failed(AiFailure.UNAVAILABLE) else AiState.NeedsDownload, session.state)
        }
    }

    /** T18 checks status again and ignores callbacks delivered after completion. */
    @Test fun downloadRechecksAvailabilityAndRejectsLateProgress() = runBlocking {
        var checks = 0
        var calls = 0
        lateinit var late: (Long, Long) -> Unit
        session.start(this, proofread, available) {
            runModel(true, available, { if (checks++ == 0) AiStatus.DOWNLOADABLE else AiStatus.AVAILABLE }, {
                late = it
                it(40, 100)
            }) { calls++; emptyList() }
        }
        coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
        late(95, 100)
        yield()
        assertEquals(2, checks)
        assertEquals(1, calls)
        assertEquals(AiState.Done(emptyList()), session.state)
    }

    /** T18 models an asynchronous client that resumes successfully even after its caller cancelled. */
    @Test fun anOldAnswerCannotReplaceANewerOne() = runBlocking {
        lateinit var old: Continuation<AiState>
        session.start(this, proofread, available) { suspendCoroutine { old = it } }
        yield()
        session.start(this, AiAction.FRIENDLY, available) { AiState.Failed(AiFailure.QUOTA) }
        yield()
        old.resume(AiState.Done(emptyList()))
        yield()
        assertEquals(AiAction.FRIENDLY, session.action)
        assertEquals(AiState.Failed(AiFailure.QUOTA), session.state)
    }

    /** T18 rechecks permission after status and never starts a model in a restricted session. */
    @Test fun accessRevokedWhileCheckingStatus() = runBlocking {
        var allow = true
        var calls = 0
        session.start(this, null, { allow }) {
            runModel(false, { allow }, { allow = false; AiStatus.AVAILABLE }, { calls++ }) { calls++; emptyList() }
        }
        yield()
        assertEquals(0, calls)
        assertEquals(AiState.Failed(AiFailure.BACKGROUND), session.state)
    }

    /** T18 a language change and a manual stop each discard a pending callback. */
    @Test fun switchingAndStoppingInvalidateOldWork() = runBlocking {
        lateinit var old: Continuation<AiStatus>
        var calls = 0
        for (switch in listOf(true, false)) {
            session.start(this, proofread, available) {
                runModel(false, available, { suspendCoroutine { old = it } }, { calls++ }) { calls++; emptyList() }
            }
            yield()
            if (switch) session.select(AiLanguage.ZH_TW) else session.stop()
            old.resume(AiStatus.AVAILABLE)
            yield()
            assertEquals(0, calls)
            assertEquals(if (switch) AiState.Idle else AiState.Failed(AiFailure.CANCELLED), session.state)
        }
    }

    /** T18 supplies only distinct, verified, changed bodies and expires them immediately on selection. */
    @Test fun transferIsBoundToTheLiveResult() = runBlocking {
        val source = "It are raining."
        val answer = "It is raining."
        session.select(AiLanguage.ENGLISH)
        session.start(this, proofread, available) {
            AiState.Done(writingSuggestions(source, listOf(source, answer, answer, ""), AiLanguage.ENGLISH))
        }
        yield()
        assertTrue(session.canTransfer(answer))
        assertFalse(session.canTransfer(source))
        assertEquals(1, (session.state as AiState.Done).suggestions.size)
        session.select(AiLanguage.JAPANESE)
        assertFalse(session.canTransfer(answer))
        assertEquals(AiState.Idle, session.state)
        assertEquals(null, session.action)
        assertTrue(writingSuggestions(source, listOf(source), AiLanguage.ENGLISH).isEmpty())
        assertTrue(runCatching { writingSuggestions(source, listOf(""), AiLanguage.ENGLISH) }.exceptionOrNull() is AiException)
    }
}
