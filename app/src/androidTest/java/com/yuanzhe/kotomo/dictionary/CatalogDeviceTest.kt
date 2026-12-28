package com.yuanzhe.kotomo.dictionary

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.ime.JapaneseDict
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import android.app.job.JobScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

/** T17: checks the publisher's compressed SQLite export on Android with a test-only cached fixture. */
@RunWith(AndroidJUnit4::class)
class CatalogDeviceTest {
    /** T17: scheduling requires current consent, persists the selected conditions and cancels when disabled. */
    @Test
    fun updateScheduleRequiresCurrentNotice() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val scheduler = app.getSystemService(JobScheduler::class.java)!!
        fun scheduled() = scheduler.allPendingJobs.firstOrNull { it.service.className == DictionaryUpdateJob::class.java.name }
        val previous = scheduled()
        try {
            val d = Dictionaries(onlineAccepted = DictionaryUpdates.NOTICE)
            DictionaryUpdates.schedule(app, d.copy(onlineAccepted = 1))
            assertTrue(scheduled() == null)
            DictionaryUpdates.schedule(app, d)
            val job = checkNotNull(scheduled())
            assertTrue(job.isPeriodic && job.isPersisted && job.isRequireStorageNotLow && job.isRequireBatteryNotLow)
            assertEquals(java.util.concurrent.TimeUnit.DAYS.toMillis(1), job.intervalMillis)
            DictionaryUpdates.schedule(app, d.copy(updates = UpdateOptions(days = 7, battery = false)))
            assertFalse(checkNotNull(scheduled()).isRequireBatteryNotLow)
            assertEquals(java.util.concurrent.TimeUnit.DAYS.toMillis(7), checkNotNull(scheduled()).intervalMillis)
            DictionaryUpdates.schedule(app, d.copy(updates = UpdateOptions(automatic = false)))
            assertTrue(scheduled() == null)
        } finally {
            scheduled()?.let { scheduler.cancel(it.id) }
            previous?.let { scheduler.schedule(it) }
        }
    }

    /** Uses only the explicitly staged public fixture, leaving the person's own dictionaries untouched. */
    @Test
    fun tomoshiReferenceIsSearchable() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "catalog-test-tomoshi.db.zst")
        assumeTrue("Stage the verified Tomoshi fixture for this test", file.isFile)
        val work = Files.createTempDirectory(context.cacheDir.toPath(), "catalog-test-").toFile()
        try {
            val src = JpRefSources.of(JpRefSources.TOMOSHI)!!
            val output = work.resolve("dict.kdic")
            val result = ReferenceSources.compile(src, file, output, work, "Tomoshi")
            assertTrue(result.entryCount > 100000)
            val dict = JapaneseDict.open(output)!!
            assertTrue(dict.lookupExact("行く").any { entry -> entry.senses.any { it.zh.isNotEmpty() } })
            assertTrue(dict.lookupExact("この見出し語は存在しません12345").isEmpty())
        } finally { work.deleteRecursively() }
    }
}
