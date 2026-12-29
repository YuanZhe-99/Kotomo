package com.yuanzhe.kotomo.ime

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Lang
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

/** T15 uses complete pinyin phrases in all three length bands for both native and touch replays. */
internal const val PERFORMANCE_PINYIN = "jintianwomenyiqiqubeijingkandianyingranhouquchifan"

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
        val extended = InstrumentationRegistry.getArguments().getString("extendedEdits") == "true"
        val work = FutureTask {
            val dir = Files.createTempDirectory(app.cacheDir.toPath(), "replay").toFile()
            val mixed = MixedEngine()
            var mozc: Mozc? = null
            var english: English? = null
            try {
                val idle = Debug.getPss()
                val started = SystemClock.elapsedRealtime()
                val files = RimeFiles(app)
                files.unpack(app)
                val staged = SystemClock.elapsedRealtime()
                check(Rime.initialize(files.shared.path, File(dir, "zh").apply { mkdirs() }.path))
                Rime.setLearning(false)
                Rime.setOption("zh_hans", true)
                val chinese = SystemClock.elapsedRealtime()
                val data = File(dir, "mozc.data")
                app.assets.open(data.name).use { input -> data.outputStream().use { input.copyTo(it) } }
                val copied = SystemClock.elapsedRealtime()
                mozc = checkNotNull(Mozc.open(data.path, File(dir, "ja").apply { mkdirs() }.path))
                val japanese = SystemClock.elapsedRealtime()
                val apk = app.applicationInfo.sourceDir
                english = app.assets.openFd("main_en_us.dict").use { checkNotNull(English.open(apk, it.startOffset, it.length)) }
                val latin = SystemClock.elapsedRealtime()
                /** Reads one uncompressed index's location in the APK. */
                fun index(name: String) = app.assets.openFd(name).use { MixedEngine.Lexicon(apk, it.startOffset, it.length) }
                mixed.attach(true, mozc, english, index("cross.klx"), index(Collocations.ASSET_NAME))
                val attached = SystemClock.elapsedRealtime()
                check(mixed.open && mixed.lexiconEntries > 0)
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("kotomo.setup", "idle_kib=$idle loaded_kib=${Debug.getPss()} stage_ms=${staged - started} " +
                        "rime_ms=${chinese - staged} copy_ms=${copied - chinese} mozc_ms=${japanese - copied} " +
                        "english_ms=${latin - japanese} attach_ms=${attached - latin}")
                })
                val cases = listOf(
                    Triple(PrecedingText("日本", japanese = 75), "ai", "愛"),
                    Triple(PrecedingText("日本", chinese = 75), "ai", "爱"),
                    Triple(PrecedingText("请开"), "shi", "始"),
                    Triple(PrecedingText("We use "), "ai", "AI"),
                    Triple(PrecedingText("春天适合种"), "shu", "树"),
                    Triple(PrecedingText.EMPTY, "chidai ni kai ni ikou", "池袋に買いに行こう"),
                )
                val options = Core.Options()
                profileEdits(mixed, options, instrumentation, extended)
                val samples = LatencyStats(if (long) 13_000 else 512)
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
                            samples.add((System.nanoTime() - t) / 1000)
                            val final = if (reply.more) checkNotNull(mixed.refine()) else reply
                            if (end == raw.length) check(final.candidates.firstOrNull()?.text == expected)
                            if (long) Thread.sleep(150)
                        }
                    }
                    rounds++
                    if (rounds == 1 || rounds % 50 == 0) pss += Debug.getPss().toInt()
                } while (long && SystemClock.elapsedRealtime() - start < 30 * 60_000L)
                pss += Debug.getPss().toInt()
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("kotomo.engine", "rounds=$rounds keys=${samples.count} p50_us=${samples.percentile(50)} " +
                        "p95_us=${samples.percentile(95)} p99_us=${samples.percentile(99)} pss_kb=$pss elapsed_ms=${SystemClock.elapsedRealtime() - start}")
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

    /** T15-R01 partitions synthetic rapid typing by length, stage and learning load on an inactive IME. */
    private fun profileEdits(mixed: MixedEngine, options: Core.Options, instrumentation: android.app.Instrumentation, extended: Boolean) {
        val prompts = listOf("chidai ni kai ni ikou chocolate o kau", "womingtianqubeijingmaichocolate", "ashitameetinggaarunodecoffeewokau")
        for (size in listOf(0, 2000)) {
            mixed.resetField(options)
            mixed.learned((0 until size).associate { i ->
                val key = buildString { repeat(4) { append('a' + (i / (1 shl (it * 4)) % 16)) } }
                (key to "詞") to -1500
            })
            val buckets = List(3) { List(3) { LatencyStats() } }
            for (input in prompts) {
                mixed.resetField(options)
                val taps = input.map { English.touchPoint(it, 0f, 0f) }
                val lengths = (1..input.length) + (input.length - 1 downTo input.length - 6) + (input.length - 5..input.length)
                var previous = 0
                for (length in lengths) {
                    val raw = input.take(length)
                    val letters = raw.count { it.isLetter() }
                    val bucket = buckets[if (letters <= 15) 0 else if (letters <= 30) 1 else 2]
                    val started = System.nanoTime()
                    val reply = checkNotNull(mixed.type(raw, taps.take(length), options, PrecedingText.EMPTY))
                    bucket[if (length < previous) 2 else 0].add((System.nanoTime() - started) / 1000)
                    check(reply.input == raw)
                    if (reply.more) {
                        val stage = System.nanoTime()
                        val full = checkNotNull(mixed.refine())
                        bucket[1].add((System.nanoTime() - stage) / 1000)
                        check(full.input == raw && full.generation == reply.generation)
                    }
                    previous = length
                }
            }
            for ((index, stages) in buckets.withIndex()) {
                val stats = stages.joinToString(" ") { s -> "${s.count}/${s.percentile(50)}/${s.percentile(95)}/${s.percentile(99)}" }
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("kotomo.stages", "learned=$size bucket=$index count/p50/p95/p99_us key,refine,delete $stats")
                })
            }
            if (extended) profilePinyin(mixed, options, size, instrumentation)
        }
        mixed.resetField(options)
        mixed.learned(emptyMap())
    }

    /** T15 times incremental pinyin edits, selection and segment changes on the engine worker. */
    private fun profilePinyin(mixed: MixedEngine, options: Core.Options, size: Int, instrumentation: android.app.Instrumentation) {
        val input = PERFORMANCE_PINYIN
        val taps = input.map { English.touchPoint(it, 0f, 0f) }
        val stops = setOf("jintianwomen".length, "jintianwomenyiqiqubeijing".length, input.length)
        val buckets = listOf("1-15", "16-30", "31+").associateWith { linkedMapOf<String, LatencyStats>() }
        repeat(4) {
            mixed.resetField(options)
            var previous = 0
            for (length in (1..input.length) + (input.lastIndex downTo 1)) {
                val raw = input.take(length)
                val touches = taps.take(length)
                val bucket = buckets.getValue(when (length) {
                    in 1..15 -> "1-15"
                    in 16..30 -> "16-30"
                    else -> "31+"
                })
                /** Times a single facade call, excluding test input construction and checks. */
                fun <T> time(name: String, call: () -> T): T {
                    val stats = bucket.getOrPut(name) { LatencyStats() }
                    val start = System.nanoTime()
                    val result = call()
                    stats.add((System.nanoTime() - start) / 1000)
                    return result
                }
                val deleting = length < previous
                val first = checkNotNull(time(if (deleting) "delete" else "key") { mixed.type(raw, touches, options) })
                val full = if (first.more) checkNotNull(time(if (deleting) "delete_refine" else "key_refine") { mixed.refine() }) else first
                check(first.input == raw && full.input == raw && first.generation == full.generation)
                previous = length
                if (deleting || length !in stops) continue

                val index = full.candidates.indexOfFirst { it.sentence && it.target == Lang.CHINESE }
                check(index >= 0) { "Missing Chinese sentence at length $length" }
                val choice = full.candidates[index].text
                val selected = time("select") { mixed.commit(raw, touches, options, index, choice, full.stage, full.generation) }
                check(!selected.rejected && selected.text == choice && selected.next?.input == "")
                check(time("undo") { mixed.undo() }?.input == raw)
                val end = "jintian".length
                val span = checkNotNull(time("alternatives") { mixed.alternatives(raw, touches, options, 0, end) })
                val chosen = span.candidates.indexOfFirst { it.target == Lang.CHINESE }
                check(chosen >= 0)
                val locked = checkNotNull(time("lock") { mixed.lock(span, chosen) })
                check(locked.candidates.any { c -> c.pieces.any { it.locked && it.begin == 0 && it.end == end && it.text == span.candidates[chosen].text } })
                val restored = checkNotNull(time("restore") { mixed.restore(raw, touches, options) })
                check(restored.input == raw && restored.candidates.none { c -> c.pieces.any { it.locked } })
            }
        }
        for ((band, operations) in buckets) {
            val stats = operations.entries.joinToString(" ") { (name, s) ->
                "$name=${s.count}/${s.percentile(50)}/${s.percentile(95)}/${s.percentile(99)}"
            }
            instrumentation.sendStatus(0, Bundle().apply {
                putString("kotomo.pinyin", "learned=$size letters=$band count/p50/p95/p99_us $stats")
            })
        }
    }
}
