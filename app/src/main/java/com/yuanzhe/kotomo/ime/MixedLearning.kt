package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.dictionary.Json
import com.yuanzhe.kotomo.dictionary.list
import com.yuanzhe.kotomo.dictionary.long
import com.yuanzhe.kotomo.dictionary.str
import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import com.yuanzhe.kotomo.settings.readVersioned
import com.yuanzhe.kotomo.settings.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Names what the person decided about a learned reading (PLAN §9.8). */
enum class LearnedRank { NORMAL, DEMOTED, BLOCKED, PINNED }

/**
 * Holds one reading Mixed mode learned (PLAN §9.9): the letters typed ([input], lower case,
 * without spaces), the [text] they were committed as, how often ([count]), when last
 * ([usedUtcMs]) and what the person decided about it ([rank]).
 *
 * Notes: [extra] keeps members this version does not know.
 */
data class LearnedReading(
    val input: String,
    val text: String,
    val count: Int = 0,
    val usedUtcMs: Long = 0,
    val rank: LearnedRank = LearnedRank.NORMAL,
    val extra: Map<String, Any?> = emptyMap(),
    val strengthValue: Double = count.toDouble(),
    val activeStrength: Double = strengthValue,
    val defaultStrength: Double = 0.0,
    val rankUtcMs: Long = if (rank != LearnedRank.NORMAL) usedUtcMs else 0L,
    val rawPattern: String = "",
    val reading: String = "",
    val target: Int = -1,
    val typed: Int = -1,
    val origin: Int = -1,
    val wholeWord: Boolean = false,
) {
    /** Decay factor in `[0, 1]` at [nowUtcMs] (half-life [HALF_LIFE_DAYS], never > 1 on clock rollback). */
    private fun decay(nowUtcMs: Long): Double {
        val days = (nowUtcMs - usedUtcMs).coerceAtLeast(0) / DAY_MS.toDouble()
        return 0.5.pow(days / HALF_LIFE_DAYS)
    }

    /** Decayed strength from explicit active picks at [nowUtcMs]. */
    fun activeAt(nowUtcMs: Long): Double = activeStrength * decay(nowUtcMs)

    /** Decayed strength from default accepts at [nowUtcMs], capped at [DEFAULT_CAP]. */
    fun defaultAt(nowUtcMs: Long): Double = (defaultStrength * decay(nowUtcMs)).coerceAtMost(DEFAULT_CAP)

    /**
     * Returns what this reading adds to its candidates' cost in the engine at [nowUtcMs]
     * (T10-L03, PLAN §9.11):
     * - Manual ranks take priority (`PINNED`, `BLOCKED`, `DEMOTED`).
     * - A single active pick gives a modest boost ([FIRST_ACTIVE_STEP]) so one mispick never
     *   displaces a strong preference.
     * - Repeated active picks (`>= 1.5` decayed) scale by smoothed share of [inputTotalActive]
     *   times `ln(1 + active)`, capped at [MAX_ACTIVE_GAIN], so sustained preference shift flips rank.
     * - Default accepts contribute a tiny capped amount ([DEFAULT_CAP] * [DEFAULT_STEP]) and never
     *   unlock personal recall or cross-language override.
     */
    fun adjust(nowUtcMs: Long, inputTotalActive: Double = activeAt(nowUtcMs)): Int = when (rank) {
        LearnedRank.PINNED -> PINNED_ADJUST
        LearnedRank.BLOCKED -> BLOCKED_ADJUST
        LearnedRank.DEMOTED -> DEMOTED_ADJUST
        LearnedRank.NORMAL -> {
            val act = activeAt(nowUtcMs)
            val def = defaultAt(nowUtcMs)
            if (act < FADED && def < FADED) {
                0
            } else {
                val activeGain = when {
                    act < FADED -> 0
                    act < REPEAT_ACTIVE_MIN -> (act * FIRST_ACTIVE_STEP).toInt()
                    else -> {
                        val share = (act + SHARE_SMOOTH) / (maxOf(inputTotalActive, act) + 2.0 * SHARE_SMOOTH)
                        (share * ln(1.0 + act) * MULTI_ACTIVE_SCALE).toInt().coerceAtMost(MAX_ACTIVE_GAIN)
                    }
                }
                val defaultGain = if (def < FADED) 0 else (def * DEFAULT_STEP).toInt()
                -(activeGain + defaultGain).coerceAtMost(MAX_ACTIVE_GAIN)
            }
        }
    }

    /** The uses still counted at [nowUtcMs], after decay (fractional; never amplified on clock rollback, T10-L01). */
    fun strength(nowUtcMs: Long): Double = strengthValue * decay(nowUtcMs)

    /** Whether this entry carries verified whole-word provenance eligible for Stage-0 recall (T10-L02). */
    fun isRecallable(nowUtcMs: Long): Boolean =
        wholeWord && target in 0..2 && typed in 0..2 && origin in 0..5 &&
            rank != LearnedRank.BLOCKED &&
            (rank == LearnedRank.PINNED || (rank == LearnedRank.NORMAL && activeAt(nowUtcMs) >= RECALL_MIN_ACTIVE))

    companion object {
        const val STEP = 3000
        const val FIRST_ACTIVE_STEP = 1200
        const val REPEAT_ACTIVE_MIN = 1.5
        const val SHARE_SMOOTH = 0.5
        const val MULTI_ACTIVE_SCALE = 7500.0
        const val MAX_ACTIVE_GAIN = 9500
        const val DEFAULT_WEIGHT = 0.25
        const val DEFAULT_CAP = 0.75
        const val DEFAULT_STEP = 600
        const val RECALL_MIN_ACTIVE = 2.2
        const val MAX_USES = 3.0
        const val HALF_LIFE_DAYS = 30.0
        const val FADED = 0.2
        const val PINNED_ADJUST = -20000
        const val DEMOTED_ADJUST = 3000

        /** The engine's value for a hidden reading (`kBlocked`, core/mixed/request.h). */
        const val BLOCKED_ADJUST = 32767
        private const val DAY_MS = 86_400_000L
    }
}

