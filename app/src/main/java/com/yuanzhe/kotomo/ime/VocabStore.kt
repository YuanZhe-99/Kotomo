package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.dictionary.Json
import com.yuanzhe.kotomo.dictionary.list
import com.yuanzhe.kotomo.dictionary.long
import com.yuanzhe.kotomo.dictionary.str
import com.yuanzhe.kotomo.settings.readVersioned
import com.yuanzhe.kotomo.settings.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors

/** One Japanese word saved to the user's local vocabulary bookmark list. */
data class VocabItem(
    val lemma: String,
    val reading: String,
    val pos: String = "",
    val zhSummary: String = "",
    val savedUtcMs: Long = 0L,
    val extra: Map<String, Any?> = emptyMap(),
)

/** Versioned local vocabulary book persisted in `files/keyboard/vocab.json`. */
data class VocabBook(
    val formatVersion: Int = VocabFormat.FORMAT_VERSION,
    val updatedUtcMs: Long = 0L,
    val items: List<VocabItem> = emptyList(),
    val extra: Map<String, Any?> = emptyMap(),
)

/**
 * Serializer and parser for `files/keyboard/vocab.json`, preserving unknown fields and validating
 * `format_version` (`PLAN.md` §2.3, §14).
 */
object VocabFormat {
    const val FORMAT_VERSION = 1

    private val BOOK_KEYS = setOf("format_version", "updated_utc_ms", "items")
    private val ITEM_KEYS = setOf("lemma", "reading", "pos", "zh_summary", "saved_utc_ms")

    /**
     * Parses [text] into a [VocabBook], returning null if JSON is malformed or `format_version` is
     * missing or newer than [FORMAT_VERSION].
     */
    fun parse(text: String): VocabBook? {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { Json.parse(text) }.getOrNull() as? Map<String, Any?> ?: return null
        val version = (root.long("format_version") ?: return null).toInt()
        if (version !in 1..FORMAT_VERSION) return null
        val updated = root.long("updated_utc_ms") ?: 0L
        val items = root.list("items").orEmpty().mapNotNull { raw ->
            @Suppress("UNCHECKED_CAST")
            val m = raw as? Map<String, Any?> ?: return@mapNotNull null
            val lemma = m.str("lemma")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val reading = m.str("reading").orEmpty()
            val pos = m.str("pos").orEmpty()
            val zhSummary = m.str("zh_summary").orEmpty()
            val savedUtcMs = m.long("saved_utc_ms") ?: 0L
            val extra = m.filterKeys { it !in ITEM_KEYS }
            VocabItem(lemma, reading, pos, zhSummary, savedUtcMs, extra)
        }
        val extra = root.filterKeys { it !in BOOK_KEYS }
        return VocabBook(version, updated, items, extra)
    }

    /** Serializes [book] to formatted JSON while preserving [VocabBook.extra] and [VocabItem.extra]. */
    fun write(book: VocabBook): String {
        val out = LinkedHashMap<String, Any?>()
        out["format_version"] = FORMAT_VERSION
        out["updated_utc_ms"] = book.updatedUtcMs
        out["items"] = book.items.map { item ->
            val m = LinkedHashMap<String, Any?>()
            m["lemma"] = item.lemma
            m["reading"] = item.reading
            m["pos"] = item.pos
            m["zh_summary"] = item.zhSummary
            m["saved_utc_ms"] = item.savedUtcMs
            for ((k, v) in item.extra) m.putIfAbsent(k, v)
            m
        }
        for ((k, v) in book.extra) out.putIfAbsent(k, v)
        return Json.write(out, indent = true)
    }
}

/**
 * Local-only vocabulary bookmark store backed by atomic writes to [file].
 *
 * Notes: reads from [items] and [isSaved] are in-memory and never block the main/key path; disk I/O
 * runs asynchronously on a dedicated single-thread executor so save order is strictly preserved.
 */
