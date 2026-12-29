package com.yuanzhe.kotomo.dictionary

import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

/** Why a line of a source did not become a word (counted per pack, PLAN §10.5). */
enum class Drop { FORMAT, FILTERED, TEXT, NO_READING, READING, READING_COUNT, AMBIGUOUS, DUPLICATE }

/**
 * Collects the words of one source while it is read, checked as the app checks every entry
 * ([Readings]: word, reading, syllable count), one per word and reading.
 *
 * Inputs: lang is the pack's language.
 * Notes: kept compact ("text<TAB>reading" → number) because a source can hold hundreds of
 * thousands of lines; [entries] builds the entry objects once at the end. A repeated word keeps
 * its largest number. Runs on a background thread, never on the key path.
 */
class Conversion(val lang: Lang, private val work: File? = null, private val job: Job? = null) {
    private val runs = work?.let { SortedRuns(it) }
    private var maximum = 0.0
    private var unique = 0
    private var sorted: File? = null
    private val best = LinkedHashMap<String, Double?>()
    /** Lines dropped, by reason. */
    val drops = java.util.EnumMap<Drop, Int>(Drop::class.java)
    /** Lines read, including the dropped ones. */
    var read = 0
        private set

    /** The words kept so far. */
    val size: Int get() = if (runs == null) best.size else unique

    /** Counts a line dropped before it reached the checks. */
    fun drop(reason: Drop) {
        job?.ensureActive()
        read++
        drops.merge(reason, 1, Int::plus)
    }

    /**
     * Checks one line and keeps it.
     * Inputs: number is the source's frequency (larger is more common), or null for none.
     */
    fun add(text: String, reading: String?, number: Double?) {
        job?.ensureActive()
        read++
        val word = Readings.text(text).first ?: return count(Drop.TEXT)
        val (normal, problem) = Readings.reading(lang, word, reading)
        when (problem) {
            null -> {}
            Problem.NO_READING -> return count(Drop.NO_READING)
            Problem.READING_COUNT -> return count(Drop.READING_COUNT)
            else -> return count(Drop.READING)
        }
        val key = "$word\t${normal.orEmpty()}"
        if (runs != null) {
            maximum = maxOf(maximum, number ?: 0.0)
            runs.add(key, number ?: -1.0)
            return
        }
        if (key in best) {
            count(Drop.DUPLICATE)
            val old = best[key]
            if (number != null && (old == null || number > old)) best[key] = number
        } else {
            best[key] = number
        }
    }

    private fun count(reason: Drop) {
        drops.merge(reason, 1, Int::plus)
    }

    /** Writes one normalized record per distinct key, keeping the largest frequency across all runs. */
    internal fun finish() {
        if (runs == null) return
        val file = File(work, "sorted.tsv")
        file.bufferedWriter().use { out ->
            var last: ByteArray? = null
            var bestNumber = -1.0
            fun emit() {
                val k = last ?: return
                out.write(k.toString(Charsets.UTF_8))
                out.write("\t${Weights.scaleOne(bestNumber.takeIf { it >= 0 }, maximum)}\n")
                unique++
            }
            runs.merge { k, number ->
                job?.ensureActive()
                if (!k.contentEquals(last)) emit() else count(Drop.DUPLICATE)
                bestNumber = number
                last = k
            }
            emit()
        }
        sorted = file
    }

    /** Opens a scoped reader for the store so aborting mid-sequence also releases the sort file. */
    internal fun content(pack: PackInfo, aliases: File?): PackContent {
        val reader = sorted?.bufferedReader() ?: return PackContent(pack, entries(), aliases)
        return PackContent(pack, reader.lineSequence().map(::sortedEntry), aliases, reader)
    }

    /** Decodes one sorted normalized row, retaining empty readings for English. */
    private fun sortedEntry(line: String): Entry {
        val parts = line.split('\t')
        return Entry(lang, parts[0], parts[1].ifEmpty { null }, parts[2].toInt(), Source.DOWNLOAD)
    }

