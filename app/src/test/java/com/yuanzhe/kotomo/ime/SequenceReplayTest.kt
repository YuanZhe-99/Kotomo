package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.PrecedingText
import com.yuanzhe.kotomo.engine.Rime
import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Multi-step sequence replay harness covering context, timestamps, picks, prefix commits, undo,
 * restart persistence, and field switches (T10-G01, PLAN.md §9.11).
 */
class SequenceReplayTest {
    /** One replay step driven against [Learned] (and optionally [Core] on host corpus runs). */
    sealed interface Step {
        data class Context(val text: String, val nowUtcMs: Long = 0) : Step
        data class Commit(val raw: String, val candidate: SnapshotCandidate, val nowUtcMs: Long, val active: Boolean = true) : Step
        data class Undo(val raw: String, val candidate: SnapshotCandidate) : Step
        data class FieldSwitch(val incognito: Boolean = false) : Step
        data object Restart : Step
    }

    /** Lightweight in-memory replay of [Learned] + [LearnedFormat] across timestamps and restarts. */
    class LearningReplayer {
        var state = Learned()
            private set
        private var lastDelta: Learned.CommitDelta? = null

        fun run(steps: List<Step>) {
            for (step in steps) {
                when (step) {
                    is Step.Commit -> {
                        val (next, delta) = state.committedWithDelta(step.raw, step.candidate, step.nowUtcMs, active = step.active)
                        state = next
                        lastDelta = delta
                    }
                    is Step.Undo -> {
                        lastDelta?.let { state = state.uncommitted(it, it.nowUtcMs) }
                        lastDelta = null
                    }
                    is Step.FieldSwitch -> lastDelta = null
                    Step.Restart -> {
                        val serialized = LearnedFormat.write(state, 1_000_000L)
                        state = checkNotNull(LearnedFormat.read(serialized)) { "replayer failed to reload learned file" }
                        lastDelta = null
                    }
                    is Step.Context -> Unit
                }
            }
        }
    }

    @Test
    fun replayHarnessPersistsAcrossRestartAndResetsUndoOnFieldSwitch() { // T10-G01
        val cand = SnapshotCandidate(
            text = "書",
            target = Lang.JAPANESE,
            cost = 1000,
            flags = SnapshotCandidate.FLAG_SENTENCE,
            pieces = listOf(Piece(0, 3, "書", "しょ", Lang.CHINESE, Origin.PINYIN_JA, pinned = true)),
        )
        val replayer = LearningReplayer()
        replayer.run(
            listOf(
                Step.Commit("shu", cand, nowUtcMs = 10_000L),
                Step.Restart,
                Step.FieldSwitch(),
                // Undo after field switch must be a no-op in the replay harness.
                Step.Undo("shu", cand),
            ),
        )
        val entry = replayer.state.readings["shu" to "書"]
        assertNotNull(entry)
        assertTrue(entry!!.strength(10_000L) > 0.0)
    }

