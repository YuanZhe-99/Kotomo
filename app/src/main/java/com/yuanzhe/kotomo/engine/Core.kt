package com.yuanzhe.kotomo.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The app's one facade over the mixed-input coordinator in `libkotomo_core.so` (core/mixed): a
 * request goes in, a [Snapshot] comes out, one JNI crossing per key
 * (doc/en-us/engine-contract.md, contract version [Snapshot.VERSION]).
 *
 * The coordinator links no engine: [open] hands it the function tables of librime, Mozc and the
 * English core, read from their own libraries, so it calls them without another JNI crossing.
 *
 * Notes: not thread-safe; only the engine thread calls it (AGENTS.md, "The key path"). It shares
 * librime's one session: a conversion replaces and clears that session's composition, so a
 * Chinese-mode composition must not be open at the same time. Nothing here learns. Close it
 * before closing the [Mozc] or [English] it was opened with.
 */
class Core private constructor(private var handle: Long) : AutoCloseable {
    /** Synchronizes cross-thread [cancel] against engine-thread [close] without touching [call]. */
    private val closeLock = Any()

    /** Holds the switches and language preferences of one request, with Mixed mode's defaults. */
    data class Options(
        /** 0 conservative, 1 balanced, 2 aggressive (PLAN §2.3). */
        val level: Int = 1,
        /** Offers kanji readings and kanji equivalents of Chinese words. */
        val pinyinToJapanese: Boolean = true,
        val englishToKanji: Boolean = true,
        val englishToKatakana: Boolean = true,
        /** False: a cross-language word is offered only when it is the whole composition. */
        val wholeSentence: Boolean = true,
        /** The field must leave no trace: Mozc converts incognito. */
        val incognito: Boolean = false,
        /** A pinyin syllable may be typed by its initial alone (`tq` → 天气). */
        val abbreviation: Boolean = true,
        /** The Japanese fuzzy rules in force (bits of the contract's rule list, feedback B4); none by default. */
        val japaneseFuzzy: Int = 0,
        /** Slider values relative to a common reference of 60, in Chinese, Japanese, English order. */
        val chineseWeight: Int = preference(70),
        val japaneseWeight: Int = 0,
        val englishWeight: Int = 0,
        /** Whether candidates written in each language are wanted; Japanese mode asks for Japanese only. */
        val chinese: Boolean = true,
        val japanese: Boolean = true,
        val english: Boolean = true,
        /** Allows one exact pinyin repair during refinement without enabling any fuzzy reading. */
        val pinyinCorrection: Boolean = true,
        /** Offers attested katakana equivalents independently of the kanji switch. */
        val pinyinToKatakana: Boolean = true,
    ) {
        /** Encodes the independent conversion switches in the native options request. */
        internal fun switches(): Int = (if (pinyinToJapanese) 1 else 0) or
            (if (englishToKanji) 2 else 0) or (if (englishToKatakana) 4 else 0) or
            (if (wholeSentence) 8 else 0) or (if (incognito) 16 else 0) or
            (if (abbreviation) 32 else 0) or (if (pinyinCorrection) 64 else 0) or
            (if (pinyinToKatakana) 128 else 0)

        companion object {
            /** Gives every slider the same response, gentle near 60 and stronger at the ends. */
            fun preference(slider: Int): Int {
                val offset = slider - 60
                return offset * (30 + kotlin.math.abs(offset)) / 80
            }
        }
    }

    /** The number of entries of the cross-language lexicon in use; 0 without one. */
    val lexiconEntries: Int get() = nativeEntries(checkOpen())

    /** Replaces the whole composition with [composition] (a mode switch hands its letters over). */
    fun set(generation: Long, composition: String): Snapshot? =
        call(generation, SET) { it.string(composition.take(MAX_COMPOSITION)) }

    /**
     * Types one character: a letter, or a space or apostrophe as a boundary hint; anything else
     * changes nothing.
     * Inputs: [x] and [y], where the key was touched in the English engine's layout space
     * ([English.touchPoint]), or [NO_COORDINATE].
     */
    fun key(generation: Long, char: Char, x: Int = NO_COORDINATE, y: Int = NO_COORDINATE): Snapshot? =
        call(generation, KEY) { it.putInt(char.code).putShort(x.toShort()).putShort(y.toShort()) }

    /** Deletes the last character of the composition. */
    fun backspace(generation: Long): Snapshot? = call(generation, BACKSPACE) {}

    /** Drops the composition without committing. */
    fun clear(generation: Long): Snapshot? = call(generation, CLEAR) {}

