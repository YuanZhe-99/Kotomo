package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.PrecedingText
import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate

/**
 * Mixed mode's side of the engine thread: owns the coordinator ([Core]) and keeps the composition
 * it holds in step with the one the keyboard shows (PLAN §8.3, §9; doc/en-us/engine-contract.md).
 *
 * The keyboard's composition is the truth; each update is sent as the smallest request that gets
 * the engine there (one key with its touch, one backspace, a clear, or the whole composition).
 *
 * Notes: engine thread only, like the engines it reaches. It converts in librime's one session,
 * so the caller runs it only while no Chinese-mode composition is open. It learns nothing by
 * itself: the keyboard tells it what the person's history adds ([learned]), and nothing typed is
 * logged.
 */
internal class MixedEngine {
    /** Names the file that holds the compiled cross-language lexicon (an asset inside the APK). */
    data class Lexicon(val path: String, val offset: Long, val length: Long)

    /** The engines the open coordinator was given; it is reopened when one of them changes. */
    private data class Parts(val rime: Boolean, val mozc: Mozc?, val english: English?, val lexicon: Lexicon?, val collocations: Lexicon?)

    private var core: Core? = null
    /** Cross-thread handle reference for cooperative main-thread [cancelRefine] (T15-Q01). */
    @Volatile private var activeCore: Core? = null
    private var parts: Parts? = null
    private var options: Core.Options? = null
    private var held = ""
    /** The text before the composition the engine was last told. */
    private var context = PrecedingText.EMPTY
    private var last: Snapshot? = null
    /** Stage 0 and Stage 1 snapshots for [last]'s generation, for stage-safe selection (T09-C01). */
    private var stages = arrayOfNulls<Snapshot>(2)
    /** The engine's last answer listed one span's readings, so [last] must be asked for again. */
    private var spanShown = false
    private var generation = 0L
    /** What the person's history adds to readings: as wanted, and as the open coordinator was told. */
    private var learned: Map<Pair<String, String>, Core.LearnEntry> = emptyMap()
    private var told: Map<Pair<String, String>, Core.LearnEntry> = emptyMap()

    /** Whether a coordinator is open (false before [attach], or when its library did not open). */
    val open: Boolean get() = core != null

    /** The number of entries of the cross-language lexicon in use; 0 without one. */
    val lexiconEntries: Int get() = core?.lexiconEntries ?: 0

    /**
     * Opens the coordinator over the engines that are there, or reopens it when they changed
     * (Mozc opened later, the first unlock, the learning data cleared).
     * Inputs: [rime] whether librime has a session; [mozc] and [english] the open engines or null.
     * Side effects: a reopened coordinator starts with an empty composition and default options;
     * the next [type] sends both again.
     */
    fun attach(rime: Boolean, mozc: Mozc?, english: English?, lexicon: Lexicon?, collocations: Lexicon? = null) {
        val wanted = Parts(rime, mozc, english, lexicon, collocations)
        if (core != null && parts == wanted) return
        detach()
        core = runCatching {
            Core.open(
                rime, mozc, english,
                lexicon?.path, lexicon?.offset ?: 0, lexicon?.length ?: 0,
                collocations?.path, collocations?.offset ?: 0, collocations?.length ?: 0,
            )
        }.getOrNull()
        activeCore = core
        parts = wanted
        tellLearned()
    }

    /**
     * Signals any in-flight Stage-1 [refine] pass on the engine thread to abort cooperatively so
     * newly arriving keys run immediately (T15-Q01). Safe to call from the main thread.
     */
    fun cancelRefine() {
        activeCore?.cancel()
    }

    /**
     * Sets what the person's history adds to each reading's cost ([MixedLearning]); the engine is
     * told the differences in a single batched call, now and again after every reopening (T15-L01).
     */
    fun learned(adjustments: Map<Pair<String, String>, Int>) {
        learnedEntries(adjustments.mapValues { (k, adj) -> Core.LearnEntry(k.first, k.second, adj) })
    }

    /** Sets full learned entries (including recall metadata and flags) and syncs via [Core.learnBatch]. */
    fun learnedEntries(entries: Map<Pair<String, String>, Core.LearnEntry>) {
        learned = entries
        tellLearned()
    }

