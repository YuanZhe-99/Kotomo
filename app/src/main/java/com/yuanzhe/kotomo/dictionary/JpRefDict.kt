package com.yuanzhe.kotomo.dictionary

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.yuanzhe.kotomo.ime.JapaneseDict
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Metadata for one downloadable open-source reference dictionary. */
data class JpRefSource(
    val id: String,
    val titles: Map<String, String>,
    val repo: String,
    val asset: Regex,
    val downloadBytes: Long,
    val license: String,
    val licenseUrl: String,
    val attribution: String,
    val raw: Input.Plain? = null,
) {
    /** Groups all language headings supplied by the two Wiktionary editions. */
    val isKaikki get() = repo == "kaikki.org"

    /** Localized display title for interface language [language] (`en`, `zh-CN`, `zh-TW`, `ja`). */
    fun title(language: String): String = titles[language] ?: titles["en"] ?: titles.values.first()

    /** Hosts contacted during download, shown in Kotomo's first-download network notice. */
    val hosts: List<String>
        get() = raw?.let { listOf(java.net.URI(it.url).host) } ?: listOf("api.github.com", "github.com", "release-assets.githubusercontent.com")

    /** Resolves the content identity without downloading the dictionary itself. */
    fun resolve(downloader: Downloader): Downloader.Asset = raw?.let {
        Downloader.Asset(it.url, -1, requireNotNull(it.sha256), requireNotNull(it.revision))
    } ?: downloader.asset(repo, asset, JpRefCompiler.MAX_LOCAL_FILE_BYTES)
}

/** Catalog of verified open-source reference dictionaries offered for one-tap download. */
object JpRefSources {
    const val COMMON = "jp-ref-jmdict-common"
    const val FULL = "jp-ref-jmdict-full"
    const val KANJI = "jp-ref-kanjidic2"
    const val ACCENTS = "jp-ref-kanjium"
    const val TOMOSHI = "jp-ref-tomoshi"
    const val KAIKKI = "jp-ref-kaikki"

    /** Only the two publisher editions of JMdict occupy one slot. */
    fun alternative(id: String): String? = when (id) {
        COMMON -> FULL
        FULL -> COMMON
        else -> null
    }

    private fun titles(en: String, zhCn: String, zhTw: String, ja: String) =
        mapOf("en" to en, "zh-CN" to zhCn, "zh-TW" to zhTw, "ja" to ja)

    val ALL: List<JpRefSource> = listOf(
        study("zh-ja", "%E4%B8%AD%E5%9B%BD%E8%AA%9E", 55_392_786, "8325e500013e46918c5eee901888a380f871e210f85ec2b204d0f939083afb84",
            titles("Chinese–Japanese", "中日释义", "中日釋義", "中日辞典")),
        study("en-ja", "%E8%8B%B1%E8%AA%9E", 64_330_309, "6b02555b8a226741ad59b7b3be79b965ca954c53d83affbf13d43defb132a204",
            titles("English–Japanese", "英日释义", "英日釋義", "英日辞典")),
        study("en-zh-tc", "%E8%8B%B1%E8%AA%9E", 63_903_342, "6df5432e5eb8d1aa6d2c26d3aaaa11f4115974024c57c0be06ba75b566c7248c",
            titles("English–Chinese (英語)", "英中释义（英語）", "英中釋義（英語）", "英中辞典（英語）")),
        study("en-zh-sc", "%E8%8B%B1%E8%AF%AD", 21_938_576, "812dff557e0fe527da4eee828205abccb19d51b6dfbfd3f8e39fa460d883c59b",
            titles("English–Chinese (英语)", "英中释义（英语）", "英中釋義（英语）", "英中辞典（英语）")),
        JpRefSource(KANJI, titles("KANJIDIC2 · Kanji", "KANJIDIC2 · 汉字", "KANJIDIC2 · 漢字", "KANJIDIC2 · 漢字"),
            "scriptin/jmdict-simplified", Regex("kanjidic2-en-.+[.]json[.]zip"), 1_253_439, "CC BY-SA 4.0", "https://www.edrdg.org/edrdg/licence.html", "EDRDG via jmdict-simplified"),
        JpRefSource(ACCENTS, titles("Kanjium · Pitch accent", "Kanjium · 声调", "Kanjium · 聲調", "Kanjium · アクセント"),
            "mifunetoshiro/kanjium", Regex("accents[.]txt"), 3_226_405, "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/", "Kanjium by mifunetoshiro · normalized pitch data",
            Input.Plain("https://raw.githubusercontent.com/mifunetoshiro/kanjium/9ebca4589565c696e7c39e089e2e928ad65f678c/data/source_files/raw/accents.txt", "8bd0dd127dab32ceec94cb03ab1ba6b68858ea73421dfa1731af2f373deb4f20", revision = "2026-10-03")),
        JpRefSource(TOMOSHI, titles("Tomoshi · Japanese–Chinese", "Tomoshi · 日中释义", "Tomoshi · 日中釋義", "Tomoshi · 日中辞典"),
            "tomoshi-app/tomoshi-dict-data", Regex("tomoshi-dict-open[.]db[.]zst"), 89_812_846, "CC BY-SA 4.0", "https://github.com/tomoshi-app/tomoshi-dict-data", "Tomoshi · derived from EDRDG JMdict, includes machine-translated glosses"),
        kaikki("%E6%97%A5%E8%AF%AD", "9330d9c8027d11f9bfa8be3b6a788e29317643be27d02acfbb97e0af9206a6ed", false),
        kaikki("%E6%97%A5%E8%AA%9E", "e47873e3a86273cf449d8bd272d22ba65173f84039840ac533cd7a64620fd5df", true),
        JpRefSource(
            id = COMMON,
            titles = titles(
                "JMdict Common (Japanese–English)",
                "JMdict 常用词典（日英）",
                "JMdict 常用詞典（日英）",
                "JMdict 常用辞書（日英）",
            ),
            repo = "scriptin/jmdict-simplified",
            asset = Regex("jmdict-eng-common-.+\\.json\\.zip"),
            downloadBytes = 1_466_153,
            license = "CC BY-SA 4.0 (EDRDG)",
            licenseUrl = "https://www.edrdg.org/edrdg/licence.html",
            attribution = "EDRDG (JMdict) via jmdict-simplified",
        ),
        JpRefSource(
            id = FULL,
            titles = titles(
                "JMdict Full (Japanese–English)",
                "JMdict 完整词典（日英）",
                "JMdict 完整詞典（日英）",
                "JMdict 全収録辞書（日英）",
            ),
            repo = "scriptin/jmdict-simplified",
            asset = Regex("jmdict-eng-(?!common-).+\\.json\\.zip"),
            downloadBytes = 11_605_241,
            license = "CC BY-SA 4.0 (EDRDG)",
            licenseUrl = "https://www.edrdg.org/edrdg/licence.html",
            attribution = "EDRDG (JMdict) via jmdict-simplified",
        ),
    )

    /** Pins a language heading of the corresponding Wiktionary edition to its verified export. */
    private fun study(pair: String, heading: String, size: Long, digest: String, names: Map<String, String>): JpRefSource {
        val edition = pair.substringAfter('-').substringBefore('-')
        val url = "https://kaikki.org/${edition}wiktionary/$heading/kaikki.org-dictionary-$heading.jsonl"
        return JpRefSource("study-$pair", names.mapValues { "Kaikki · ${it.value}" }, "kaikki.org", Regex(".*[.]jsonl"),
            size, "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/",
            "https://$edition.wiktionary.org contributors via Kaikki / Wiktextract · indexed definitions and pronunciations",
            Input.Plain(url, digest, revision = "2026-12-28"))
    }

    /** Keeps both separately published Chinese Wiktionary language headings reachable. */
    private fun kaikki(name: String, digest: String, traditional: Boolean): JpRefSource {
        val label = if (traditional) "日語" else "日语"
        return JpRefSource("$KAIKKI-${if (traditional) "tc" else "sc"}",
            titles("Kaikki · Japanese ($label)", "Kaikki · 中文释义（$label）", "Kaikki · 中文釋義（$label）", "Kaikki · 中国語訳（$label）"),
            "kaikki.org", Regex(".*[.]jsonl"), if (traditional) 90_938_893 else 36_232_141, "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/",
            "Chinese Wiktionary contributors via Kaikki / Wiktextract · extracted glosses",
            Input.Plain("https://kaikki.org/zhwiktionary/$name/kaikki.org-dictionary-$name.jsonl", digest, revision = "2026-12-28"))
    }

    /** Returns the downloadable source with [id], or null. */
    fun of(id: String): JpRefSource? = ALL.firstOrNull { it.id == id }
}

/** Reason a local or downloaded Japanese reference dictionary archive could not be imported. */
enum class JpRefProblem { TOO_BIG, UNSAFE_ARCHIVE, UNSUPPORTED, INVALID_KDIC, EMPTY, STORAGE }