class VocabStore(
    private val file: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    companion object {
        @Volatile private var shared: VocabStore? = null

        /** Shares a single writer between Settings and every unlocked keyboard display. */
        fun get(context: android.content.Context): VocabStore = shared ?: synchronized(this) {
            shared ?: VocabStore(File(context.applicationContext.filesDir, "keyboard/vocab.json")).also { shared = it }
        }
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "kotomo-vocab").apply { isDaemon = true }
    }
    private val lock = Any()
    private var book = VocabBook()
    private var mutated = false
    private val _items = MutableStateFlow<List<VocabItem>>(emptyList())

    /** Observable list of saved vocabulary items, newest first. */
    val items: StateFlow<List<VocabItem>> = _items.asStateFlow()

    init {
        executor.execute {
            val loaded = readVersioned(file, VocabFormat::parse) ?: return@execute
            synchronized(lock) {
                if (!mutated) {
                    book = loaded
                    _items.value = loaded.items
                }
            }
        }
    }

    /** Returns true if `(lemma, reading)` (or lemma alone when [reading] is blank) is bookmarked. */
    fun isSaved(lemma: String, reading: String = ""): Boolean {
        val cleanLemma = lemma.trim()
        val cleanReading = JapaneseDict.toHiragana(reading.trim())
        if (cleanLemma.isEmpty()) return false
        return _items.value.any { item ->
            item.lemma == cleanLemma &&
                (cleanReading.isEmpty() || JapaneseDict.toHiragana(item.reading) == cleanReading)
        }
    }

    /**
     * Toggles bookmark status for [item], updating memory synchronously and scheduling an atomic
     * disk save. Returns `true` when [item] is now bookmarked, `false` when removed.
     */
    fun toggle(item: VocabItem): Boolean {
        val cleanLemma = item.lemma.trim()
        if (cleanLemma.isEmpty()) return false
        val cleanReading = JapaneseDict.toHiragana(item.reading.trim())
        val savedNow: Boolean
        val snapshot: VocabBook
        synchronized(lock) {
            mutated = true
            val existingIdx = book.items.indexOfFirst {
                it.lemma == cleanLemma &&
                    (cleanReading.isEmpty() || JapaneseDict.toHiragana(it.reading) == cleanReading)
            }
            val nextItems = if (existingIdx >= 0) {
                savedNow = false
                book.items.toMutableList().apply { removeAt(existingIdx) }
            } else {
                savedNow = true
                val normalized = item.copy(
                    lemma = cleanLemma,
                    reading = item.reading.trim().ifEmpty { cleanLemma },
                    savedUtcMs = if (item.savedUtcMs > 0L) item.savedUtcMs else nowMs(),
                )
                listOf(normalized) + book.items
            }
            book = book.copy(
                formatVersion = VocabFormat.FORMAT_VERSION,
                updatedUtcMs = nowMs(),
                items = nextItems,
            )
            _items.value = nextItems
            snapshot = book
        }
        persist(snapshot)
        return savedNow
    }

    /** Removes the saved item identified by ([lemma], [reading]) if present; returns whether removed. */
    fun remove(lemma: String, reading: String = ""): Boolean {
        val cleanLemma = lemma.trim()
        val cleanReading = JapaneseDict.toHiragana(reading.trim())
        val snapshot: VocabBook
        synchronized(lock) {
            val nextItems = book.items.filterNot {
                it.lemma == cleanLemma &&
                    (cleanReading.isEmpty() || JapaneseDict.toHiragana(it.reading) == cleanReading)
            }
            if (nextItems.size == book.items.size) return false
            mutated = true
            book = book.copy(
                formatVersion = VocabFormat.FORMAT_VERSION,
                updatedUtcMs = nowMs(),
                items = nextItems,
            )
            _items.value = nextItems
            snapshot = book
        }
        persist(snapshot)
        return true
    }

    /** Clears all saved vocabulary items and persists the empty book. */
    fun clear() {
        val snapshot: VocabBook
        synchronized(lock) {
            mutated = true
            book = book.copy(
                formatVersion = VocabFormat.FORMAT_VERSION,
                updatedUtcMs = nowMs(),
                items = emptyList(),
            )
            _items.value = emptyList()
            snapshot = book
        }
        persist(snapshot)
    }

    private fun persist(snapshot: VocabBook) {
        executor.execute {
            writeAtomically(file, VocabFormat.write(snapshot))
        }
    }

    /** Waits for queued load/write work on the background executor to finish (for tests). */
    internal fun flush() {
        runCatching { executor.submit {}.get() }
    }

    /** Releases the single-thread disk executor after flushing pending writes. */
    fun close() {
        flush()
        executor.shutdown()
    }
}
