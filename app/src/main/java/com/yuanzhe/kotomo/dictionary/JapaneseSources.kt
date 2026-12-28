package com.yuanzhe.kotomo.dictionary

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Reads the published UTF-8 records without allocating an entire dictionary or a giant text line. */
internal fun InputStream.dictionaryLines(maxBytes: Long = Downloader.MAX_UNPACKED, accept: (String) -> Unit) {
    val buffer = ByteArray(64 * 1024)
    val line = java.io.ByteArrayOutputStream()
    val decoder = Charsets.UTF_8.newDecoder()
    var bytes = 0L
    fun emit() {
        if (line.size() > 0) accept(decoder.decode(java.nio.ByteBuffer.wrap(line.toByteArray())).toString().removeSuffix("\r"))
        line.reset()
    }
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        bytes += n
        if (bytes > maxBytes) throw IOException("Unpacked dictionary exceeds limit")
        var start = 0
        for (i in 0 until n) if (buffer[i] == 10.toByte()) {
            line.write(buffer, start, i - start)
            emit()
            start = i + 1
        }
        line.write(buffer, start, n - start)
        if (line.size() > 1024 * 1024) throw IOException("Oversize dictionary record")
    }
    emit()
}

/** Parses records from the line-oriented JSON exports used by the catalog. */
@Suppress("UNCHECKED_CAST")
internal fun jsonRecord(line: String): Map<String, Any?>? {
    val trimmed = line.trim().removeSuffix(",")
    if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) return null
    return try { Json.parse(trimmed) as? Map<String, Any?> } catch (e: Json.JsonException) { throw IOException("Invalid dictionary record", e) }
}

/** Gets a bounded list of nested objects from a dictionary record. */
@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.objects(key: String) = list(key).orEmpty().take(128).mapNotNull { it as? Map<String, Any?> }

/** Streams a single matching JSON member. ZIP filenames never become filesystem paths. */
internal fun jsonArchive(file: File, prefix: String, accept: (Map<String, Any?>) -> Unit) {
    ZipFile(file).use { archive ->
        val item = archive.entries().asSequence().singleOrNull { it.name.startsWith(prefix) && it.name.endsWith(".json") }
            ?: throw IOException("Missing dictionary JSON")
        archive.getInputStream(item).use { input -> input.dictionaryLines { line -> jsonRecord(line)?.let(accept) } }
    }
}

/** Converts Japanese input dictionaries to validated spelling and reading pairs. */
internal object JapaneseSources {
    /** Reads literal surface and pronunciation columns. Rows with quoted delimiters are excluded. */
    fun sudachi(file: File, out: Conversion, stations: Set<String>? = null) {
        file.inputStream().use { input -> input.dictionaryLines { line ->
            val c = line.split(',', limit = 20)
            if (c.size != 19 || c[3].toIntOrNull() == null || '"' in c[4]) return@dictionaryLines out.drop(Drop.FORMAT)
            val word = c[4]
            if (stations == null) out.add(word, c[11], null)
            else if (word in stations && c[5] == "名詞") {
                out.add(word, c[11], null)
                out.add(word + "駅", c[11] + "えき", null)
            }
        } }
    }

    /** Joins MLIT station names with matching Sudachi entries, without guessing any readings. */
    fun stations(geo: File, lexicons: List<File>, out: Conversion) {
        val names = HashSet<String>()
        geo.inputStream().use { it.dictionaryLines { row ->
            if ("N02_005" in row) jsonRecord(row)?.obj("properties")?.str("N02_005")?.let(names::add)
            if (names.size > 50000) throw IOException("Too many station names")
        } }
        lexicons.forEach { sudachi(it, out, names) }
    }

    /** Decodes one bounded mozcdic-ut bzip2 stream. The two POS numbers and cost are not words. */
    fun ut(file: File, out: Conversion) {
        file.inputStream().buffered().use { raw -> BZip2CompressorInputStream(raw).use { input ->
            input.dictionaryLines { line ->
                val parts = line.split('\t', limit = 6)
                if (parts.size != 5 || (1..3).any { parts[it].toIntOrNull() == null }) out.drop(Drop.FORMAT)
                else out.add(parts[4], parts[0], null)
            }
        } }
    }

    /** Associates permitted JMnedict readings with spellings, plus English and unambiguous pinyin keys. */
    fun names(file: File, chars: File, out: Conversion, work: File?) {
        val readings = chars.useLines(block = Convert::characters).trusted
        val aliases = work?.let { File(it, ALIASES).bufferedWriter() }
        aliases.use { writer ->
            jsonArchive(file, "jmnedict-all-") { row ->
                val kanji = row.objects("kanji").mapNotNull { it.str("text") }.take(8)
                val english = row.objects("translation").flatMap { it.objects("translation") }.filter { it.str("lang") == "eng" }
                    .mapNotNull { it.str("text")?.lowercase()?.replace(" ", "") }.filter { ENGLISH.matches(it) }.distinct().take(4)
                for (form in row.objects("kana").take(8)) {
                    val kana = form.str("text")?.let(Readings::kana) ?: continue
                    val allowed = form.list("appliesToKanji").orEmpty()
                    for (word in kanji.ifEmpty { listOf(kana) }) {
                        if (allowed.isNotEmpty() && "*" !in allowed && word !in allowed) continue
                        if (Readings.text(word).first != word) continue
                        out.add(word, kana, null)
                        if (writer == null) continue
                        for (alias in english) writer.write("e$alias\t$word\t$kana\n")
                        val points = word.codePoints().toArray()
                        if (points.isNotEmpty() && points.all { it in readings }) {
                            val pinyin = points.joinToString("") { readings.getValue(it) }
                            if (ENGLISH.matches(pinyin)) writer.write("p$pinyin\t$word\t$kana\n")
                        }
                    }
                }
            }
        }
    }

    const val ALIASES = "names.tsv"
    private val ENGLISH = Regex("[a-z]{2,64}")
}