/** Exception carrying structured [problem] when compiling or validating a Japanese reference dictionary. */
class JpRefException(val problem: JpRefProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/** Summary produced after compiling a JMdict or Yomitan dictionary into `"KJPD"` `.kdic`. */
data class CompiledJpRef(
    val title: String,
    val version: String,
    val attribution: String,
    val entryCount: Int,
)

/**
 * Pure-Kotlin buffered streaming JSON reader for large dictionary archives (~140 MB JMdict JSON
 * and Yomitan `term_bank_*.json` arrays), avoiding Robolectric/Android framework dependencies and
 * full-document DOM allocations.
 */
internal class StreamJsonReader(reader: Reader) : Closeable {
    private val input = if (reader is BufferedReader) reader else BufferedReader(reader, 16 * 1024)
    private var peekedCh = -2
    private var peekedTok = PEEK_NONE
    private var scopes = IntArray(64).apply { this[0] = SCOPE_DOC_EMPTY }
    private var depth = 1
    private var sawFirstChar = false

    fun peekType(): Tok = when (doPeek()) {
        PEEK_BEGIN_OBJECT -> Tok.BEGIN_OBJECT
        PEEK_END_OBJECT -> Tok.END_OBJECT
        PEEK_BEGIN_ARRAY -> Tok.BEGIN_ARRAY
        PEEK_END_ARRAY -> Tok.END_ARRAY
        PEEK_STRING -> Tok.STRING
        PEEK_NUMBER -> Tok.NUMBER
        PEEK_TRUE, PEEK_FALSE -> Tok.BOOLEAN
        PEEK_NULL -> Tok.NULL
        PEEK_NAME -> Tok.NAME
        else -> Tok.END_DOCUMENT
    }

    enum class Tok {
        BEGIN_OBJECT, END_OBJECT, BEGIN_ARRAY, END_ARRAY,
        NAME, STRING, NUMBER, BOOLEAN, NULL, END_DOCUMENT,
    }

    fun beginObject() {
        if (doPeek() != PEEK_BEGIN_OBJECT) throw IOException("Expected '{' at JSON stream")
        consumePeekedChar()
        peekedTok = PEEK_NONE
        pushScope(SCOPE_OBJECT_EMPTY)
    }

    fun endObject() {
        if (doPeek() != PEEK_END_OBJECT) throw IOException("Expected '}' at JSON stream")
        consumePeekedChar()
        peekedTok = PEEK_NONE
        depth--
    }

    fun beginArray() {
        if (doPeek() != PEEK_BEGIN_ARRAY) throw IOException("Expected '[' at JSON stream")
        consumePeekedChar()
        peekedTok = PEEK_NONE
        pushScope(SCOPE_ARRAY_EMPTY)
    }

    fun endArray() {
        if (doPeek() != PEEK_END_ARRAY) throw IOException("Expected ']' at JSON stream")
        consumePeekedChar()
        peekedTok = PEEK_NONE
        depth--
    }

    fun hasNext(): Boolean {
        val p = doPeek()
        return p != PEEK_END_OBJECT && p != PEEK_END_ARRAY && p != PEEK_EOF
    }

    fun nextName(): String {
        if (doPeek() != PEEK_NAME) throw IOException("Expected JSON object property name")
        peekedTok = PEEK_NONE
        return readQuotedString()
    }

    fun nextString(): String = when (doPeek()) {
        PEEK_STRING -> {
            peekedTok = PEEK_NONE
            readQuotedString()
        }
        PEEK_NUMBER -> {
            peekedTok = PEEK_NONE
            readNumberToken()
        }
        else -> throw IOException("Expected JSON string or number")
    }

    fun nextBoolean(): Boolean = when (doPeek()) {
        PEEK_TRUE -> {
            peekedTok = PEEK_NONE
            expectLiteral("true")
            true
        }
        PEEK_FALSE -> {
            peekedTok = PEEK_NONE
            expectLiteral("false")
            false
        }
        else -> throw IOException("Expected JSON boolean")
    }

    fun nextLong(): Long {
        val token = when (doPeek()) {
            PEEK_NUMBER -> {
                peekedTok = PEEK_NONE
                readNumberToken()
            }
            PEEK_STRING -> {
                peekedTok = PEEK_NONE
                readQuotedString()
            }
            else -> throw IOException("Expected JSON number")
        }
        return token.toLongOrNull() ?: token.toDoubleOrNull()?.toLong()
            ?: throw IOException("Invalid JSON integer: $token")
    }

    fun nextNull() {
        if (doPeek() != PEEK_NULL) throw IOException("Expected 'null'")
        peekedTok = PEEK_NONE
        expectLiteral("null")
    }

    fun skipValue() {
        var count = 0
        do {
            when (doPeek()) {
                PEEK_BEGIN_ARRAY -> {
                    beginArray()
                    count++
                }
                PEEK_BEGIN_OBJECT -> {
                    beginObject()
                    count++
                }
                PEEK_END_ARRAY -> {
                    endArray()
                    count--
                }
                PEEK_END_OBJECT -> {
                    endObject()
                    count--
                }
                PEEK_STRING -> nextString()
                PEEK_NAME -> nextName()
                PEEK_NUMBER -> {
                    peekedTok = PEEK_NONE
                    readNumberToken()
                }
                PEEK_TRUE -> {
                    peekedTok = PEEK_NONE
                    expectLiteral("true")
                }
                PEEK_FALSE -> {
                    peekedTok = PEEK_NONE
                    expectLiteral("false")
                }
                PEEK_NULL -> nextNull()
                PEEK_EOF -> throw IOException("Unexpected EOF while skipping JSON value")
            }
        } while (count > 0)
    }

    override fun close() {
        input.close()
    }

    private fun pushScope(scope: Int) {
        if (depth == scopes.size) {
            scopes = scopes.copyOf(scopes.size * 2)
        }
        scopes[depth++] = scope
    }

    private fun doPeek(): Int {
        if (peekedTok != PEEK_NONE) return peekedTok
        val top = scopes[depth - 1]
        when (top) {
            SCOPE_ARRAY_EMPTY -> {
                val ch = nextNonWhitespace(throwOnEof = true)
                if (ch == ']'.code) return PEEK_END_ARRAY.also { peekedTok = it }
                scopes[depth - 1] = SCOPE_ARRAY_NONEMPTY
            }
            SCOPE_ARRAY_NONEMPTY -> {
                val ch = nextNonWhitespace(throwOnEof = true)
                if (ch == ']'.code) return PEEK_END_ARRAY.also { peekedTok = it }
                if (ch != ','.code) throw IOException("Expected ',' or ']' in JSON array")
                consumePeekedChar()
            }
            SCOPE_OBJECT_EMPTY -> {
                val ch = nextNonWhitespace(throwOnEof = true)
                if (ch == '}'.code) return PEEK_END_OBJECT.also { peekedTok = it }
                if (ch != '"'.code) throw IOException("Expected property name or '}' in JSON object")
                scopes[depth - 1] = SCOPE_OBJECT_DANGLING_NAME
                return PEEK_NAME.also { peekedTok = it }
            }
            SCOPE_OBJECT_NONEMPTY -> {
                val ch = nextNonWhitespace(throwOnEof = true)
                if (ch == '}'.code) return PEEK_END_OBJECT.also { peekedTok = it }
                if (ch != ','.code) throw IOException("Expected ',' or '}' in JSON object")
                consumePeekedChar()
                val next = nextNonWhitespace(throwOnEof = true)
                if (next != '"'.code) throw IOException("Expected property name after ','")
                scopes[depth - 1] = SCOPE_OBJECT_DANGLING_NAME
                return PEEK_NAME.also { peekedTok = it }
            }
            SCOPE_OBJECT_DANGLING_NAME -> {
                val colon = nextNonWhitespace(throwOnEof = true)
                if (colon != ':'.code) throw IOException("Expected ':' after JSON property name")
                consumePeekedChar()
                scopes[depth - 1] = SCOPE_OBJECT_NONEMPTY
            }
            SCOPE_DOC_EMPTY -> {
                nextNonWhitespace(throwOnEof = true)
                scopes[depth - 1] = SCOPE_DOC_DONE
            }
            SCOPE_DOC_DONE -> {
                val eof = nextNonWhitespace(throwOnEof = false)
                if (eof != -1) throw IOException("Trailing content after JSON document")
                return PEEK_EOF.also { peekedTok = it }
            }
        }
        val ch = nextNonWhitespace(throwOnEof = true)
        return when (ch) {
            '{'.code -> PEEK_BEGIN_OBJECT
            '['.code -> PEEK_BEGIN_ARRAY
            '"'.code -> PEEK_STRING
            't'.code -> PEEK_TRUE
            'f'.code -> PEEK_FALSE
            'n'.code -> PEEK_NULL
            '-'.code, in '0'.code..'9'.code -> PEEK_NUMBER
            else -> throw IOException("Unexpected JSON token starting with '${ch.toChar()}'")
        }.also { peekedTok = it }
    }

    private fun readChar(): Int {
        val ch = if (peekedCh != -2) {
            val c = peekedCh
            peekedCh = -2
            c
        } else {
            input.read()
        }
        if (!sawFirstChar) {
            sawFirstChar = true
            if (ch == 0xFEFF) return readChar()
        }
        return ch
    }

    private fun nextNonWhitespace(throwOnEof: Boolean): Int {
        while (true) {
            val ch = if (peekedCh != -2) peekedCh else readChar().also { peekedCh = it }
            if (ch == -1) {
                if (throwOnEof) throw IOException("Unexpected end of JSON input")
                return -1
            }
            if (ch > ' '.code) return ch
            peekedCh = -2
        }
    }

    private fun consumePeekedChar(): Int {
        val ch = if (peekedCh != -2) {
            val c = peekedCh
            peekedCh = -2
            c
        } else {
            readChar()
        }
        return ch
    }

    private fun readQuotedString(): String {
        val open = consumePeekedChar()
        if (open != '"'.code) throw IOException("Expected '\"'")
        val sb = StringBuilder()
        while (true) {
            val ch = readChar()
            if (ch < 0) throw IOException("Unterminated JSON string")
            when (ch) {
                '"'.code -> return sb.toString()
                '\\'.code -> {
                    when (val esc = readChar()) {
                        '"'.code, '\\'.code, '/'.code -> sb.append(esc.toChar())
                        'b'.code -> sb.append('\b')
                        'f'.code -> sb.append('\u000C')
                        'n'.code -> sb.append('\n')
                        'r'.code -> sb.append('\r')
                        't'.code -> sb.append('\t')
                        'u'.code -> {
                            var code = 0
                            repeat(4) {
                                val hex = readChar()
                                val digit = when (hex) {
                                    in '0'.code..'9'.code -> hex - '0'.code
                                    in 'a'.code..'f'.code -> hex - 'a'.code + 10
                                    in 'A'.code..'F'.code -> hex - 'A'.code + 10
                                    else -> throw IOException("Invalid unicode escape in JSON string")
                                }
                                code = (code shl 4) or digit
                            }
                            sb.append(code.toChar())
                        }
                        else -> throw IOException("Invalid JSON escape '\\${esc.toChar()}'")
                    }
                }
                else -> sb.append(ch.toChar())
            }
        }
    }

    private fun readNumberToken(): String {
        val sb = StringBuilder()
        while (true) {
            val ch = if (peekedCh != -2) peekedCh else readChar().also { peekedCh = it }
            if (ch < 0) break
            val c = ch.toChar()
            if (c in '0'..'9' || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                sb.append(c)
                peekedCh = -2
            } else {
                break
            }
        }
        if (sb.isEmpty()) throw IOException("Expected JSON number")
        return sb.toString()
    }

    private fun expectLiteral(literal: String) {
        for (expected in literal) {
            val ch = readChar()
            if (ch != expected.code) throw IOException("Expected '$literal' in JSON")
        }
    }

    private companion object {
        const val SCOPE_DOC_EMPTY = 0
        const val SCOPE_DOC_DONE = 1
        const val SCOPE_ARRAY_EMPTY = 2
        const val SCOPE_ARRAY_NONEMPTY = 3
        const val SCOPE_OBJECT_EMPTY = 4
        const val SCOPE_OBJECT_DANGLING_NAME = 5
        const val SCOPE_OBJECT_NONEMPTY = 6

        const val PEEK_NONE = 0
        const val PEEK_BEGIN_OBJECT = 1
        const val PEEK_END_OBJECT = 2
        const val PEEK_BEGIN_ARRAY = 3
        const val PEEK_END_ARRAY = 4
        const val PEEK_STRING = 5
        const val PEEK_NUMBER = 6
        const val PEEK_TRUE = 7
        const val PEEK_FALSE = 8
        const val PEEK_NULL = 9
        const val PEEK_NAME = 10
        const val PEEK_EOF = 11
    }
}

/**
 * Streaming disk-backed writer for Kotomo's read-only `"KJPD"` v1 Japanese dictionary binary.
 *
 * Notes: records and bounded runs of lookup keys are staged on disk. The merge writes the index,
 * key bytes and posting offsets in unsigned UTF-8 order to match JapaneseDict's binary search.
 */
internal class KdicWriter(workDir: File, private val context: kotlin.coroutines.CoroutineContext? = null) : Closeable {
    private val recordsFile = File(workDir.apply { mkdirs() }, "records.tmp")
    private val recordsOut = BufferedOutputStream(FileOutputStream(recordsFile), 64 * 1024)
    private val recBuf = ByteArrayOutputStream(512)
    private val postings = SortedRuns(workDir)
    private val keySetScratch = LinkedHashSet<String>(16)
    private var recordPos = 0L
    var entryCount = 0
        private set
    private var finished = false

    /** Writes one entry record to temporary storage and indexes all its lookup keys. */
    fun addEntry(
        lemma: String,
        pos: String,
        transitivity: String,
        readings: List<JapaneseDict.Reading>,
        senses: List<JapaneseDict.Sense>,
        extraKeys: List<String> = emptyList(),
        lookupKeysOnly: Boolean = false,
    ) {
        val cleanLemma = lemma.trim()
        if (cleanLemma.isEmpty()) return
        if (recordPos >= MAX_FILE_BYTES) throw JpRefException(JpRefProblem.TOO_BIG)
        val entryOffset = recordPos.toInt()

        recBuf.reset()
        writeStr(recBuf, cleanLemma)
        writeStr(recBuf, pos.trim())
        writeStr(recBuf, transitivity.trim())

        val limitedReadings = readings.take(255)
        recBuf.write(limitedReadings.size)
        for (r in limitedReadings) {
            writeStr(recBuf, r.kana.trim())
            recBuf.write(if (r.primary) 1 else 0)
            val pitches = r.pitches.filter { it in 0..255 }.take(255)
            recBuf.write(pitches.size)
            for (p in pitches) recBuf.write(p)
        }

        val limitedSenses = senses.take(65535)
        recBuf.write((limitedSenses.size ushr 8) and 0xFF)
        recBuf.write(limitedSenses.size and 0xFF)
        for (s in limitedSenses) {
            writeStr(recBuf, s.zh.trim())
            writeStr(recBuf, s.en.trim())
            val sReads = s.readings.take(255)
            recBuf.write(sReads.size)
            for (sr in sReads) writeStr(recBuf, sr.trim())
        }

        val recBytes = recBuf.toByteArray()
        if (recordPos + recBytes.size > MAX_FILE_BYTES) throw JpRefException(JpRefProblem.TOO_BIG)
        recordsOut.write(recBytes)
        recordPos += recBytes.size
        entryCount++

        keySetScratch.clear()
        if (!lookupKeysOnly) {
            collectKey(cleanLemma)
            for (r in limitedReadings) collectKey(r.kana)
        }
        for (k in extraKeys) collectKey(k)
        for (k in keySetScratch) postings.add(k, entryOffset.toDouble())
    }

    private fun collectKey(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length > MAX_KEY_CHARS) return
        keySetScratch += clean
        val hira = JapaneseDict.toHiragana(clean)
        if (hira.isNotEmpty() && hira != clean && hira.length <= MAX_KEY_CHARS) {
            keySetScratch += hira
        }
    }

    /**
     * Sorts all collected keys, writes the `"KJPD"` header, index, keys, postings, and streamed
     * records atomically to [outFile], and returns [entryCount].
     */
    fun finish(outFile: File): Int {
        if (finished) return entryCount
        finished = true
        recordsOut.flush()
        recordsOut.close()
        if (entryCount == 0) {
            recordsFile.delete()
            return 0
        }

        val index = File(recordsFile.parentFile, "index.tmp")
        val keys = File(recordsFile.parentFile, "keys.tmp")
        val offsets = File(recordsFile.parentFile, "offsets.tmp")
        DataOutputStream(index.outputStream().buffered()).use { idx ->
            DataOutputStream(keys.outputStream().buffered()).use { data ->
                DataOutputStream(offsets.outputStream().buffered()).use { refs ->
                    var last: ByteArray? = null
                    var count = 0
                    fun finishKey() {
                        val key = last ?: return
                        idx.writeInt(data.size())
                        idx.writeShort(key.size)
                        idx.writeShort(count)
                        idx.writeInt(refs.size() / 4 - count)
                        data.write(key)
                    }
                    postings.merge { key, offset ->
                        context?.ensureActive()
                        if (!key.contentEquals(last)) {
                            finishKey()
                            last = key
                            count = 0
                        }
                        if (count < 65535) {
                            refs.writeInt(offset.toInt())
                            count++
                        }
                    }
                    finishKey()
                }
            }
        }
        val indexCount = (index.length() / 12L).toInt()
        val indexOffset = 32L
        val keysOffset = indexOffset + index.length()
        val postingsOffset = keysOffset + keys.length()
        val recordsOffset = postingsOffset + offsets.length()
        val totalBytes = recordsOffset + recordPos
        if (totalBytes > MAX_FILE_BYTES) {
            recordsFile.delete()
            throw JpRefException(JpRefProblem.TOO_BIG)
        }

        outFile.parentFile?.mkdirs()
        val tmp = File(outFile.path + ".tmp")
        FileOutputStream(tmp).use { rawOut ->
            DataOutputStream(BufferedOutputStream(rawOut, 64 * 1024)).use { out ->
                out.write('K'.code)
                out.write('J'.code)
                out.write('P'.code)
                out.write('D'.code)
                out.writeInt(1)
                out.writeInt(entryCount)
                out.writeInt(indexCount)
                out.writeInt(indexOffset.toInt())
                out.writeInt(keysOffset.toInt())
                out.writeInt(postingsOffset.toInt())
                out.writeInt(recordsOffset.toInt())

                for (part in listOf(index, keys, offsets, recordsFile)) part.inputStream().use { it.copyTo(out, 64 * 1024) }
                out.flush()
                rawOut.fd.sync()
            }
        }
        recordsFile.delete()
        moveAtomically(tmp, outFile)
        return entryCount
    }

    override fun close() {
        runCatching { recordsOut.close() }
        postings.close()
        recordsFile.delete()
        for (name in listOf("index.tmp", "keys.tmp", "offsets.tmp")) File(recordsFile.parentFile, name).delete()
    }

    private companion object {
        const val MAX_FILE_BYTES = Int.MAX_VALUE.toLong() - 1024L
        const val MAX_KEY_CHARS = 256

        fun writeStr(out: ByteArrayOutputStream, s: String) {
            var bytes = s.toByteArray(Charsets.UTF_8)
            if (bytes.size > 0xFFFF) {
                var end = s.length
                while (end > 0) {
                    if (end > 0 && Character.isLowSurrogate(s[end - 1])) end-- else end--
                    if (end <= 0) break
                    bytes = s.substring(0, end).toByteArray(Charsets.UTF_8)
                    if (bytes.size <= 0xFFFF) break
                }
                if (bytes.size > 0xFFFF) bytes = ByteArray(0)
            }
            out.write((bytes.size ushr 8) and 0xFF)
            out.write(bytes.size and 0xFF)
            if (bytes.isNotEmpty()) out.write(bytes)
        }

    }
}

