package com.yuanzhe.kotomo.ime

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.engine.Rime
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
    /** G1 rejects early deployment even after the first asset exists, then stages without rewriting shared tables. */
    @Test
    fun deploymentWaitsForCompleteSharedData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "cold-start").toFile()
        try {
            val isolated = object : ContextWrapper(context) {
                /** Uses disposable credential-protected data for this installation. */
                override fun getFilesDir() = File(dir, "user")

                /** Keeps the partial table away from the running keyboard. */
                override fun createDeviceProtectedStorageContext(): Context = object : ContextWrapper(context) {
                    /** Places the shared data in the test's private temporary directory. */
                    override fun getFilesDir() = File(dir, "device")
                }
            }
            val keyboard = RimeFiles(isolated)
            val deploy = RimeFiles(isolated)
            val schema = File(keyboard.shared, "build/default.yaml")
            assertTrue(schema.parentFile!!.mkdirs())
            schema.writeText("partial")
            assertTrue(keyboard.prebuilt)
            assertThrows(IllegalStateException::class.java) { deploy.prepareStaging() }
            assertEquals("partial", schema.readText())
            assertFalse(deploy.staging.exists())
            keyboard.unpack(isolated)
            val table = File(keyboard.shared, "build/luna_pinyin.table.bin")
            val expected = context.assets.open("rime/build/luna_pinyin.table.bin").use { it.available().toLong() }
            assertTrue(expected > 0)
            assertEquals(expected, table.length())
            val inode = android.system.Os.stat(table.path).st_ino
            deploy.prepareStaging()
            assertTrue(File(deploy.staging, "build").isDirectory)
            assertEquals(inode, android.system.Os.stat(table.path).st_ino)
            assertEquals(expected, table.length())
        } finally {
            dir.deleteRecursively()
        }
    }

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