    /** Sends all differences since the open coordinator was last told in one `kLearnBatch` JNI call (T15-L01). */
    private fun tellLearned() {
        val c = core ?: return
        if (learned == told) return
        val answer: Snapshot? = if (learned.isEmpty()) {
            c.learnBatch(++generation, clearFirst = true, emptyList())
        } else if (told.isEmpty()) {
            c.learnBatch(++generation, clearFirst = true, learned.values.toList())
        } else {
            val diff = ArrayList<Core.LearnEntry>()
            for (key in told.keys - learned.keys) diff += Core.LearnEntry(key.first, key.second, 0)
            for ((key, entry) in learned) if (told[key] != entry) diff += entry
            if (diff.size > learned.size) {
                c.learnBatch(++generation, clearFirst = true, learned.values.toList())
            } else {
                c.learnBatch(++generation, clearFirst = false, diff)
            }
        }
        told = learned
        // When composition is empty, kLearnBatch returns an empty snapshot with zero engine calls.
        record(answer)
        held = answer?.input.orEmpty()
        spanShown = false
    }

    /**
     * Closes the coordinator. Notes: call it before closing Mozc or the English engine, whose
     * handles it holds.
     */
    fun detach() {
        activeCore = null
        core?.close()
        core = null
        parts = null
        options = null
        held = ""
        context = PrecedingText.EMPTY
        told = emptyMap()
        last = null
        stages = arrayOfNulls(2)
        spanShown = false
    }

    /**
     * Tells the engine the text before the composition, updating dynamic language bias and static
     * collocation lookups without dropping locks or undo state (PLAN §9.7, T10-C01..C04).
     * Returns: the updated snapshot (or the current one if unchanged), or null before [attach].
     * Notes: engine thread only. Identical surfaces with different selected readings are distinct.
     */
    fun context(before: PrecedingText): Snapshot? {
        val c = core ?: return null
        val permitted = if (options?.incognito == true) PrecedingText.EMPTY else before
        if (permitted == context) return last
        val result = c.context(++generation, permitted) ?: return null
        context = permitted
        record(result)
        held = last?.input.orEmpty()
        return last
    }

    /**
     * Resets the coordinator's per-field state (composition, undo buffer, context, cached snapshot)
     * when leaving a field or entering a non-personalizing context (T12-C01, T12-C03).
     * Notes: engine thread only; keeps the open session and loaded lexicon intact.
     */
    fun resetField(wanted: Core.Options? = null) {
        val c = core
        held = ""
        context = PrecedingText.EMPTY
        last = null
        stages = arrayOfNulls(2)
        spanShown = false
        if (c != null) {
            if (wanted != null && options != wanted) {
                c.options(++generation, wanted)
                options = wanted
            }
            c.context(++generation, "")
            c.clear(++generation)
        }
    }

    /**
     * Lists the readings of the span [begin, end) of [raw] (PLAN §5.6).
     * Returns: a snapshot whose candidates stand for that span ([Snapshot.focused]); null without
     * a coordinator or when the span cuts a piece the person locked.
     */
    fun alternatives(raw: String, touches: List<Pair<Int, Int>?>, wanted: Core.Options, begin: Int, end: Int): Snapshot? {
        type(raw, touches, wanted) ?: return null
        val span = core?.alternatives(++generation, begin, end) ?: return null
        if (span.focused) spanShown = true else record(span)
        return span.takeIf { it.focused }
    }

    /**
     * Locks the span of [span] (from [alternatives]) to its candidate [index], or to the letters
     * as typed for [Core.AS_TYPED], and converts the rest around it.
     * Returns: the snapshot of the whole composition; unchanged when the engine has answered
     * another request since [span].
     */
    fun lock(span: Snapshot, index: Int): Snapshot? = answer(core?.lock(++generation, span.generation, index))

    /**
     * Locks the span [[begin], [end]) of [raw] to an explicit surface [text], optional hiragana
     * [reading] and typed language [typed], and converts the rest around it.
     */
    fun lockText(
        raw: String,
        touches: List<Pair<Int, Int>?>,
        wanted: Core.Options,
        begin: Int,
        end: Int,
        text: String,
        reading: String,
        typed: Lang,
    ): Snapshot? {
        type(raw, touches, wanted) ?: return null
        return answer(core?.lockText(++generation, begin, end, text, reading, typed))
    }