/**
 * Compiles downloaded or user-supplied Japanese reference dictionaries (`jmdict-simplified` JSON /
 * `.json.zip`, Yomitan `.zip`, or prebuilt `.kdic`) into validated `"KJPD"` v1 binaries.
 *
 * Notes: every untrusted archive is checked for path traversal (`..` / rooted names), entry count,
 * and byte limits before parsing. Runs strictly off the main and engine threads.
 */
object JpRefCompiler {
    const val MAX_LOCAL_FILE_BYTES = 128L * 1024 * 1024
    const val MAX_UNPACKED_BYTES = 512L * 1024 * 1024
    const val MAX_ZIP_ENTRIES = 2048
    private const val MAX_INDEX_JSON_BYTES = 1024L * 1024

    /** Validates that [file] is a well-formed `"KJPD"` `.kdic` binary and returns its entry count. */
    fun validateKdic(file: File): Int {
        val dict = JapaneseDict.open(file) ?: throw JpRefException(JpRefProblem.INVALID_KDIC)
        if (dict.size <= 0) throw JpRefException(JpRefProblem.EMPTY)
        return dict.size
    }

    /** Detects archive/file type of [input] and compiles (or validates `.kdic`) into [outKdic]. */
    fun compileAuto(input: File, outKdic: File, workDir: File, fallbackTitle: String): CompiledJpRef {
        val head = ByteArray(4)
        val n = FileInputStream(input).use { it.read(head) }
        if (n >= 4 && head[0] == 'K'.code.toByte() && head[1] == 'J'.code.toByte() &&
            head[2] == 'P'.code.toByte() && head[3] == 'D'.code.toByte()
        ) {
            val count = validateKdic(input)
            outKdic.parentFile?.mkdirs()
            val tmp = File(outKdic.path + ".tmp")
            input.copyTo(tmp, overwrite = true)
            moveAtomically(tmp, outKdic)
            return CompiledJpRef(fallbackTitle, "", "", count)
        }
        if (n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            var hasIndex = false
            var jsonEntry: String? = null
            scanZipSafely(input) { name ->
                val clean = normalizeZipPath(name)
                if (clean == "index.json") hasIndex = true
                if (jsonEntry == null && clean.endsWith(".json", ignoreCase = true) && '/' !in clean) {
                    jsonEntry = name
                }
            }
            return when {
                hasIndex -> compileYomitanZip(input, outKdic, workDir)
                jsonEntry != null -> compileJmdict(input, outKdic, workDir, fallbackTitle)
                else -> throw JpRefException(JpRefProblem.UNSUPPORTED)
            }
        }
        return compileJmdict(input, outKdic, workDir, fallbackTitle)
    }

