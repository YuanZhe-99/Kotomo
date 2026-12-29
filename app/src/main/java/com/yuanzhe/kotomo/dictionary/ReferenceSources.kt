package com.yuanzhe.kotomo.dictionary

import android.database.sqlite.SQLiteDatabase
import com.github.luben.zstd.ZstdInputStream
import com.yuanzhe.kotomo.ime.JapaneseDict
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Converts download-only reference formats to the same local KJPD representation as JMdict. */
internal object ReferenceSources {
    private const val MAX_DATABASE_BYTES = 800L * 1024 * 1024

    /** Compiles a verified source to a staging file. Cancellation never publishes a partial index. */
    suspend fun compile(source: JpRefSource, file: File, output: File, work: File, title: String): CompiledJpRef {
        val context = currentCoroutineContext()
        if (source.id == JpRefSources.COMMON || source.id == JpRefSources.FULL) return JpRefCompiler.compileJmdict(file, output, work, title, context)
        val count = KdicWriter(work, context).use { writer ->
            when (source.id) {
                JpRefSources.KANJI -> jsonArchive(file, "kanjidic2-en-") { context.ensureActive(); kanji(it, writer) }
                JpRefSources.ACCENTS -> file.inputStream().use { it.dictionaryLines { line -> context.ensureActive(); pitch(line, writer) } }
                JpRefSources.TOMOSHI -> tomoshi(file, work, writer)
                else -> file.inputStream().use { it.dictionaryLines { line ->
                    context.ensureActive()
                    val row = jsonRecord(line) ?: return@dictionaryLines
                    if (source.id.startsWith("study-")) study(source, row, writer) else wiktionary(row, writer)
                } }
            }
            context.ensureActive()
            writer.finish(output)
        }
        if (count <= 0) throw JpRefException(JpRefProblem.EMPTY)
        JpRefCompiler.validateKdic(output)
        return CompiledJpRef(title, source.raw?.revision.orEmpty(), source.attribution, count)
    }

    /** Selects direct senses and their own examples, excluding media and external links. */
    private fun study(source: JpRefSource, row: Map<String, Any?>, writer: KdicWriter) {
        val lang = row.str("lang_code") ?: return
        if (!source.id.startsWith("study-$lang-")) return
        val word = row.str("word")?.let { Readings.text(it).first } ?: return
        val senses = currentSenses(row).mapNotNull { sense ->
            val gloss = sense.list("glosses")?.filterIsInstance<String>()?.lastOrNull()?.studyText(2048) ?: return@mapNotNull null
            val example = sense.objects("examples").firstOrNull { "ref" !in it && it.str("text")?.studyText(240) != null }
            val translation = example?.str("translation")?.studyText(240)
            JapaneseDict.Sense(gloss, example?.str("text").orEmpty().trim(), listOfNotNull(translation))
        }.distinct().take(32)
        if (senses.isEmpty()) return
        val forms = row.objects("forms")
        val sounds = row.objects("sounds")
        val pos = row.str("pos").orEmpty().takeIf { it in studyPos }.orEmpty()
        if (lang == "en") {
            val ipa = sounds.firstNotNullOfOrNull { it.str("ipa")?.studyText(64) }.orEmpty()
            val variants = forms.filter { form -> form.list("tags").orEmpty().any { it in inflectionTags } }
                .mapNotNull { it.str("form")?.let { f -> Readings.text(f).first } }.distinct().take(12)
            writeStudy(writer, word, ipa, senses, (listOf(word) + variants).map(String::lowercase), pos, variants)
        } else if (lang == "zh") {
            val pinyin = sounds.firstNotNullOfOrNull { sound ->
                if ("拼音" in sound.list("raw_tags").orEmpty() || "Pinyin" in sound.list("tags").orEmpty()) {
                    sound.str("zh_pron")?.takeIf { it.length <= 256 && Readings.pinyin(it) != null }
                } else null
            }.orEmpty()
            val aliases = forms.filter { form -> form.list("tags").orEmpty().any { it in chineseScripts } }
                .mapNotNull { it.str("form")?.let { f -> Readings.text(f).first } }
            writeStudy(writer, word, pinyin, senses, listOf(word) + aliases, pos)
        }
    }