    /** Drops every locked piece of [raw]: it converts afresh. Returns: its snapshot. */
    fun restore(raw: String, touches: List<Pair<Int, Int>?>, wanted: Core.Options): Snapshot? {
        type(raw, touches, wanted) ?: return null
        return answer(core?.restore(++generation))
    }

    /**
     * Commits the candidate [index]'s pieces of [raw] up to byte [end], a piece boundary inside it.
     * Returns: a snapshot whose [Snapshot.commit] is their text and whose input is the rest,
     * still composed with its locks; one with an empty commit when the boundary does not hold.
     */
    fun commitPrefix(raw: String, touches: List<Pair<Int, Int>?>, wanted: Core.Options, end: Int, index: Int = 0): Snapshot? {
        val shown = type(raw, touches, wanted) ?: return null
        return answer(core?.commitPrefix(++generation, shown.generation, index, end, shown.stage))
    }

    /**
     * Takes back the last commit. Returns: the snapshot of the composition it brought back, with
     * its locked pieces; one with an empty input when there is nothing to take back.
     */
    fun undo(): Snapshot? = answer(core?.undo(++generation))

    /** Records an answer about the whole composition as the engine's state and returns it in full. */
    private fun answer(snapshot: Snapshot?): Snapshot? {
        // The person asked for this one (a piece chosen, the input restored, a commit taken
        // back): it is shown complete, not in two stages.
        val refined = if (snapshot?.more == true) core?.refine(snapshot.generation) ?: snapshot else snapshot
        val full = if (snapshot != null && refined != null && snapshot.commit.isNotEmpty() && refined.commit.isEmpty()) {
            refined.copy(commit = snapshot.commit)
        } else {
            refined
        }
        record(full)
        held = full?.input.orEmpty()
        spanShown = false
        return full
    }

    /** Stores [snapshot] as [last] and retains its Stage 0/1 copy for its generation. */
    private fun record(snapshot: Snapshot?) {
        if (snapshot == null) {
            last = null
            stages = arrayOfNulls(2)
            return
        }
        if (last?.generation != snapshot.generation) stages = arrayOfNulls(2)
        last = snapshot
        if (snapshot.stage in 0..1 && !snapshot.focused) stages[snapshot.stage] = snapshot
    }

    /**
     * Brings the engine's composition to [raw] and returns its snapshot.
     * Inputs: [raw] the keyboard's composition (letters, spaces and apostrophes); [touches] one
     * touch position per character where known, in the English engine's layout space; [wanted]
     * the options in force. When supplied, [before] replaces the context after applying privacy.
     * Returns: the snapshot of [raw], or null without a coordinator.
     * Notes: one request in the common cases (a key more, a key less, nothing left); the whole
     * composition only when the two have diverged, for example after a mode switch.
     */
    fun type(raw: String, touches: List<Pair<Int, Int>?>, wanted: Core.Options, before: PrecedingText? = null): Snapshot? {
        val c = core ?: return null
        if (options != wanted || spanShown) {
            // Sending the options changes nothing else and answers with the whole composition.
            record(c.options(++generation, wanted))
            options = wanted
            if (wanted.incognito) context = PrecedingText.EMPTY
            spanShown = false
        }
        if (before != null) context(before)
        val current = last
        val snapshot = when {
            raw == held && current != null && current.input == raw -> current
            raw.isEmpty() -> c.clear(++generation)
            raw.length == held.length + 1 && raw.startsWith(held) -> {
                val touch = touches.getOrNull(raw.length - 1)
                c.key(++generation, raw.last(), touch?.first ?: Core.NO_COORDINATE, touch?.second ?: Core.NO_COORDINATE)
            }
            held.length == raw.length + 1 && held.startsWith(raw) -> c.backspace(++generation)
            else -> c.set(++generation, raw)
        }
        record(snapshot)
        held = snapshot?.input.orEmpty()
        return snapshot
    }