/**
 * Holds every learned reading, keyed by input and text, and the rules that change them.
 *
 * Notes: pure Kotlin; unit-tested (MixedLearningTest). [extra] keeps the file's unknown members.
 */
data class Learned(val readings: Map<Pair<String, String>, LearnedReading> = emptyMap(), val extra: Map<String, Any?> = emptyMap()) {
    /**
     * Captures the exact delta produced by one commit so undo rolls back only what that commit
     * changed, restores evicted entries at capacity, and never clobbers post-commit manual edits or
     * deletes (T09-L02).
     */
    data class CommitDelta(
        val nowUtcMs: Long,
        val previous: Map<Pair<String, String>, LearnedReading?>,
        val added: Map<Pair<String, String>, LearnedReading>,
        val evicted: List<LearnedReading>,
    )

    /**
     * Records that [candidate] was committed for the composition [raw] at [nowUtcMs]: the whole
     * input's reading and, when the candidate has several pieces, each piece's reading.
     * Returns: the new state and the [CommitDelta] for [uncommitted], or `(this, null)` when there
     * is nothing to learn.
     * Notes: at most [MAX_READINGS] are kept; the weakest readings the person did not rank go first.
     */
    fun committedWithDelta(
        raw: String,
        candidate: SnapshotCandidate,
        nowUtcMs: Long,
        active: Boolean = true,
    ): Pair<Learned, CommitDelta?> {
        val keys = keys(raw, candidate)
        if (keys.isEmpty()) return this to null
        val scope = if (!candidate.sentence && candidate.pieces.isNotEmpty()) {
            raw.substring(0, candidate.pieces.last().end.coerceAtMost(raw.length))
        } else {
            raw
        }
        val wholeInput = letters(scope)
        val wholePattern = patternOf(scope)
        val singlePiece = if (candidate.sentence && candidate.pieces.size == 1) candidate.pieces[0] else null
        val pieceByKey = if (active && candidate.pieces.size > 1) {
            HashMap<Pair<String, String>, Piece>(candidate.pieces.size).also { map ->
                for (piece in candidate.pieces) {
                    val typed = letters(raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length)))
                    if (typed.length >= 4 && piece.text.isNotEmpty() &&
                        (piece.origin == Origin.PINYIN_JA || piece.origin == Origin.EN_JA) &&
                        piece.reading.isNotEmpty()
                    ) {
                        map.putIfAbsent(typed to piece.text, piece)
                    }
                }
            }
        } else {
            emptyMap()
        }
        val next = readings.toMutableMap()
        val previous = LinkedHashMap<Pair<String, String>, LearnedReading?>(keys.size)
        val added = LinkedHashMap<Pair<String, String>, LearnedReading>(keys.size)
        val addActive = if (active) 1.0 else 0.0
        val addDefault = if (active) 0.0 else LearnedReading.DEFAULT_WEIGHT
        for (key in keys) {
            val old = next[key]
            previous[key] = old
            val base = old ?: LearnedReading(key.first, key.second)
            // Faded uses keep fractional precision so picks separated by milliseconds/days accumulate (T10-L01).
            val nextActive = (base.activeAt(nowUtcMs) + addActive).coerceAtMost(MAX_COUNT.toDouble())
            val nextDefault = (base.defaultAt(nowUtcMs) + addDefault).coerceAtMost(LearnedReading.DEFAULT_CAP)
            val nextStrength = (nextActive + nextDefault).coerceAtMost(MAX_COUNT.toDouble())
            val isWhole = key.first == wholeInput && key.second == candidate.text
            // Record verified provenance on explicit active picks: whole single-piece words (T10-L02)
            // and >=4-letter verified cross-language fragments for cross-sentence recall (T10-Q08).
            val verifiedPiece = when {
                isWhole && active && singlePiece != null -> singlePiece
                !isWhole && active -> pieceByKey[key]
                else -> null
            }
            val pattern = if (isWhole) wholePattern else base.rawPattern
            val updated = base.copy(
                count = nextStrength.roundToInt().coerceIn(if (nextStrength > 0.0) 1 else 0, MAX_COUNT),
                usedUtcMs = maxOf(base.usedUtcMs, nowUtcMs),
                strengthValue = nextStrength,
                activeStrength = nextActive,
                defaultStrength = nextDefault,
                rawPattern = pattern.ifEmpty { if (old == null) "" else "" },
                reading = if (verifiedPiece != null) verifiedPiece.reading.take(LearnedFormat.MAX_TEXT) else base.reading,
                target = if (verifiedPiece != null) candidate.target.ordinal else base.target,
                typed = if (verifiedPiece != null) verifiedPiece.typed.ordinal else base.typed,
                origin = if (verifiedPiece != null) verifiedPiece.origin.ordinal else base.origin,
                wholeWord = if (verifiedPiece != null) true else base.wholeWord,
            )
            next[key] = updated
            added[key] = updated
        }
        val evicted = trimToCap(next, nowUtcMs)
        return copy(readings = next) to CommitDelta(nowUtcMs, previous, added, evicted)
    }

    /** Convenience wrapper over [committedWithDelta] returning only the updated state. */
    fun committed(raw: String, candidate: SnapshotCandidate, nowUtcMs: Long, active: Boolean = true): Learned =
        committedWithDelta(raw, candidate, nowUtcMs, active).first

    /** Summary returned by [mergedWithReport] (T19-L02). */
    data class ImportResult(
        val added: Int,
        val updated: Int,
        val ignored: Int,
        val conflicts: Int,
        val rejected: Boolean = false,
    )

    /**
     * Merges an imported [other] state into this state at [nowUtcMs] and returns a report
     * (T19-L02, T19-L03).
     * Notes:
     * - Usage counts/strength merge by `usedUtcMs`, independently from manual `rank` which merges
     *   by `rankUtcMs`, so a newer plain usage in an import never cancels a newer local block/pin.
     * - Imported entries cannot self-certify personal-recall metadata (`target`/`typed`/`origin`/
     *   `wholeWord` are cleared until re-selected locally, PLAN §9.11).
     * - Deduplicates before checking capacity; if manually ranked entries would exceed
     *   [MAX_READINGS], rejects the whole import (`rejected = true`) and keeps `this` untouched.
     */
    fun mergedWithReport(other: Learned, nowUtcMs: Long): Pair<Learned, ImportResult> {
        val next = LinkedHashMap(readings)
        var added = 0
        var updated = 0
        var ignored = 0
        var conflicts = 0
        for ((key, rawTheirs) in other.readings) {
            if (key.first.length !in 1..LearnedFormat.MAX_TEXT ||
                key.second.length !in 1..LearnedFormat.MAX_TEXT ||
                key.first != letters(key.first)
            ) {
                ignored++
                continue
            }
            // Strip unverified recall provenance on imported entries (PLAN §9.11).
            val theirs = rawTheirs.copy(reading = "", target = -1, typed = -1, origin = -1, wholeWord = false)
            val ours = next[key]
            if (ours == null) {
                next[key] = theirs
                added++
                continue
            }
            val takeUsage = theirs.usedUtcMs > ours.usedUtcMs ||
                (theirs.usedUtcMs == ours.usedUtcMs && theirs.strengthValue > ours.strengthValue)
            if (ours.rank != theirs.rank && ours.rank != LearnedRank.NORMAL && theirs.rank != LearnedRank.NORMAL) {
                conflicts++
            }
            val takeRank = when {
                theirs.rankUtcMs > ours.rankUtcMs -> true
                ours.rankUtcMs > theirs.rankUtcMs -> false
                else -> ours.rank == LearnedRank.NORMAL && theirs.rank != LearnedRank.NORMAL
            }
            val merged = ours.copy(
                count = if (takeUsage) theirs.count else ours.count,
                usedUtcMs = if (takeUsage) theirs.usedUtcMs else ours.usedUtcMs,
                strengthValue = if (takeUsage) theirs.strengthValue else ours.strengthValue,
                activeStrength = if (takeUsage) theirs.activeStrength else ours.activeStrength,
                defaultStrength = if (takeUsage) theirs.defaultStrength else ours.defaultStrength,
                rank = if (takeRank) theirs.rank else ours.rank,
                rankUtcMs = if (takeRank) theirs.rankUtcMs else ours.rankUtcMs,
            )
            if (merged != ours) {
                next[key] = merged
                updated++
            } else {
                ignored++
            }
        }
        val manualCount = next.values.count { it.rank != LearnedRank.NORMAL }
        if (manualCount > MAX_READINGS) {
            return this to ImportResult(0, 0, ignored, conflicts, rejected = true)
        }
        trimToCap(next, nowUtcMs)
        return copy(readings = next) to ImportResult(added, updated, ignored, conflicts, rejected = false)
    }

    /** Convenience wrapper over [mergedWithReport] returning only the merged state. */
    fun merged(other: Learned, nowUtcMs: Long): Learned = mergedWithReport(other, nowUtcMs).first

    /** Drops the weakest readings the person did not rank until at most [MAX_READINGS] are left. */
    private fun capped(next: MutableMap<Pair<String, String>, LearnedReading>, nowUtcMs: Long): Map<Pair<String, String>, LearnedReading> {
        trimToCap(next, nowUtcMs)
        return next
    }

    /** Removes and returns the weakest unranked readings exceeding [MAX_READINGS]. */
    private fun trimToCap(next: MutableMap<Pair<String, String>, LearnedReading>, nowUtcMs: Long): List<LearnedReading> {
        if (next.size <= MAX_READINGS) return emptyList()
        val dropped = next.values.filter { it.rank == LearnedRank.NORMAL }
            .sortedBy { it.strength(nowUtcMs) }
            .take(next.size - MAX_READINGS)
        dropped.forEach { next -= it.input to it.text }
        return dropped
    }

    /**
     * Takes a commit back using its [CommitDelta] (T09-L02): restores each affected key only if it
     * has not been deleted, manually re-ranked, or superseded by a later commit, and restores
     * readings evicted by that commit when space is freed.
     */
    fun uncommitted(delta: CommitDelta, @Suppress("UNUSED_PARAMETER") nowUtcMs: Long = delta.nowUtcMs): Learned {
        val next = readings.toMutableMap()
        var revertedAny = false
        for ((key, addedReading) in delta.added) {
            val current = next[key] ?: continue // deleted or cleared after commit: never resurrect
            if (current.rank != addedReading.rank) continue // manual rank change after commit stays
            if (current.usedUtcMs > addedReading.usedUtcMs) continue // superseded by a later commit
            val prev = delta.previous[key]
            if (prev == null) next.remove(key) else next[key] = prev
            revertedAny = true
        }
        if (revertedAny) {
            for (ev in delta.evicted) {
                val key = ev.input to ev.text
                if (key !in next && next.size < MAX_READINGS) next[key] = ev
            }
        }
        return if (revertedAny) copy(readings = next) else this
    }

    /**
     * Returns the state with [reading]'s rank set to [rank] at [nowUtcMs].
     * Notes: enforces [LearnedFormat.MAX_TEXT] bounds on write (T19-L02) and at most one [LearnedRank.PINNED]
     * entry per `(input, rawPattern)`, unpinning the previous pin while keeping its strength (T10-L04).
     */
    fun ranked(reading: LearnedReading, rank: LearnedRank, nowUtcMs: Long = System.currentTimeMillis()): Learned {
        if (reading.input.length !in 1..LearnedFormat.MAX_TEXT ||
            reading.text.length !in 1..LearnedFormat.MAX_TEXT ||
            reading.input != letters(reading.input)
        ) return this
        val key = reading.input to reading.text
        val next = LinkedHashMap(readings)
        val base = next[key] ?: reading
        val stamp = maxOf(base.rankUtcMs, nowUtcMs)
        if (rank == LearnedRank.PINNED) {
            for ((otherKey, other) in readings) {
                if (otherKey != key && other.input == base.input && other.rawPattern == base.rawPattern &&
                    other.rank == LearnedRank.PINNED
                ) {
                    next[otherKey] = other.copy(rank = LearnedRank.NORMAL, rankUtcMs = maxOf(other.rankUtcMs, stamp))
                }
            }
        }
        next[key] = base.copy(rank = rank, rankUtcMs = stamp)
        if (next.size > MAX_READINGS && next.values.count { it.rank != LearnedRank.NORMAL } > MAX_READINGS) return this
        trimToCap(next, nowUtcMs)
        return copy(readings = next)
    }

    /** Returns the state without [reading]. */
    fun without(reading: LearnedReading): Learned = copy(readings = readings - (reading.input to reading.text))

    /** Returns full engine-ready [Core.LearnEntry] records (including recall/pin/pattern flags) at [nowUtcMs]. */
    fun learnEntries(nowUtcMs: Long): Map<Pair<String, String>, Core.LearnEntry> {
        if (readings.isEmpty()) return emptyMap()
        val totals = HashMap<String, Double>()
        for (r in readings.values) {
            val act = r.activeAt(nowUtcMs)
            if (act > 0.0) totals[r.input] = (totals[r.input] ?: 0.0) + act
        }
        val out = LinkedHashMap<Pair<String, String>, Core.LearnEntry>(readings.size)
        for ((key, r) in readings) {
            val adj = r.adjust(nowUtcMs, totals[r.input] ?: 0.0)
            if (adj == 0) continue
            val flags = (if (r.isRecallable(nowUtcMs)) Core.LearnEntry.FLAG_RECALLABLE else 0) or
                (if (r.rank == LearnedRank.PINNED) Core.LearnEntry.FLAG_PINNED else 0) or
                (if (r.rawPattern.isNotEmpty()) Core.LearnEntry.FLAG_RAW_PATTERN else 0)
            out[key] = Core.LearnEntry(
                input = r.input,
                text = r.text,
                adjust = adj,
                flags = flags,
                target = r.target,
                typed = r.typed,
                origin = r.origin,
                rawPattern = r.rawPattern,
                reading = r.reading,
            )
        }
        return out
    }

    /** Returns what the engine is told at [nowUtcMs]: each reading's key and its non-zero adjustment. */
    fun adjustments(nowUtcMs: Long): Map<Pair<String, String>, Int> =
        learnEntries(nowUtcMs).mapValues { it.value.adjust }

    companion object {
        const val MAX_READINGS = 2000
        const val MAX_COUNT = 1000

        /**
         * Names the readings a commit of [candidate] for [raw] teaches: the whole input's and,
         * when the candidate has several pieces, each piece's.
         */
        fun keys(raw: String, candidate: SnapshotCandidate): Set<Pair<String, String>> {
            val keys = LinkedHashSet<Pair<String, String>>()
            val scope = if (!candidate.sentence && candidate.pieces.isNotEmpty()) {
                raw.substring(0, candidate.pieces.last().end.coerceAtMost(raw.length))
            } else {
                raw
            }
            letters(scope).takeIf { it.length in 1..LearnedFormat.MAX_TEXT && candidate.text.length in 1..LearnedFormat.MAX_TEXT }
                ?.let { keys += it to candidate.text }
            if (candidate.pieces.size > 1) {
                for (piece in candidate.pieces) {
                    val typed = letters(raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length)))
                    if (typed.length in 1..LearnedFormat.MAX_TEXT && piece.text.length in 1..LearnedFormat.MAX_TEXT) {
                        keys += typed to piece.text
                    }
                }
            }
            return keys
        }

        /** The letters of [raw] in lower case: what the engine keys a reading by. */
        fun letters(raw: String): String = raw.filter { it in 'a'..'z' || it in 'A'..'Z' }.lowercase()

        /**
         * Returns the normalized boundary pattern (lowercase ASCII letters plus `'` and `' '`)
         * when [raw] contains an explicit delimiter (`xi'an`), or empty otherwise (T10-L03).
         */
        fun patternOf(raw: String): String {
            val cleaned = raw.trim().lowercase().filter { it in 'a'..'z' || it == '\'' || it == ' ' }
                .take(LearnedFormat.MAX_TEXT)
            return if ('\'' in cleaned || ' ' in cleaned) cleaned else ""
        }
    }
}