    /**
     * The words as entries of [Source.DOWNLOAD], weights scaled to 0–100 as an import is
     * ([Weights.scale]: logarithm against the largest frequency above 100, 50 without one), most
     * weight first, then by word.
     * Notes: made one at a time as the sequence is read, so a pack of half a million words is
     * never held as entry objects (the phone's heap is about 192 MB).
     */
    fun entries(): Sequence<Entry> {
        sorted?.let { file ->
            return sequence {
                file.bufferedReader().use { input ->
                    yieldAll(input.lineSequence().map(::sortedEntry))
                }
            }
        }
        val keys = best.keys.toTypedArray()
        val weights = Weights.scale(keys.map { best[it] }, generated = false).toIntArray()
        val order = keys.indices.sortedWith(compareByDescending<Int> { weights[it] }.thenBy { keys[it] })
        return order.asSequence().map { i ->
            val tab = keys[i].indexOf('\t')
            Entry(lang, keys[i].substring(0, tab), keys[i].substring(tab + 1).ifEmpty { null }, weights[i], Source.DOWNLOAD)
        }
    }
}

/**
 * Converts the formats of the dictionary sources Kotomo downloads into its entries, as pure
 * functions over lines (unit-tested; the host tests run the same code over the pinned files).
 */
object Convert {
    /**
     * Reads a Rime word list: the lines after `...`, `text<TAB>code[<TAB>weight]`, `#` comments.
     * Inputs: weighted false ignores the third column.
     * Notes: Chinese codes holding capital letters are spelled-out Latin letters (`B zhan`,
     * zhwiki), not pinyin: READING. English words must start with a letter or digit (the
     * English list also holds markup such as `&nbsp;`): FILTERED; their code is not a reading.
     */
    fun rime(lines: Sequence<String>, weighted: Boolean, out: Conversion) {
        var body = false
        for (line in lines) {
            if (!body) {
                body = line.trim() == "..."
                continue
            }
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.removeSuffix("\r").split('\t')
            if (c.size > 3) {
                out.drop(Drop.FORMAT)
                continue
            }
            val number = if (weighted) number(c.getOrNull(2)) else null
            if (out.lang == Lang.EN) {
                if (!ENGLISH.matches(c[0].trim())) out.drop(Drop.FILTERED) else out.add(c[0], null, number)
                continue
            }
            val code = c.getOrNull(1)
            if (code != null && code != code.lowercase()) out.drop(Drop.READING) else out.add(c[0], code, number)
        }
    }

    private val ENGLISH = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M} '’.+#/&_-]*")

    /**
     * Reads the single characters of a Rime word list (rime-ice `8105`) into the reading each one
     * can be trusted with.
     * Returns: character → toneless pinyin for characters whose most frequent reading is at least
     * [DOMINANT] times as frequent as the next one; the other polyphonic characters are listed
     * apart, so a word built from them is AMBIGUOUS rather than given a wrong reading (行 xing / hang).
     */
    fun characters(lines: Sequence<String>): CharReadings {
        val readings = HashMap<Int, MutableList<Pair<String, Double>>>()
        var body = false
        for (line in lines) {
            if (!body) {
                body = line.trim() == "..."
                continue
            }
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.split('\t')
            if (c.size < 2 || c[0].codePointCount(0, c[0].length) != 1) continue
            readings.getOrPut(c[0].codePointAt(0)) { ArrayList() }.add(c[1].trim() to (number(c.getOrNull(2)) ?: 0.0))
        }
        val trusted = readings.mapNotNull { (cp, rs) ->
            val sorted = rs.distinctBy { it.first }.sortedByDescending { it.second }
            val second = sorted.getOrNull(1)
            if (second == null || sorted[0].second >= DOMINANT * second.second) cp to sorted[0].first else null
        }.toMap()
        return CharReadings(trusted, readings.keys - trusted.keys)
    }

    /** Readings of single characters: the ones trusted alone, and the polyphones left out. */
    data class CharReadings(val trusted: Map<Int, String>, val polyphones: Set<Int>)

    /** How much more frequent a character's first reading must be than its second to be trusted alone. */
    const val DOMINANT = 10.0

    /**
     * Reads a THUOCL list (`word<TAB>document frequency`, padded with spaces), with readings from
     * [chars] ([characters]).
     * Notes: THUOCL has no pinyin. A word with a character that has no trusted reading is
     * AMBIGUOUS when the character is a polyphone and NO_READING otherwise (Latin letters, rare
     * characters).
     */
    fun thuocl(lines: Sequence<String>, chars: CharReadings, out: Conversion) {
        for (line in lines) {
            if (line.isBlank()) continue
            val c = line.split('\t')
            val word = c[0].trim()
            if (c.size != 2 || word.isEmpty()) {
                out.drop(Drop.FORMAT)
                continue
            }
            val cps = word.codePoints().toArray()
            if (cps.any { it !in chars.trusted }) {
                out.drop(if (cps.any { it in chars.polyphones }) Drop.AMBIGUOUS else Drop.NO_READING)
                continue
            }
            out.add(word, cps.joinToString(" ") { chars.trusted.getValue(it) }, number(c[1]))
        }
    }

    /** Parses a non-negative number, or null. */
    private fun number(v: String?): Double? = v?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }
}

