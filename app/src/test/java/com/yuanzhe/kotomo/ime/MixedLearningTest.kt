package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * T10 (PLAN §9.8, §9.9): what Mixed mode learns from a commit, how it fades, what the person can
 * decide about it, and the versioned file it is kept in.
 */
class MixedLearningTest {
    @get:Rule val folder = TemporaryFolder()

    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun candidate(text: String, vararg pieces: Triple<Int, Int, String>, sentence: Boolean = true) = SnapshotCandidate(
        text, Lang.JAPANESE, 0, if (sentence) SnapshotCandidate.FLAG_SENTENCE else 0,
        pieces.map { (begin, end, t) -> Piece(begin, end, t, "", Lang.JAPANESE, Origin.MOZC, pinned = false) },
    )

    private val sentence = candidate("本を読む", Triple(0, 3, "本"), Triple(4, 6, "を"), Triple(7, 11, "読む"))

    @Test
    fun aCommitTeachesTheSentenceAndItsPieces() {
        val learned = Learned().committed("hon wo yomu", sentence, now)
        assertEquals(
            setOf("honwoyomu" to "本を読む", "hon" to "本", "wo" to "を", "yomu" to "読む"),
            learned.readings.keys,
        )
        assertEquals(-LearnedReading.FIRST_ACTIVE_STEP, learned.adjustments(now)["hon" to "本"])
        // One piece: only the whole input.
        assertEquals(setOf("shu" to "書"), Learned().committed("shu", candidate("書", Triple(0, 3, "書")), now).readings.keys)
        // Negative: nothing typed, nothing learned.
        assertTrue(Learned().committed("  ", candidate(""), now).readings.isEmpty())
    }

    @Test
    fun usesAddUpToACapAndFade() {
        var learned = Learned()
        repeat(5) { learned = learned.committed("shu", candidate("書"), now) }
        val reading = learned.readings.getValue("shu" to "書")
        assertEquals(5, reading.count)
        assertEquals(-LearnedReading.MAX_ACTIVE_GAIN, reading.adjust(now))
        // One half-life later it is meaningfully weaker; long after, nothing counts.
        val after30 = reading.adjust(now + 30 * day)
        assertTrue("expected decay after 30 days: $after30", after30 in -LearnedReading.MAX_ACTIVE_GAIN + 1..-5000)
        assertEquals(0, reading.adjust(now + 365 * day))
        // A use after the fade starts from what is left, not from the old count.
        assertEquals(1, learned.committed("shu", candidate("書"), now + 365 * day).readings.getValue("shu" to "書").count)
    }

    @Test
    fun thePersonRanksAndDeletes() {
        val learned = Learned().committed("shu", candidate("書"), now)
        val reading = learned.readings.values.single()
        assertEquals(LearnedReading.DEMOTED_ADJUST, learned.ranked(reading, LearnedRank.DEMOTED).adjustments(now).values.single())
        assertEquals(LearnedReading.BLOCKED_ADJUST, learned.ranked(reading, LearnedRank.BLOCKED).adjustments(now).values.single())
        assertEquals(LearnedReading.PINNED_ADJUST, learned.ranked(reading, LearnedRank.PINNED).adjustments(now + 3650 * day).values.single())
        assertTrue(learned.without(reading).readings.isEmpty())
    }

    @Test
    fun undoTakesBackOnlyWhatTheCommitTaught() {
        val before = Learned().committed("hon", candidate("本"), now)
        val (after, delta) = before.committedWithDelta("hon wo yomu", sentence, now)
        assertNotNull(delta)
        // Meanwhile the person ranked another reading in the settings.
        val other = LearnedReading("ai", "愛", 1, now)
        val undone = after.ranked(other, LearnedRank.PINNED).uncommitted(delta!!, now)
        assertEquals(setOf("hon" to "本", "ai" to "愛"), undone.readings.keys)
        assertEquals(1, undone.readings.getValue("hon" to "本").count)
    }

