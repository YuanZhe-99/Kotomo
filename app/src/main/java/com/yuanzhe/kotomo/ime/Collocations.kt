package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Snapshot
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Read-only memory-mapped reader for `collocations.kcol` (`"KCOL"` v1, built by
 * `tool/BuildCollocations.java`), used for single-language contextual reranking (T10-C01, T10-C04)
 * and high-confidence next-word prediction on empty composition (T10-N01).
 *
 * Notes: zero disk I/O after [open]; lookups run in O(log P) via unsigned UTF-8 binary search.
 */
internal class Collocations private constructor(
    private val buf: ByteBuffer,
    private val prefixCount: Int,
    private val entryCount: Int,
    private val entriesBase: Int,
    private val stringsBase: Int,
    private val stringsSize: Int,
) {
    /** One static collocation entry returned by [topAfter]. */
    data class Match(val text: String, val weight: Int, val lang: Int)

    /** Returns the collocation weight (1..255) for [next] after [prefix], or 0 when absent. */
    fun lookup(prefix: String, next: String, langFilter: Int = -1): Int {
        if (prefixCount == 0 || prefix.isEmpty() || next.isEmpty()) return 0
        val idx = findPrefix(prefix.toByteArray(Charsets.UTF_8))
        if (idx < 0) return 0
        val pPos = HEADER_SIZE + idx * PREFIX_SIZE
        val count = buf.getShort(pPos + 6).toInt() and 0xffff
        val first = buf.getInt(pPos + 8)
        if (first < 0 || first + count > entryCount) return 0
        val target = next.toByteArray(Charsets.UTF_8)
        for (i in 0 until count) {
            val ePos = entriesBase + (first + i) * ENTRY_SIZE
            val lang = buf.get(ePos + 7).toInt() and 0xff
            if (langFilter >= 0 && lang != langFilter) continue
            val off = buf.getInt(ePos)
            val len = buf.getShort(ePos + 4).toInt() and 0xffff
            if (len == target.size && equalsUtf8(off, target)) {
                return buf.get(ePos + 6).toInt() and 0xff
            }
        }
        return 0
    }

    /** Returns up to [limit] strongest entries after [prefix] whose weight is at least [minWeight]. */
    fun topAfter(prefix: String, limit: Int = 5, minWeight: Int = 140, langFilter: Int = -1): List<Match> {
        if (prefixCount == 0 || prefix.isEmpty() || limit <= 0) return emptyList()
        val idx = findPrefix(prefix.toByteArray(Charsets.UTF_8))
        if (idx < 0) return emptyList()
        val pPos = HEADER_SIZE + idx * PREFIX_SIZE
        val count = buf.getShort(pPos + 6).toInt() and 0xffff
        val first = buf.getInt(pPos + 8)
        if (first < 0 || first + count > entryCount) return emptyList()
        val out = ArrayList<Match>(limit.coerceAtMost(count))
        for (i in 0 until count) {
            val ePos = entriesBase + (first + i) * ENTRY_SIZE
            val weight = buf.get(ePos + 6).toInt() and 0xff
            if (weight < minWeight) break // entries are sorted descending by weight
            val lang = buf.get(ePos + 7).toInt() and 0xff
            if (langFilter >= 0 && lang != langFilter) continue
            val off = buf.getInt(ePos)
            val len = buf.getShort(ePos + 4).toInt() and 0xffff
            if (off < 0 || off + len > stringsSize) continue
            val bytes = ByteArray(len)
            for (k in 0 until len) bytes[k] = buf.get(stringsBase + off + k)
            out += Match(String(bytes, Charsets.UTF_8), weight, lang)
            if (out.size == limit) break
        }
        return out
    }

    private fun findPrefix(key: ByteArray): Int {
        var lo = 0
        var hi = prefixCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val pPos = HEADER_SIZE + mid * PREFIX_SIZE
            val off = buf.getInt(pPos)
            val len = buf.getShort(pPos + 4).toInt() and 0xffff
            val cmp = compareUtf8(off, len, key)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid
                else -> return mid
            }
        }
        return -1
    }

    private fun compareUtf8(off: Int, len: Int, key: ByteArray): Int {
        if (off < 0 || off + len > stringsSize) return -1
        val n = minOf(len, key.size)
        for (i in 0 until n) {
            val a = buf.get(stringsBase + off + i).toInt() and 0xff
            val b = key[i].toInt() and 0xff
            if (a != b) return a - b
        }
        return len - key.size
    }

    private fun equalsUtf8(off: Int, target: ByteArray): Boolean {
        if (off < 0 || off + target.size > stringsSize) return false
        for (i in target.indices) {
            if (buf.get(stringsBase + off + i) != target[i]) return false
        }
        return true
    }

    companion object {
        const val ASSET_NAME = "collocations.kcol"
        const val LANG_ZH = 0
        const val LANG_JA = 1
        private const val HEADER_SIZE = 20
        private const val PREFIX_SIZE = 12
        private const val ENTRY_SIZE = 8
        private const val VERSION = 1

        /** Maps [file] at `[offset, offset + length)` (length 0 = rest of file), or returns null if invalid. */
        fun open(file: File, offset: Long = 0L, length: Long = 0L): Collocations? = runCatching {
            if (!file.isFile) return null
            RandomAccessFile(file, "r").use { raf ->
                val size = if (length == 0L) raf.length() - offset else length
                if (offset < 0L || size < HEADER_SIZE || offset + size > raf.length()) return null
                val mapped = raf.channel.map(FileChannel.MapMode.READ_ONLY, offset, size)
                fromBuffer(mapped)
            }
        }.getOrNull()

        /** Parses a `KCOL` v1 index from [buffer], or returns null when magic/version/size mismatch. */
        fun fromBuffer(buffer: ByteBuffer): Collocations? {
            val buf = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val size = buf.remaining()
            if (size < HEADER_SIZE) return null
            if (buf.get(0) != 'K'.code.toByte() || buf.get(1) != 'C'.code.toByte() ||
                buf.get(2) != 'O'.code.toByte() || buf.get(3) != 'L'.code.toByte()
            ) return null
            if ((buf.getShort(4).toInt() and 0xffff) != VERSION) return null
            val pCnt = buf.getInt(8)
            val eCnt = buf.getInt(12)
            val sBytes = buf.getInt(16)
            if (pCnt < 0 || eCnt < 0 || sBytes < 0) return null
            val pBytes = pCnt.toLong() * PREFIX_SIZE
            val eBytes = eCnt.toLong() * ENTRY_SIZE
            if (HEADER_SIZE + pBytes + eBytes + sBytes != size.toLong()) return null
            val entriesBase = HEADER_SIZE + pBytes.toInt()
            return Collocations(buf, pCnt, eCnt, entriesBase, entriesBase + eBytes.toInt(), sBytes)
        }

        /**
         * Stable-reranks the leading window of [items] using static [collocations] and optional
         * ephemeral [inFieldCount] after [context] (T10-C01, T10-C04), preserving original engine
         * indices and optionally keeping index 0 fixed ([protectFirst]).
         */
        fun <T> rerank(
            collocations: Collocations?,
            items: List<T>,
            context: String,
            langFilter: Int,
            textOf: (T) -> String,
            inFieldCount: (String) -> Int = { 0 },
            protectFirst: Boolean = false,
            lookupKeys: List<String>? = null,
        ): List<T> {
            val start = if (protectFirst) 1 else 0
            if (items.size - start <= 1 || context.isEmpty() || ContextTracker.endsSentence(context)) return items
            val keys = lookupKeys ?: ContextTracker().apply { seed(context) }.currentLookupKeys()
            if (keys.isEmpty()) return items
            val tail = items.subList(start, items.size)
            val window = minOf(tail.size, Candidates.CHINESE_LIMIT + 2)
            var anyBoost = false
            val scored = ArrayList<Pair<T, Int>>(window)
            for (i in 0 until window) {
                val t = textOf(tail[i])
                var w = 0
                if (collocations != null && langFilter >= 0) {
                    for (k in keys) w = maxOf(w, collocations.lookup(k, t, langFilter))
                }
                val bonus = (if (w >= 60) minOf(w * 2, 400) else 0) + minOf(inFieldCount(t) * 180, 500)
                if (bonus > 0) anyBoost = true
                val distance = if (w >= 200) minOf(i * 30, 240 + i * 4) else i * 30
                scored += tail[i] to (distance - bonus)
            }
            if (!anyBoost) return items
            scored.sortBy { it.second } // List.sortBy is TimSort (stable on ties)
            val out = ArrayList<T>(items.size)
            if (protectFirst) out += items[0]
            for (p in scored) out += p.first
            for (i in window until tail.size) out += tail[i]
            return out
        }

        /**
         * Stable-reranks whole-sentence Mixed candidates within the leading window using ephemeral
         * in-field co-occurrence counts after [context] (Q12-E, T10-Q08, T10-C04), strictly keeping
         * each item's snapshot index paired with its text (T09-P04), never promoting prefixes above
         * whole sentences (T09-P01), never touching emoji/raw fallback slots, and keeping a user-
         * pinned slot-0 candidate fixed.
         */
        fun rerankMixed(
            items: List<Pair<String, Int>>,
            snapshot: Snapshot,
            context: String,
            inFieldCount: (String) -> Int,
            lookupKeys: List<String>? = null,
            manualRank: (String) -> LearnedRank? = { null },
        ): List<Pair<String, Int>> {
            if (items.size <= 1 || context.isEmpty() || ContextTracker.endsSentence(context)) return items
            val keys = lookupKeys ?: ContextTracker().apply { seed(context) }.currentLookupKeys()
            if (keys.isEmpty()) return items
            val window = minOf(items.size, 32)
            val slots = ArrayList<Int>(window)
            val scored = ArrayList<Pair<Pair<String, Int>, Int>>(window)
            var anyBoost = false
            for (i in 0 until window) {
                val entry = items[i]
                val snapIdx = entry.second
                if (snapIdx < 0) continue
                val cand = snapshot.candidates.getOrNull(snapIdx) ?: continue
                if (!cand.sentence || cand.fuzzy || cand.pieces.firstOrNull()?.locked == true) continue
                // Preserve a user-pinned top candidate at slot 0.
                if (i == 0 && cand.learned && cand.cost <= -5000) continue
                if (manualRank(cand.text)?.let { it != LearnedRank.NORMAL } == true) continue
                val cWhole = inFieldCount(cand.text)
                val cHead = cand.pieces.firstOrNull()?.takeIf { !it.locked }?.let { inFieldCount(it.text) } ?: 0
                val count = maxOf(cWhole, cHead)
                val bonus = when (count) {
                    0 -> 0
                    1 -> 60
                    else -> minOf(240 * count, 900)
                }
                if (bonus > 0) anyBoost = true
                slots += i
                scored += entry to (slots.size * 30 - bonus)
            }
            if (!anyBoost || slots.size <= 1) return items
            scored.sortBy { it.second }
            val out = items.toMutableList()
            for (k in slots.indices) out[slots[k]] = scored[k].first
            return out
        }

        /**
         * Collects up to [limit] high-confidence next-word continuations right after a confirmed
         * commit (T10-N01, PLAN §9.11): repeated ephemeral [inField] pairs first, then static
         * [collocations] matching [lastCommitted] with weight at least [minWeight], skipping
         * blanks, punctuation-only strings, self-repeats, and items already in [existing].
         */
        fun suggestNextWords(
            collocations: Collocations?,
            inField: List<String>,
            lastCommitted: String,
            langFilter: Int,
            existing: List<String> = emptyList(),
            limit: Int = 4,
            minWeight: Int = 200,
        ): List<String> {
            val key = lastCommitted.trim()
            if (limit <= 0 || key.isEmpty() || ContextTracker.endsSentence(key)) return emptyList()
            val out = ArrayList<String>(limit)
            val seen = HashSet<String>(existing.size + limit)
            for (e in existing) seen += e
            fun add(word: String): Boolean {
                val w = word.trim()
                if (w.isEmpty() || w == key || w in seen) return false
                if (w.all { it.isWhitespace() || it in ".。!！?？,，、;；:：()（）[]{}\"'" }) return false
                seen += w
                out += w
                return out.size >= limit
            }
            for (w in inField) if (add(w)) return out
            if (collocations != null) {
                val prefix = if (key.length <= 2) key else ContextTracker.extractLastToken(key)
                for (m in collocations.topAfter(prefix, limit = limit * 2, minWeight = minWeight, langFilter = langFilter)) {
                    if (add(m.text)) return out
                }
            }
            return out
        }
    }
}
