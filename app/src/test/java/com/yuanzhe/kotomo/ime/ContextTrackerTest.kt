package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.PrecedingText
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T09-C01 & T10-C04: in-memory [ContextTracker] surrogate-safe windowing, commit/undo rollback,
 * sentence-end reset, and ephemeral per-field co-occurrence isolation.
 */
class ContextTrackerTest {
    /** T10-C05 checks shared Han, change of language, acronym, punctuation, undo and isolation. */
    @Test
    fun confirmedReadingsAreLocalAndReversible() {
        val tracker = ContextTracker()
        tracker.onCommit("日本", language = Lang.JAPANESE)
        val original = tracker.preceding
        tracker.onCommit(" ", recordPair = false)
        assertEquals(original.japanese, tracker.preceding.japanese)
        tracker.onCommit("API", language = Lang.ENGLISH)
        assertTrue(tracker.preceding.japanese > tracker.preceding.english)
        tracker.onCommit("，", recordPair = false)
        assertTrue(tracker.preceding.japanese in 1 until original.japanese)
        tracker.onCommit("we ", language = Lang.ENGLISH)
        tracker.onCommit("use ", language = Lang.ENGLISH)
        assertTrue(tracker.preceding.english > tracker.preceding.japanese)
        val before = tracker.preceding
        tracker.onCommit("。")
        assertEquals(PrecedingText(tracker.current()), tracker.preceding)
        tracker.onUndo()
        assertEquals(before, tracker.preceding)
        tracker.reset()
        assertEquals(PrecedingText.EMPTY, tracker.preceding)
        tracker.onCommit("日本", explicit = false, language = Lang.CHINESE)
        assertTrue(tracker.preceding.chinese in 1 until original.japanese)
        assertEquals(0, tracker.preceding.japanese)
        tracker.onBackspaceCommitted()
        assertEquals(PrecedingText("日"), tracker.preceding)
    }

    /** T10-C03 ensures equal sliders give equal priors and both ends are reachable. */
    @Test
    fun manualWeightsShareOneScale() {
        val defaults = Core.Options()
        val steps = (0..100 step 10).map { Core.Options.preference(it) }
        assertTrue(steps.zipWithNext().all { (a, b) -> a < b })
        assertTrue(steps.first() < 0 && steps.last() > 0)
        assertEquals(Core.Options.preference(70), defaults.chineseWeight)
        assertEquals(Core.Options.preference(60), defaults.japaneseWeight)
        assertEquals(defaults.japaneseWeight, defaults.englishWeight)
    }

    /** T09-C01 covers a shrinking preview, a prefix and its remainder, and a real external jump. */
    @Test
    fun matchesConfirmedBoundaryAcrossConversionsAndUndo() {
        val tracker = ContextTracker()
        tracker.seed("准备", 50)
        assertTrue(tracker.align(55, 55, 50, 55))
        tracker.onCommit("种")
        assertTrue(tracker.align(51, 51, -1, -1))
        assertTrue(tracker.align(54, 54, 51, 54))
        assertEquals("准备种", tracker.current())
        tracker.onCommit("树")
        assertTrue(tracker.align(57, 57, 52, 57))
        tracker.onUndo()
        assertTrue(tracker.align(59, 59, 51, 59))
        assertFalse(tracker.align(50, 50, -1, -1))
        assertEquals("", tracker.current())
        tracker.onCommit("一")
        tracker.onCommit("次")
        assertTrue(tracker.align(52, 52, -1, -1))
        assertFalse(tracker.align(51, 52, -1, -1))
        assertEquals("", tracker.current())
        tracker.seed("读书😀", 4)
        tracker.expectBackspace()
        assertTrue(tracker.align(2, 2, -1, -1))
        assertEquals("读书", tracker.current())
        tracker.expectBackspace()
        assertTrue(tracker.align(2, 2, -1, -1))
        assertEquals("读书", tracker.current())
        assertFalse(tracker.align(1, 1, -1, -1))
        assertEquals("", tracker.current())
    }

