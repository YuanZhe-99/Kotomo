package com.yuanzhe.kotomo.dictionary

import android.content.Context
import android.os.UserManager
import com.yuanzhe.kotomo.ime.JapaneseDict

/** Holds one source's meaning, with only its own example and optional example translation. */
data class StudySense(
    val lemma: String = "",
    val reading: String = "",
    val pos: String = "",
    val target: String = "",
    val gloss: String = "",
    val example: String = "",
    val translation: String = "",
    val source: String = "",
    val forms: String = "",
)

/** Looks up definitions in read-only, direction-specific indexes off the typing path. */
object StudyLexicon {
    internal val bundled = mapOf("zh-en" to "CC-CEDICT", "zh-ja" to "Wiktionary · Kaikki",
        "en-zh" to "Wiktionary · Kaikki", "en-ja" to "Wiktionary · Kaikki",
        "ja-en" to "JMdict", "ja-zh" to "Wiktionary · Kaikki")

    private var builtIn: List<JapaneseDict.DictLayer>? = null
    private var installed = emptyList<JapaneseDict.DictLayer>()
    private var generation = -1L

    /** Reads the requested language only. Call on a worker thread after a deliberate inspection. */
    fun lookup(context: Context, lang: String, text: String, reading: String = ""): List<StudySense> {
        val language = Lang.of(lang) ?: return emptyList()
        val word = Readings.text(text).first ?: return emptyList()
        return find(layers(context), language, word, reading)
    }

    /** Maps assets once and reopens installed layers on publication. Direct Boot uses only assets. */
    @Synchronized
    private fun layers(context: Context): List<JapaneseDict.DictLayer> {
        val base = builtIn ?: bundled.mapNotNull { (pair, source) ->
            JapaneseDict.openAsset(context, "study-$pair.kdic")?.let {
                JapaneseDict.DictLayer("study-$pair", source, it, builtIn = true)
            }
        }.also { builtIn = it }
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return base
        val store = JpRefStore.get(context)
        val revision = store.state.value.generation
        if (generation != revision) {
            installed = store.openLayers(study = true)
            generation = revision
        }
        return installed + base
    }

    /** Reads the study profile of KJPD. The two sense strings hold gloss and example. The optional
     * string list holds the paired example translation. The transitivity string holds inflections. */
    internal fun find(layers: List<JapaneseDict.DictLayer>, language: Lang, word: String, reading: String = ""): List<StudySense> {
        val key = if (language == Lang.EN) word.lowercase() else word
        val hint = canonical(language, reading)
        val results = ArrayList<StudySense>()
        val seen = HashSet<Triple<String, String, String>>()
        val counts = mutableMapOf<String, Int>()
        for (layer in layers) {
            val pair = layer.id.removePrefix("study-").take(5)
            if (!pair.startsWith("${language.code}-") || pair !in bundled) continue
            val target = pair.takeLast(2)
            for (entry in layer.dict.lookupExact(key, limit = 32).sortedBy { !it.lemma.equals(word, ignoreCase = true) }) {
                val pronunciation = entry.readings.firstOrNull()?.kana.orEmpty()
                if (hint != null && pronunciation.isNotEmpty()) {
                    val actual = canonical(language, pronunciation)
                    if (actual != null && actual != hint) continue
                }
                for (sense in entry.senses) {
                    if ((counts[target] ?: 0) >= 32) break
                    if (sense.zh.isBlank() || !seen.add(Triple(target, pronunciation, sense.zh))) continue
                    results += StudySense(entry.lemma, pronunciation, entry.pos, target, sense.zh, sense.en,
                        sense.readings.firstOrNull().orEmpty(), layer.title, entry.transitivity)
                    counts[target] = (counts[target] ?: 0) + 1
                }
            }
        }
        return results
    }

    /** Compares Mandarin tone marks and digits uniformly and folds katakana to hiragana. */
    private fun canonical(lang: Lang, reading: String): String? = when (lang) {
        Lang.ZH -> Readings.pinyin(reading.take(256))?.joinToString("")
        Lang.JA -> Readings.kana(reading)
        Lang.EN -> null
    }
}