/**
 * Maps [Learned] to and from its JSON text (`doc/en-us/settings-format.md`, "Learned readings").
 *
 * Notes: unknown members are kept and written back; timestamps are UTC milliseconds; a file of a
 * newer format version is read for what this version knows and never written with a lower version.
 */
internal object LearnedFormat {
    const val VERSION = 2
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_TEXT = 256
    private const val FORMAT = "format_version"
    private const val UPDATED = "updated_utc_ms"
    private const val READINGS = "readings"
    private const val INPUT = "input"
    private const val TEXT = "text"
    private const val COUNT = "count"
    private const val STRENGTH = "strength"
    private const val ACTIVE_STRENGTH = "active_strength"
    private const val DEFAULT_STRENGTH = "default_strength"
    private const val USED = "used_utc_ms"
    private const val RANK = "rank"
    private const val RANK_UTC = "rank_utc_ms"
    private const val RAW_PATTERN = "raw_pattern"
    private const val READING = "reading"
    private const val TARGET = "target"
    private const val TYPED = "typed"
    private const val ORIGIN = "origin"
    private const val WHOLE_WORD = "whole_word"

    private fun doubleField(m: Map<String, Any?>, key: String, fallback: Double): Double =
        (m[key] as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.coerceAtMost(Learned.MAX_COUNT.toDouble())
            ?: fallback

    /**
     * Reads a v1 or v2 learned-readings file (migrating v1 fields on read, T19-L01, T19-L02).
     * Returns: null when the payload exceeds [MAX_BYTES], is not a JSON object, lacks a positive
     * `format_version`, lacks a `readings` list (rejects `{}`), or exceeds [Learned.MAX_READINGS]
     * manually ranked entries after deduplication.
     */
    fun read(text: String): Learned? {
        if (text.length > MAX_BYTES || text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
        @Suppress("UNCHECKED_CAST")
        val o = runCatching { Json.parse(text) }.getOrNull() as? Map<String, Any?> ?: return null
        o.long(FORMAT)?.takeIf { it >= 1 } ?: return null
        val rawList = o[READINGS] as? List<*> ?: return null
        val deduped = LinkedHashMap<Pair<String, String>, LearnedReading>(rawList.size.coerceAtMost(Learned.MAX_READINGS))
        for (value in rawList) {
            @Suppress("UNCHECKED_CAST")
            val r = value as? Map<String, Any?> ?: continue
            val input = r.str(INPUT)?.takeIf { it.length in 1..MAX_TEXT && it == Learned.letters(it) } ?: continue
            val written = r.str(TEXT)?.takeIf { it.length in 1..MAX_TEXT } ?: continue
            val rank = r.str(RANK)?.let { raw -> LearnedRank.entries.firstOrNull { it.name.lowercase() == raw } }
            val resolvedRank = rank ?: LearnedRank.NORMAL
            val count = r.long(COUNT)?.coerceIn(0, Learned.MAX_COUNT.toLong())?.toInt() ?: 0
            val strength = doubleField(r, STRENGTH, count.toDouble())
            val active = doubleField(r, ACTIVE_STRENGTH, strength)
            val def = doubleField(r, DEFAULT_STRENGTH, 0.0)
            val used = r.long(USED)?.coerceAtLeast(0) ?: 0L
            val rankUtc = r.long(RANK_UTC)?.coerceAtLeast(0) ?: if (resolvedRank != LearnedRank.NORMAL) used else 0L
            val rawPattern = r.str(RAW_PATTERN)?.takeIf { it.length <= MAX_TEXT }.orEmpty()
            val reading = r.str(READING)?.takeIf { it.length <= MAX_TEXT }.orEmpty()
            val target = r.long(TARGET)?.toInt()?.takeIf { it in -1..2 } ?: -1
            val typed = r.long(TYPED)?.toInt()?.takeIf { it in -1..2 } ?: -1
            val origin = r.long(ORIGIN)?.toInt()?.takeIf { it in -1..5 } ?: -1
            val wholeWord = r[WHOLE_WORD] as? Boolean ?: false
            val entry = LearnedReading(
                input = input,
                text = written,
                count = count,
                usedUtcMs = used,
                rank = resolvedRank,
                extra = r - setOfNotNull(
                    INPUT, TEXT, COUNT, STRENGTH, ACTIVE_STRENGTH, DEFAULT_STRENGTH, USED,
                    RANK.takeIf { rank != null }, RANK_UTC, RAW_PATTERN, READING, TARGET, TYPED, ORIGIN, WHOLE_WORD,
                ),
                strengthValue = strength,
                activeStrength = active,
                defaultStrength = def,
                rankUtcMs = rankUtc,
                rawPattern = rawPattern,
                reading = reading,
                target = target,
                typed = typed,
                origin = origin,
                wholeWord = wholeWord,
            )
            val key = input to written
            val prev = deduped[key]
            if (prev == null) {
                deduped[key] = entry
            } else {
                val takeUsage = entry.usedUtcMs > prev.usedUtcMs ||
                    (entry.usedUtcMs == prev.usedUtcMs && entry.strengthValue > prev.strengthValue)
                val takeRank = entry.rankUtcMs > prev.rankUtcMs
                deduped[key] = prev.copy(
                    count = if (takeUsage) entry.count else prev.count,
                    usedUtcMs = if (takeUsage) entry.usedUtcMs else prev.usedUtcMs,
                    strengthValue = if (takeUsage) entry.strengthValue else prev.strengthValue,
                    activeStrength = if (takeUsage) entry.activeStrength else prev.activeStrength,
                    defaultStrength = if (takeUsage) entry.defaultStrength else prev.defaultStrength,
                    rank = if (takeRank) entry.rank else prev.rank,
                    rankUtcMs = if (takeRank) entry.rankUtcMs else prev.rankUtcMs,
                )
            }
        }
        if (deduped.size > Learned.MAX_READINGS) {
            if (deduped.values.count { it.rank != LearnedRank.NORMAL } > Learned.MAX_READINGS) return null
            val refNow = deduped.values.maxOfOrNull { it.usedUtcMs } ?: 0L
            deduped.values.filter { it.rank == LearnedRank.NORMAL }
                .sortedBy { it.strength(refNow) }
                .take(deduped.size - Learned.MAX_READINGS)
                .forEach { deduped -= it.input to it.text }
        }
        return Learned(deduped, o - setOf(UPDATED, READINGS))
    }

    /** Writes [learned] as v2 JSON, stamped [nowUtcMs], enforcing the same length bounds as [read]. */
    fun write(learned: Learned, nowUtcMs: Long): String {
        val out = LinkedHashMap<String, Any?>()
        out[FORMAT] = maxOf((learned.extra[FORMAT] as? Long)?.toInt() ?: 0, VERSION)
        out[UPDATED] = nowUtcMs
        out[READINGS] = learned.readings.values
            .filter { it.input.length in 1..MAX_TEXT && it.text.length in 1..MAX_TEXT && it.input == Learned.letters(it.input) }
            .sortedWith(compareBy({ it.input }, { it.text }))
            .map { r ->
                LinkedHashMap<String, Any?>(r.extra).apply {
                    put(INPUT, r.input)
                    put(TEXT, r.text)
                    put(COUNT, r.count)
                    put(STRENGTH, r.strengthValue)
                    put(ACTIVE_STRENGTH, r.activeStrength)
                    if (r.defaultStrength > 0.0) put(DEFAULT_STRENGTH, r.defaultStrength) else remove(DEFAULT_STRENGTH)
                    put(USED, r.usedUtcMs)
                    // A rank this version could not read stays as it was until the person sets one.
                    if (r.rank != LearnedRank.NORMAL) put(RANK, r.rank.name.lowercase())
                    if (r.rankUtcMs > 0L) put(RANK_UTC, r.rankUtcMs) else remove(RANK_UTC)
                    if (r.rawPattern.isNotEmpty() && r.rawPattern.length <= MAX_TEXT) put(RAW_PATTERN, r.rawPattern) else remove(RAW_PATTERN)
                    if (r.reading.isNotEmpty() && r.reading.length <= MAX_TEXT) put(READING, r.reading) else remove(READING)
                    if (r.target in 0..2) put(TARGET, r.target) else remove(TARGET)
                    if (r.typed in 0..2) put(TYPED, r.typed) else remove(TYPED)
                    if (r.origin in 0..5) put(ORIGIN, r.origin) else remove(ORIGIN)
                    if (r.wholeWord) put(WHOLE_WORD, true) else remove(WHOLE_WORD)
                }
            }
        learned.extra.forEach { (k, v) -> if (k != FORMAT) out[k] = v }
        return Json.write(out, indent = true)
    }
}

/**
 * Frames the learned readings' JSON text for the optional encryption at rest (PLAN §14;
 * `doc/en-us/settings-format.md`, "Learned readings"): magic, container version, a fresh IV,
 * then AES-256-GCM over the text with the first five bytes as associated data.
 *
 * Notes: the same layout as the clipboard history's container, with its own magic and key.
 */
internal object LearnedSeal {
    /** The container layout this build reads and writes. */
    const val CONTAINER = 1
    private val MAGIC = "KLRN".toByteArray(Charsets.US_ASCII)
    private const val IV = 12
    private const val TAG_BITS = 128
    private const val CIPHER = "AES/GCM/NoPadding"

    /** Returns the container version of [bytes], or null when they are not a sealed file. */
    fun container(bytes: ByteArray): Int? =
        if (bytes.size > MAGIC.size + 1 + IV && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) bytes[MAGIC.size].toInt() else null

    /** Encrypts and frames [text]; the cipher picks a fresh random IV (required by a Keystore key). */
    fun seal(text: String, key: SecretKey): ByteArray {
        val head = MAGIC + byteArrayOf(CONTAINER.toByte())
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        cipher.updateAAD(head)
        val body = cipher.doFinal(text.toByteArray())
        return head + cipher.iv + body
    }

    /**
     * Decrypts a container of [CONTAINER] layout.
     * Notes: throws GeneralSecurityException when the key does not fit or the bytes were changed.
     */
    fun open(bytes: ByteArray, key: SecretKey): String {
        val head = MAGIC.size + 1
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, head, IV))
        cipher.updateAAD(bytes, 0, head)
        return String(cipher.doFinal(bytes, head + IV, bytes.size - head - IV))
    }
}