    /** Compiles a `jmdict-simplified` `.json` or `.json.zip` into [outKdic]. */
    fun compileJmdict(
        input: File,
        outKdic: File,
        workDir: File,
        fallbackTitle: String = "JMdict",
        context: kotlin.coroutines.CoroutineContext? = null,
    ): CompiledJpRef {
        val isZip = FileInputStream(input).use {
            val h = ByteArray(2)
            it.read(h) == 2 && h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte()
        }
        if (!isZip) {
            if (input.length() > MAX_UNPACKED_BYTES) throw JpRefException(JpRefProblem.TOO_BIG)
            BufferedInputStream(FileInputStream(input), 64 * 1024).use { raw ->
                return compileJmdictStream(raw, outKdic, workDir, fallbackTitle, context)
            }
        }
        ZipInputStream(BufferedInputStream(FileInputStream(input), 64 * 1024)).use { z ->
            var count = 0
            while (true) {
                val entry = z.nextEntry ?: break
                count++
                if (count > MAX_ZIP_ENTRIES) throw JpRefException(JpRefProblem.TOO_BIG)
                ensureSafeZipPath(entry.name)
                if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                    val bounded = BoundedInputStream(z, MAX_UNPACKED_BYTES)
                    return compileJmdictStream(bounded, outKdic, workDir, fallbackTitle, context)
                }
            }
        }
        throw JpRefException(JpRefProblem.UNSUPPORTED)
    }

    private fun compileJmdictStream(
        stream: InputStream,
        outKdic: File,
        workDir: File,
        fallbackTitle: String,
        context: kotlin.coroutines.CoroutineContext?,
    ): CompiledJpRef {
        var version = ""
        val count = try {
            KdicWriter(workDir, context).use { writer ->
                StreamJsonReader(BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 64 * 1024)).use { jr ->
                    if (jr.peekType() != StreamJsonReader.Tok.BEGIN_OBJECT) {
                        throw JpRefException(JpRefProblem.UNSUPPORTED)
                    }
                    jr.beginObject()
                    var sawWords = false
                    while (jr.hasNext()) {
                        when (jr.nextName()) {
                            "dictDate" -> version = readOptionalString(jr).orEmpty()
                            "version" -> if (version.isEmpty()) version = readOptionalString(jr).orEmpty()
                            "words" -> {
                                sawWords = true
                                jr.beginArray()
                                while (jr.hasNext()) {
                                    context?.ensureActive()
                                    readJmdictWord(jr, writer)
                                }
                                jr.endArray()
                            }
                            else -> jr.skipValue()
                        }
                    }
                    jr.endObject()
                    if (!sawWords) throw JpRefException(JpRefProblem.UNSUPPORTED)
                }
                writer.finish(outKdic)
            }
        } catch (e: JpRefException) {
            throw e
        } catch (e: IOException) {
            throw JpRefException(JpRefProblem.UNSUPPORTED, e)
        }
        if (count <= 0) throw JpRefException(JpRefProblem.EMPTY)
        validateKdic(outKdic)
        return CompiledJpRef(fallbackTitle, version, "EDRDG (JMdict)", count)
    }

    private data class JmForm(val text: String, val common: Boolean, val appliesToKanji: List<String>)

    private fun readJmdictWord(jr: StreamJsonReader, writer: KdicWriter) {
        val kanji = ArrayList<JmForm>(2)
        val kana = ArrayList<JmForm>(2)
        val allPos = LinkedHashSet<String>(4)
        val senses = ArrayList<JapaneseDict.Sense>(4)

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "kanji" -> {
                    jr.beginArray()
                    while (jr.hasNext()) kanji += readJmdictForm(jr)
                    jr.endArray()
                }
                "kana" -> {
                    jr.beginArray()
                    while (jr.hasNext()) kana += readJmdictForm(jr)
                    jr.endArray()
                }
                "sense" -> {
                    jr.beginArray()
                    while (jr.hasNext()) {
                        var posTags = emptyList<String>()
                        var appliesKana = emptyList<String>()
                        val glosses = ArrayList<String>(4)
                        jr.beginObject()
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "partOfSpeech" -> posTags = readStringList(jr)
                                "appliesToKana" -> appliesKana = readStringList(jr).filter { it != "*" }
                                "gloss" -> {
                                    jr.beginArray()
                                    while (jr.hasNext()) {
                                        jr.beginObject()
                                        var gText = ""
                                        while (jr.hasNext()) {
                                            when (jr.nextName()) {
                                                "text" -> gText = readOptionalString(jr).orEmpty()
                                                else -> jr.skipValue()
                                            }
                                        }
                                        jr.endObject()
                                        val clean = gText.trim()
                                        if (clean.isNotEmpty()) glosses += clean
                                    }
                                    jr.endArray()
                                }
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                        allPos.addAll(posTags)
                        val joined = glosses.distinct().joinToString("; ")
                        if (joined.isNotEmpty()) {
                            senses += JapaneseDict.Sense(zh = "", en = joined, readings = appliesKana)
                        }
                    }
                    jr.endArray()
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        if (senses.isEmpty()) return
        val orderedKanji = kanji.sortedByDescending { it.common }
        val orderedKana = kana.sortedByDescending { it.common }
        val lemma = orderedKanji.firstOrNull()?.text ?: orderedKana.firstOrNull()?.text ?: return
        val readings = if (orderedKana.isNotEmpty()) {
            orderedKana.mapIndexed { idx, f ->
                JapaneseDict.Reading(f.text, emptyList(), primary = idx == 0)
            }
        } else {
            listOf(JapaneseDict.Reading(lemma, emptyList(), primary = true))
        }
        val extraKeys = orderedKanji.map { it.text }.filter { it != lemma }
        writer.addEntry(
            lemma = lemma,
            pos = mapPosTags(allPos),
            transitivity = mapTransitivityTags(allPos),
            readings = readings,
            senses = senses,
            extraKeys = extraKeys,
        )
    }

    private fun readJmdictForm(jr: StreamJsonReader): JmForm {
        var text = ""
        var common = false
        var appliesKanji = emptyList<String>()
        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "text" -> text = readOptionalString(jr).orEmpty()
                "common" -> common = if (jr.peekType() == StreamJsonReader.Tok.BOOLEAN) jr.nextBoolean() else { jr.skipValue(); false }
                "appliesToKanji" -> appliesKanji = readStringList(jr)
                else -> jr.skipValue()
            }
        }
        jr.endObject()
        return JmForm(text.trim(), common, appliesKanji)
    }

    /**
     * Compiles a Yomitan/Yomichan `.zip` dictionary (`index.json` format 1–3, `term_bank_*.json`
     * glosses including v3 `structured-content`, and `term_meta_bank_*.json` pitch accents).
     */
    fun compileYomitanZip(
        zipFile: File,
        outKdic: File,
        workDir: File,
    ): CompiledJpRef {
        var title = ""
        var revision = ""
        var attribution = ""
        var indexFound = false

        // Pass 1: validate every ZIP path and parse index.json before reading banks.
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile), 64 * 1024)).use { z ->
            var entries = 0
            while (true) {
                val e = z.nextEntry ?: break
                entries++
                if (entries > MAX_ZIP_ENTRIES) throw JpRefException(JpRefProblem.TOO_BIG)
                ensureSafeZipPath(e.name)
                if (!e.isDirectory && normalizeZipPath(e.name) == "index.json") {
                    indexFound = true
                    val raw = readUpTo(z, MAX_INDEX_JSON_BYTES).toString(Charsets.UTF_8)
                    @Suppress("UNCHECKED_CAST")
                    val obj = runCatching { Json.parse(raw) as Map<String, Any?> }.getOrNull()
                        ?: throw JpRefException(JpRefProblem.UNSUPPORTED)
                    val format = obj.long("format") ?: obj.long("version") ?: 0L
                    if (format !in 1L..3L) throw JpRefException(JpRefProblem.UNSUPPORTED)
                    title = obj.str("title")?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw JpRefException(JpRefProblem.UNSUPPORTED)
                    revision = obj.str("revision")?.trim().orEmpty()
                    attribution = obj.str("author")?.trim()
                        ?: obj.str("attribution")?.trim()
                        ?: obj.str("url")?.trim()
                        ?: ""
                }
            }
        }
        if (!indexFound) throw JpRefException(JpRefProblem.UNSUPPORTED)

        // Pass 2: stream term banks & pitch meta banks through constant memory bounds.
        var totalUnpacked = 0L
        val count = try {
            KdicWriter(workDir).use { writer ->
                ZipInputStream(BufferedInputStream(FileInputStream(zipFile), 64 * 1024)).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.isDirectory) continue
                        val base = normalizeZipPath(e.name).substringAfterLast('/')
                        val isTermBank = TERM_BANK_RE.matches(base)
                        val isMetaBank = TERM_META_BANK_RE.matches(base)
                        if (!isTermBank && !isMetaBank) continue
                        val remaining = (MAX_UNPACKED_BYTES - totalUnpacked).coerceAtLeast(1L)
                        val counting = CountingBoundedInputStream(z, remaining)
                        StreamJsonReader(BufferedReader(InputStreamReader(counting, Charsets.UTF_8), 64 * 1024)).use { jr ->
                            if (jr.peekType() != StreamJsonReader.Tok.BEGIN_ARRAY) {
                                throw JpRefException(JpRefProblem.UNSUPPORTED)
                            }
                            jr.beginArray()
                            while (jr.hasNext()) {
                                if (isTermBank) readYomitanTermRow(jr, writer) else readYomitanMetaRow(jr, writer)
                            }
                            jr.endArray()
                        }
                        totalUnpacked += counting.bytesRead
                    }
                }
                writer.finish(outKdic)
            }
        } catch (e: JpRefException) {
            throw e
        } catch (e: IOException) {
            throw JpRefException(JpRefProblem.UNSUPPORTED, e)
        }
        if (count <= 0) throw JpRefException(JpRefProblem.EMPTY)
        validateKdic(outKdic)
        return CompiledJpRef(title, revision, attribution, count)
    }

    private fun readYomitanTermRow(jr: StreamJsonReader, writer: KdicWriter) {
        jr.beginArray()
        val term = if (jr.hasNext()) readOptionalString(jr).orEmpty().trim() else ""
        val readingRaw = if (jr.hasNext()) readOptionalString(jr).orEmpty().trim() else ""
        val defTagsRaw = if (jr.hasNext()) readOptionalString(jr).orEmpty() else ""
        val rulesRaw = if (jr.hasNext()) readOptionalString(jr).orEmpty() else ""
        if (jr.hasNext()) jr.skipValue() // score
        val zhList = ArrayList<String>(4)
        val enList = ArrayList<String>(4)
        if (jr.hasNext()) {
            when (jr.peekType()) {
                StreamJsonReader.Tok.BEGIN_ARRAY -> {
                    jr.beginArray()
                    while (jr.hasNext()) collectYomitanGloss(jr, zhList, enList)
                    jr.endArray()
                }
                else -> collectYomitanGloss(jr, zhList, enList)
            }
        }
        while (jr.hasNext()) jr.skipValue()
        jr.endArray()

        if (term.isEmpty() || (zhList.isEmpty() && enList.isEmpty())) return
        val reading = readingRaw.ifEmpty { if (containsKana(term)) term else "" }
        val tags = (defTagsRaw + " " + rulesRaw).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val readings = if (reading.isNotEmpty()) {
            listOf(JapaneseDict.Reading(reading, emptyList(), primary = true))
        } else {
            emptyList()
        }
        val sense = JapaneseDict.Sense(
            zh = zhList.distinct().joinToString("；"),
            en = enList.distinct().joinToString("; "),
            readings = emptyList(),
        )
        writer.addEntry(
            lemma = term,
            pos = mapPosTags(tags),
            transitivity = mapTransitivityTags(tags),
            readings = readings,
            senses = listOf(sense),
        )
    }

    private fun collectYomitanGloss(jr: StreamJsonReader, zhOut: MutableList<String>, enOut: MutableList<String>) {
        val sb = StringBuilder()
        extractYomitanNode(jr, sb)
        val normalized = sb.toString().replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .trim()
        if (normalized.isEmpty()) return
        if (containsCjkOrKana(normalized)) {
            zhOut += normalized
        } else {
            enOut += normalized
        }
    }

    private fun extractYomitanNode(jr: StreamJsonReader, out: StringBuilder) {
        when (jr.peekType()) {
            StreamJsonReader.Tok.STRING, StreamJsonReader.Tok.NUMBER -> {
                val s = jr.nextString()
                if (s.isNotEmpty()) out.append(s)
            }
            StreamJsonReader.Tok.BEGIN_ARRAY -> {
                jr.beginArray()
                while (jr.hasNext()) {
                    val beforeLen = out.length
                    extractYomitanNode(jr, out)
                    if (beforeLen > 0 && out.length > beforeLen) {
                        val prev = out[beforeLen - 1]
                        val next = out[beforeLen]
                        val needSpace = !prev.isWhitespace() && !next.isWhitespace() &&
                            prev.code < 0x3000 && next.code < 0x3000 &&
                            (prev.isLetterOrDigit() || prev in ".;,:)") &&
                            next.isLetterOrDigit()
                        if (needSpace) out.insert(beforeLen, ' ')
                    }
                }
                jr.endArray()
            }
            StreamJsonReader.Tok.BEGIN_OBJECT -> {
                jr.beginObject()
                var type = ""
                var tag = ""
                while (jr.hasNext()) {
                    when (val key = jr.nextName()) {
                        "type" -> type = readOptionalString(jr).orEmpty()
                        "tag" -> tag = readOptionalString(jr).orEmpty()
                        "text" -> {
                            val s = readOptionalString(jr).orEmpty()
                            if (s.isNotEmpty()) out.append(s)
                        }
                        "content" -> {
                            val isBlock = tag in BLOCK_TAGS
                            if (isBlock && out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                            extractYomitanNode(jr, out)
                            if (isBlock && out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        }
                        "data" -> {
                            if (type != "image") extractYomitanNode(jr, out) else jr.skipValue()
                        }
                        else -> jr.skipValue()
                    }
                }
                jr.endObject()
            }
            else -> jr.skipValue()
        }
    }

    private fun readYomitanMetaRow(jr: StreamJsonReader, writer: KdicWriter) {
        jr.beginArray()
        val expr = if (jr.hasNext()) readOptionalString(jr).orEmpty().trim() else ""
        val mode = if (jr.hasNext()) readOptionalString(jr).orEmpty().trim() else ""
        if (mode != "pitch" || expr.isEmpty() || !jr.hasNext()) {
            while (jr.hasNext()) jr.skipValue()
            jr.endArray()
            return
        }
        var kana = ""
        val pitches = ArrayList<Int>(4)
        if (jr.peekType() == StreamJsonReader.Tok.BEGIN_OBJECT) {
            readPitchMetaObject(jr, { kana = it }, { pitches += it })
        } else {
            jr.skipValue()
        }
        while (jr.hasNext()) jr.skipValue()
        jr.endArray()

        val actualKana = kana.trim().ifEmpty { if (containsKana(expr)) expr else "" }
        val cleanPitches = pitches.filter { it in 0..99 }.distinct()
        if (actualKana.isNotEmpty() && cleanPitches.isNotEmpty()) {
            writer.addEntry(
                lemma = expr,
                pos = "",
                transitivity = "",
                readings = listOf(JapaneseDict.Reading(actualKana, cleanPitches, primary = true)),
                senses = emptyList(),
            )
        }
    }

    private fun readPitchMetaObject(
        jr: StreamJsonReader,
        setKana: (String) -> Unit,
        addPitch: (Int) -> Unit,
    ) {
        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "reading" -> setKana(readOptionalString(jr).orEmpty())
                "pitches" -> {
                    if (jr.peekType() == StreamJsonReader.Tok.BEGIN_ARRAY) {
                        jr.beginArray()
                        while (jr.hasNext()) {
                            if (jr.peekType() == StreamJsonReader.Tok.BEGIN_OBJECT) {
                                jr.beginObject()
                                while (jr.hasNext()) {
                                    when (jr.nextName()) {
                                        "position" -> addPitch(jr.nextLong().toInt())
                                        else -> jr.skipValue()
                                    }
                                }
                                jr.endObject()
                            } else {
                                jr.skipValue()
                            }
                        }
                        jr.endArray()
                    } else {
                        jr.skipValue()
                    }
                }
                "data" -> {
                    if (jr.peekType() == StreamJsonReader.Tok.BEGIN_OBJECT) {
                        readPitchMetaObject(jr, setKana, addPitch)
                    } else {
                        jr.skipValue()
                    }
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()
    }

    private fun scanZipSafely(zipFile: File, onEntry: (String) -> Unit) {
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile), 64 * 1024)).use { z ->
            var count = 0
            while (true) {
                val e = z.nextEntry ?: break
                count++
                if (count > MAX_ZIP_ENTRIES) throw JpRefException(JpRefProblem.TOO_BIG)
                ensureSafeZipPath(e.name)
                if (!e.isDirectory) onEntry(e.name)
            }
        }
    }

    private fun ensureSafeZipPath(rawName: String) {
        val clean = rawName.replace('\\', '/')
        if (clean.startsWith("/") || clean.contains(":")) throw JpRefException(JpRefProblem.UNSAFE_ARCHIVE)
        val parts = clean.split('/')
        if (parts.any { it == ".." }) throw JpRefException(JpRefProblem.UNSAFE_ARCHIVE)
    }

    private fun normalizeZipPath(rawName: String): String =
        rawName.replace('\\', '/').trimStart('/').removePrefix("./")

    private fun readUpTo(stream: InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw JpRefException(JpRefProblem.TOO_BIG)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun readOptionalString(jr: StreamJsonReader): String? = when (jr.peekType()) {
        StreamJsonReader.Tok.STRING, StreamJsonReader.Tok.NUMBER -> jr.nextString()
        StreamJsonReader.Tok.NULL -> {
            jr.nextNull()
            null
        }
        else -> {
            jr.skipValue()
            null
        }
    }

    private fun readStringList(jr: StreamJsonReader): List<String> {
        if (jr.peekType() != StreamJsonReader.Tok.BEGIN_ARRAY) {
            jr.skipValue()
            return emptyList()
        }
        val out = ArrayList<String>(4)
        jr.beginArray()
        while (jr.hasNext()) {
            readOptionalString(jr)?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        }
        jr.endArray()
        return out
    }

    private fun mapTransitivityTags(tags: Iterable<String>): String {
        var vi = false
        var vt = false
        for (t in tags) {
            when (t) {
                "vi" -> vi = true
                "vt" -> vt = true
            }
        }
        return when {
            vi && vt -> "自・他動詞"
            vt -> "他動詞"
            vi -> "自動詞"
            else -> ""
        }
    }

    private fun mapPosTags(tags: Iterable<String>): String {
        for (t in tags) {
            when {
                t.startsWith("v5") -> return "五段"
                t == "v1" || t == "v1-s" -> return "一段"
                t == "vs" || t.startsWith("vs-") -> return "サ変"
                t == "vk" -> return "カ変"
                t == "adj-i" || t == "adj-ix" -> return "い形"
                t == "adj-na" -> return "な形"
                t == "adv" || t == "adv-to" -> return "副詞"
                t == "int" -> return "感動詞"
            }
        }
        for (t in tags) {
            if (t == "n" || t.startsWith("n-") || t == "pn") return "名詞"
        }
        return tags.firstOrNull().orEmpty()
    }

    private fun containsKana(s: String): Boolean = s.any { ch ->
        ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\uFF66'..'\uFF9F'
    }

    private fun containsCjkOrKana(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (cp in 0x3040..0x30FF || cp in 0xFF66..0xFF9F ||
                Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN
            ) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }

    private class BoundedInputStream(private val delegate: InputStream, private val limit: Long) : InputStream() {
        private var readSoFar = 0L
        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0 && ++readSoFar > limit) throw JpRefException(JpRefProblem.TOO_BIG)
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) {
                readSoFar += n
                if (readSoFar > limit) throw JpRefException(JpRefProblem.TOO_BIG)
            }
            return n
        }
    }

    private class CountingBoundedInputStream(private val delegate: InputStream, private val limit: Long) : InputStream() {
        var bytesRead = 0L
            private set
        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0 && ++bytesRead > limit) throw JpRefException(JpRefProblem.TOO_BIG)
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) {
                bytesRead += n
                if (bytesRead > limit) throw JpRefException(JpRefProblem.TOO_BIG)
            }
            return n
        }
    }

    private val TERM_BANK_RE = Regex("term_bank_\\d+\\.json")
    private val TERM_META_BANK_RE = Regex("term_meta_bank_\\d+\\.json")
    private val BLOCK_TAGS = setOf("div", "p", "li", "tr", "ol", "ul")
}