    @Test
    fun trimsToMaxWindowWithoutSplittingSurrogatePairs() { // T09-C01
        // 1 emoji (2 UTF-16 units) + 31 ASCII chars = 33 UTF-16 units; index 1 is the low surrogate.
        val input = "\uD83D\uDE00" + "a".repeat(31)
        val trimmed = ContextTracker.trimSurrogateSafe(input, 32)
        assertEquals(31, trimmed.length)
        assertFalse("must not start with a lone low surrogate", Character.isLowSurrogate(trimmed[0]))
        assertEquals("a".repeat(31), trimmed)

        // Exact 32 UTF-16 units keeps the whole emoji intact.
        val exact = "\uD83D\uDE00" + "b".repeat(30)
        assertEquals(exact, ContextTracker.trimSurrogateSafe(exact, 32))
    }

    @Test
    fun commitAndUndoRollBackWindowAndPairs() { // T09-C01
        val tracker = ContextTracker()
        tracker.seed("我喜欢")
        assertEquals("我喜欢", tracker.current())
        tracker.onCommit("读")
        tracker.onCommit("书")
        assertEquals("我喜欢读书", tracker.current())
        tracker.onUndo()
        assertEquals("我喜欢读", tracker.current())
        assertEquals(0, tracker.inFieldCount("书"))
        // Re-commit works normally.
        tracker.onCommit("树")
        assertEquals("我喜欢读树", tracker.current())
        tracker.onBackspaceCommitted(1)
        assertEquals("我喜欢读", tracker.current())
    }

    @Test
    fun inFieldPairsDistinguishPreviousWordsAndResetAcrossFields() { // T10-C04
        val tracker = ContextTracker()
        // Same field: repeat two different pairings ("读" -> "书" and "种" -> "树").
        repeat(2) {
            tracker.onCommit("。")
            tracker.onCommit("读")
            tracker.onCommit("书")
        }
        repeat(2) {
            tracker.onCommit("。")
            tracker.onCommit("种")
            tracker.onCommit("树")
        }
        tracker.onCommit("。")
        tracker.onCommit("读")
        assertTrue(tracker.inFieldCount("书") >= 2)
        assertEquals(0, tracker.inFieldCount("树"))
        assertEquals(listOf("书"), tracker.topNextWords())

        tracker.onCommit("。")
        tracker.onCommit("种")
        assertTrue(tracker.inFieldCount("树") >= 2)
        assertEquals(0, tracker.inFieldCount("书"))

        // Sentence end disables lookup and next-word suggestions.
        tracker.onCommit("。")
        assertEquals(0, tracker.inFieldCount("树"))
        assertTrue(tracker.topNextWords().isEmpty())

        // Implicit (default) commit or recordPair=false does not increment pair counts.
        tracker.onCommit("读")
        tracker.onCommit("报", explicit = false)
        tracker.onCommit("读")
        assertEquals(0, tracker.inFieldCount("报"))

        // Reset (field switch / privacy gate) wipes everything.
        tracker.reset()
        assertEquals("", tracker.current())
        tracker.seed("读")
        assertEquals(0, tracker.inFieldCount("书"))
    }

