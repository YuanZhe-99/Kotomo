package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.dictionary.Json
import com.yuanzhe.kotomo.dictionary.list
import com.yuanzhe.kotomo.dictionary.str
import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import com.yuanzhe.kotomo.ime.Inflection.Kind
import com.yuanzhe.kotomo.ime.Inflection.Register
import com.yuanzhe.kotomo.ime.Inflection.Word
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Loads, filters, and joins Japanese grammar patterns from `assets/jp_grammar_patterns.json`.
 *
 * Notes: pure Kotlin parsing and morphological joining so unit tests run on the JVM without Android
 * dependencies; [load] parses the bundled asset once off the main thread.
 */
object GrammarPatterns {
    /** JLPT level filters shown in the left vertical rail of the grammar patterns panel. */
    enum class JlptLevel(val label: String) {
        ALL("ALL"),
        N5("N5"),
        N4("N4"),
        N3("N3"),
        N2("N2"),
        N1("N1"),
    }

    /** One register/colloquial variant inside a [GrammarPattern]. */
    data class Variant(
        val register: String,
        val suffix: String,
        val joinRule: String,
    )

    /** One Japanese grammar pattern entry parsed from `jp_grammar_patterns.json`. */
    data class Pattern(
        val id: String,
        val pattern: String,
        val jlptLevel: JlptLevel,
        val requiredForm: ConjugationForm,
        val posFilter: Set<String>,
        val meaningZh: String,
        val tags: List<String>,
        val variants: List<Variant>,
    )

    /** Base conjugation forms offered along the top bar of the grammar patterns view. */
    val BASE_FORMS: List<ConjugationForm> = listOf(
        ConjugationForm.DICTIONARY,
        ConjugationForm.MASU,
        ConjugationForm.TE,
        ConjugationForm.TA,
        ConjugationForm.NAI,
        ConjugationForm.POTENTIAL,
        ConjugationForm.PASSIVE,
    )

    private const val ASSET = "jp_grammar_patterns.json"

    @Volatile private var cached: List<Pattern>? = null

    /**
     * Parses [jsonText] in `jp_grammar_patterns.json` format into validated [Pattern] entries.
     * Inputs: [jsonText] strict UTF-8 JSON text.
     * Returns: parsed list of valid grammar patterns (invalid items are skipped safely).
     */
    fun parse(jsonText: String): List<Pattern> {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { Json.parse(jsonText) }.getOrNull() as? Map<String, Any?> ?: return emptyList()
        val rawPatterns = root.list("patterns").orEmpty()
        return rawPatterns.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val id = m.str("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val pattern = m.str("pattern")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val jlpt = m.str("jlptLevel")?.let { lvl -> JlptLevel.entries.firstOrNull { it != JlptLevel.ALL && it.label == lvl } }
                ?: return@mapNotNull null
            val formKey = m.str("requiredForm") ?: return@mapNotNull null
            val form = BASE_FORMS.firstOrNull { it.key == formKey } ?: return@mapNotNull null
            val posFilter = m.list("posFilter").orEmpty().filterIsInstance<String>().toSet()
            if (posFilter.isEmpty()) return@mapNotNull null
            val meaningZh = m.str("meaningZh").orEmpty()
            val tags = m.list("tags").orEmpty().filterIsInstance<String>()
            val variants = m.list("variants").orEmpty().mapNotNull { vItem ->
                @Suppress("UNCHECKED_CAST")
                val vm = vItem as? Map<String, Any?> ?: return@mapNotNull null
                val register = vm.str("register")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val suffix = vm.str("suffix")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val joinRule = vm.str("joinRule")?.takeIf { it.isNotEmpty() } ?: "append"
                Variant(register, suffix, joinRule)
            }
            if (variants.isEmpty()) return@mapNotNull null
            Pattern(id, pattern, jlpt, form, posFilter, meaningZh, tags, variants)
        }
    }