/** One installed layered Japanese reference dictionary pack persisted by [JpRefStore]. */
data class JpRefMeta(
    val id: String,
    val title: String,
    val sourceKind: String,
    val version: String,
    val license: String,
    val attribution: String,
    val entryCount: Int,
    val enabled: Boolean,
    val extra: Map<String, Any?> = emptyMap(),
) {
    /** Returns the installed reference index size recorded by the IO worker. */
    val bytes: Long get() = extra.long("bytes") ?: 0L

    /** Serializes this pack record back to JSON, preserving unknown fields. */
    fun toJson(): Map<String, Any?> = LinkedHashMap<String, Any?>(extra).apply {
        put("id", id)
        put("title", title)
        put("source_kind", sourceKind)
        put("version", version)
        put("license", license)
        put("attribution", attribution)
        put("entry_count", entryCount.toLong())
        put("enabled", enabled)
    }

    companion object {
        val ID_RE = Regex("[a-z0-9][a-z0-9_-]{0,63}")
        private val KNOWN = setOf("id", "title", "source_kind", "version", "license", "attribution", "entry_count", "enabled")

        /** Parses a pack entry from `state.json`, or returns null when required fields are invalid. */
        fun of(obj: Map<String, Any?>): JpRefMeta? = JpRefMeta(
            id = obj.str("id")?.takeIf { ID_RE.matches(it) } ?: return null,
            title = obj.str("title")?.takeIf { it.isNotBlank() } ?: return null,
            sourceKind = obj.str("source_kind") ?: "import",
            version = obj.str("version").orEmpty(),
            license = obj.str("license").orEmpty(),
            attribution = obj.str("attribution").orEmpty(),
            entryCount = obj.long("entry_count")?.toInt()?.coerceAtLeast(0) ?: return null,
            enabled = obj["enabled"] as? Boolean ?: true,
            extra = obj.filterKeys { it !in KNOWN },
        )
    }
}