    @Test
    fun suggestNextWordsRespectsThresholdInFieldPriorityAndSentenceEnd() { // T10-N01
        val coll = buildKcol(
            "读" to listOf(
                Triple("书", 231, Collocations.LANG_ZH),
                Triple("物", 190, Collocations.LANG_ZH), // below default 200 threshold
                Triple("本", 220, Collocations.LANG_JA), // wrong language for ZH filter
            ),
            "図書" to listOf(
                Triple("館", 238, Collocations.LANG_JA),
            ),
        )
        val tracker = ContextTracker()
        repeat(2) {
            tracker.onCommit("。")
            tracker.onCommit("读")
            tracker.onCommit("报告")
        }
        tracker.onCommit("。")
        tracker.onCommit("读")
        // In-field repeated pair ranks ahead of static collocation; weak (190) and JA-only filtered out.
        assertEquals(
            listOf("报告", "书"),
            Collocations.suggestNextWords(coll, tracker.topNextWords(), "读", Collocations.LANG_ZH),
        )
        // Mixed mode (langFilter = -1) includes high-confidence JA too.
        assertEquals(
            listOf("报告", "书", "本"),
            Collocations.suggestNextWords(coll, tracker.topNextWords(), "读", -1),
        )
        // Existing idiom completion is not duplicated; self-repeat and punctuation skipped.
        assertEquals(
            listOf("书"),
            Collocations.suggestNextWords(coll, listOf("报告", "读", "，"), "读", Collocations.LANG_ZH, existing = listOf("报告")),
        )
        // Multi-char prefix "阅读" does not leak single-char tail "读".
        assertEquals(
            emptyList<String>(),
            Collocations.suggestNextWords(coll, emptyList(), "阅读", Collocations.LANG_ZH),
        )
        // Japanese exact multi-char prefix works.
        assertEquals(
            listOf("館"),
            Collocations.suggestNextWords(coll, emptyList(), "図書", Collocations.LANG_JA),
        )
        // Sentence end and reset yield nothing.
        assertEquals(emptyList<String>(), Collocations.suggestNextWords(coll, listOf("报告"), "读。", -1))
        tracker.reset()
        assertEquals(emptyList<String>(), tracker.topNextWords())
    }

    @Test
    fun rerankMixedAppliesInFieldPairsRespectsPinPrefixAndReset() { // T10-Q08, T09-P01, T09-P04, T12-C02
        val tracker = ContextTracker()
        repeat(2) {
            tracker.onCommit("。")
            tracker.onCommit("种")
            tracker.onCommit("树")
        }
        tracker.onCommit("。")
        tracker.onCommit("种")

        val snap = Snapshot(
            generation = 1L,
            stage = 0,
            input = "shu",
            cursor = 3,
            commit = "",
            candidates = listOf(
                SnapshotCandidate(
                    text = "书", target = Lang.CHINESE, cost = 1000,
                    flags = SnapshotCandidate.FLAG_SENTENCE,
                    pieces = listOf(Piece(0, 3, "书", "shu", Lang.CHINESE, Origin.RIME, false, false)),
                ),
                SnapshotCandidate(
                    text = "树", target = Lang.CHINESE, cost = 1200,
                    flags = SnapshotCandidate.FLAG_SENTENCE,
                    pieces = listOf(Piece(0, 3, "树", "shu", Lang.CHINESE, Origin.RIME, false, false)),
                ),
                SnapshotCandidate(
                    text = "树", target = Lang.CHINESE, cost = 2000,
                    flags = 0, // partial prefix (not FLAG_SENTENCE)
                    pieces = listOf(Piece(0, 1, "树", "s", Lang.CHINESE, Origin.RIME, false, false)),
                ),
            ),
        )
        val entries = listOf("书" to 0, "树" to 1, "树" to 2, "shu" to -1)
        val reranked = Collocations.rerankMixed(
            items = entries,
            snapshot = snap,
            context = tracker.current(),
            inFieldCount = { tracker.inFieldCount(it) },
            lookupKeys = tracker.currentLookupKeys(),
        )
        // Whole-sentence "树" (index 1) promoted ahead of "书" (index 0); prefix (index 2) and raw (-1) stay put.
        assertEquals(listOf("树" to 1, "书" to 0, "树" to 2, "shu" to -1), reranked)

        // Pinned slot-0 candidate stays #1 even when another candidate has in-field co-occurrence.
        val pinnedSnap = snap.copy(
            candidates = listOf(
                snap.candidates[0].copy(
                    flags = SnapshotCandidate.FLAG_SENTENCE or SnapshotCandidate.FLAG_LEARNED,
                    cost = -12000,
                ),
                snap.candidates[1],
            ),
        )
        val pinnedRes = Collocations.rerankMixed(
            items = listOf("书" to 0, "树" to 1),
            snapshot = pinnedSnap,
            context = tracker.current(),
            inFieldCount = { tracker.inFieldCount(it) },
            lookupKeys = tracker.currentLookupKeys(),
        )
        assertEquals(listOf("书" to 0, "树" to 1), pinnedRes)

        // After reset (field switch / incognito / no-learning), ephemeral pairs vanish.
        tracker.reset()
        tracker.seed("种")
        val afterReset = Collocations.rerankMixed(
            items = entries,
            snapshot = snap,
            context = tracker.current(),
            inFieldCount = { tracker.inFieldCount(it) },
            lookupKeys = tracker.currentLookupKeys(),
        )
        assertEquals(entries, afterReset)
    }

