package com.yuanzhe.kotomo.ime

import android.content.ComponentName
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Resolves the actual instrumented keyboard, including a build installed alongside a release. */
internal fun testIme(): String = ComponentName(
    InstrumentationRegistry.getInstrumentation().targetContext, KotomoService::class.java,
).flattenToShortString()

/** Exercises the service handoff that occurs when the focused display changes (G1, T21). */
@RunWith(AndroidJUnit4::class)
class EngineSessionTest {
    /** Holds an old engine call open across destruction, then posts both kinds of stale reply. */
    @Test
    fun replacementWaitsForReleaseAndDropsRetiredCallbacks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val latePosts = CountDownLatch(1)
        val drained = CountDownLatch(1)
        val stale = AtomicBoolean()
        val order = mutableListOf<String>()
        lateinit var old: EngineSession
        instrumentation.runOnMainSync {
            old = EngineSession()
            old.engine.post {
                started.countDown()
                if (!resume.await(10, TimeUnit.SECONDS)) stale.set(true)
                order += "finish"
                old.main.post { stale.set(true) }
                old.engine.post { stale.set(true) }
                latePosts.countDown()
            }
        }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                old.engine.post { stale.set(true) }
                old.main.post { stale.set(true) }
                old.retire { order += "close" }
                val next = EngineSession()
                next.engine.post { order += "open" }
            }
        } finally {
            resume.countDown()
        }
        assertTrue(latePosts.await(10, TimeUnit.SECONDS))
        EngineSession.worker.post { drained.countDown() }
        assertTrue(drained.await(10, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        assertFalse(stale.get())
        assertEquals(listOf("finish", "close", "open"), order)
    }

    /** Checks that rapid repeated teardown cannot cancel another owner's cleanup (T21). */
    @Test
    fun rapidHandoffsRunEachReleaseExactlyOnce() {
        val order = mutableListOf<Int>()
        val done = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            repeat(100) { index ->
                val session = EngineSession()
                session.retire { order += index }
                session.retire { order += -1 }
            }
            EngineSession.worker.post { done.countDown() }
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals((0 until 100).toList(), order)
    }
}
