package com.yuanzhe.kotomo.ime

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.PrecedingText
import com.yuanzhe.kotomo.engine.Rime
import java.io.File
import java.nio.file.Files
import java.util.concurrent.FutureTask
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** T15 measures native conversion on synthetic data without touching a user's editor or profile. */
@RunWith(AndroidJUnit4::class)
class NativeStressTest {
    /** Runs a short smoke by default or a paced 30-minute replay with the longReplay argument. */
    @Test
    fun mixedEngineReplay() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val active = Settings.Secure.getString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        assumeFalse("the test requires an inactive keyboard", active?.substringBefore('/') == app.packageName)
        val long = InstrumentationRegistry.getArguments().getString("longReplay") == "true"
        val work = FutureTask {
            val dir = Files.createTempDirectory(app.cacheDir.toPath(), "replay").toFile()
            val mixed = MixedEngine()
            var mozc: Mozc? = null
            var english: English? = null
            try {
                val files = RimeFiles(app)
                files.unpack(app)
                check(Rime.initialize(files.shared.path, File(dir, "zh").apply { mkdirs() }.path))
                Rime.setOption("zh_hans", true)
                val data = File(dir, "mozc.data")
                app.assets.open(data.name).use { input -> data.outputStream().use { input.copyTo(it) } }
                mozc = checkNotNull(Mozc.open(data.path, File(dir, "ja").apply { mkdirs() }.path))
                val apk = app.applicationInfo.sourceDir
                english = app.assets.openFd("main_en_us.dict").use { checkNotNull(English.open(apk, it.startOffset, it.length)) }
                /** Reads one uncompressed index's location in the APK. */
                fun index(name: String) = app.assets.openFd(name).use { MixedEngine.Lexicon(apk, it.startOffset, it.length) }
                mixed.attach(true, mozc, english, index("cross.klx"), index(Collocations.ASSET_NAME))
                val cases = listOf(
                    Triple(PrecedingText("日本", japanese = 75), "ai", "愛"),
                    Triple(PrecedingText("日本", chinese = 75), "ai", "爱"),
                    Triple(PrecedingText("请开"), "shi", "始"),
                    Triple(PrecedingText("We use "), "ai", "AI"),
                    Triple(PrecedingText("春天适合种"), "shu", "树"),
                    Triple(PrecedingText.EMPTY, "chidai ni kai ni ikou", "池袋に買いに行こう"),
                )
                val options = Core.Options()
                val samples = ArrayList<Long>()
                val start = SystemClock.elapsedRealtime()
                val pss = ArrayList<Int>()
                var rounds = 0
                do {
                    for ((before, raw, expected) in cases) {
                        mixed.resetField(options)
                        for (end in 1..raw.length) {
                            val input = raw.take(end)
                            val t = System.nanoTime()
                            val reply = checkNotNull(mixed.type(input, emptyList(), options, before))
                            samples += (System.nanoTime() - t) / 1000
                            val final = if (reply.more) checkNotNull(mixed.refine()) else reply
                            if (end == raw.length) check(final.candidates.firstOrNull()?.text == expected)
                            if (long) Thread.sleep(150)
                        }
                    }
                    rounds++
                    if (rounds == 1 || rounds % 50 == 0) pss += Debug.getPss().toInt()
                } while (long && SystemClock.elapsedRealtime() - start < 30 * 60_000L)
                pss += Debug.getPss().toInt()
                samples.sort()
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("kotomo.engine", "rounds=$rounds keys=${samples.size} p95_us=${samples[samples.size * 95 / 100]} pss_kb=$pss elapsed_ms=${SystemClock.elapsedRealtime() - start}")
                })
                rounds
            } finally {
                mixed.detach()
                english?.close()
                mozc?.close()
                Rime.shutdown()
                dir.deleteRecursively()
            }
        }
        EngineSession.worker.post(work)
        assertTrue(work.get() > 0)
    }
}