    /** T10-C04 and T10-N01 use a full trailing word and avoid unrelated one-character endings. */
    @Test
    fun sentenceSuffixesAndManualDemotion() {
        val coll = buildKcol("学校" to listOf(Triple("食堂", 230, Collocations.LANG_ZH)))
        assertEquals(listOf("食堂"), Collocations.suggestNextWords(coll, emptyList(), "我来到学校", Collocations.LANG_ZH))
        assertTrue(Collocations.suggestNextWords(coll, emptyList(), "我来到母校", Collocations.LANG_ZH).isEmpty())
        val tracker = ContextTracker()
        repeat(2) {
            tracker.onCommit("来到学校")
            tracker.onCommit("食堂")
            tracker.onCommit("。")
        }
        tracker.onCommit("母校")
        assertTrue(tracker.topNextWords().isEmpty())
        tracker.onCommit("学校")
        assertEquals(listOf("食堂"), tracker.topNextWords())
        val words = listOf("适当", "食堂")
        val snapshot = Snapshot(1, 0, "shitang", 7, "", words.map {
            SnapshotCandidate(it, Lang.CHINESE, 0, SnapshotCandidate.FLAG_SENTENCE, emptyList())
        })
        val shown = words.mapIndexed { i, word -> word to i }
        assertEquals(shown, Collocations.rerankMixed(shown, snapshot, tracker.current(), { tracker.inFieldCount(it) },
            manualRank = { if (it == "食堂") LearnedRank.DEMOTED else null }))
    }

    /** Builds a tiny sorted KCOL index in memory for context tests. */
    private fun buildKcol(vararg groups: Pair<String, List<Triple<String, Int, Int>>>): Collocations {
        val sorted = groups.map { it.first.toByteArray(Charsets.UTF_8) to it.second }
            .sortedWith { a, b -> compareUnsigned(a.first, b.first) }
        val strings = java.io.ByteArrayOutputStream()
        val prefixes = ArrayList<IntArray>()
        val entries = ArrayList<IntArray>()
        for ((pBytes, list) in sorted) {
            val pOff = strings.size()
            strings.write(pBytes)
            val first = entries.size
            for ((text, weight, lang) in list.sortedByDescending { it.second }) {
                val tBytes = text.toByteArray(Charsets.UTF_8)
                val tOff = strings.size()
                strings.write(tBytes)
                entries += intArrayOf(tOff, tBytes.size, weight, lang)
            }
            prefixes += intArrayOf(pOff, pBytes.size, list.size, first)
        }
        val sBytes = strings.toByteArray()
        val total = 20 + prefixes.size * 12 + entries.size * 8 + sBytes.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('K'.code.toByte()).put('C'.code.toByte()).put('O'.code.toByte()).put('L'.code.toByte())
        buf.putShort(1).putShort(0)
        buf.putInt(prefixes.size).putInt(entries.size).putInt(sBytes.size)
        for (p in prefixes) {
            buf.putInt(p[0]).putShort(p[1].toShort()).putShort(p[2].toShort()).putInt(p[3])
        }
        for (e in entries) {
            buf.putInt(e[0]).putShort(e[1].toShort()).put(e[2].toByte()).put(e[3].toByte())
        }
        buf.put(sBytes).flip()
        return checkNotNull(Collocations.fromBuffer(buf))
    }

    private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}