    /** Sets the level, the cross-language switches, the target languages, the weights and the field's privacy. */
    fun options(generation: Long, options: Options): Snapshot? = call(generation, OPTIONS) {
        val switches = options.switches()
        val targets = (if (options.chinese) 1 else 0) or (if (options.japanese) 2 else 0) or (if (options.english) 4 else 0)
        it.put(options.level.coerceIn(0, 2).toByte()).put(switches.toByte()).put(targets.toByte())
        for (weight in intArrayOf(options.chineseWeight, options.japaneseWeight, options.englishWeight)) {
            it.put(weight.coerceIn(-100, 100).toByte())
        }
        it.putShort((options.japaneseFuzzy and FUZZY_ALL).toShort())
    }

    /**
     * Tells the engine the text before the cursor: candidates in that text's language cost a
     * little less (PLAN §9.7).
     * Notes: the caller never sends it for a sensitive field (PLAN §14); it is kept in memory only.
     */
    fun context(generation: Long, before: String): Snapshot? = context(generation, PrecedingText(before))

    /** Replaces text and evidence in one versioned request. No scores survive an empty window. */
    fun context(generation: Long, before: PrecedingText): Snapshot? = call(generation, CONTEXT) {
        val scores = if (before.text.isEmpty()) PrecedingText.EMPTY else before
        it.string(scores.text.takeLast(CONTEXT_CHARS))
            .put(scores.chinese.toByte()).put(scores.japanese.toByte()).put(scores.english.toByte())
    }

    /**
     * Chooses candidate [index] of the snapshot of generation [shown] and [stage] (contract v11).
     * Returns: a snapshot whose [Snapshot.commit] is the candidate's text and whose composition
     * is empty (or holds the unconsumed remainder for a prefix candidate); when [shown] or [stage]
     * is no longer held or has no such candidate, nothing is committed and the composition stays.
     */
    fun select(generation: Long, shown: Long, index: Int, stage: Int = 0): Snapshot? =
        call(generation, SELECT) { it.putLong(shown).put(stage.toByte()).putShort(index.toShort()) }

    /**
     * Lists the readings of the composition's span [begin, end) (PLAN §5.6): the snapshot's
     * candidates stand for that span alone ([Snapshot.focused]). Nothing changes; a span that
     * cuts a locked piece gets the ordinary snapshot instead.
     */
    fun alternatives(generation: Long, begin: Int, end: Int): Snapshot? =
        call(generation, ALTERNATIVES) { it.putShort(begin.toShort()).putShort(end.toShort()) }

    /**
     * Locks the span of the [alternatives] snapshot of generation [shown] to its candidate
     * [index], or to the letters as typed for [AS_TYPED]; the rest converts around it and no
     * later conversion rewrites it.
     */
    fun lock(generation: Long, shown: Long, index: Int): Snapshot? =
        call(generation, LOCK) { it.putLong(shown).putShort(index.toShort()) }

    /** Drops every lock: the raw input converts afresh. */
    fun restore(generation: Long): Snapshot? = call(generation, RESTORE) {}

    /**
     * Locks the composition span [[begin], [end]) to an explicit surface [text], optional
     * hiragana [reading] (for Japanese pieces), and typed language [typed], converting the rest
     * around it.
     */
    fun lockText(generation: Long, begin: Int, end: Int, text: String, reading: String, typed: Lang): Snapshot? =
        call(generation, LOCK_TEXT) {
            it.putShort(begin.toShort())
                .putShort(end.toShort())
                .string(text.take(MAX_COMPOSITION))
                .string(reading.take(MAX_COMPOSITION))
                .put(typed.ordinal.toByte())
        }

    /**
     * Commits the pieces of candidate [index] of the snapshot of generation [shown] and [stage]
     * that end at or before byte [end] of the composition, which must be a piece boundary inside
     * it; the rest stays composed (contract v11).
     */
    fun commitPrefix(generation: Long, shown: Long, index: Int, end: Int, stage: Int = 0): Snapshot? =
        call(generation, COMMIT_PREFIX) { it.putLong(shown).put(stage.toByte()).putShort(index.toShort()).putShort(end.toShort()) }

    /**
     * Takes back the last commit ([select] or [commitPrefix]): the composition and its locks
     * return. Nothing happens once a key was typed after it. The caller removes the committed
     * text from the field.
     */
    fun undo(generation: Long): Snapshot? = call(generation, UNDO) {}