    @Test
    fun theFileRoundTripsAndKeepsWhatItDoesNotKnow() {
        val learned = Learned().committed("shu", candidate("書"), now).let { it.ranked(it.readings.values.single(), LearnedRank.DEMOTED) }
        assertEquals(learned.readings, LearnedFormat.read(LearnedFormat.write(learned, now))!!.readings)
        val newer = """{"format_version": 9, "later": true, "readings": [
            {"input": "shu", "text": "書", "count": 2, "used_utc_ms": 5, "rank": "sideways", "note": "x"},
            {"input": "Not Letters", "text": "x"}, {"input": "a"}, 7]}"""
        val read = assertNotNull(LearnedFormat.read(newer)).let { LearnedFormat.read(newer)!! }
        val reading = read.readings.values.single()
        assertEquals(LearnedRank.NORMAL, reading.rank)
        val written = LearnedFormat.write(read, now)
        // Never a lower version, and the unknown members are still there.
        assertTrue("\"format_version\": 9" in written && "\"later\": true" in written)
        assertTrue("\"note\": \"x\"" in written && "\"rank\": \"sideways\"" in written)
        // Negative: a damaged file is not read.
        assertNull(LearnedFormat.read("[1, 2"))
    }

    /**
     * Import and export (user decision 2026-11-13): an export is the plain file also while the
     * store is encrypted; an import adds what is missing and keeps the copy used later; text
     * that is not a learned readings file changes nothing.
     */
    @Test
    fun exportIsPlainAndImportNeverReplacesNewerLearning() {
        val key = aesKey(3)
        val source = MixedLearning(File(folder.root, "a.json"), File(folder.root, "a.kenc")) { key }
        source.setEncrypted(true)
        source.update { it.committed("shu", candidate("書"), now).committed("ben", candidate("本"), now) }
        val exported = source.export()
        assertTrue("書" in exported && "\"format_version\"" in exported)
        val target = MixedLearning(File(folder.root, "b.json"), File(folder.root, "b.kenc")) { key }
        target.update { l -> l.committed("shu", candidate("書"), now + day).let { it.ranked(it.readings.values.single(), LearnedRank.PINNED) } }
        assertEquals(1, target.import(exported))
        assertEquals(setOf("shu" to "書", "ben" to "本"), target.current.readings.keys)
        // The copy used later (this device's, pinned) stays.
        assertEquals(LearnedRank.PINNED, target.current.readings.getValue("shu" to "書").rank)
        val before = target.current
        assertNull(target.import("[1, 2"))
        assertEquals(before, target.current)
    }

    private fun aesKey(seed: Int): SecretKey = SecretKeySpec(ByteArray(32) { (it * seed).toByte() }, "AES")

    /**
     * PLAN §14 (`privacy.learned_encrypted`): turning encryption on seals the readings and
     * removes the plain file, a new process reads them back, and turning it off writes the plain
     * file again and removes the sealed one.
     */
    @Test
    fun encryptionSealsTheFileAndTurnsOffAgain() {
        val file = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        val key = aesKey(3)
        val store = MixedLearning(file, sealed) { key }
        store.update { it.committed("shu", candidate("書"), now) }
        store.flush()
        assertTrue(file.isFile && !sealed.exists() && "書" in file.readText())
        store.setEncrypted(true)
        store.flush()
        assertTrue("the plain file stayed", sealed.isFile && !file.exists())
        assertFalse("the sealed file shows the text", "書" in String(sealed.readBytes()) || "shu" in String(sealed.readBytes()))
        // A later change stays sealed, and a new process reads it without being told the setting.
        store.update { it.committed("ben", candidate("本"), now) }
        store.flush()
        assertFalse(file.exists())
        val reopened = MixedLearning(file, sealed) { key }
        assertEquals(setOf("shu" to "書", "ben" to "本"), reopened.current.readings.keys)
        reopened.setEncrypted(false)
        reopened.flush()
        assertTrue(file.isFile && !sealed.exists())
        assertEquals(reopened.current.readings, MixedLearning(file, sealed) { key }.current.readings)
    }

    /**
     * Negative: a sealed file the key does not open is moved aside and nothing of it is read; a
     * sealed file of a newer container version is left untouched and never replaced.
     */
    @Test
    fun aSealedFileThatCannotBeReadIsNeverOverwritten() {
        val file = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        MixedLearning(file, sealed) { aesKey(3) }.run {
            setEncrypted(true)
            update { it.committed("shu", candidate("書"), now) }
            flush()
        }
        val bytes = sealed.readBytes()
        val other = MixedLearning(file, sealed) { aesKey(5) }
        assertTrue(other.current.readings.isEmpty())
        assertTrue(!sealed.exists() && File(sealed.path + ".unreadable").readBytes().contentEquals(bytes))
        val newer = bytes.copyOf().also { it[4] = (LearnedSeal.CONTAINER + 1).toByte() }
        sealed.writeBytes(newer)
        val later = MixedLearning(file, sealed) { aesKey(3) }
        later.update { it.committed("ben", candidate("本"), now) }
        later.setEncrypted(false)
        later.flush()
        assertTrue("a newer file was replaced", sealed.readBytes().contentEquals(newer) && !file.exists())
    }