    private val studyPos = setOf("noun", "verb", "adj", "adv", "pron", "prep", "conj", "intj", "name", "num", "det", "phrase")
    private val inflectionTags = setOf("plural", "third-person", "past", "participle", "comparative", "superlative")
    private val chineseScripts = setOf("Traditional-Chinese", "Simplified-Chinese")
    private val noncurrent = setOf("archaic", "obsolete", "rare", "historical", "dated", "dialectal")
    private val specialist = setOf("植物", "動物", "鉱物", "化学", "生物学", "医学", "数学", "物理学")
    private val nameOrPointer = Regex("(姓氏|姓|人名|女性人名|男性人名|同上|同前|同上所述|同左)[。.]?")

    /** Keeps publisher order within the same usage group as the bundled study indexes. */
    private fun currentSenses(row: Map<String, Any?>) = row.objects("senses").filterNot { sense ->
        sense.list("tags").orEmpty().any { it in noncurrent } ||
            (sense.list("glosses")?.lastOrNull() as? String)?.matches(nameOrPointer) == true
    }.sortedBy { sense ->
        when {
            sense.list("tags").orEmpty().any { it == "slang" || it == "vulgar" } -> 2
            sense.list("raw_tags").orEmpty().any { it in specialist } -> 1
            else -> 0
        }
    }

    /** Accepts bounded single-line definitions and examples without links or template fragments. */
    private fun String.studyText(limit: Int) = trim().takeIf { text ->
        text.isNotEmpty() && text.length <= limit && "://" !in text && "[[" !in text && "]]" !in text &&
            text.none { it.isISOControl() || it == '\uFFFD' || it == '{' || it == '}' || it == '\u2028' || it == '\u2029' }
    }

    /** Writes a study record. Only explicit spellings are searchable, never IPA or pinyin. */
    private fun writeStudy(writer: KdicWriter, word: String, reading: String, senses: List<JapaneseDict.Sense>, keys: List<String>,
                           pos: String = "", forms: List<String> = emptyList()) {
        val readings = if (reading.isEmpty()) emptyList() else listOf(JapaneseDict.Reading(reading, emptyList(), true))
        writer.addEntry(word, pos, forms.joinToString(", "), readings, senses, keys, lookupKeysOnly = true)
    }

    /** Validates a headword, its Japanese readings and definitions before indexing. */
    private fun put(writer: KdicWriter, word: String?, kana: List<String>, senses: List<JapaneseDict.Sense>, pitches: List<Int> = emptyList(), aliases: List<String> = emptyList()) {
        val lemma = word?.let { Readings.text(it).first } ?: return
        val readings = kana.mapNotNull(Readings::kana).distinct().take(32).mapIndexed { i, k -> JapaneseDict.Reading(k, pitches, i == 0) }
        val definitions = senses.filter { it.zh.isNotBlank() || it.en.isNotBlank() }
        if (definitions.isEmpty() && pitches.isEmpty()) return
        writer.addEntry(lemma, "", "", readings, definitions, aliases.mapNotNull { Readings.text(it).first })
    }

    /** Extracts Japanese on/kun readings and English meanings without treating pinyin as kana. */
    private fun kanji(row: Map<String, Any?>, writer: KdicWriter) {
        val groups = row.obj("readingMeaning")?.objects("groups") ?: return
        val readings = groups.flatMap { it.objects("readings") }.filter { it.str("type") in listOf("ja_on", "ja_kun") }
            .mapNotNull { it.str("value")?.replace(".", "")?.trim('-') }
        val meanings = groups.flatMap { it.objects("meanings") }.filter { it.str("lang") == "en" }.mapNotNull { it.str("value") }
        put(writer, row.str("literal"), readings, listOf(JapaneseDict.Sense("", meanings.joinToString(", "), emptyList())))
    }