    /**
     * Sets what the person's history adds to the cost of reading the letters [input] (lower
     * case, no delimiters) as [text]: negative for a reading chosen before, positive for a
     * demoted one, [BLOCKED] for one never to offer, 0 to forget it; both strings empty forgets
     * everything (PLAN §9.9).
     * Notes: the engine keeps it in memory only and ignores it for an incognito request.
     */
    fun learn(generation: Long, input: String, text: String, adjust: Int): Snapshot? =
        call(generation, LEARN) { it.string(input.take(MAX_COMPOSITION)).string(text.take(MAX_COMPOSITION)).putShort(adjust.toShort()) }

    /** One entry passed to [learnBatch] (contract v12, `LearnItem` in `core/mixed/request.h`). */
    data class LearnEntry(
        val input: String,
        val text: String,
        val adjust: Int,
        val flags: Int = 0,
        val target: Int = -1,
        val typed: Int = -1,
        val origin: Int = -1,
        val rawPattern: String = "",
        val reading: String = "",
    ) {
        companion object {
            const val FLAG_RECALLABLE = 1
            const val FLAG_PINNED = 2
            const val FLAG_RAW_PATTERN = 4
        }
    }

    /**
     * Applies a batch of learned-reading updates in a single JNI crossing (contract v12, T15-L01).
     * Inputs: [clearFirst] wipes the native index before inserting [entries]; an entry with
     * `adjust == 0` removes that `(input, text)` key. Uses an exact-sized buffer instead of the
     * small fixed request buffer so up to 4096 entries transfer cleanly.
     */
    fun learnBatch(generation: Long, clearFirst: Boolean, entries: List<LearnEntry>): Snapshot? {
        val encoded = entries.take(MAX_LEARN_BATCH).map { e ->
            arrayOf(
                e.input.take(MAX_COMPOSITION).toByteArray(Charsets.UTF_8),
                e.text.take(MAX_COMPOSITION).toByteArray(Charsets.UTF_8),
                e.rawPattern.take(MAX_COMPOSITION).toByteArray(Charsets.UTF_8),
                e.reading.take(MAX_COMPOSITION).toByteArray(Charsets.UTF_8),
            )
        }
        // Header (13) + clearFirst (1) + count (2) + per-entry fixed fields (2+1+1+1+1 = 6) + 4 string lengths (8).
        var total = 16
        for (parts in encoded) total += 14 + parts[0].size + parts[1].size + parts[2].size + parts[3].size
        val buffer = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put('K'.code.toByte()).put('R'.code.toByte()).putShort(Snapshot.VERSION.toShort())
        buffer.putLong(generation).put(LEARN_BATCH.toByte())
        buffer.put(if (clearFirst) 1.toByte() else 0.toByte())
        buffer.putShort(encoded.size.toShort())
        for (i in encoded.indices) {
            val e = entries[i]
            val parts = encoded[i]
            buffer.putShort(parts[0].size.toShort()).put(parts[0])
            buffer.putShort(parts[1].size.toShort()).put(parts[1])
            buffer.putShort(e.adjust.toShort())
            buffer.put(e.flags.toByte())
            buffer.put(e.target.toByte())
            buffer.put(e.typed.toByte())
            buffer.put(e.origin.toByte())
            buffer.putShort(parts[2].size.toShort()).put(parts[2])
            buffer.putShort(parts[3].size.toShort()).put(parts[3])
        }
        return nativeCall(checkOpen(), buffer.array())?.let(Snapshot::decode)
    }

    /**
     * Asks for the later stage of the snapshot of [generation], when that snapshot said
     * [Snapshot.more] (PLAN §5.5): the full list for the same composition, as stage 1 of the
     * same generation. Nothing changes. A short composition says so when its list was cut short:
     * the full list then holds every conversion librime has for it (feedback A9).
     */
    fun refine(generation: Long): Snapshot? = call(generation, REFINE) {}

    /**
     * Signals any in-flight [refine] call on the engine thread to abort cooperatively so newly
     * queued keys are never delayed (PLAN §9.12 Q12-F, T15-Q01).
     * Notes: thread-safe; safe to call from the main/UI thread while the engine thread runs.
     */
    fun cancel() {
        synchronized(closeLock) {
            if (handle != 0L) nativeCancel(handle)
        }
    }

    /** Releases the coordinator and unmaps the lexicon; later calls fail. */
    override fun close() {
        synchronized(closeLock) {
            if (handle != 0L) nativeClose(handle)
            handle = 0
        }
    }