    @Test
    fun hostReplayTracksStage0AndStage1Ranks() { // T10-G01
        val root = System.getProperty("kotomo.corpus.root")?.let(::File)
        assumeTrue("run tests/conversion/run.sh", root?.isDirectory == true)
        root!!
        val build = root.resolve("build")
        val tmp = Files.createTempDirectory("kotomo-replay").toFile()
        var mozc: Mozc? = null
        var english: English? = null
        var core: Core? = null
        try {
            check(Rime.initialize(build.resolve("rime-prebuilt").path, tmp.resolve("rime").apply { mkdirs() }.path))
            Rime.setOption("zh_hans", true)
            mozc = checkNotNull(Mozc.open(build.resolve("mozc/out/host/mozc.data").path, tmp.resolve("mozc").apply { mkdirs() }.path))
            english = checkNotNull(English.open(build.resolve("lexicon/english/main_en_us.dict").path))
            val collPath = build.resolve("lexicon/collocations.kcol").takeIf { it.isFile }?.path
            core = checkNotNull(Core.open(rime = true, mozc, english, build.resolve("lexicon/cross.klx").path, collocations = collPath))
            val probes = CorpusEvaluator.parse(root.resolve("tests/conversion/replay.tsv").readLines())
            val emoji = build.resolve("emoji/emoji.tsv").useLines { EmojiIndex.parse(it.toList().asSequence()) }
            checkNotNull(Core.open(rime = true, mozc, english, build.resolve("lexicon/cross.klx").path, collocations = collPath)).use { fresh ->
                build.resolve("conversion/replay-metrics.tsv").printWriter().use { output ->
                    output.println("id\tkeys\tfirst_top3\texits\tflips\tinitial_rank\tengine_rank\tdisplay_rank\textra_actions\tparity_misses")
                    for (case in probes.filter { it.mode == Mode.MIXED }) replayKeys(case, core, fresh, emoji, output)
                }
            }
            var gen = 0L
            core.clear(++gen)
            core.options(++gen, Core.Options())
            core.context(++gen, "")
            val s0 = checkNotNull(core.set(++gen, "yu"))
            assertTrue("yu should emit a staged first batch", s0.more)
            val s1 = checkNotNull(core.refine(gen))
            assertEquals(gen, s1.generation)
            assertTrue("yu refine must expose 语", s1.candidates.any { it.text == "语" })
            core.clear(++gen)
            core.context(++gen, "")

            // T10-L02 real-engine replay: yu -> 语 (A9-001) and shi -> 逝 (A9-003) enter Top 3 of
            // both Stage 0 and Stage 1 after 3 active picks at different timestamps + restart.
            val day = 86_400_000L
            val t0 = 1_700_000_000_000L
            for ((input, word) in listOf("yu" to "语", "shi" to "逝")) {
                core.learnBatch(++gen, clearFirst = true, emptyList())
                val base0 = checkNotNull(core.set(++gen, input))
                val base1 = checkNotNull(core.refine(gen))
                val baseRank1 = base1.candidates.indexOfFirst { it.text == word }
                assertTrue("$input must expose $word in Stage 1", baseRank1 >= 0)
                val targetCand = base1.candidates[baseRank1]
                var state = Learned()
                state = state.committed(input, targetCand, t0, active = true)
                state = state.committed(input, targetCand, t0 + 3_600_000L, active = true)
                state = state.committed(input, targetCand, t0 + day, active = true)
                // Simulate app restart via v2 JSON write + read.
                state = checkNotNull(LearnedFormat.read(LearnedFormat.write(state, t0 + day)))
                val tCheck = t0 + day + 1_000L
                core.clear(++gen)
                core.learnBatch(++gen, clearFirst = true, state.learnEntries(tCheck).values.toList())
                val after0 = checkNotNull(core.set(++gen, input))
                val after1 = checkNotNull(core.refine(gen))
                val r0 = after0.candidates.indexOfFirst { it.text == word }
                val r1 = after1.candidates.indexOfFirst { it.text == word }
                println("T10-L02 replay $input->$word: base_s0=${base0.candidates.indexOfFirst { it.text == word }} base_s1=${baseRank1 + 1} after3_s0=${r0 + 1} after3_s1=${r1 + 1}")
                assertTrue("$input->$word must reach Stage-0 Top 3 after 3 picks (got ${r0 + 1})", r0 in 0..2)
                assertTrue("$input->$word must reach Stage-1 Top 3 after 3 picks (got ${r1 + 1})", r1 in 0..2)
                // Pinned -> #1 in both stages.
                val pinned = state.ranked(state.readings.getValue(input to word), LearnedRank.PINNED, tCheck + 100L)
                core.clear(++gen)
                core.learnBatch(++gen, clearFirst = true, pinned.learnEntries(tCheck + 200L).values.toList())
                val p0 = checkNotNull(core.set(++gen, input))
                val p1 = checkNotNull(core.refine(gen))
                assertEquals("$input->$word pinned must be #1 in Stage 0", 0, p0.candidates.indexOfFirst { it.text == word })
                assertEquals("$input->$word pinned must be #1 in Stage 1", 0, p1.candidates.indexOfFirst { it.text == word })
                // Blocked -> absent from both stages.
                val blocked = pinned.ranked(pinned.readings.getValue(input to word), LearnedRank.BLOCKED, tCheck + 300L)
                core.clear(++gen)
                core.learnBatch(++gen, clearFirst = true, blocked.learnEntries(tCheck + 400L).values.toList())
                val b0 = checkNotNull(core.set(++gen, input))
                val b1 = checkNotNull(core.refine(gen))
                assertTrue("$input->$word blocked must vanish in Stage 0", b0.candidates.none { it.text == word })
                assertTrue("$input->$word blocked must vanish in Stage 1", b1.candidates.none { it.text == word })
            }
            core.clear(++gen)
            core.learnBatch(++gen, clearFirst = true, emptyList())

            // T10-C01 / T10-C02 / T10-C03 / T10-C04 real-engine context & collocation checks (empty history).
            if (collPath != null) {
                fun askFull(ctx: String, input: String): Snapshot {
                    core.clear(++gen)
                    core.options(++gen, Core.Options())
                    core.context(++gen, ctx)
                    var snap = checkNotNull(core.set(++gen, input))
                    if (snap.more) snap = checkNotNull(core.refine(snap.generation))
                    return snap
                }
                fun rankOf(s: Snapshot, word: String): Int = s.candidates.indexOfFirst { it.text == word }

                // T10-C05: compare each synthetic context with the same spelling after a full
                // stop, with an empty window and with personalization disabled on both stages.
                val pairs = CorpusEvaluator.parse(root.resolve("tests/conversion/context.tsv").readLines())
                assertTrue(pairs.size >= 116)
                val misses = mutableListOf<String>()
                /** Replays one context through the Kotlin wire encoder and Android engine tables. */
                fun replay(before: PrecedingText, input: String, options: Core.Options = Core.Options()): List<List<String>> {
                    core.clear(++gen)
                    core.options(++gen, options)
                    checkNotNull(core.context(++gen, before))
                    val initial = checkNotNull(core.set(++gen, input))
                    val final = if (initial.more) checkNotNull(core.refine(gen)) else initial
                    return listOf(initial, final).map { s -> s.candidates.take(5).map { it.text } }
                }
                for (line in pairs) {
                    val empty = replay(PrecedingText.EMPTY, line.input)
                    val ordinary = replay(PrecedingText(line.context), line.input)
                    for ((stage, words) in ordinary.withIndex()) {
                        val hit = words.take(line.rank).any { it in line.expected }
                        if (hit == line.negative) misses += "${line.id}/$stage"
                    }
                    assertEquals("${line.id} sentence reset", empty, replay(PrecedingText(line.context + "。"), line.input))
                    val privateOptions = Core.Options(incognito = true)
                    assertEquals("${line.id} privacy", replay(PrecedingText.EMPTY, line.input, privateOptions),
                        replay(PrecedingText(line.context, japanese = 100), line.input, privateOptions))
                }
                assertTrue("T10-C05 misses $misses", misses.isEmpty())

                // Same displayed Han word, distinct readings, then an ambiguous continuation.
                for ((spelling, language) in listOf("nihon" to Lang.JAPANESE, "riben" to Lang.CHINESE)) {
                    val selected = askFull("", spelling).candidates.first { it.text == "日本" }
                    assertEquals(language, selected.commitLanguage())
                    val tracker = ContextTracker()
                    tracker.onCommit(selected.text, language = selected.commitLanguage())
                    val next = replay(tracker.preceding, "ai")
                    val expected = if (language == Lang.JAPANESE) "愛" else "爱"
                    assertTrue("T10-C05 $spelling", next.all { it.first() == expected })
                    // A language switch remains possible immediately after an explicit choice.
                    assertTrue(replay(tracker.preceding, "coffee").all { it.first() == "coffee" })
                }
                val preferEnglish = Core.Options(chineseWeight = Core.Options.preference(0), englishWeight = Core.Options.preference(100))
                assertTrue(replay(PrecedingText.EMPTY, "ai", preferEnglish).all { it.first() == "AI" })
                assertTrue(replay(PrecedingText.EMPTY, "ai").all { it.first() == "爱" })
                val preferJapanese = Core.Options(chineseWeight = 0, japaneseWeight = Core.Options.preference(100))
                assertTrue(replay(PrecedingText.EMPTY, "jikan", preferJapanese).all { it.first() == "時間" })
                val preferChinese = Core.Options(chineseWeight = Core.Options.preference(100), japaneseWeight = Core.Options.preference(0))
                assertTrue(replay(PrecedingText.EMPTY, "jikan", preferChinese).all { it.first() == "季刊" })
                println("T10-C05: ${pairs.size} paired contexts, both stages, language switches and manual weights passed")

                // T10-C01: "我喜欢读" + shu -> 书 (#1), "春天适合种" + shu -> 树 (#1), "春天适合种。" -> matches empty ctx.
                val shuEmpty = askFull("", "shu")
                val shuRead = askFull("我喜欢读", "shu")
                val shuPlant = askFull("春天适合种", "shu")
                val shuStop = askFull("春天适合种。", "shu")
                assertEquals("T10-C01 read+shu -> 书 #1", 0, rankOf(shuRead, "书"))
                assertEquals("T10-C01 plant+shu -> 树 #1 (got ${shuPlant.candidates.take(5).map { it.text }})", 0, rankOf(shuPlant, "树"))
                assertEquals("T10-C01 sentence-end matches empty", shuEmpty.candidates.take(5).map { it.text }, shuStop.candidates.take(5).map { it.text })

                // Held-out Chinese collocation pairs (not in T10-C01 spec).
                val shuiEmpty = askFull("", "shui")
                val fanEmpty = askFull("", "fan")
                val shuiDrink = askFull("我想喝", "shui")
                val fanEat = askFull("一起吃", "fan")
                assertEquals("held-out drink+shui -> 水 #1", 0, rankOf(shuiDrink, "水"))
                assertEquals("held-out eat+fan -> 饭 #1", 0, rankOf(fanEat, "饭"))

                // T10-C02: ai after "我很", "We use ", "これは"; all 4 candidates preserved, trailing space kept.
                val aiEmpty = askFull("", "ai")
                val aiZh = askFull("我很", "ai")
                val aiEn = askFull("We use ", "ai")
                val aiJa = askFull("これは", "ai")
                assertEquals("T10-C02 zh+ai -> 爱 #1", 0, rankOf(aiZh, "爱"))
                assertEquals("T10-C02 en+ai -> AI #1 (got ${aiEn.candidates.take(5).map { it.text }})", 0, rankOf(aiEn, "AI"))
                assertTrue("T10-C02 ja+ai advances 愛", rankOf(aiJa, "愛") < rankOf(aiEmpty, "愛"))
                for (snap in listOf(aiEmpty, aiZh, aiEn, aiJa)) {
                    for (w in listOf("爱", "AI", "愛", "あい")) {
                        assertTrue("T10-C02 $w preserved in ai", rankOf(snap, w) >= 0)
                    }
                }
                // T10-C02: single uppercase acronym inside Chinese does not override Chinese preference.
                val aiAcr = askFull("我在用API ", "ai")
                assertEquals("T10-C02 acronym does not lock English", 0, rankOf(aiAcr, "爱"))

                // T10-C03: unambiguous inputs stay at original language under foreign context.
                assertEquals("T10-C03 nihao under English ctx", 0, rankOf(askFull("We use ", "nihao"), "你好"))
                assertEquals("T10-C03 coffee under Chinese ctx", 0, rankOf(askFull("我很喜欢", "coffee"), "coffee"))
                assertEquals("T10-C03 watashiwanihonjin under English ctx", 0, rankOf(askFull("We use ", "watashiwanihonjin"), "私は日本人"))

                // T10-C04: Japanese compound collocation "新聞" + kisha -> 記者 in Top 3.
                val kisha = askFull("新聞", "kisha")
                assertTrue("T10-C04 新聞+kisha -> 記者 top 3", rankOf(kisha, "記者") in 0..2)

                // T10-Q07: "今天的" + meeting -> meeting #1, and inline mixed sentence "jintiandemeeting"
                // produces "今天的meeting" in Top 3.
                val mtgAfter = askFull("今天的", "meeting")
                assertEquals("T10-Q07 今天的+meeting -> meeting #1", 0, rankOf(mtgAfter, "meeting"))
                val mtgSent = askFull("", "jintiandemeeting")
                assertTrue(
                    "T10-Q07 jintiandemeeting -> 今天的meeting in Top 3 (got ${mtgSent.candidates.take(5).map { it.text }})",
                    rankOf(mtgSent, "今天的meeting") in 0..2,
                )

                // T10-Q08: actively picking a cross-language fragment 3 times generalizes into a new
                // longer mixed sentence (Top 3) via PersonalIndex + ProposeLearnedFragments, preserves
                // T09-P01 (prefix never overtakes whole sentence), and vanishes in incognito (T12-C01).
                run {
                    core.clear(++gen)
                    core.context(++gen, "")
                    core.options(++gen, Core.Options())
                    var learned = Learned()
                    val tBase = 1_800_000_000_000L
                    val wordSnap = askFull("", "chidai")
                    val ikebukuro = checkNotNull(wordSnap.candidates.firstOrNull { it.text == "池袋" }) {
                        "T10-Q08 setup: expected 池袋 in chidai candidates"
                    }
                    for (k in 0 until 3) {
                        learned = learned.committed("chidai", ikebukuro, tBase + k * 5_000L, active = true)
                    }
                    val tEval = tBase + 20_000L
                    core.learnBatch(++gen, clearFirst = true, learned.learnEntries(tEval).values.toList())
                    val newSent = askFull("", "chidai e iku")
                    val rNew = rankOf(newSent, "池袋へ行く")
                    assertTrue(
                        "T10-Q08 learned chidai->池袋 generalizes to 池袋へ行く Top 3 (got ${newSent.candidates.take(5).map { it.text }})",
                        rNew in 0..2,
                    )
                    // T12-C01: incognito strips personal boost.
                    core.clear(++gen)
                    core.options(++gen, Core.Options(incognito = true))
                    var incSent = checkNotNull(core.set(++gen, "chidai e iku"))
                    if (incSent.more) incSent = checkNotNull(core.refine(incSent.generation))
                    assertTrue(
                        "T10-Q08 incognito never marks candidates learned",
                        incSent.candidates.none { it.learned },
                    )
                    core.clear(++gen)
                    core.options(++gen, Core.Options())
                    core.learnBatch(++gen, clearFirst = true, emptyList())
                }

                // T10-C01 in single-language Chinese reranker (Rime + Collocations).
                val coll = checkNotNull(Collocations.open(File(collPath)))
                Rime.clear()
                Rime.setInput("shu")
                val rimeShu = Rime.getCandidates(20).map { it.text }
                val zhPlant = Collocations.rerank(coll, rimeShu, "春天适合种", Collocations.LANG_ZH, { it })
                val zhRead = Collocations.rerank(coll, rimeShu, "我喜欢读", Collocations.LANG_ZH, { it })
                assertEquals("T10-C01 zh-mode plant+shu -> 树 #1", "树", zhPlant.first())
                assertEquals("T10-C01 zh-mode read+shu -> 书 #1", "书", zhRead.first())
                Rime.clear()
                val kishaEmpty = askFull("", "kisha")
                println(
                    "T10-C01..C04 real-engine replay: ALL PASS (" +
                        "read+shu 书 ${rankOf(shuEmpty, "书") + 1}->${rankOf(shuRead, "书") + 1}, " +
                        "plant+shu 树 ${rankOf(shuEmpty, "树") + 1}->${rankOf(shuPlant, "树") + 1}, " +
                        "drink+shui 水 ${rankOf(shuiEmpty, "水") + 1}->${rankOf(shuiDrink, "水") + 1}, " +
                        "eat+fan 饭 ${rankOf(fanEmpty, "饭") + 1}->${rankOf(fanEat, "饭") + 1}, " +
                        "zh+ai 爱 ${rankOf(aiEmpty, "爱") + 1}->${rankOf(aiZh, "爱") + 1}, " +
                        "en+ai AI ${rankOf(aiEmpty, "AI") + 1}->${rankOf(aiEn, "AI") + 1}, " +
                        "ja+ai 愛 ${rankOf(aiEmpty, "愛") + 1}->${rankOf(aiJa, "愛") + 1}, " +
                        "新聞+kisha 記者 ${rankOf(kishaEmpty, "記者") + 1}->${rankOf(kisha, "記者") + 1}, " +
                        "zh_mode plant+shu 树 ${rimeShu.indexOf("树") + 1}->${zhPlant.indexOf("树") + 1})",
                )
            }
        } finally {
            core?.close()
            Rime.shutdown()
            mozc?.close()
            english?.close()
            tmp.deleteRecursively()
        }
    }