    /** Supplies pitch-only records that merge with gloss-bearing layers. */
    private fun pitch(line: String, writer: KdicWriter) {
        val columns = line.split('\t', limit = 4)
        if (columns.size != 3) return
        val kana = Readings.kana(columns[1]) ?: return
        val accents = columns[2].split(',').mapNotNull(String::toIntOrNull).filter { it in 0..kana.length }.distinct()
        put(writer, columns[0], listOf(kana), emptyList(), accents)
    }

    /** Reads only Japanese headwords, ruby and Chinese meanings. External links and audio are ignored. */
    private fun wiktionary(row: Map<String, Any?>, writer: KdicWriter) {
        if (row.str("lang_code") != "ja") return
        val word = row.str("word") ?: return
        val kana = row.objects("forms").mapNotNull { form ->
            if (form.str("form") != word) return@mapNotNull null
            val spans = form.list("ruby") ?: return@mapNotNull null
            val text = StringBuilder()
            var start = 0
            for (span in spans) {
                val pair = span as? List<*> ?: return@mapNotNull null
                val part = pair.getOrNull(0) as? String ?: return@mapNotNull null
                val reading = pair.getOrNull(1) as? String ?: return@mapNotNull null
                val index = word.indexOf(part, start)
                if (part.isEmpty() || index < 0) return@mapNotNull null
                text.append(word, start, index).append(reading)
                start = index + part.length
            }
            text.append(word.substring(start)).toString()
        } + row.objects("sounds").mapNotNull { it.str("other") }
        val meanings = currentSenses(row).flatMap { it.list("glosses").orEmpty().filterIsInstance<String>() }
        put(writer, word, kana, meanings.distinct().take(32).map { JapaneseDict.Sense(it.take(2048), "", emptyList()) })
    }

    /** Extracts bilingual glosses from the open Tomoshi entry data only. */
    internal fun tomoshiEntry(row: Map<String, Any?>, writer: KdicWriter) {
        val spellings = row.objects("kanji").mapNotNull { it.str("text") }
        val kana = row.objects("kana").mapNotNull { it.str("text") }
        val senses = row.objects("senses").map { sense ->
            val glosses = sense.objects("glosses")
            fun text(lang: String) = glosses.filter { it.str("lang") == lang }.mapNotNull { it.str("text") }.joinToString(", ").take(2048)
            JapaneseDict.Sense(text("zho"), text("eng"), emptyList())
        }
        put(writer, spellings.firstOrNull() ?: kana.firstOrNull(), kana, senses, aliases = spellings.drop(1))
    }

    /** Decodes a bounded Zstandard stream and reads a fixed projection through Android's read-only SQLite API. */
    private suspend fun tomoshi(file: File, work: File, writer: KdicWriter) {
        if (work.usableSpace < MAX_DATABASE_BYTES + JpRefCompiler.MAX_UNPACKED_BYTES) throw JpRefException(JpRefProblem.STORAGE)
        val db = File(work, "reference.db")
        try {
            file.inputStream().buffered().use { raw -> ZstdInputStream(raw).use { input ->
                input.setLongMax(27)
                db.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_DATABASE_BYTES) throw JpRefException(JpRefProblem.TOO_BIG)
                        out.write(buffer, 0, n)
                    }
                }
            } }
            SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { sql ->
                sql.rawQuery("SELECT data FROM entries WHERE length(data) BETWEEN 2 AND 262144", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        currentCoroutineContext().ensureActive()
                        val row = jsonRecord(cursor.getString(0)) ?: throw IOException("Missing entry")
                        tomoshiEntry(row, writer)
                    }
                }
            }
        } finally { db.delete() }
    }
}
