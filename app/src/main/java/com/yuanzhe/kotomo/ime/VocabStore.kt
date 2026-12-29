package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.dictionary.Json
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.Readings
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

/** Groups pinyin and kana spellings and treats English IPA conventions as variants of a word. */
internal fun studyReading(lang: Lang, reading: String): String = when (lang) {
    Lang.ZH -> Readings.pinyin(reading)?.joinToString("") ?: reading
    Lang.JA -> Readings.kana(reading) ?: reading
    Lang.EN -> ""
}

/** One saved headword. Existing Japanese bookmarks predate the optional language and extra summaries. */
data class VocabItem(
    val lemma: String,
    val reading: String,
    val pos: String = "",
    val zhSummary: String = "",
    val savedUtcMs: Long = 0L,
    val extra: Map<String, Any?> = emptyMap(),
    val language: String = "ja",
    val enSummary: String = "",
    val jaSummary: String = "",
    val senseTarget: String = "",
    val senseGloss: String = "",
    val source: String = "",
    val example: String = "",
    val translation: String = "",
) {
    /** Matches an exact bookmark within its own language, treating both Japanese kana scripts alike. */
    fun matches(word: String, pronunciation: String, lang: String, target: String = "", gloss: String = ""): Boolean {
        if (language != lang || lemma != word || target != senseTarget || gloss != senseGloss) return false
        val key = pronunciation.ifBlank { word }
        val stored = reading.ifBlank { lemma }
        if (key == stored) return true
        val sourceLang = Lang.of(lang) ?: return false
        return studyReading(sourceLang, stored) == studyReading(sourceLang, key)
    }

    /** Searches the saved spelling, pronunciation or gloss in the selected language, or all languages. */
    fun contains(query: String, lang: String?): Boolean = (lang == null || lang == language) &&
        (query.isEmpty() || lemma.contains(query, true) || reading.contains(query, true) ||
            senseGloss.contains(query, true) || zhSummary.contains(query, true) || enSummary.contains(query, true) || jaSummary.contains(query, true))
}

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
    private val ITEM_KEYS = setOf("lemma", "reading", "pos", "zh_summary", "saved_utc_ms", "language", "en_summary", "ja_summary",
        "sense_target", "sense_gloss", "source", "example", "translation")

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
            VocabItem(lemma, reading, pos, zhSummary, savedUtcMs, extra,
                language = m.str("language") ?: "ja", enSummary = m.str("en_summary").orEmpty(),
                jaSummary = m.str("ja_summary").orEmpty(), senseTarget = m.str("sense_target").orEmpty(),
                senseGloss = m.str("sense_gloss").orEmpty(), source = m.str("source").orEmpty(),
                example = m.str("example").orEmpty(), translation = m.str("translation").orEmpty())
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
            m["language"] = item.language
            if (item.enSummary.isNotEmpty()) m["en_summary"] = item.enSummary
            if (item.jaSummary.isNotEmpty()) m["ja_summary"] = item.jaSummary
            if (item.senseTarget.isNotEmpty()) m["sense_target"] = item.senseTarget
            if (item.senseGloss.isNotEmpty()) m["sense_gloss"] = item.senseGloss
            if (item.source.isNotEmpty()) m["source"] = item.source
            if (item.example.isNotEmpty()) m["example"] = item.example
            if (item.translation.isNotEmpty()) m["translation"] = item.translation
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
    private val _ready = MutableStateFlow(false)
    /** Enables the save action only once previously saved words have been read. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val _items = MutableStateFlow<List<VocabItem>>(emptyList())

    /** Observable list of saved vocabulary items, newest first. */
    val items: StateFlow<List<VocabItem>> = _items.asStateFlow()

    init {
        executor.execute {
            val loaded = readVersioned(file, VocabFormat::parse) ?: if (file.exists()) return@execute else VocabBook()
            synchronized(lock) {
                book = loaded
                _items.value = loaded.items
                _ready.value = true
            }
        }
    }

    /** Checks bookmarks within [language], matching all pronunciations if [reading] is blank. */
    fun isSaved(lemma: String, reading: String = "", language: String = "ja"): Boolean {
        val cleanLemma = lemma.trim()
        if (cleanLemma.isEmpty()) return false
        return _items.value.any { item ->
            if (reading.isBlank()) item.lemma == cleanLemma && item.language == language && item.senseTarget.isEmpty()
            else item.matches(cleanLemma, reading.trim(), language)
        }
    }

    /**
     * Toggles bookmark status for [item], updating memory synchronously and scheduling an atomic
     * disk save. Returns `true` when [item] is now bookmarked, `false` when removed.
     */
    fun toggle(item: VocabItem): Boolean {
        val cleanLemma = item.lemma.trim()
        if (cleanLemma.isEmpty()) return false
        val cleanReading = item.reading.trim()
        val savedNow: Boolean
        synchronized(lock) {
            if (!_ready.value) return false
            val existingIdx = book.items.indexOfFirst {
                it.matches(cleanLemma, cleanReading, item.language, item.senseTarget, item.senseGloss)
            }
            val nextItems = if (existingIdx >= 0) {
                savedNow = false
                book.items.toMutableList().apply { removeAt(existingIdx) }
            } else {
                savedNow = true
                val normalized = item.copy(
                    lemma = cleanLemma,
                    reading = cleanReading.ifEmpty { cleanLemma },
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
            persist(book)
        }
        return savedNow
    }

    /** Removes matching bookmarks in one language, optionally across all readings of the word. */
    fun remove(lemma: String, reading: String = "", language: String = "ja", target: String = "", gloss: String = ""): Boolean {
        val cleanLemma = lemma.trim()
        val cleanReading = reading.trim()
        synchronized(lock) {
            val nextItems = book.items.filterNot {
                it.matches(cleanLemma, cleanReading.ifEmpty { it.reading }, language, target, gloss)
            }
            if (nextItems.size == book.items.size) return false
            book = book.copy(
                formatVersion = VocabFormat.FORMAT_VERSION,
                updatedUtcMs = nowMs(),
                items = nextItems,
            )
            _items.value = nextItems
            persist(book)
        }
        return true
    }

    /** Clears all saved vocabulary items and persists the empty book. */
    fun clear() {
        synchronized(lock) {
            if (!_ready.value) return
            book = book.copy(
                formatVersion = VocabFormat.FORMAT_VERSION,
                updatedUtcMs = nowMs(),
                items = emptyList(),
            )
            _items.value = emptyList()
            persist(book)
        }
    }

    /** Queues an atomic save without blocking the UI. */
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