/**
 * Keeps Mixed mode's learned readings in memory and in `files/keyboard/learned.json`, or sealed
 * in `learned.kenc` while the person turned encryption on (`privacy.learned_encrypted`), shared
 * by the keyboard and the settings app (one instance per process, [get]).
 *
 * Inputs: [file] the plain file, [sealed] the encrypted one, [key] gives the AES key (the
 * Keystore key in the app, a plain key in tests).
 * Notes: the keyboard records a commit only where the field allows learning (never in a
 * sensitive field, one that asks for no personalized learning, incognito mode or before the
 * first unlock, PLAN §14); the file never leaves the device; Privacy → Clear learning data
 * empties it ([LearningData]). [current] never touches the disk. Each change writes the whole
 * file on one background thread through an atomic replace. The form on disk is the one found
 * when the store opened until [setEncrypted] changes it; the other form is deleted only after
 * the new one was written, so a crash in between loses nothing (the newer file is read).
 */
class MixedLearning internal constructor(private val file: File, private val sealed: File, private val key: () -> SecretKey) {
    /** Whether changes are written sealed; follows the file found at start, then [setEncrypted]. */
    @Volatile private var encrypted = false
    /** A sealed file of a newer container version was found: it is never read or replaced. */
    @Volatile private var newer = false
    private val state = MutableStateFlow(load())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "kotomo-learned").apply { isDaemon = true } }

    /** Monotonic counter incremented on clear/restore so pending commit undos cannot outlive them. */
    @Volatile var epoch: Long = 0L
        private set

    /** In-memory UTC timestamp of the latest local change (for sync concurrency, T19-L05). */
    @Volatile var updatedUtcMs: Long = listOf(file, sealed).filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L
        private set

    /** Emits the readings after every change (the settings page and the keyboard follow it). */
    val flow: StateFlow<Learned> get() = state

    /** Returns the readings as they are now, without I/O. */
    val current: Learned get() = state.value

    /** Applies [transform] and queues a write of the file when it changed something. */
    fun update(transform: (Learned) -> Learned) {
        updateWithResult { old -> transform(old) to Unit }
    }

    /** Applies [transform] returning the new state and an auxiliary result, queueing a write on change. */
    fun <R> updateWithResult(transform: (Learned) -> Pair<Learned, R>): R {
        var changed: Learned? = null
        @Suppress("UNCHECKED_CAST")
        var result: R = Unit as R
        state.update { old ->
            val (next, out) = transform(old)
            result = out
            if (next != old) changed = next
            next
        }
        changed?.let { snapshot ->
            val now = maxOf(updatedUtcMs + 1L, System.currentTimeMillis())
            updatedUtcMs = now
            writer.execute { save(snapshot, now) }
        }
        return result
    }

    /**
     * Turns the encryption of the file on or off (`privacy.learned_encrypted`): the readings are
     * written in the new form and the other file is deleted after that write succeeded.
     * Notes: called with the setting whenever it is read or changed; nothing happens when the
     * file already has that form. If the Keystore gives no key the plain file stays as it is.
     */
    fun setEncrypted(on: Boolean) {
        if (on == encrypted) return
        encrypted = on
        val now = System.currentTimeMillis()
        writer.execute { save(state.value, now) }
    }

    /**
     * Returns the readings as the text of an export file: the plain versioned JSON of
     * `learned.json`, also while the file on this device is encrypted (its key cannot leave the
     * device, so only a plain file can be read elsewhere).
     */
    fun export(): String = LearnedFormat.write(state.value, System.currentTimeMillis())

    /**
     * Merges an exported file's [text] into the readings ([Learned.mergedWithReport]).
     * Returns: the detailed [Learned.ImportResult], or null when [text] fails format validation.
     */
    fun importReport(text: String): Learned.ImportResult? {
        val read = LearnedFormat.read(text) ?: return null
        return updateWithResult { it.mergedWithReport(read, System.currentTimeMillis()) }
    }

    /**
     * Merges an exported file's [text] into the readings.
     * Returns: the number of readings actually added or updated, or null when [text] is invalid or
     * rejected due to manual-rank capacity overflow (nothing changes then, T19-L02).
     */
    fun import(text: String): Int? {
        val report = importReport(text) ?: return null
        return if (report.rejected) null else report.added + report.updated
    }

    /**
     * Replaces the readings with the exact pre-restore snapshot [text], while preserving any commit
     * or manual rank edit whose timestamp is strictly after [restoreStartUtcMs] (T19-L03).
     * Returns: false when [text] cannot be parsed as a learned-readings file.
     */
    fun restoreExact(text: String, restoreStartUtcMs: Long): Boolean {
        val snapshot = LearnedFormat.read(text) ?: return false
        epoch++
        update { current ->
            val next = LinkedHashMap(snapshot.readings)
            for ((key, cur) in current.readings) {
                if (cur.usedUtcMs > restoreStartUtcMs || cur.rankUtcMs > restoreStartUtcMs) {
                    next[key] = cur
                }
            }
            if (next.size > Learned.MAX_READINGS) {
                val now = System.currentTimeMillis()
                next.values.filter { it.rank == LearnedRank.NORMAL }
                    .sortedBy { it.strength(now) }
                    .take(next.size - Learned.MAX_READINGS)
                    .forEach { next -= it.input to it.text }
            }
            snapshot.copy(readings = next)
        }
        return true
    }

    /** Waits until every write asked for so far is on disk (tests). */
    internal fun flush() = writer.submit {}.get()

    /**
     * Reads the readings at start: the sealed file when it is the only one or the newer one,
     * otherwise the plain file.
     * Side effects: a file that cannot be decrypted or parsed is moved aside to
     * `<name>.unreadable`; a sealed file of a newer container version is left untouched and
     * nothing is written for this run, so newer data is never overwritten.
     */
    private fun load(): Learned {
        if (!sealed.isFile || (file.isFile && file.lastModified() > sealed.lastModified())) {
            return readVersioned(file, LearnedFormat::read) ?: Learned()
        }
        encrypted = true
        val bytes = runCatching { sealed.readBytes() }.getOrNull() ?: return Learned()
        val container = LearnedSeal.container(bytes)
        if (container != null && container > LearnedSeal.CONTAINER) {
            newer = true
            return Learned()
        }
        val read = if (container == null) null else runCatching { LearnedFormat.read(LearnedSeal.open(bytes, key())) }.getOrNull()
        if (read == null) runCatching { Files.move(sealed.toPath(), File(sealed.path + ".unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING) }
        return read ?: Learned()
    }

    /** Writes [snapshot] in the form in force and then deletes the other form (writer thread). Returns true only on full success. */
    private fun save(snapshot: Learned, nowUtcMs: Long): Boolean {
        if (newer) return false
        val text = LearnedFormat.write(snapshot, nowUtcMs)
        return if (encrypted) {
            val bytes = runCatching { LearnedSeal.seal(text, key()) }.getOrNull() ?: return false
            if (!writeAtomically(sealed, bytes)) false else (!file.exists() || file.delete())
        } else {
            if (!writeAtomically(file, text)) false else (!sealed.exists() || sealed.delete())
        }
    }

    /** Forgets every reading, keeping only the file's unknown members (async disk write). */
    fun clear() {
        epoch++
        update { it.copy(readings = emptyMap()) }
    }

    /**
     * Synchronously writes an empty reading map (keeping unknown members) and verifies the opposite
     * file is removed (T19-L04). Must be called off the main/key thread.
     * Returns: true only when the cleared file was durably written; false on failure (caller must
     * not report success).
     */
    fun clearNow(): Boolean {
        epoch++
        val empty = state.value.copy(readings = emptyMap())
        val ok = runCatching {
            writer.submit<Boolean> {
                val now = maxOf(updatedUtcMs + 1L, System.currentTimeMillis())
                save(empty, now).also { if (it) updatedUtcMs = now }
            }.get()
        }.getOrDefault(false)
        if (ok) state.value = empty
        return ok
    }

    companion object {
        private const val FILE = "keyboard/learned.json"
        private const val SEALED = "keyboard/learned.kenc"
        private const val KEY_ALIAS = "kotomo_learned"

        @Volatile private var instance: MixedLearning? = null

        /** Returns the process's store, reading the file on first use (never on a key). */
        fun get(context: Context): MixedLearning = instance ?: synchronized(this) {
            val dir = context.applicationContext.filesDir
            instance ?: MixedLearning(File(dir, FILE), File(dir, SEALED), ::keystoreKey).also { instance = it }
        }

        /**
         * Returns the learned readings' AES-256-GCM key from the Android Keystore, creating it
         * when missing; the key never leaves the Keystore.
         */
        private fun keystoreKey(): SecretKey {
            val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (keystore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