/** Where one input file of a source is downloaded from. */
sealed interface Input {
    /**
     * An asset of the latest release of a GitHub repository, found through GitHub's release API
     * and checked against the SHA-256 digest GitHub publishes for it.
     * Inputs: asset matches the asset's name; member, for a zip archive, names the file inside.
     */
    data class Release(val repo: String, val asset: Regex, val member: String? = null) : Input

    /** A file at a fixed HTTPS address whose source publishes no checksum: only HTTPS protects it. */
    data class Plain(val url: String, val sha256: String? = null, val member: String? = null, val revision: String? = null) : Input
}

/** How a source's files become words. */
enum class SourceFormat {
    /** One Rime word list with frequencies. */
    RIME,
    /** One Rime word list without frequencies (every word 50). */
    RIME_UNWEIGHTED,
    /** A THUOCL list, then rime-ice's single-character list for the readings. */
    THUOCL,
    /** Dictionary headwords with optional Hunspell affix flags. */
    HUNSPELL,
    /** Sudachi CSV, bzip2-compressed Mozc rows and station GeoJSON joined to Sudachi readings. */
    SUDACHI, MOZC_UT, STATIONS,
    /** JMnedict spellings and their romanized aliases or pinyin of unambiguous characters. */
    NAMES,
}

/**
 * One dictionary Kotomo can download straight from where it is published and convert on the
 * device (PLAN §10.5, ADR-011): what the settings show, where its files come from, how they
 * become words.
 */