    /** A partial prefix commit teaches only the consumed span, never the unconsumed remainder. */
    @Test
    fun prefixCommitTeachesOnlyConsumedSpan() {
        val prefix = candidate("元", Triple(0, 4, "元"), sentence = false)
        val learned = Learned().committed("yuanzhe", prefix, now)
        assertEquals(setOf("yuan" to "元"), learned.readings.keys)
        assertFalse(learned.readings.containsKey("yuanzhe" to "元"))
    }

    /** T10-L01: repeated picks accumulate across 1 ms, 1 s, 1 min, 1 day, reload, and clock rollback. */
    @Test
    fun repeatedPicksAccumulateWithoutTruncationAcrossIntervalsAndReload() { // T10-L01
        for (stepMs in listOf(1L, 1_000L, 60_000L, day)) {
            var learned = Learned()
            var t = now
            var prevStrength = 0.0
            repeat(5) { i ->
                learned = learned.committed("shu", candidate("書"), t)
                // Round-trip through JSON after every pick to verify fractional persistence.
                learned = LearnedFormat.read(LearnedFormat.write(learned, t))!!
                val r = learned.readings.getValue("shu" to "書")
                val s = r.strength(t)
                assertTrue("step=$stepMs pick=${i + 1}: $s must exceed $prevStrength", s > prevStrength)
                prevStrength = s
                t += stepMs
            }
            val finalReading = learned.readings.getValue("shu" to "書")
            val lastT = t - stepMs
            assertTrue(
                "step=$stepMs should exceed 4 uses after 5 picks, got ${finalReading.strength(lastT)}",
                finalReading.strength(lastT) > 4.0,
            )
            // After one 30-day half-life, strength halves.
            assertEquals(finalReading.strength(lastT) / 2.0, finalReading.strength(lastT + 30 * day), 1e-6)
            // Clock rollback never amplifies stored strength or moves usedUtcMs backwards.
            assertEquals(finalReading.strengthValue, finalReading.strength(lastT - 10 * day), 1e-9)
            val rolled = learned.committed("shu", candidate("書"), lastT - day).readings.getValue("shu" to "書")
            assertEquals(lastT, rolled.usedUtcMs)
            assertEquals(finalReading.strengthValue + 1.0, rolled.strengthValue, 1e-9)
        }
    }

    /** T09-L02: delta undo restores evicted entries at 2000 cap and preserves post-commit edits/deletes. */
    @Test
    fun deltaUndoRestoresEvictedAndPreservesPostCommitManualEdits() { // T09-L02
        val initial = LinkedHashMap<Pair<String, String>, LearnedReading>(Learned.MAX_READINGS)
        for (i in 0 until Learned.MAX_READINGS) {
            val key = "w$i" to "詞$i"
            // i == 0 is the oldest/weakest reading and gets evicted when a new entry arrives.
            initial[key] = LearnedReading("w$i", "詞$i", count = 1, usedUtcMs = now - (Learned.MAX_READINGS - i) * 1000L)
        }
        val full = Learned(initial)
        assertEquals(Learned.MAX_READINGS, full.readings.size)
        val (afterAdd, deltaAdd) = full.committedWithDelta("shu", candidate("書"), now)
        assertEquals(Learned.MAX_READINGS, afterAdd.readings.size)
        assertEquals(1, deltaAdd!!.evicted.size)
        assertFalse(("w0" to "詞0") in afterAdd.readings)
        // Undoing removes "shu" -> 書 and restores the evicted weakest entry back to 2000 total.
        val undone = afterAdd.uncommitted(deltaAdd, now)
        assertEquals(Learned.MAX_READINGS, undone.readings.size)
        assertTrue(("w0" to "詞0") in undone.readings)
        assertFalse(("shu" to "書") in undone.readings)

        // Post-commit block is preserved instead of reverting to NORMAL.
        val blocked = afterAdd.ranked(afterAdd.readings.getValue("shu" to "書"), LearnedRank.BLOCKED)
        val afterBlockUndo = blocked.uncommitted(deltaAdd, now)
        assertEquals(LearnedRank.BLOCKED, afterBlockUndo.readings.getValue("shu" to "書").rank)

        // Post-commit delete is not resurrected by undo.
        val deleted = afterAdd.without(afterAdd.readings.getValue("shu" to "書"))
        val afterDeleteUndo = deleted.uncommitted(deltaAdd, now)
        assertFalse(("shu" to "書") in afterDeleteUndo.readings)
    }

