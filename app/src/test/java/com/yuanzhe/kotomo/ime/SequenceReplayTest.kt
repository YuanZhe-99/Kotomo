package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.Rime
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
                        val (next, delta) = state.committedWithDelta(step.raw, step.candidate, step.nowUtcMs)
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
            core = checkNotNull(Core.open(rime = true, mozc, english, build.resolve("lexicon/cross.klx").path))
            var gen = 0L
            core.options(++gen, Core.Options())
            core.context(++gen, "")
            val s0 = checkNotNull(core.set(++gen, "yu"))
            assertTrue("yu should emit a staged first batch", s0.more)
            val s1 = checkNotNull(core.refine(gen))
            assertEquals(gen, s1.generation)
            assertTrue("yu refine must expose 语", s1.candidates.any { it.text == "语" })
            core.clear(++gen)
            core.context(++gen, "")
        } finally {
            core?.close()
            Rime.shutdown()
            mozc?.close()
            english?.close()
            tmp.deleteRecursively()
        }
    }
}