    /** Encodes one request ("KR", version, generation, command, fields) and decodes the answer. */
    private inline fun call(generation: Long, command: Int, fields: (ByteBuffer) -> Unit): Snapshot? {
        val buffer = ByteBuffer.allocate(REQUEST_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put('K'.code.toByte()).put('R'.code.toByte()).putShort(Snapshot.VERSION.toShort())
        buffer.putLong(generation).put(command.toByte())
        fields(buffer)
        return nativeCall(checkOpen(), buffer.array().copyOf(buffer.position()))?.let(Snapshot::decode)
    }

    private fun checkOpen(): Long = handle.also { check(it != 0L) { "Core is closed" } }

    companion object {
        /** Every Japanese fuzzy rule the contract names ([Options.japaneseFuzzy]). */
        const val FUZZY_ALL = 0xfff

        /** Marks a key without a touch position. */
        const val NO_COORDINATE = -1

        /** The longest composition the engine converts, in letters and delimiters. */
        const val MAX_COMPOSITION = 256

        /** How much of the text before the cursor is handed over. */
        private const val CONTEXT_CHARS = 64

        /** Room for the largest request: the header, two strings of the longest composition, spans and flags. */
        private const val REQUEST_BYTES = 16 + 2 * (3 * MAX_COMPOSITION + 2) + 16

        private const val SET = 0
        private const val KEY = 1
        private const val BACKSPACE = 2
        private const val CLEAR = 3
        private const val OPTIONS = 4
        private const val CONTEXT = 5
        private const val SELECT = 6
        private const val ALTERNATIVES = 7
        private const val LOCK = 8
        private const val RESTORE = 9
        private const val COMMIT_PREFIX = 10
        private const val UNDO = 11
        private const val LEARN = 12
        private const val REFINE = 13
        private const val LOCK_TEXT = 14
        private const val LEARN_BATCH = 15

        /** Maximum entries accepted by a single [learnBatch] request (`kMaxLearnBatch`). */
        const val MAX_LEARN_BATCH = 4096

        /** [learn]'s adjustment for a reading that is never offered. */
        const val BLOCKED = 32767

        /** [lock]'s index for keeping the span's letters as typed. */
        const val AS_TYPED = 0xffff

        init {
            System.loadLibrary("kotomo_core")
        }

        /**
         * Opens the coordinator over the engines that are there.
         * Inputs: [rime] whether librime is initialized (its session is process-wide); [mozc] and
         * [english] the open engines, or null; [lexicon] the file that holds the compiled
         * cross-language lexicon at [lexiconOffset] for [lexiconLength] bytes (the rest of the
         * file when 0), or null for none.
         * Returns: null when a library's function table has another version than the coordinator
         * was built for (the libraries of one APK always match).
         * Side effects: loads `libkotomo_core.so` on first use; maps the lexicon read-only.
         */
        fun open(
            rime: Boolean,
            mozc: Mozc?,
            english: English?,
            lexicon: String? = null,
            lexiconOffset: Long = 0,
            lexiconLength: Long = 0,
            collocations: String? = null,
            collocationsOffset: Long = 0,
            collocationsLength: Long = 0,
        ): Core? = nativeOpen(
            if (rime) Rime.api() else 0,
            if (mozc != null) Mozc.api() else 0,
            mozc?.nativeHandle ?: 0,
            if (english != null) English.api() else 0,
            english?.nativeHandle ?: 0,
            lexicon,
            lexiconOffset,
            lexiconLength,
            collocations,
            collocationsOffset,
            collocationsLength,
        ).takeIf { it != 0L }?.let(::Core)

        /** Writes a string as the contract does: a u16 byte length, then UTF-8. */
        private fun ByteBuffer.string(text: String): ByteBuffer {
            val bytes = text.toByteArray(Charsets.UTF_8)
            return putShort(bytes.size.toShort()).put(bytes)
        }

        @JvmStatic
        private external fun nativeOpen(
            rimeApi: Long,
            mozcApi: Long,
            mozcEngine: Long,
            englishApi: Long,
            englishEngine: Long,
            lexiconPath: String?,
            offset: Long,
            length: Long,
            collocationsPath: String?,
            collocationsOffset: Long,
            collocationsLength: Long,
        ): Long

        @JvmStatic private external fun nativeEntries(handle: Long): Int

        @JvmStatic private external fun nativeCall(handle: Long, request: ByteArray): ByteArray?

        @JvmStatic private external fun nativeCancel(handle: Long)

        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