data class DictionarySource(
    val id: String,
    val titles: Map<String, String>,
    val lang: Lang,
    val category: String,
    val license: String,
    val licenseUrl: String,
    val attribution: String,
    val inputs: List<Input>,
    val format: SourceFormat,
    val notice: String? = null,
    val compiled: Boolean = false,
    /** Short labels for a branch listed under its publisher's name. */
    val branchTitles: Map<String, String> = titles,
) {
    /** Whether every file is checked against a published checksum (else only HTTPS protects it). */
    val checked: Boolean get() = inputs.all { it is Input.Release || it is Input.Plain && it.sha256 != null }

    /** Estimates the network transfer from the catalog snapshot, including shared files fetched for this pack. */
    val downloadBytes: Long get() = PackFamilies.bytes(listOf(this))

    /** Estimates each input separately so shared readings and archives are counted once per transfer. */
    internal fun inputBytes(index: Int): Long = when {
        index == 1 && (format == SourceFormat.THUOCL || format == SourceFormat.NAMES) -> 114_150
        format == SourceFormat.STATIONS && index == 1 -> 21_652_004
        format == SourceFormat.STATIONS && index == 2 -> 13_642_443
        id.startsWith("zh-wanxiang-") || id == "en-wanxiang" -> 30_659_700
        id.startsWith("zh-ice-") -> 14_706_241
        id.startsWith("zh-frost-") -> 44_261_129
        id.startsWith("zh-thuocl-") -> when (id.removePrefix("zh-thuocl-")) {
            "it" -> 308_187
            "animal" -> 320_553
            "finance" -> 62_296
            "car" -> 32_492
            "idioms" -> 166_549
            "places" -> 640_673
            "food" -> 144_749
            "law" -> 277_745
            "people" -> 163_136
            "medical" -> 308_805
            "poetry" -> 294_695
            else -> 0
        }
        else -> when (id) {
            "zh-wiki" -> 57_688_941
            "zh-wiktionary" -> 6_030_024
            "zh-web-slang" -> 9_092
            "en-scowl" -> 187_271
            "en-ice-tech" -> 186_538
            "ja-sudachi-small" -> 13_642_443
            "ja-sudachi-core" -> 21_652_004
            "ja-rail" -> 14_903_774
            "ja-names" -> 13_454_105
            "ja-ut-place-names" -> 1_744_338
            "ja-ut-personal-names" -> 738_073
            "ja-ut-jawiki" -> 12_285_449
            else -> 0
        }
    }

    /** The source's title in the interface [language] (`en`, `zh-CN`, `zh-TW`, `ja`), else English. */
    fun title(language: String): String = titles[language] ?: titles.getValue("en")

    /**
     * Converts the downloaded files, in the order of [inputs].
     * Returns: the conversion with its words and dropped lines.
     */
    fun convert(files: List<File>, work: File? = null, job: Job? = null): Conversion {
        val out = Conversion(lang, work?.takeIf { compiled || lang != Lang.ZH }, job)
        when (format) {
            SourceFormat.RIME, SourceFormat.RIME_UNWEIGHTED -> files[0].useLines { Convert.rime(it, format == SourceFormat.RIME, out) }
            SourceFormat.HUNSPELL -> files[0].useLines { lines ->
                lines.drop(1).map { it.substringBefore('/').trim() }.filter { it.isNotEmpty() && it[0].isLetter() }.forEach { out.add(it, null, null) }
            }
            SourceFormat.SUDACHI -> JapaneseSources.sudachi(files[0], out)
            SourceFormat.MOZC_UT -> JapaneseSources.ut(files[0], out)
            SourceFormat.STATIONS -> JapaneseSources.stations(files[0], files.drop(1), out)
            SourceFormat.NAMES -> JapaneseSources.names(files[0], files[1], out, work)
            SourceFormat.THUOCL -> {
                val chars = files[1].useLines(block = Convert::characters)
                files[0].useLines { Convert.thuocl(it, chars, out) }
            }
        }
        out.finish()
        return out
    }

    /** The hosts its files are fetched from, for the notice before the first download. */
    val hosts: List<String> get() = inputs.flatMap {
        when (it) {
            is Input.Release -> listOf("api.github.com", "github.com", "release-assets.githubusercontent.com")
            is Input.Plain -> listOf(java.net.URI(it.url).host)
        }
    }.distinct()
}

/**
 * The dictionaries the settings offer for download (PLAN §10.5 "词库数据"; the evaluation of
 * every approved source is in `doc/en-us/dictionaries.md`).
 *
 * Notes: small sources write plain-text tables that librime reads at schema selection; large
 * Chinese sources (`rime-ice` `base` and `ext`, `compiled = true`) compile into `kotomo_packs_bin.table.bin`
 * in the background `:deploy` process. English and Japanese use a supplemental lookup index.
 */
object Sources {
    private const val ICE = "iDvel/rime-ice"
    private const val ICE_RAW = "https://raw.githubusercontent.com/iDvel/rime-ice/main/"
    private const val THUOCL_RAW = "https://raw.githubusercontent.com/thunlp/THUOCL/master/data/"
    private const val ICE_BY = "rime-ice by iDvel and contributors"
    private const val THUOCL_BY = "THUOCL: Tsinghua Open Chinese Lexicon (THUNLP, 2016); readings from rime-ice"
    private const val THUOCL_CITE = "Han Shiyi, Zhang Yuhui, Ma Yunshan, Tu Cunchao, Guo Zhipeng, Liu Zhiyuan, Sun Maosong. THUOCL: Tsinghua Open Chinese Lexicon. Tsinghua University, 2016."
    private const val GPL = "https://www.gnu.org/licenses/gpl-3.0.html"
    private const val BY = "https://creativecommons.org/licenses/by/4.0/"
    private const val BY_SA = "https://creativecommons.org/licenses/by-sa/4.0/"
    private const val SUDACHI = "https://sudachi.s3.ap-northeast-1.amazonaws.com/sudachidict-raw/20261015/"
    private const val SUDACHI_LEGAL = "https://github.com/WorksApplications/SudachiDict/blob/830bf9e1313f6f75235ba87ee041e144dbcad8c1/LEGAL"
    private val smallLex = Input.Plain("${SUDACHI}small_lex.zip", "e14eb78decd7b059218735738a626c618388da3f1faedb62e5509a1ca1657041", "small_lex.csv", "20261015")
    private val coreLex = Input.Plain("${SUDACHI}core_lex.zip", "32c1dc51db66218fdd68975ec3ecbd806628bc1f027ba4834baabd548fae2bae", "core_lex.csv", "20261015")