    /** Loads and caches the bundled `assets/jp_grammar_patterns.json` off the main thread. */
    suspend fun load(context: Context): List<Pattern> = cached ?: withContext(Dispatchers.IO) {
        val text = runCatching {
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull().orEmpty()
        parse(text).also { if (it.isNotEmpty()) cached = it }
    }

    /** Returns the base forms applicable to [word]'s grammatical class. */
    fun availableBaseForms(word: Word): List<ConjugationForm> = when (word.kind) {
        is Kind.Godan, is Kind.Ichidan, Kind.Kuru, is Kind.Suru -> {
            val supported = Inflection.availableForms(word).toSet()
            BASE_FORMS.filter { it in supported }
        }
        is Kind.Adjective, Kind.NaAdjective -> listOf(
            ConjugationForm.DICTIONARY,
            ConjugationForm.TE,
            ConjugationForm.TA,
            ConjugationForm.NAI,
        )
        is Kind.Lexical -> emptyList()
    }

    /** Filters [patterns] by [word] part of speech, selected [form], and [jlpt] level. */
    fun filter(
        patterns: List<Pattern>,
        word: Word,
        form: ConjugationForm,
        jlpt: JlptLevel = JlptLevel.ALL,
    ): List<Pattern> {
        val pos = posKey(word.kind) ?: return emptyList()
        return patterns.filter { p ->
            p.requiredForm == form &&
                pos in p.posFilter &&
                (jlpt == JlptLevel.ALL || p.jlptLevel == jlpt) &&
                p.variants.any { v -> join(word, p, v) != null }
        }
    }

    /**
     * Joins [word] with [variant] of [pattern] according to [Variant.joinRule].
     * Returns: `(surface, reading)` pair, or null when the word cannot form the required base.
     */
    fun join(word: Word, @Suppress("UNUSED_PARAMETER") pattern: Pattern, variant: Variant): Pair<String, String>? {
        val suffix = variant.suffix
        return when (variant.joinRule) {
            "append" -> when (word.kind) {
                Kind.NaAdjective -> (word.text + "だ" + suffix) to (word.reading + "だ" + suffix)
                is Kind.Suru -> (word.text + suffix) to (word.reading + suffix)
                else -> {
                    val base = Inflection.conjugate(word, ConjugationForm.DICTIONARY, Register.PLAIN)?.primary
                        ?: return null
                    (base.text + suffix) to (base.reading + suffix)
                }
            }
            "drop_da" -> when (word.kind) {
                Kind.NaAdjective, is Kind.Suru -> (word.text + suffix) to (word.reading + suffix)
                else -> {
                    val base = Inflection.conjugate(word, ConjugationForm.DICTIONARY, Register.PLAIN)?.primary
                        ?: return null
                    (base.text + suffix) to (base.reading + suffix)
                }
            }
            "na_insert_na" -> when (word.kind) {
                Kind.NaAdjective -> (word.text + "な" + suffix) to (word.reading + "な" + suffix)
                is Kind.Suru -> (word.text + suffix) to (word.reading + suffix)
                else -> {
                    val base = Inflection.conjugate(word, ConjugationForm.DICTIONARY, Register.PLAIN)?.primary
                        ?: return null
                    (base.text + suffix) to (base.reading + suffix)
                }
            }
            "suru_beki" -> {
                if (word.kind is Kind.Suru) {
                    val stemT = word.text.removeSuffix("する")
                    val stemR = word.reading.removeSuffix("する")
                    ("${stemT}す${suffix}") to ("${stemR}す${suffix}")
                } else {
                    (word.text + suffix) to (word.reading + suffix)
                }
            }
            "masu_stem" -> {
                val masu = Inflection.conjugate(word, ConjugationForm.MASU, Register.POLITE)?.primary
                    ?: return null
                if (!masu.text.endsWith("ます") || !masu.reading.endsWith("ます")) return null
                (masu.text.dropLast(2) + suffix) to (masu.reading.dropLast(2) + suffix)
            }
            "adj_stem" -> when (val k = word.kind) {
                is Kind.Adjective -> {
                    val st = if (k.ii) (if (word.text.startsWith("良")) "良" else "よ") else word.text.dropLast(1)
                    val sr = if (k.ii) "よ" else word.reading.dropLast(1)
                    // いい + そう uses よさそう when suffix begins with そ.
                    val link = if (k.ii && suffix.startsWith("そ")) "さ" else ""
                    (st + link + suffix) to (sr + link + suffix)
                }
                Kind.NaAdjective -> (word.text + suffix) to (word.reading + suffix)
                else -> {
                    val masu = Inflection.conjugate(word, ConjugationForm.MASU, Register.POLITE)?.primary
                        ?: return null
                    if (!masu.text.endsWith("ます") || !masu.reading.endsWith("ます")) return null
                    (masu.text.dropLast(2) + suffix) to (masu.reading.dropLast(2) + suffix)
                }
            }
            "te_direct" -> {
                val te = Inflection.conjugate(word, ConjugationForm.TE, Register.PLAIN)?.primary ?: return null
                (te.text + suffix) to (te.reading + suffix)
            }
            "te_chau" -> {
                val te = Inflection.conjugate(word, ConjugationForm.TE, Register.PLAIN)?.primary ?: return null
                if (te.text.isEmpty() || te.reading.isEmpty()) return null
                val voiced = te.reading.endsWith("で")
                val body = if (voiced && suffix.startsWith("ち")) "じ" + suffix.drop(1) else suffix
                (te.text.dropLast(1) + body) to (te.reading.dropLast(1) + body)
            }
            "te_toku" -> {
                val te = Inflection.conjugate(word, ConjugationForm.TE, Register.PLAIN)?.primary ?: return null
                if (te.text.isEmpty() || te.reading.isEmpty()) return null
                val voiced = te.reading.endsWith("で")
                val body = if (voiced && suffix.startsWith("と")) "ど" + suffix.drop(1) else suffix
                (te.text.dropLast(1) + body) to (te.reading.dropLast(1) + body)
            }
            "ta_direct" -> {
                val ta = Inflection.conjugate(word, ConjugationForm.TA, Register.PLAIN)?.primary ?: return null
                (ta.text + suffix) to (ta.reading + suffix)
            }
            "nai_direct" -> {
                val nai = Inflection.conjugate(word, ConjugationForm.NAI, Register.PLAIN)?.primary ?: return null
                (nai.text + suffix) to (nai.reading + suffix)
            }
            "nai_drop_i" -> {
                val nai = Inflection.conjugate(word, ConjugationForm.NAI, Register.PLAIN)?.primary ?: return null
                if (!nai.text.endsWith("ない") || !nai.reading.endsWith("ない")) return null
                (nai.text.dropLast(1) + suffix) to (nai.reading.dropLast(1) + suffix)
            }
            "nai_drop_nai" -> {
                if (word.kind is Kind.Suru && suffix.startsWith("ず")) {
                    val stemT = word.text.removeSuffix("する")
                    val stemR = word.reading.removeSuffix("する")
                    return ("${stemT}せ$suffix") to ("${stemR}せ$suffix")
                }
                val nai = Inflection.conjugate(word, ConjugationForm.NAI, Register.PLAIN)?.primary ?: return null
                if (!nai.text.endsWith("ない") || !nai.reading.endsWith("ない")) return null
                (nai.text.dropLast(2) + suffix) to (nai.reading.dropLast(2) + suffix)
            }
            "potential_direct" -> {
                val pot = Inflection.conjugate(word, ConjugationForm.POTENTIAL, Register.PLAIN)?.primary ?: return null
                (pot.text + suffix) to (pot.reading + suffix)
            }
            "potential_masu_stem" -> {
                val pot = Inflection.conjugate(word, ConjugationForm.POTENTIAL, Register.PLAIN)?.primary ?: return null
                if (!pot.text.endsWith("る") || !pot.reading.endsWith("る")) return null
                (pot.text.dropLast(1) + suffix) to (pot.reading.dropLast(1) + suffix)
            }
            "passive_direct" -> {
                val pass = Inflection.conjugate(word, ConjugationForm.PASSIVE, Register.PLAIN)?.primary ?: return null
                (pass.text + suffix) to (pass.reading + suffix)
            }
            "passive_masu_stem" -> {
                val pass = Inflection.conjugate(word, ConjugationForm.PASSIVE, Register.PLAIN)?.primary ?: return null
                if (!pass.text.endsWith("る") || !pass.reading.endsWith("る")) return null
                (pass.text.dropLast(1) + suffix) to (pass.reading.dropLast(1) + suffix)
            }
            else -> null
        }
    }

    private fun posKey(kind: Kind): String? = when (kind) {
        is Kind.Godan, is Kind.Ichidan, Kind.Kuru, is Kind.Suru -> "verb"
        is Kind.Adjective -> "adj_i"
        Kind.NaAdjective -> "adj_na"
        is Kind.Lexical -> null
    }
}