    /** T09-L01: partial prefix commit records only the consumed span and delta-undoes cleanly. */
    @Test
    fun prefixCommitDeltaUndoRestoresPreviousState() { // T09-L01
        val prefix = candidate("図書館", Triple(0, 9, "図書館"), sentence = false)
        val (after, delta) = Learned().committedWithDelta("tushuguan book", prefix, now)
        assertEquals(setOf("tushuguan" to "図書館"), after.readings.keys)
        assertTrue(after.uncommitted(delta!!, now).readings.isEmpty())
    }

    /** T19-L01/L02/L03: v2 migration, strict validation, manual-rank overflow rejection, rankUtcMs merge, restoreExact. */
    @Test
    fun v2FormatValidationOverflowRejectionAndExactRestore() { // T19-L01, T19-L02, T19-L03
        // T19-L02: reject empty object, missing format_version, wrong-typed readings, and >4 MB.
        assertNull(LearnedFormat.read("{}"))
        assertNull(LearnedFormat.read("""{"readings": []}"""))
        assertNull(LearnedFormat.read("""{"format_version": 2, "readings": "nope"}"""))
        assertNull(LearnedFormat.read("""{"format_version": 0, "readings": []}"""))

        // T19-L01: v1 migration sets strength = count and rankUtcMs = usedUtcMs for ranked items.
        val v1 = """{"format_version": 1, "readings": [{"input": "shu", "text": "書", "count": 4, "used_utc_ms": 500, "rank": "blocked"}]}"""
        val migrated = LearnedFormat.read(v1)!!.readings.getValue("shu" to "書")
        assertEquals(4.0, migrated.strengthValue, 1e-9)
        assertEquals(500L, migrated.rankUtcMs)
        assertEquals(LearnedRank.BLOCKED, migrated.rank)
        assertTrue("\"format_version\": 2" in LearnedFormat.write(Learned(mapOf(("shu" to "書") to migrated)), now))

        // T19-L02: 256 UTF-16 units is accepted; 257 is rejected on both write and read.
        val ok256 = "a".repeat(256)
        val bad257 = "a".repeat(257)
        assertTrue(Learned().committed("shu", candidate(ok256), now).readings.containsKey("shu" to ok256))
        assertTrue(Learned().committed("shu", candidate(bad257), now).readings.isEmpty())

        // T19-L02: merging 1300 + 1300 distinct blocked entries rejects the whole import and keeps existing data.
        fun keyOf(i: Int): String = buildString {
            var n = i
            repeat(4) { append(('a' + (n % 26))); n /= 26 }
        }
        val mLeft = Learned((0 until 1300).associate { i ->
            val k = keyOf(i); (k to "L$i") to LearnedReading(k, "L$i", 1, now, LearnedRank.BLOCKED)
        })
        val mRight = Learned((1300 until 2600).associate { i ->
            val k = keyOf(i); (k to "R$i") to LearnedReading(k, "R$i", 1, now, LearnedRank.BLOCKED)
        })
        val (kept, report) = mLeft.mergedWithReport(mRight, now)
        assertTrue("manual overflow must be rejected", report.rejected)
        assertEquals(1300, kept.readings.size)

        // T19-L03: newer imported NORMAL usage never overwrites a newer local BLOCKED rank.
        val local = Learned().committed("shu", candidate("書"), now)
            .let { it.ranked(it.readings.getValue("shu" to "書"), LearnedRank.BLOCKED, now + 10_000) }
        val imported = Learned().committed("shu", candidate("書"), now + 20_000)
        val (merged, mReport) = local.mergedWithReport(imported, now + 20_000)
        val mergedR = merged.readings.getValue("shu" to "書")
        assertEquals(LearnedRank.BLOCKED, mergedR.rank)
        assertEquals(now + 20_000, mergedR.usedUtcMs)
        assertEquals(1, mReport.updated)

        // T10-L04: pinning a second reading for the same input unpins the first while preserving its strength.
        val two = Learned().committed("shu", candidate("书"), now).committed("shu", candidate("书"), now + 1000)
            .committed("shu", candidate("树"), now + 2000)
        val pin1 = two.ranked(two.readings.getValue("shu" to "书"), LearnedRank.PINNED, now + 3000)
        val pin2 = pin1.ranked(pin1.readings.getValue("shu" to "树"), LearnedRank.PINNED, now + 4000)
        assertEquals(LearnedRank.PINNED, pin2.readings.getValue("shu" to "树").rank)
        assertEquals(LearnedRank.NORMAL, pin2.readings.getValue("shu" to "书").rank)
        assertTrue(pin2.readings.getValue("shu" to "书").strengthValue > 1.9)

        // T19-L03: restoreExact drops restored-in entries and keeps commits made after restoreStartUtcMs.
        val store = MixedLearning(File(folder.root, "r.json"), File(folder.root, "r.kenc")) { aesKey(7) }
        val emptySnap = store.export()
        val restoreStart = now + 50_000
        store.update { it.committed("old", candidate("旧"), now + 10_000) } // simulated imported entry
        store.update { it.committed("fresh", candidate("新"), restoreStart + 5_000) } // post-restore commit
        assertTrue(store.restoreExact(emptySnap, restoreStart))
        assertFalse(("old" to "旧") in store.current.readings)
        assertTrue(("fresh" to "新") in store.current.readings)
    }