    /**
     * Brings the later stage of the engine's last answer (PLAN §5.5).
     * Returns: the full list for the same composition; null when the last answer was already
     * complete, was about one span, or there is no coordinator.
     */
    fun refine(): Snapshot? {
        val shown = last?.takeIf { it.more && !spanShown } ?: return null
        val full = core?.refine(shown.generation) ?: return null
        // Cooperatively cancelled mid-flight (T15-Q01): keep Stage-0 state intact.
        if (full.stage == 1 && full.more && full.candidates.isEmpty()) return null
        return full.also(::record)
    }

    /**
     * Result of committing or flushing a Mixed candidate: committed text, candidate, post-select
     * snapshot, and [rejected] when an explicit selection could not be safely matched (the engine's
     * composition stays intact instead of being cleared, T09-P04).
     */
    data class Commit(val text: String, val candidate: SnapshotCandidate?, val next: Snapshot?, val rejected: Boolean = false)

    /**
     * Decides what choosing a candidate commits, and selects or clears the engine's composition.
     * Inputs: [raw], [touches] and [wanted] as for [type]; [index] the candidate's index in the
     * snapshot of [raw] (or null for the best candidate); [expected] the text the person tapped
     * (or null for default commit); [stage] and [shownGeneration] the snapshot identity the tap
     * came from (contract v11).
     * Notes: on an explicit selection (`expected != null`), tries the requested `(shownGeneration,
     * stage, index)` first, then safely relocates `expected` inside the current snapshot of [raw].
     * If neither matches, does NOT clear the engine and returns `rejected = true` so the caller
     * preserves the unconsumed composition (T09-P04, T09-C01).
     */
    fun commit(
        raw: String,
        touches: List<Pair<Int, Int>?>,
        wanted: Core.Options,
        index: Int?,
        expected: String?,
        stage: Int? = null,
        shownGeneration: Long? = null,
    ): Commit {
        val snapshot = type(raw, touches, wanted)
        val c = core
        if (c == null || snapshot == null) {
            return if (expected != null) Commit("", null, snapshot, rejected = true) else Commit(raw.trim(), null, null)
        }
        if (expected != null) {
            val preferred = stage?.takeIf { it in 0..1 && (shownGeneration == null || shownGeneration == snapshot.generation) }
                ?.let { stages[it]?.takeIf { s -> s.generation == snapshot.generation && s.input == raw } }
            val exactFromStage = preferred?.let { s ->
                val i = index ?: 0
                s.candidates.getOrNull(i)?.takeIf { it.text == expected }?.let { Triple(s.stage, i, it) }
            }
            val exactFromCurrent = if (exactFromStage != null) null else {
                val i = index ?: -1
                snapshot.candidates.getOrNull(i)?.takeIf { it.text == expected && snapshot.input == raw }
                    ?.let { Triple(snapshot.stage, i, it) }
            }
            val relocated = exactFromStage ?: exactFromCurrent ?: if (snapshot.input == raw) {
                snapshot.candidates.indexOfFirst { it.text == expected }.takeIf { it >= 0 }
                    ?.let { Triple(snapshot.stage, it, snapshot.candidates[it]) }
            } else {
                null
            }
            if (relocated == null) {
                return Commit("", null, snapshot, rejected = true)
            }
            val (pickStage, pickIndex, matched) = relocated
            val next = c.select(++generation, snapshot.generation, pickIndex, pickStage)
            if (next == null || next.commit.isEmpty()) {
                if (next != null) {
                    record(next)
                    held = next.input
                }
                return Commit("", null, next ?: snapshot, rejected = true)
            }
            record(next)
            held = next.input
            return Commit(next.commit, matched, next, rejected = false)
        }
        val chosen = index ?: snapshot.candidates.indexOfFirst { it.sentence }.takeIf { it >= 0 } ?: 0
        val candidate = snapshot.candidates.getOrNull(chosen)
        val next = if (candidate != null) {
            c.select(++generation, snapshot.generation, chosen, snapshot.stage)
        } else {
            c.clear(++generation)
        }
        record(next)
        held = next?.input.orEmpty()
        return Commit(next?.commit?.takeIf { it.isNotEmpty() } ?: candidate?.text ?: raw.trim(), candidate, next, rejected = false)
    }
}
