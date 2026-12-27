package com.yuanzhe.kotomo.ime

import android.content.ComponentName
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.engine.Rime
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Resolves the actual instrumented keyboard, including a build installed alongside a release. */
internal fun testIme(): String = ComponentName(
    InstrumentationRegistry.getInstrumentation().targetContext, KotomoService::class.java,
).flattenToShortString()

/** Exercises the service handoff that occurs when the focused display changes (G1, T21). */
@RunWith(AndroidJUnit4::class)
class EngineSessionTest {
    /** T21 exercises real JNI teardown/reopen cycles with disposable files while the IME is inactive. */
    @Test
    fun reopenNativeEngineDuringHandoff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val active = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        assumeFalse("run separately while another IME owns the display", active?.substringBefore('/') == context.packageName)
        val files = RimeFiles(context)
        files.unpack(context)
        assertTrue("precompiled Rime schemas required", files.prebuilt)
        val user = Files.createTempDirectory(context.cacheDir.toPath(), "handoff").toFile()
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val drained = CountDownLatch(1)
        try {
            repeat(100) {
                val started = CountDownLatch(1)
                lateinit var session: EngineSession
                instrumentation.runOnMainSync {
                    session = EngineSession()
                    session.engine.post {
                        started.countDown()
                        runCatching {
                            check(Rime.initialize(files.shared.path, user.path))
                            Rime.setLearning(false)
                            check(Rime.setInput("nihao"))
                            check(Rime.getCandidates(3).isNotEmpty())
                        }.onFailure(failures::add)
                    }
                }
                val ready = started.await(15, TimeUnit.SECONDS)
                instrumentation.runOnMainSync { session.retire { Rime.shutdown() } }
                assertTrue(ready)
            }
        } finally {
            EngineSession.worker.post { user.deleteRecursively(); drained.countDown() }
            assertTrue(drained.await(15, TimeUnit.SECONDS))
        }
        failures.peek()?.let { throw it }
    }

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
