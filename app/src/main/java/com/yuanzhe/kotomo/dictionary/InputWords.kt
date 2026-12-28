package com.yuanzhe.kotomo.dictionary

import com.yuanzhe.kotomo.ime.JapaneseDict
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A generation of optional Japanese and English suggestions, independent of the native engine session. */
internal class InputWords(personal: List<Entry>, private val layers: List<Pair<Lang, JapaneseDict>>) {
    /** An exact hit with its kana reading, or an English word with no reading. */
    data class Hit(val text: String, val reading: String, val lang: Lang)

    private val words = personal.sortedWith(compareBy<Entry> { it.source != Source.MANUAL }.thenByDescending { it.weight })
        .groupBy { it.lang to (it.reading ?: it.text.lowercase()) }
    val empty get() = words.isEmpty() && layers.isEmpty()

    /** Finds exact hits in trust order, then optional English completions. Mapped reads run on Dispatchers.IO only. */
    fun find(raw: String, kana: String, english: Boolean, japanese: Boolean, pinyinNames: Boolean, englishNames: Boolean, allowPersonal: Boolean): List<Hit> {
        val hits = LinkedHashMap<String, Hit>()
        val spelling = raw.trim().lowercase()
        val reading = Readings.kana(kana).orEmpty()
        fun lookup(lang: Lang, key: String, alias: Boolean = false) {
            if (key.isBlank() || key.length > 128 || hits.size >= LIMIT) return
            val personal = if (allowPersonal && !alias) words[lang to key].orEmpty().take(LIMIT) else emptyList()
            for (entry in personal) {
                if (entry.source != Source.MANUAL) break
                hits.putIfAbsent(entry.text, Hit(entry.text, entry.reading.orEmpty(), lang))
            }
            for ((language, dict) in layers) {
                if (lang != language) continue
                for (entry in dict.lookupExact(key, LIMIT)) {
                    if (hits.size >= LIMIT) return
                    hits.putIfAbsent(entry.lemma, Hit(entry.lemma, entry.readings.firstOrNull()?.kana.orEmpty(), lang))
                }
            }
            for (entry in personal) {
                if (hits.size >= LIMIT) return
                if (entry.source != Source.MANUAL) hits.putIfAbsent(entry.text, Hit(entry.text, entry.reading.orEmpty(), lang))
            }
        }
        if (english) lookup(Lang.EN, spelling)
        if (japanese) lookup(Lang.JA, reading)
        if (pinyinNames) lookup(Lang.JA, "@p$spelling", true)
        if (englishNames) lookup(Lang.JA, "@e$spelling", true)
        if (english && spelling.length in 3..64) for ((lang, layer) in layers) {
            if (hits.size >= LIMIT) break
            if (lang == Lang.EN) for (entry in layer.completions(spelling, LIMIT - hits.size)) {
                hits.putIfAbsent(entry.lemma, Hit(entry.lemma, "", lang))
            }
        }
        return hits.values.take(LIMIT)
    }

    companion object {
        const val FILE = "input.kdic"
        private const val LIMIT = 8

        /** Reuses the memory-mappable KJPD format. Lookup-only keys exclude surface forms and glosses. */
        suspend fun compile(root: File, entries: File, lang: Lang, aliases: File?) {
            val context = currentCoroutineContext()
            KdicWriter(root, context).use { writer ->
                entries.useLines { lines ->
                    for (line in lines.drop(1)) {
                        context.ensureActive()
                        val c = line.split('\t')
                        if (c.size != 4 || c[0] != lang.code || Readings.text(c[1]).first != c[1]) continue
                        val kana = if (lang == Lang.JA) Readings.kana(c[2]) ?: continue else ""
                        val readings = if (kana.isEmpty()) emptyList() else listOf(JapaneseDict.Reading(kana, emptyList(), true))
                        writer.addEntry(c[1], "", "", readings, emptyList(), listOf(kana.ifEmpty { c[1].lowercase() }), lookupKeysOnly = true)
                    }
                }
                aliases?.forEachLine { line ->
                    context.ensureActive()
                    val c = line.split('\t')
                    if (c.size == 3) writer.addEntry(c[1], "", "", listOf(JapaneseDict.Reading(c[2], emptyList(), true)), emptyList(), listOf("@" + c[0]), lookupKeysOnly = true)
                }
                if (writer.finish(File(root, FILE)) == 0) throw IOException("No valid input words")
            }
        }
    }
}