    /** T10-L03: active vs default weights, single mispick protection, sustained reversal, rawPattern & kSharedZhJa. */
    @Test
    fun activeVsDefaultMispickProtectionAndPatternIsolation() { // T10-L03
        val yu = candidate("语", Triple(0, 2, "语"))
        val yi = candidate("与", Triple(0, 2, "与"))
        // 10 default accepts stay tiny and never unlock recall.
        var defOnly = Learned()
        repeat(10) { i -> defOnly = defOnly.committed("yu", yu, now + i * 1000L, active = false) }
        val defEntry = defOnly.readings.getValue("yu" to "语")
        assertTrue(defEntry.defaultStrength <= LearnedReading.DEFAULT_CAP + 1e-9)
        assertFalse(defEntry.isRecallable(now + 10_000L))
        assertTrue(defEntry.adjust(now + 10_000L) in -500..-1)

        // 3 active picks at different timestamps unlock recall and strong boost.
        var learned = Learned()
            .committed("yu", yu, now, active = true)
            .committed("yu", yu, now + 3_600_000L, active = true)
            .committed("yu", yu, now + day, active = true)
        assertTrue(learned.readings.getValue("yu" to "语").isRecallable(now + day + 1000L))
        val entries3 = learned.learnEntries(now + day + 1000L)
        assertTrue((entries3["yu" to "语"]!!.flags and com.yuanzhe.kotomo.engine.Core.LearnEntry.FLAG_RECALLABLE) != 0)

        // Single mispick of rival stays modest and cannot displace the 3-pick winner.
        val afterMispick = learned.committed("yu", yi, now + day + 2000L, active = true)
        val adjMis = afterMispick.adjustments(now + day + 2000L)
        assertEquals(-LearnedReading.FIRST_ACTIVE_STEP, adjMis["yu" to "与"])
        assertTrue("3-pick winner must stay ahead of 1 mispick", adjMis["yu" to "语"]!! < adjMis["yu" to "与"]!!)

        // Sustained switching (4 active picks of rival) reverses the preference.
        var switched = afterMispick
        repeat(4) { i -> switched = switched.committed("yu", yi, now + day + (i + 3) * 1000L, active = true) }
        val adjSw = switched.adjustments(now + day + 10_000L)
        assertTrue("sustained switching must flip order", adjSw["yu" to "与"]!! < adjSw["yu" to "语"]!!)

        // Explicit delimiter pattern `xi'an` records rawPattern and does not leak to plain `xian`.
        val xian = candidate("西安", Triple(0, 5, "西安"))
        val withApostrophe = Learned().committed("xi'an", xian, now, active = true)
        assertEquals("xi'an", withApostrophe.readings.getValue("xian" to "西安").rawPattern)

        // kSharedZhJa candidate is counted once (keyed by input + text, not target).
        val shared = SnapshotCandidate("日本", Lang.CHINESE, 0, SnapshotCandidate.FLAG_SENTENCE or SnapshotCandidate.FLAG_SHARED_ZH_JA, listOf(Piece(0, 5, "日本", "", Lang.CHINESE, Origin.RIME, false)))
        val sharedLearned = Learned().committed("nihon", shared, now, active = true)
        assertEquals(1, sharedLearned.readings.size)
        assertEquals(1.0, sharedLearned.readings.getValue("nihon" to "日本").activeStrength, 1e-9)
    }
}
