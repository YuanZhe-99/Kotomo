package com.yuanzhe.kotomo.ime

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Read-only binary index (`jp_dict.kdic`, magic `"KJPD"` v1) for Kotomo's built-in Japanese
 * dictionary, providing sub-millisecond O(log N) lookup by kanji lemma, surface variant, or kana
 * reading without heap-allocating the whole dictionary.
 *
 * Notes: binary buffer lookups use positional reads on [ByteBuffer], so concurrent lookups across
 * threads do not contend on mutable buffer positions.
 */
class JapaneseDict private constructor(private val buf: ByteBuffer) {
    /** One kana reading for a dictionary entry together with its NHK/OJAD pitch accent nuclei. */
    data class Reading(
        val kana: String,
        val pitches: List<Int>,
        val primary: Boolean,
    )

    /** One bilingual (Chinese primary + English secondary) definition sense, optionally scoped to specific readings. */
    data class Sense(
        val zh: String,
        val en: String,
        val readings: List<String>,
    )

    /** Full Japanese dictionary entry decoded from `jp_dict.kdic`. */
    data class Entry(
        val lemma: String,
        val pos: String,
        val transitivity: String,
        val readings: List<Reading>,
        val senses: List<Sense>,
    ) {
        /**
         * Returns the reading matching [hintKana] if present, otherwise the marked primary reading or
         * the first reading in the entry.
         */
        fun preferredReading(hintKana: String = ""): Reading? {
            val hira = toHiragana(hintKana.trim())
            if (hira.isNotEmpty()) {
                readings.firstOrNull { toHiragana(it.kana) == hira }?.let { return it }
            }
            return readings.firstOrNull { it.primary } ?: readings.firstOrNull()
        }

        /**
         * Returns senses applicable to [kana] (all general senses plus senses tagged with [kana]),
         * falling back to all senses when reading-specific filtering leaves none.
         */
        fun sensesFor(kana: String): List<Sense> {
            val hira = toHiragana(kana.trim())
            if (hira.isEmpty()) return senses
            val filtered = senses.filter { s ->
                s.readings.isEmpty() || s.readings.any { toHiragana(it) == hira }
            }
            return filtered.ifEmpty { senses }
        }

        /** Returns a concise single-line Chinese gloss summary for [kana] (or primary reading). */
        fun summaryZh(kana: String = ""): String {
            val targetKana = preferredReading(kana)?.kana ?: kana
            return sensesFor(targetKana)
                .map { it.zh.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("；")
        }

        /** Returns a concise single-line English gloss summary for [kana] (or primary reading). */
        fun summaryEn(kana: String = ""): String {
            val targetKana = preferredReading(kana)?.kana ?: kana
            return sensesFor(targetKana)
                .map { it.en.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("; ")
        }

        /** Returns a concise single-line summary for [kana], preferring Chinese and falling back to English. */
        fun summary(kana: String = ""): String = summaryZh(kana).ifEmpty { summaryEn(kana) }
    }

    /** One named read-only Japanese reference dictionary layer in a lookup stack. */
    data class DictLayer(
        val id: String,
        val title: String,
        val dict: JapaneseDict,
        val builtIn: Boolean = false,
    )

    /** One matched [Entry] annotated with the dictionary layer it came from. */
    data class LayeredEntry(
        val sourceId: String,
        val sourceTitle: String,
        val builtIn: Boolean,
        val entry: Entry,
    )

    /**
     * Ordered stack of read-only [JapaneseDict] layers (user-installed reference dictionaries +
     * optional built-in dictionary).
     *
     * Notes: lookups query each layer in priority order, merge pitch accent nuclei across layers
     * (including pure pitch-accent layers such as Yomitan `term_meta_bank`), and omit pitch-only
     * records when at least one gloss-bearing entry exists.
     */
    class JapaneseDictStack(val layers: List<DictLayer>) {
        /** Whether this stack holds zero open dictionaries. */
        val isEmpty: Boolean get() = layers.isEmpty()

        /** Keeps spelling aliases and pitch supplements, excluding glosses found only by a kanji word's reading. */
        fun lookup(surface: String, reading: String = ""): List<LayeredEntry> {
            if (layers.isEmpty()) return emptyList()
            val cleanSurface = surface.trim()
            val hiraReading = toHiragana(reading.trim())
            val spelled = cleanSurface.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }
            val raw = ArrayList<LayeredEntry>()
            for (layer in layers) {
                val matches = layer.dict.lookup(cleanSurface, hiraReading, pitchOnlyFallback = spelled)
                for (entry in matches) {
                    raw += LayeredEntry(layer.id, layer.title, layer.builtIn, entry)
                }
            }
            if (raw.isEmpty()) return emptyList()

            val byLemmaAndKana = HashMap<Pair<String, String>, List<Int>>()
            val bySurfaceAndKana = HashMap<String, List<Int>>()
            val pitchOnlyByKana = HashMap<String, List<Int>>()

            for (hit in raw) {
                val e = hit.entry
                val surfaceMatch = cleanSurface.isNotEmpty() && e.lemma == cleanSurface
                for (r in e.readings) {
                    if (r.pitches.isEmpty()) continue
                    val hira = toHiragana(r.kana)
                    byLemmaAndKana.putIfAbsent(e.lemma to hira, r.pitches)
                    if (surfaceMatch) {
                        bySurfaceAndKana.putIfAbsent(hira, r.pitches)
                    }
                    if (e.senses.isEmpty()) {
                        pitchOnlyByKana.putIfAbsent(hira, r.pitches)
                    }
                }
            }

            val enriched = raw.map { hit ->
                val e = hit.entry
                var changed = false
                val mergedReadings = e.readings.map { r ->
                    if (r.pitches.isNotEmpty()) {
                        r
                    } else {
                        val hira = toHiragana(r.kana)
                        val found = byLemmaAndKana[e.lemma to hira]
                            ?: bySurfaceAndKana[hira]
                            ?: pitchOnlyByKana[hira]
                        if (found != null && found.isNotEmpty()) {
                            changed = true
                            r.copy(pitches = found)
                        } else {
                            r
                        }
                    }
                }
                if (changed) hit.copy(entry = e.copy(readings = mergedReadings)) else hit
            }

            val glossBearing = enriched.filter { it.entry.senses.isNotEmpty() }
            return glossBearing.ifEmpty { enriched }
        }

        companion object {
            const val BUILTIN_ID = "builtin"

            /** Wraps a single nullable [dict] (typically built-in `jp_dict.kdic`) into a stack. */
            fun single(dict: JapaneseDict?, title: String = ""): JapaneseDictStack =
                if (dict == null) {
                    JapaneseDictStack(emptyList())
                } else {
                    JapaneseDictStack(listOf(DictLayer(BUILTIN_ID, title, dict, builtIn = true)))
                }

            /** Returns the first non-empty Chinese summary across [hits], falling back to English. */
            fun bestSummary(hits: List<LayeredEntry>, kana: String = ""): String {
                for (hit in hits) {
                    val zh = hit.entry.summaryZh(kana)
                    if (zh.isNotEmpty()) return zh
                }
                for (hit in hits) {
                    val en = hit.entry.summaryEn(kana)
                    if (en.isNotEmpty()) return en
                }
                return ""
            }

            /**
             * Selects the best reading across [hits] for [hintKana], preferring an entry carrying
             * non-empty pitch accent nuclei.
             */
            fun preferredReading(hits: List<LayeredEntry>, hintKana: String = ""): Reading? {
                val hira = toHiragana(hintKana.trim())
                if (hira.isNotEmpty()) {
                    for (hit in hits) {
                        val match = hit.entry.readings.firstOrNull {
                            toHiragana(it.kana) == hira && it.pitches.isNotEmpty()
                        }
                        if (match != null) return match
                    }
                }
                for (hit in hits) {
                    val pref = hit.entry.preferredReading(hintKana)
                    if (pref != null && pref.pitches.isNotEmpty()) return pref
                }
                return hits.firstOrNull()?.entry?.preferredReading(hintKana)
            }
        }
    }

    private val entryCount: Int = buf.getInt(8)
    private val indexCount: Int = buf.getInt(12)
    private val indexOffset: Int = buf.getInt(16)
    private val keysOffset: Int = buf.getInt(20)
    private val postingsOffset: Int = buf.getInt(24)
    private val recordsOffset: Int = buf.getInt(28)

    /** Total dictionary entries stored in this index. */
    val size: Int get() = entryCount

    /**
     * Looks up entries matching [surface] or fallback [reading] (including katakana -> hiragana
     * normalization). Entries whose reading matches [reading] are prioritized first. With
     * [pitchOnlyFallback], a miss on the spelling can contribute pitch but never another word's definition.
     */
    fun lookup(surface: String, reading: String = "", pitchOnlyFallback: Boolean = false): List<Entry> {
        val cleanSurface = surface.trim()
        val cleanReading = toHiragana(reading.trim())
        val rawHits = when {
            cleanSurface.isNotEmpty() -> {
                val direct = lookupExact(cleanSurface)
                if (direct.isNotEmpty()) {
                    direct
                } else {
                    val hiraSurface = toHiragana(cleanSurface)
                    val hiraHits = if (hiraSurface != cleanSurface) lookupExact(hiraSurface) else emptyList()
                    if (hiraHits.isNotEmpty()) {
                        hiraHits
                    } else if (cleanReading.isNotEmpty() && cleanReading != hiraSurface) {
                        val fallback = lookupExact(cleanReading)
                        if (pitchOnlyFallback) fallback.filter { it.senses.isEmpty() } else fallback
                    } else {
                        emptyList()
                    }
                }
            }
            cleanReading.isNotEmpty() -> lookupExact(cleanReading)
            else -> emptyList()
        }
        if (rawHits.size <= 1 || cleanReading.isEmpty()) return rawHits
        return rawHits.sortedBy { entry ->
            when {
                entry.readings.any { toHiragana(it.kana) == cleanReading } &&
                    (cleanSurface.isEmpty() || entry.lemma == cleanSurface) -> 0
                entry.readings.any { toHiragana(it.kana) == cleanReading } -> 1
                entry.lemma == cleanSurface -> 2
                else -> 3
            }
        }
    }

    /** Binary-searches the sorted UTF-8 key table for exact match on [key]. */
    fun lookupExact(key: String, limit: Int = 65535): List<Entry> {
        if (key.isEmpty() || indexCount <= 0) return emptyList()
        val target = key.toByteArray(Charsets.UTF_8)
        var lo = 0
        var hi = indexCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareKeyAt(mid, target)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid - 1
                else -> return readPostings(mid, limit)
            }
        }
        return emptyList()
    }

    /** Finds a bounded set of completions in the sorted English input index. */
    internal fun completions(prefix: String, limit: Int): List<Entry> {
        if (prefix.length < 3 || limit <= 0) return emptyList()
        val target = prefix.toByteArray()
        var lo = 0
        var hi = indexCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compareKeyAt(mid, target) < 0) lo = mid + 1 else hi = mid
        }
        val result = ArrayList<Entry>(limit)
        val end = minOf(indexCount, lo + limit)
        while (lo < end && result.size < limit && compareKeyAt(lo, target, prefix = true) == 0) {
            result.addAll(readPostings(lo++, limit - result.size))
        }
        return result
    }

    /** Compares unsigned UTF-8 bytes, optionally stopping after the matched prefix. */
    private fun compareKeyAt(slot: Int, target: ByteArray, prefix: Boolean = false): Int {
        val slotPos = indexOffset + slot * INDEX_SLOT_BYTES
        val keyRelOffset = buf.getInt(slotPos)
        val keyByteLen = buf.getShort(slotPos + 4).toInt() and 0xFFFF
        val absStart = keysOffset + keyRelOffset
        if (keyRelOffset < 0 || absStart < keysOffset || absStart + keyByteLen > postingsOffset) {
            return -1
        }
        val limit = minOf(keyByteLen, target.size)
        for (i in 0 until limit) {
            val a = buf.get(absStart + i).toInt() and 0xFF
            val b = target[i].toInt() and 0xFF
            if (a != b) return a - b
        }
        return if (prefix && keyByteLen >= target.size) 0 else keyByteLen - target.size
    }

    private fun readPostings(slot: Int, limit: Int): List<Entry> {
        val slotPos = indexOffset + slot * INDEX_SLOT_BYTES
        val count = buf.getShort(slotPos + 6).toInt() and 0xFFFF
        val postingStartIndex = buf.getInt(slotPos + 8)
        if (count == 0 || postingStartIndex < 0) return emptyList()
        val postingsStartByte = postingsOffset + postingStartIndex * 4
        if (postingsStartByte < postingsOffset || postingsStartByte + count * 4 > recordsOffset) {
            return emptyList()
        }
        val out = ArrayList<Entry>(minOf(count, limit))
        for (i in 0 until minOf(count, limit)) {
            val entryRelOffset = buf.getInt(postingsStartByte + i * 4)
            readRecord(entryRelOffset)?.let { out += it }
        }
        return out
    }

    private fun readRecord(entryRelOffset: Int): Entry? {
        val absStart = recordsOffset + entryRelOffset
        if (entryRelOffset < 0 || absStart < recordsOffset || absStart >= buf.limit()) return null
        return runCatching {
            val cur = Cursor(buf, absStart)
            val lemma = cur.str()
            val pos = cur.str()
            val transitivity = cur.str()
            val readingCount = cur.u8()
            val readings = ArrayList<Reading>(readingCount)
            for (r in 0 until readingCount) {
                val kana = cur.str()
                val primary = cur.u8() != 0
                val pitchCount = cur.u8()
                val pitches = ArrayList<Int>(pitchCount)
                for (p in 0 until pitchCount) {
                    pitches += cur.u8()
                }
                readings += Reading(kana = kana, pitches = pitches, primary = primary)
            }
            val senseCount = cur.u16()
            val senses = ArrayList<Sense>(senseCount)
            for (s in 0 until senseCount) {
                val zh = cur.str()
                val en = cur.str()
                val sReadCount = cur.u8()
                val sReadings = ArrayList<String>(sReadCount)
                for (sr in 0 until sReadCount) {
                    sReadings += cur.str()
                }
                senses += Sense(zh = zh, en = en, readings = sReadings)
            }
            Entry(
                lemma = lemma,
                pos = pos,
                transitivity = transitivity,
                readings = readings,
                senses = senses,
            )
        }.getOrNull()
    }

    private class Cursor(private val buf: ByteBuffer, private var pos: Int) {
        fun u8(): Int = buf.get(pos++).toInt() and 0xFF
        fun u16(): Int {
            val v = buf.getShort(pos).toInt() and 0xFFFF
            pos += 2
            return v
        }
        fun str(): String {
            val len = u16()
            val bytes = ByteArray(len)
            for (i in 0 until len) bytes[i] = buf.get(pos + i)
            pos += len
            return String(bytes, Charsets.UTF_8)
        }
    }

    companion object {
        private const val ASSET_NAME = "jp_dict.kdic"
        private const val HEADER_BYTES = 32
        private const val INDEX_SLOT_BYTES = 12
        private const val FORMAT_VERSION = 1

        /**
         * Opens a memory-mapped dictionary from [assetName] inside APK assets, falling back to an
         * in-memory buffer when the asset is compressed or opened under instrumentation shadows.
         */
        fun openAsset(context: Context, assetName: String = ASSET_NAME): JapaneseDict? {
            val mapped = runCatching {
                context.assets.openFd(assetName).use { afd ->
                    FileInputStream(afd.fileDescriptor).channel.use { ch ->
                        ch.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
                    }
                }
            }.getOrNull()?.let { fromBuffer(it) }
            if (mapped != null) return mapped

            val bytes = runCatching {
                context.assets.open(assetName).use { it.readBytes() }
            }.getOrNull() ?: return null
            return openBytes(bytes)
        }

        /** Memory-maps a `jp_dict.kdic` binary from [file], returning null if invalid or unreadable. */
        fun open(file: File): JapaneseDict? {
            if (!file.isFile || file.length() < HEADER_BYTES) return null
            val mapped = runCatching {
                FileInputStream(file).channel.use { ch ->
                    ch.map(FileChannel.MapMode.READ_ONLY, 0L, ch.size())
                }
            }.getOrNull() ?: return null
            return fromBuffer(mapped)
        }

        /** Wraps raw `.kdic` [bytes], returning null if header magic or layout bounds fail checks. */
        fun openBytes(bytes: ByteArray): JapaneseDict? = fromBuffer(ByteBuffer.wrap(bytes))

        private fun fromBuffer(raw: ByteBuffer): JapaneseDict? {
            val buf = raw.duplicate().order(ByteOrder.BIG_ENDIAN)
            if (buf.limit() < HEADER_BYTES) return null
            if (buf.get(0) != 'K'.code.toByte() ||
                buf.get(1) != 'J'.code.toByte() ||
                buf.get(2) != 'P'.code.toByte() ||
                buf.get(3) != 'D'.code.toByte()
            ) {
                return null
            }
            val version = buf.getInt(4)
            if (version != FORMAT_VERSION) return null
            val entryCount = buf.getInt(8)
            val indexCount = buf.getInt(12)
            val indexOffset = buf.getInt(16)
            val keysOffset = buf.getInt(20)
            val postingsOffset = buf.getInt(24)
            val recordsOffset = buf.getInt(28)
            if (entryCount < 0 || indexCount < 0) return null
            if (indexOffset < HEADER_BYTES) return null
            val indexBytes = indexCount.toLong() * INDEX_SLOT_BYTES
            if (indexOffset + indexBytes > keysOffset.toLong()) return null
            if (keysOffset > postingsOffset || postingsOffset > recordsOffset || recordsOffset > buf.limit()) {
                return null
            }
            return JapaneseDict(buf)
        }

        /** Normalizes katakana characters in [text] to hiragana for canonical reading lookup. */
        internal fun toHiragana(text: String): String {
            var needsChange = false
            for (ch in text) {
                if (ch in '\u30A1'..'\u30F6') {
                    needsChange = true
                    break
                }
            }
            if (!needsChange) return text
            val sb = StringBuilder(text.length)
            for (ch in text) {
                sb.append(if (ch in '\u30A1'..'\u30F6') (ch.code - 0x60).toChar() else ch)
            }
            return sb.toString()
        }
    }
}
