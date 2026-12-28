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
                else -> file.inputStream().use { it.dictionaryLines { line -> context.ensureActive(); jsonRecord(line)?.let { row -> wiktionary(row, writer) } } }
            }
            context.ensureActive()
            writer.finish(output)
        }
        if (count <= 0) throw JpRefException(JpRefProblem.EMPTY)
        JpRefCompiler.validateKdic(output)
        return CompiledJpRef(title, source.raw?.revision.orEmpty(), source.attribution, count)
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
        val kana = row.objects("forms").mapNotNull { form ->
            form.list("ruby")?.mapNotNull { (it as? List<*>)?.getOrNull(1) as? String }?.joinToString("")
        } + row.objects("sounds").mapNotNull { it.str("other") }
        val meanings = row.objects("senses").flatMap { it.list("glosses").orEmpty().filterIsInstance<String>() }
        put(writer, row.str("word"), kana, meanings.distinct().take(32).map { JapaneseDict.Sense(it.take(2048), "", emptyList()) })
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