    private fun titles(en: String, zhCn: String, zhTw: String, ja: String) = mapOf("en" to en, "zh-CN" to zhCn, "zh-TW" to zhTw, "ja" to ja)

    /** The THUOCL lists: file suffix, id suffix, titles. */
    private val THUOCL_LISTS = listOf(
        listOf("IT", "it", "IT terms", "IT 词汇", "IT 詞彙", "IT 用語"),
        listOf("animal", "animal", "Animals", "动物", "動物", "動物"),
        listOf("caijing", "finance", "Finance", "财经", "財經", "金融"),
        listOf("car", "car", "Cars", "汽车", "汽車", "自動車"),
        listOf("chengyu", "idioms", "Idioms", "成语", "成語", "成語"),
        listOf("diming", "places", "Place names", "地名", "地名", "地名"),
        listOf("food", "food", "Food", "食物", "食物", "食べ物"),
        listOf("law", "law", "Law", "法律", "法律", "法律"),
        listOf("lishimingren", "people", "Historical figures", "历史名人", "歷史名人", "歴史上の人物"),
        listOf("medical", "medical", "Medicine", "医学", "醫學", "医学"),
        listOf("poem", "poetry", "Classical poetry", "古诗词", "古詩詞", "漢詩"),
    )

    /** Every downloadable source, in the order the settings list them. */
    val ALL: List<DictionarySource> = buildList {
        val wanxiang = listOf(
            listOf("diming", "Administrative divisions", "行政区划", "行政區劃", "行政区画"),
            listOf("yixue", "Medicine", "医学", "醫學", "医学"),
            listOf("huaxue", "Chemistry", "化学", "化學", "化学"),
            listOf("yaopin", "Medicines", "药品", "藥品", "医薬品"),
            listOf("wuzhong", "Plants and animals", "动植物", "動植物", "動植物"),
            listOf("fangyan", "Dialects", "方言", "方言", "方言"),
            listOf("shici", "Poetry", "诗词", "詩詞", "漢詩"),
            listOf("en", "English", "英文", "英文", "英語"),
        )
        for ((code, en, sc, tc, ja) in wanxiang) {
            val lang = if (code == "en") Lang.EN else Lang.ZH
            add(DictionarySource(if (lang == Lang.ZH) "zh-wanxiang-$code" else "en-wanxiang",
                titles("$en · Wanxiang", "万象 · $sc", "萬象 · $tc", "万象 · $ja"), lang, "domain", "CC BY 4.0", BY,
                "amzxyz and Wanxiang contributors · normalized readings and frequencies",
                listOf(Input.Release("amzxyz/RIME-LMDG", Regex("dicts[.]zip"), "dicts/$code.dict.yaml")), SourceFormat.RIME,
                compiled = lang == Lang.ZH, branchTitles = titles(en, sc, tc, ja)))
        }
        for (full in listOf(true, false)) {
            val key = if (full) "zhwiki" else "zhwiktionary"
            val title = if (full) titles("Chinese Wikipedia", "中文维基百科", "中文維基百科", "中国語版ウィキペディア")
                else titles("Chinese Wiktionary", "中文维基词典", "中文維基詞典", "中国語版ウィクショナリー")
            add(DictionarySource(if (full) "zh-wiki" else "zh-wiktionary", title, Lang.ZH, "general", "CC BY-SA 4.0", BY_SA,
                "Wikimedia contributors via Felix Yan · filtered titles and readings",
                listOf(Input.Release("felixonmars/fcitx5-pinyin-zhwiki", Regex("$key-[0-9]+[.]dict[.]yaml"))), SourceFormat.RIME_UNWEIGHTED, compiled = true))
        }
        add(DictionarySource("zh-ice-41448", titles("Rare characters · rime-ice", "雾凇 · 生僻字 41448", "霧凇 · 生僻字 41448", "霧凇 · 難字 41448"),
            Lang.ZH, "characters", "GPL-3.0", GPL, ICE_BY, listOf(Input.Release(ICE, Regex("cn_dicts\\.zip"), "cn_dicts/41448.dict.yaml")), SourceFormat.RIME_UNWEIGHTED, compiled = true))
        for (part in listOf("base", "ext")) {
            val title = if (part == "base") titles("rime-frost base", "白霜 · 基础", "白霜 · 基礎", "白霜 · 基本") else titles("rime-frost extension", "白霜 · 扩展", "白霜 · 擴充", "白霜 · 拡張")
            add(DictionarySource("zh-frost-$part", title, Lang.ZH, "general", "GPL-3.0", GPL, "gaboolic and rime-frost contributors",
                listOf(Input.Release("gaboolic/rime-frost", Regex("rime-frost-schemas[.]zip"), "cn_dicts/$part.dict.yaml")), SourceFormat.RIME, compiled = true))
        }
        add(DictionarySource("en-scowl", titles("American English · ESDB/SCOWL", "美式英语 · ESDB/SCOWL", "美式英語 · ESDB/SCOWL", "米国英語 · ESDB/SCOWL"),
            Lang.EN, "general", "SCOWL size 60", "https://wordlist.aspell.net/", "Kevin Atkinson and SCOWL contributors · US headwords",
            listOf(Input.Release("en-wl/wordlist", Regex("hunspell-en_US-[0-9.]+[.]zip"), "en_US.dic")), SourceFormat.HUNSPELL))
        for ((id, title, input) in listOf(
            Triple("small", titles("Sudachi · Basic", "Sudachi · 基础词汇", "Sudachi · 基礎詞彙", "Sudachi · 基本語彙"), smallLex),
            Triple("core", titles("Sudachi · Core additions", "Sudachi · 核心扩展", "Sudachi · 核心擴充", "Sudachi · コア追加語彙"), coreLex),
        )) add(DictionarySource("ja-sudachi-$id", title, Lang.JA, "general", "Apache-2.0 / BSD-3-Clause", SUDACHI_LEGAL,
            "Works Applications and UniDic contributors · surface and kana", listOf(input), SourceFormat.SUDACHI))
        add(DictionarySource("ja-rail", titles("Japan railway stations", "日本铁路车站", "日本鐵路車站", "日本の鉄道駅"), Lang.JA, "places", "CC BY 4.0 + Apache-2.0",
            "https://nlftp.mlit.go.jp/ksj/gml/datalist/KsjTmplt-N02-2025.html", "MLIT Japan N02-25 · station names joined with SudachiDict readings",
            listOf(Input.Plain("https://nlftp.mlit.go.jp/ksj/gml/data/N02/N02-25/N02-25_GML.zip", "aaf76af133b2e771e538fabc4646d2e443dc1d5a67b221382a28d744e706cc9f", "N02-25_GML/UTF-8/N02-25_Station.geojson", "2025"), coreLex, smallLex), SourceFormat.STATIONS))
        add(DictionarySource("ja-names", titles("Multilingual names · JMnedict", "中日英专名 · JMnedict", "中日英專名 · JMnedict", "日中英固有名詞 · JMnedict"), Lang.JA, "names",
            "CC BY-SA 4.0 (EDRDG) / GPL-3.0", "https://www.edrdg.org/edrdg/licence.html", "EDRDG JMnedict via scriptin · English spellings and rime-ice readings",
            listOf(Input.Release("scriptin/jmdict-simplified", Regex("jmnedict-all-.+[.]json[.]zip")), Input.Plain("${ICE_RAW}cn_dicts/8105.dict.yaml")), SourceFormat.NAMES))
        for ((id, title, rev, sha, license) in listOf(
            listOf("place-names", "地名", "e2383cdb232f5624db02be8f445f4f63f95ecc43", "229e21c29c9ce5ccffd61183f97700f2625ffc65685d1fc6cdc3bb86b313728e", "Public domain"),
            listOf("personal-names", "人名", "c2e80bb45d14fb546dc46c8b414662c1eeb73bf5", "fde7081b6ba021d6b3dffcd3f81f82a9cc6811fe62fa18738e9de02f21ee69cc", "Apache-2.0"),
            listOf("jawiki", "Wikipedia", "365cfde5ccc60a9fd980a15d83d30572f4839e4b", "5095969ed038d497347739f023dd16d93a25dfa0950ec9261a6284636c980396", "CC BY-SA 4.0"),
        )) {
            val repo = "utuhiro78/mozcdic-ut-$id"
            add(DictionarySource("ja-ut-$id", titles("Mozc UT · ${id.replace('-', ' ')}", "Mozc UT · $title", "Mozc UT · $title", "Mozc UT · $title"),
                Lang.JA, "names", license, "https://github.com/$repo#license", "utuhiro78 · ${if (id == "jawiki") "Japanese Wikipedia contributors" else if (id == "place-names") "Japan Post" else "mozcdic-ut"}",
                listOf(Input.Plain("https://raw.githubusercontent.com/$repo/$rev/mozcdic-ut-$id.txt.bz2", sha, revision = "2026-12-16")), SourceFormat.MOZC_UT))
        }
        add(DictionarySource(
            "zh-web-slang", titles("Web slang (Wikipedia)", "网络用语（维基百科）", "網路用語（維基百科）", "中国語のネットスラング（Wikipedia）"),
            Lang.ZH, "web-slang", "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/",
            "Chinese Wikipedia, through fcitx5-pinyin-zhwiki by Felix Yan",
            listOf(Input.Release("felixonmars/fcitx5-pinyin-zhwiki", Regex("web-slang-\\d+\\.dict\\.yaml"))), SourceFormat.RIME_UNWEIGHTED,
        ))
        add(DictionarySource(
            "zh-ice-base", titles("Modern Chinese vocabulary (rime-ice base)", "现代汉语常用与流行词（雾凇 base）", "現代漢語常用與流行詞（霧凇 base）", "現代中国語の基本・流行語彙（rime-ice base）"),
            Lang.ZH, "general", "GPL-3.0", GPL, ICE_BY,
            listOf(Input.Release(ICE, Regex("cn_dicts\\.zip"), "cn_dicts/base.dict.yaml")), SourceFormat.RIME, compiled = true,
        ))
        add(DictionarySource(
            "zh-ice-ext", titles("Extended Chinese vocabulary & slang (rime-ice ext)", "现代汉语扩展与网络词（雾凇 ext）", "現代漢語擴展與網路詞（霧凇 ext）", "現代中国語の拡張・ネット語彙（rime-ice ext）"),
            Lang.ZH, "general", "GPL-3.0", GPL, ICE_BY,
            listOf(Input.Release(ICE, Regex("cn_dicts\\.zip"), "cn_dicts/ext.dict.yaml")), SourceFormat.RIME, compiled = true,
        ))
        for (l in THUOCL_LISTS) {
            add(DictionarySource(
                "zh-thuocl-${l[1]}", titles("${l[2]} (THUOCL)", "${l[3]}（THUOCL）", "${l[4]}（THUOCL）", "中国語の${l[5]}（THUOCL）"),
                Lang.ZH, "domain", "MIT (THUOCL); readings GPL-3.0 (rime-ice)", "https://github.com/thunlp/THUOCL/blob/master/LICENSE", THUOCL_BY,
                listOf(Input.Plain("${THUOCL_RAW}THUOCL_${l[0]}.txt"), Input.Plain("${ICE_RAW}cn_dicts/8105.dict.yaml")), SourceFormat.THUOCL,
                notice = THUOCL_CITE, branchTitles = titles(l[2], l[3], l[4], l[5]),
            ))
        }
        add(DictionarySource(
            "en-ice-tech", titles("Technical English (rime-ice)", "技术与编程英文（雾凇）", "技術與程式英文（霧凇）", "技術・プログラミング英語（rime-ice）"),
            Lang.EN, "technical", "GPL-3.0", GPL, ICE_BY, listOf(Input.Release(ICE, Regex("en_dicts\\.zip"), "en_dicts/en_ext.dict.yaml")), SourceFormat.RIME_UNWEIGHTED,
        ))
    }

    /** The source with [id], or null. */
    fun of(id: String): DictionarySource? = ALL.firstOrNull { it.id == id }
}