/** Immutable snapshot of installed Japanese reference dictionaries and state version generation. */
data class JpRefDictionaries(
    val packs: List<JpRefMeta> = emptyList(),
    val readOnly: Boolean = false,
    val generation: Long = 0L,
    val kaikkiEnabled: Boolean = true,
) {
    /** Applies the Kaikki switch without modifying individual language preferences. */
    fun enabled(pack: JpRefMeta): Boolean = pack.enabled && (kaikkiEnabled || !pack.kaikkiHeading)
}

/** Includes each downloaded Kaikki heading while excluding unrelated reference layers and imports. */
private val JpRefMeta.kaikkiHeading get() = sourceKind == "download" && JpRefSources.of(id)?.isKaikki == true

/**
 * Persists user-downloaded and imported Japanese reference `.kdic` dictionaries under
 * `files/dictionaries/jp_ref/`.
 *
 * Notes: state updates run under a single [Mutex] on [io], preserve unknown JSON fields, never read
 * or mutate on the key path, and publish an incrementing [JpRefDictionaries.generation] so the IME
 * service reloads open memory-mapped layers lazily on the engine thread only when dictionaries change.
 */
class JpRefStore(
    private val dir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(JpRefDictionaries())
    /** Current installed packs in lookup priority order. */
    val state: StateFlow<JpRefDictionaries> get() = _state

    private val stateFile = File(dir, "state.json")
    private val packsDir = File(dir, "packs")
    private var packs = emptyList<JpRefMeta>()
    private var kaikkiEnabled = true
    private var version = FORMAT_VERSION
    private var rootExtra: Map<String, Any?> = emptyMap()
    private var loaded = false

    /** Reads `state.json` from disk on initialization. */
    suspend fun load() = change(write = false) { true }

    /**
     * Installs or replaces compiled `.kdic` pack [meta] from staging [kdicFile].
     * Side effects: publishes the validated file by a single atomic state replacement. Only then
     * can the superseded edition be deleted. The slot and enabled state survive an edition change.
     */
    suspend fun installCompiled(meta: JpRefMeta, kdicFile: File, replacing: JpRefMeta? = null): Boolean = change {
        if (replacing != null && replacing !in packs) return@change false
        if (!JpRefMeta.ID_RE.matches(meta.id) || !kdicFile.isFile || meta.entryCount <= 0) return@change false
        if (JapaneseDict.open(kdicFile)?.size != meta.entryCount) return@change false
        val other = JpRefSources.alternative(meta.id).takeIf { meta.sourceKind == "download" }
        val replaced = packs.filter { it.id == meta.id || (it.id == other && it.sourceKind == "download") }
        val old = replaced.firstOrNull { it.id == meta.id } ?: replaced.firstOrNull()
        val packDir = File(packsDir, meta.id).apply { mkdirs() }
        val target = File.createTempFile("dict-", ".kdic", packDir)
        var committed = false
        try {
            val context = currentCoroutineContext()
            FileOutputStream(target).use { out ->
                kdicFile.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        context.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
                out.fd.sync()
            }
            val installed = meta.copy(enabled = old?.enabled ?: meta.enabled,
                extra = old?.extra.orEmpty() + meta.extra + ("file" to target.name) + ("bytes" to target.length()))
            val next = packs.filterNot { it in replaced }.toMutableList()
            next.add(if (old == null) next.size else packs.indexOf(old).coerceAtMost(next.size), installed)
            context.ensureActive()
            committed = saveState(next)
            if (committed) for (prior in replaced) {
                if (prior.id == meta.id) packFile(prior).delete() else File(packsDir, prior.id).deleteRecursively()
            }
            committed
        } finally {
            if (!committed) target.delete()
        }
    }

    /** Enables or disables installed pack [id]. */
    suspend fun setEnabled(id: String, enabled: Boolean): Boolean = change {
        if (packs.none { it.id == id }) return@change false
        saveState(packs.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /** Masks all Kaikki headings, retaining individual choices across updates and restarts. */
    suspend fun setKaikkiEnabled(enabled: Boolean): Boolean = change {
        packs.any { it.kaikkiHeading } && saveState(packs, enabled)
    }

    /** Removes all Kaikki headings in one metadata transaction before retiring their files. */
    suspend fun removeKaikki(): Boolean = change {
        val removed = packs.filter { it.kaikkiHeading }
        removed.isNotEmpty() && saveState(packs - removed.toSet()).also { ok ->
            if (ok) removed.forEach { File(packsDir, it.id).deleteRecursively() }
        }
    }

    /** Moves pack [id] by [delta] (`-1` = higher priority, `+1` = lower priority). */
    suspend fun move(id: String, delta: Int): Boolean = change {
        val idx = packs.indexOfFirst { it.id == id }
        val nextIdx = idx + delta
        if (idx < 0 || nextIdx !in packs.indices) return@change false
        val mutable = packs.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(nextIdx, moved)
        saveState(mutable)
    }

    /** Removes pack [id] and deletes its `.kdic` file from storage. */
    suspend fun remove(id: String): Boolean = change {
        if (packs.none { it.id == id }) return@change false
        saveState(packs.filterNot { it.id == id }).also { if (it) File(packsDir, id).deleteRecursively() }
    }

    /**
     * Generates a safe unique pack ID for a local import derived from [preferredName], avoiding
     * silent collision with previously imported dictionaries.
     */
    suspend fun nextImportId(preferredName: String): String = withContext(io) {
        lock.withLock {
            if (!loaded) read()
            val slug = preferredName.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .ifEmpty { "dict" }
            val base = ("import-$slug").take(54)
            val existing = packs.mapTo(HashSet()) { it.id }
            if (base !in existing) return@withLock base
            var suffix = 2
            while ("$base-$suffix" in existing && suffix < 1000) suffix++
            "$base-$suffix"
        }
    }

    /**
     * Maps enabled layers in priority order, keeping multilingual study records isolated from
     * Japanese morphology, reading and pitch lookups. Reopen whenever the generation changes.
     */
    fun openLayers(study: Boolean = false): List<JapaneseDict.DictLayer> = _state.value.let { snapshot ->
        snapshot.packs.filter { it.id.startsWith("study-") == study && snapshot.enabled(it) }
    }
        .mapNotNull { meta ->
            val file = packFile(meta)
            JapaneseDict.open(file)?.let { dict ->
                JapaneseDict.DictLayer(id = meta.id, title = meta.title, dict = dict, builtIn = false)
            }
        }

    private suspend fun change(write: Boolean = true, block: suspend () -> Boolean): Boolean = withContext(io) {
        lock.withLock {
            try {
                if (!loaded) read()
                if (write && version > FORMAT_VERSION) return@withLock false
                val ok = block()
                if (ok) {
                    _state.value = JpRefDictionaries(
                        packs = packs,
                        kaikkiEnabled = kaikkiEnabled,
                        readOnly = version > FORMAT_VERSION,
                        generation = _state.value.generation + 1L,
                    )
                }
                ok
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun read() {
        loaded = true
        val raw = stateFile.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() } ?: return
        @Suppress("UNCHECKED_CAST")
        val obj = runCatching { Json.parse(raw) as Map<String, Any?> }.getOrNull() ?: return
        version = obj.long("format_version")?.toInt() ?: FORMAT_VERSION
        rootExtra = obj.filterKeys { it !in setOf("format_version", "updated_utc_ms", "packs", "kaikki_enabled") }
        packs = obj.list("packs").orEmpty().mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            (item as? Map<String, Any?>)?.let(JpRefMeta::of)
        }.filter { packFile(it).isFile }.map { it.copy(extra = it.extra + ("bytes" to packFile(it).length())) }
        kaikkiEnabled = obj["kaikki_enabled"] != false || packs.none { it.kaikkiHeading }
    }

    /** Resolves a compiler-generated filename or the fixed filename used by earlier installations. */
    private fun packFile(meta: JpRefMeta): File {
        val name = meta.extra.str("file")?.takeIf { it.matches(Regex("dict-[-0-9]+[.]kdic")) } ?: DICT_FILE
        return File(File(packsDir, meta.id), name)
    }

    /** Publishes the priority list and family preference atomically. A fresh install starts enabled. */
    private fun saveState(next: List<JpRefMeta>, enableKaikki: Boolean = kaikkiEnabled): Boolean {
        dir.mkdirs()
        val active = enableKaikki || next.none { it.kaikkiHeading }
        val payload = LinkedHashMap<String, Any?>(rootExtra).apply {
            if (!active) put("kaikki_enabled", false)
            put("format_version", maxOf(version, FORMAT_VERSION).toLong())
            put("updated_utc_ms", clock())
            put("packs", next.map { it.toJson() })
        }
        val text = Json.write(payload, indent = true) + "\n"
        val tmp = File(stateFile.path + ".tmp")
        FileOutputStream(tmp).use {
            it.write(text.toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        moveAtomically(tmp, stateFile)
        packs = next
        kaikkiEnabled = active
        return true
    }

    companion object {
        const val FORMAT_VERSION = 1
        private const val DICT_FILE = "dict.kdic"

        @Volatile private var instance: JpRefStore? = null

        /** Returns the process-wide [JpRefStore], initializing background disk load on first call. */
        fun get(context: Context): JpRefStore = instance ?: synchronized(this) {
            instance ?: JpRefStore(File(context.applicationContext.filesDir, "dictionaries/jp_ref")).also { s ->
                instance = s
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { s.load() }
            }
        }
    }
}

/**
 * Manages background downloads of open-source Japanese reference dictionaries ([JpRefSources]) and
 * local file imports (Yomitan `.zip`, `jmdict-simplified` `.json`/`.json.zip`, or `.kdic`).
 */
object JpRefDownloads {
    /** Progress / outcome state for one source download. */
    sealed interface DownloadTask {
        data class Running(val progress: Progress) : DownloadTask
        data class Done(val meta: JpRefMeta) : DownloadTask
        data class Failed(val problem: DownloadProblem) : DownloadTask
        data object Cancelled : DownloadTask
    }

    /** Progress / outcome state for a user-picked local dictionary import. */
    sealed interface ImportTask {
        data object Running : ImportTask
        data class Done(val meta: JpRefMeta) : ImportTask
        data class Failed(val problem: JpRefProblem) : ImportTask
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val _tasks = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTask>> get() = _tasks

    private val _importState = MutableStateFlow<ImportTask?>(null)
    val importState: StateFlow<ImportTask?> get() = _importState
    private var importJob: Job? = null

    /**
     * Starts downloading and compiling [source] in the background; caller must have checked
     * Kotomo's download notice acceptance first.
     */
    @Synchronized
    fun startDownload(context: Context, source: JpRefSource, uiLang: String, replacing: JpRefMeta? = null): Job? {
        if (jobs[source.id]?.isCompleted == false || jobs[JpRefSources.alternative(source.id)]?.isCompleted == false) return null
        val app = context.applicationContext
        val store = JpRefStore.get(app)
        val downloader = Downloader(HttpsTransport())
        setTask(source.id, DownloadTask.Running(Progress(Progress.Step.DOWNLOAD, 1, 1)))
        val job = scope.launch {
            val work = File(app.cacheDir, "jp_ref/${source.id}")
            work.deleteRecursively()
            work.mkdirs()
            val raw = File(work, "download.zip")
            val outKdic = File(work, "compiled.kdic")
            val result = try {
                DictionaryUpdates.installLock.withLock {
                val asset = source.resolve(downloader)
                downloader.fetch(asset.url, raw, asset.size.takeIf { it > 0 }, asset.sha256, JpRefCompiler.MAX_LOCAL_FILE_BYTES) { done, total ->
                    setTask(source.id, DownloadTask.Running(Progress(Progress.Step.DOWNLOAD, 1, 1, done, total)))
                }
                currentCoroutineContext().ensureActive()
                setTask(source.id, DownloadTask.Running(Progress(Progress.Step.CONVERT)))
                val compiled = ReferenceSources.compile(source, raw, outKdic, work, source.title(uiLang))
                currentCoroutineContext().ensureActive()
                setTask(source.id, DownloadTask.Running(Progress(Progress.Step.STORE)))
                val meta = JpRefMeta(
                    id = source.id,
                    title = source.title(uiLang),
                    sourceKind = "download",
                    version = compiled.version.ifEmpty { asset.date },
                    license = source.license,
                    attribution = source.attribution,
                    entryCount = compiled.entryCount,
                    enabled = store.state.value.packs.firstOrNull { it.id == source.id }?.enabled ?: true,
                    extra = mapOf("revision" to asset.sha256, "license_url" to source.licenseUrl),
                )
                if (!store.installCompiled(meta, outKdic, replacing)) {
                    throw DownloadException(DownloadProblem.STORAGE)
                }
                DownloadTask.Done(meta)
                }
            } catch (_: CancellationException) {
                DownloadTask.Cancelled
            } catch (e: DownloadException) {
                DownloadTask.Failed(e.problem)
            } catch (e: JpRefException) {
                DownloadTask.Failed(mapProblem(e.problem))
            } catch (_: IOException) {
                DownloadTask.Failed(DownloadProblem.STORAGE)
            } catch (_: android.database.SQLException) {
                DownloadTask.Failed(DownloadProblem.UNPACK)
            } catch (_: IllegalArgumentException) {
                DownloadTask.Failed(DownloadProblem.UNPACK)
            } finally {
                work.deleteRecursively()
            }
            setTask(source.id, result)
            if (result is DownloadTask.Done) {
                DictionaryUpdates.clear(source.id)
                JpRefSources.alternative(source.id)?.let { clear(it); DictionaryUpdates.clear(it) }
            }
        }
        job.invokeOnCompletion { cause -> if (cause is CancellationException) setTask(source.id, DownloadTask.Cancelled) }
        jobs[source.id] = job
        return job
    }

    /** Cancels an active download for [id]. */
    @Synchronized
    fun cancel(id: String) {
        jobs[id]?.cancel()
    }

    /** Clears a non-running status badge for [id]. */
    fun clear(id: String) = _tasks.update { if (it[id] is DownloadTask.Running) it else it - id }

    /**
     * Streams a user-picked local dictionary URI (`Yomitan .zip`, `JMdict .json/.json.zip`, or
     * `.kdic`) into app cache (capped at 128 MB), compiles/validates off the main thread, and
     * installs it into [JpRefStore].
     */
    @Synchronized
    fun importLocal(context: Context, uri: Uri, fallbackName: String) {
        if (importJob?.isActive == true) return
        val app = context.applicationContext
        val store = JpRefStore.get(app)
        _importState.value = ImportTask.Running
        importJob = scope.launch {
            val work = File(app.cacheDir, "jp_ref/import-${System.currentTimeMillis()}")
            work.mkdirs()
            val displayName = resolveDisplayName(app, uri) ?: fallbackName
            val raw = File(work, "source.bin")
            val outKdic = File(work, "compiled.kdic")
            _importState.value = try {
                copyUriBounded(app, uri, raw, JpRefCompiler.MAX_LOCAL_FILE_BYTES)
                val cleanBase = displayName.substringBeforeLast('.')
                    .removeSuffix(".json")
                    .ifBlank { fallbackName }
                val compiled = JpRefCompiler.compileAuto(raw, outKdic, work, cleanBase)
                val id = store.nextImportId(compiled.title.ifEmpty { cleanBase })
                val meta = JpRefMeta(
                    id = id,
                    title = compiled.title.ifEmpty { cleanBase },
                    sourceKind = "import",
                    version = compiled.version.ifEmpty { todayUtc() },
                    license = "",
                    attribution = compiled.attribution,
                    entryCount = compiled.entryCount,
                    enabled = true,
                )
                if (!store.installCompiled(meta, outKdic)) {
                    throw JpRefException(JpRefProblem.STORAGE)
                }
                ImportTask.Done(meta)
            } catch (_: CancellationException) {
                null
            } catch (e: JpRefException) {
                ImportTask.Failed(e.problem)
            } catch (_: IOException) {
                ImportTask.Failed(JpRefProblem.STORAGE)
            } finally {
                work.deleteRecursively()
            }
        }
    }

    /** Clears the last local import result message. */
    fun clearImportState() {
        if (_importState.value !is ImportTask.Running) _importState.value = null
    }

    private fun copyUriBounded(context: Context, uri: Uri, dest: File, maxBytes: Long) {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw JpRefException(JpRefProblem.UNSUPPORTED)
        stream.use { input ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw JpRefException(JpRefProblem.TOO_BIG)
                    out.write(buf, 0, n)
                }
            }
        }
        if (dest.length() == 0L) throw JpRefException(JpRefProblem.EMPTY)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun mapProblem(p: JpRefProblem): DownloadProblem = when (p) {
        JpRefProblem.TOO_BIG -> DownloadProblem.SIZE
        JpRefProblem.EMPTY -> DownloadProblem.EMPTY
        JpRefProblem.STORAGE -> DownloadProblem.STORAGE
        else -> DownloadProblem.UNPACK
    }

    private fun todayUtc(): String = Instant.now().atOffset(ZoneOffset.UTC).toLocalDate().toString()

    private fun setTask(id: String, task: DownloadTask) = _tasks.update { it + (id to task) }
}

private fun moveAtomically(src: File, dst: File) {
    try {
        Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (_: IOException) {
        Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