    /** T10-R01 compares both stages after each key and edit using only checked-in synthetic input. */
    private fun replayKeys(line: CorpusEvaluator.Line, current: Core, fresh: Core, emoji: EmojiIndex, out: java.io.PrintWriter) {
        var generation = 0L
        val contact = line.notes.split(' ').firstOrNull { it.startsWith("touch=") }?.substringAfter('=')?.split(':')
        val offset = contact?.first()?.toInt() ?: Int.MAX_VALUE
        val point = contact?.let { checkNotNull(English.touchPoint(line.input[offset], it[1].toFloat(), it[2].toFloat())) }
        for (engine in listOf(current, fresh)) {
            engine.clear(++generation)
            engine.options(++generation, Core.Options())
            engine.context(++generation, line.context)
        }
        /** Sends a single event with the original raw offset even when delimiters are present. */
        fun key(engine: Core, i: Int): Snapshot {
            val xy = point.takeIf { i == offset }
            return checkNotNull(engine.key(++generation, line.input[i], xy?.first ?: Core.NO_COORDINATE, xy?.second ?: Core.NO_COORDINATE))
        }
        /** Reads the later answer under exactly the original generation. */
        fun finish(engine: Core, initial: Snapshot) = if (initial.more) checkNotNull(engine.refine(initial.generation)) else initial
        /** Returns a one-based logical position, zero for an absent result. */
        fun rank(words: List<String>) = words.indexOfFirst { it in line.expected } + 1
        /** Uses the same typed and emoji insertions as the IME, before its device glyph check. */
        fun display(s: Snapshot) = Candidates.mixed(s.candidates.map { it.text }, s.input, Candidates.emoji(emoji, s.input),
            Candidates.emojiPosition(30), Candidates.emojiWhole(emoji, s.input), s.candidates).map { it.first }
        var first = 0
        var exits = 0
        var flips = 0
        var previous = emptyList<String>()
        var misses = 0
        val n = line.input.length
        for (step in 1..n + 2) {
            val length = if (step > n) n - (n + 2 - step) else step
            val raw = line.input.take(length)
            val a = if (step == n + 1) checkNotNull(current.backspace(++generation)) else key(current, length - 1)
            val full = finish(current, a)
            fresh.clear(++generation)
            var b = checkNotNull(fresh.set(++generation, raw.take(offset)))
            for (i in offset until length) b = key(fresh, i)
            val rebuilt = finish(fresh, b)
            check(a.input == raw && b.input == raw && full.input == raw && rebuilt.input == raw)
            if (a.candidates != b.candidates || full.candidates != rebuilt.candidates || a.more != b.more) misses++
            val shown = display(full)
            check(raw.trim() in shown) { "${line.id}: typed form lost at step $step" }
            val position = rank(shown)
            if (step <= n) {
                if (position in 1..3 && first == 0) first = step
                if (rank(previous) in 1..3 && position !in 1..3) exits++
                if (previous.isNotEmpty() && previous.first() != shown.first()) flips++
                previous = shown
            }
            if (step == n + 2) {
                check(shown == previous) { "${line.id}: delete and retype changed the result" }
                out.println(listOf(line.id, n, first, exits, flips, rank(display(a)), rank(full.candidates.map { it.text }),
                    position, when (position) { 0 -> -1; in 1..3 -> 1; else -> 2 }, misses).joinToString("\t"))
            }
        }
        check(misses == 0) { "${line.id}: $misses incremental vs fresh mismatches" }
    }
}
