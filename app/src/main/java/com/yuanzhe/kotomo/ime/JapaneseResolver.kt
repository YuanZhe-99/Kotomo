package com.yuanzhe.kotomo.ime

import androidx.annotation.StringRes
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import com.yuanzhe.kotomo.ime.Inflection.DescribedWord
import com.yuanzhe.kotomo.ime.Inflection.Kind
import com.yuanzhe.kotomo.ime.Inflection.LexicalCategory
import com.yuanzhe.kotomo.ime.Inflection.Register

/** Compact part-of-speech classification badge shown in Japanese conjugation and dictionary headers. */
enum class PosBadge(@param:StringRes val labelRes: Int) {
    GODAN(R.string.jp_pos_badge_godan),
    ICHIDAN(R.string.jp_pos_badge_ichidan),
    SURU(R.string.jp_pos_badge_suru),
    KURU(R.string.jp_pos_badge_kuru),
    ADJ_I(R.string.jp_pos_badge_adj_i),
    ADJ_NA(R.string.jp_pos_badge_adj_na),
    NOUN(R.string.jp_pos_badge_noun),
    ADVERB(R.string.jp_pos_badge_adverb),
    EXPR(R.string.jp_pos_badge_expr),
}

/** Localized verb transitivity label parsed from built-in dictionary metadata. */
enum class Transitivity(@param:StringRes val labelRes: Int) {
    INTRANSITIVE(R.string.jp_trans_vi),
    TRANSITIVE(R.string.jp_trans_vt),
    BOTH(R.string.jp_trans_vt_vi),
    ;

    companion object {
        /** Maps dictionary transitivity tag text to [Transitivity], or null when absent/unknown. */
        fun parse(raw: String): Transitivity? = when (raw.trim()) {
            "自动词", "自動詞" -> INTRANSITIVE
            "他动词", "他動詞" -> TRANSITIVE
            "自・他动词", "自・他動詞", "他・自动词", "他・自動詞" -> BOTH
            else -> null
        }
    }
}

/**
 * Unified resolver normalizing both pure Japanese and Mixed Mode candidate long-presses into one
 * of three outcomes:
 * - [ResolvedPanel.Conjugation] (Category A): verbs, adjectives, keigo words, and sentences ending
 *   in a Japanese predicate -> opens directly in 2D Conjugation / Grammar Patterns panel.
 * - [ResolvedPanel.Dictionary] (Category B): non-conjugable single Japanese words (nouns, etc.)
 *   confirmed in the built-in dictionary or Mozc -> opens directly in the Dictionary detail view.
 * - `null` (Category C/D): non-Japanese Chinese/English candidates, emojis, raw ASCII, multi-segment
 *   non-conjugable phrases (e.g. `東京は`), or unknown fragments -> preserves `CandidateDetailsBar`.
 */
object JapaneseResolver {
    /** Normalized metadata describing a candidate selected via candidate bar, expanded grid, or segment panel. */
    data class CandidateInfo(
        val text: String,
        val reading: String,
        val segments: List<Pair<String, String>>,
        val isEmoji: Boolean = false,
        val isMixed: Boolean = false,
        val mixedTarget: Lang? = null,
        val mixedLastTyped: Lang? = null,
        val chineseSwitch: String? = null,
    )

    /** Result produced by [resolve] telling UI which fused view to open directly. */
    sealed interface ResolvedPanel {
        /** Category A: conjugable word or sentence opening directly on the Conjugation view. */
        data class Conjugation(
            val target: Inflection.Target,
            val baseLemma: String = target.word.baseLemma,
            val baseReading: String = target.word.baseReading,
            val dictEntry: JapaneseDict.Entry?,
            val dictEntries: List<JapaneseDict.LayeredEntry> = emptyList(),
            val headerReading: String,
            val pitches: List<Int>,
            val summaryZh: String,
            val posBadge: PosBadge,
            val transitivity: Transitivity?,
            val initialForm: ConjugationForm,
            val initialRegister: Register,
            val chineseSwitch: String?,
            val hasPatterns: Boolean,
        ) : ResolvedPanel

        /** Category B: single Japanese word opening directly on the built-in Dictionary detail view. */
        data class Dictionary(
            val lemma: String,
            val reading: String,
            val pitches: List<Int>,
            val posBadge: PosBadge,
            val transitivity: Transitivity?,
            val dictEntry: JapaneseDict.Entry?,
            val dictEntries: List<JapaneseDict.LayeredEntry> = emptyList(),
            val summaryZh: String,
            val chineseSwitch: String?,
        ) : ResolvedPanel
    }

    private val POLITE_ENDINGS = listOf("ます", "ません", "ました", "ませんでした", "ましょう", "でした", "です", "ございます")
    private val SKIPPED_MOZC_POS = setOf("助詞", "助動詞", "記号")

    /**
     * Resolves [info] on a background/engine thread using [describe] (Mozc dictionary lookup) and
     * single dictionary [dict]. Pure and safe to run on the JVM without Android views.
     */
    fun resolve(
        info: CandidateInfo,
        describe: (surface: String, reading: String) -> DescribedWord?,
        dict: JapaneseDict?,
    ): ResolvedPanel? = resolve(info, describe, JapaneseDict.JapaneseDictStack.single(dict))

    /**
     * Resolves [info] on a background/engine thread using [describe] (Mozc dictionary lookup) and
     * layered dictionary stack [dictStack]. Pure and safe to run on the JVM without Android views.
     */
    fun resolve(
        info: CandidateInfo,
        describe: (surface: String, reading: String) -> DescribedWord?,
        dictStack: JapaneseDict.JapaneseDictStack?,
    ): ResolvedPanel? {
        if (!isJapaneseCandidate(info)) return null

        val segs = info.segments.ifEmpty { listOf(info.text to info.reading) }
        val chineseAction = info.chineseSwitch?.trim()?.takeIf { it.isNotEmpty() && it != info.text }

        val target = Inflection.extractTarget(segs, describe)
        if (
            target != null && (
                segs.size == 1 ||
                    target.word.kind !is Kind.Lexical ||
                    target.forms.any { target.prefix + it.text + target.suffix != info.text }
                )
        ) {
            val forms = Inflection.availableForms(target.word)
            val detected = Inflection.detectForm(target.word, target.currentSurface)
            val initialForm = if (detected in forms) detected else (forms.firstOrNull() ?: ConjugationForm.DICTIONARY)
            val initialRegister = detectRegister(target.word, initialForm, target.currentSurface, target.forms)
            val baseLemma = target.word.baseLemma
            val baseReading = target.word.baseReading
            val dictHits = dictStack?.lookup(baseLemma, baseReading).orEmpty().ifEmpty {
                if (baseLemma != target.word.text) {
                    dictStack?.lookup(target.word.text, target.word.reading).orEmpty()
                } else {
                    emptyList()
                }
            }
            val dictEntry = dictHits.firstOrNull()?.entry
            val matchedReading = JapaneseDict.JapaneseDictStack.preferredReading(dictHits, baseReading)
            val headerReading = matchedReading?.kana ?: baseReading
            val pitches = matchedReading?.pitches.orEmpty()
            val summaryZh = JapaneseDict.JapaneseDictStack.bestSummary(dictHits, headerReading)
            val badge = posBadge(target.word)
            val transitivity = dictHits.firstNotNullOfOrNull { Transitivity.parse(it.entry.transitivity) }
            val hasPatterns = GrammarPatterns.availableBaseForms(target.word).isNotEmpty()
            return ResolvedPanel.Conjugation(
                target = target,
                baseLemma = baseLemma,
                baseReading = baseReading,
                dictEntry = dictEntry,
                dictEntries = dictHits,
                headerReading = headerReading,
                pitches = pitches,
                summaryZh = summaryZh,
                posBadge = badge,
                transitivity = transitivity,
                initialForm = initialForm,
                initialRegister = initialRegister,
                chineseSwitch = chineseAction,
                hasPatterns = hasPatterns,
            )
        }

        // Category B applies only to single-word/single-segment Japanese candidates so multi-segment
        // non-conjugable phrases (e.g. `東京は`) fall back gracefully to CandidateDetailsBar.
        if (segs.size != 1 || info.text.all { it.code < 0x3000 || isPunctuationOrSymbol(it) }) {
            return null
        }

        val dictHits = dictStack?.lookup(info.text, info.reading).orEmpty()
        val desc = if (dictHits.isEmpty() && (info.reading.isNotEmpty() || containsKana(info.text))) {
            describe(info.text, info.reading.ifEmpty { info.text })
        } else {
            null
        }
        val firstMozcPos = desc?.pos?.substringBefore(',')
        if (dictHits.isEmpty() && (desc == null || firstMozcPos in SKIPPED_MOZC_POS)) {
            return null
        }

        val entry = dictHits.firstOrNull()?.entry
        val lemma = entry?.lemma ?: desc?.entry?.takeIf { it.isNotEmpty() } ?: info.text
        val pref = JapaneseDict.JapaneseDictStack.preferredReading(dictHits, info.reading)
        val resolvedReading = pref?.kana
            ?: desc?.reading?.takeIf { it.isNotEmpty() }
            ?: info.reading.ifEmpty { info.text }
        val pitches = pref?.pitches.orEmpty()
        val badge = dictHits.firstNotNullOfOrNull { hit ->
            hit.entry.pos.takeIf { it.isNotEmpty() }?.let { posBadgeFromText(it, desc?.pos) }
        } ?: posBadgeFromText(entry?.pos, desc?.pos)
        val transitivity = dictHits.firstNotNullOfOrNull { Transitivity.parse(it.entry.transitivity) }
        val summaryZh = JapaneseDict.JapaneseDictStack.bestSummary(dictHits, resolvedReading)

        return ResolvedPanel.Dictionary(
            lemma = lemma,
            reading = resolvedReading,
            pitches = pitches,
            posBadge = badge,
            transitivity = transitivity,
            dictEntry = entry,
            dictEntries = dictHits,
            summaryZh = summaryZh,
            chineseSwitch = chineseAction,
        )
    }

    /** Returns whether [info] carries genuine Japanese linguistic signal in Japanese or Mixed mode. */
    fun isJapaneseCandidate(info: CandidateInfo): Boolean {
        if (info.isEmoji || info.text.isBlank()) return false
        if (!info.isMixed) {
            return info.reading.isNotEmpty() || containsKana(info.text)
        }
        return info.mixedTarget == Lang.JAPANESE ||
            info.mixedLastTyped == Lang.JAPANESE ||
            containsKana(info.text)
    }

    /** Infers the initial [Register] tab whose cell matches [surface]. */
    internal fun detectRegister(
        word: Inflection.Word,
        form: ConjugationForm,
        surface: String,
        legacyForms: List<Inflection.Inflected> = emptyList(),
    ): Register {
        if (word.kind is Kind.Lexical) {
            return legacyForms.firstOrNull { it.text == surface }?.register ?: Register.PLAIN
        }
        val order = if (POLITE_ENDINGS.any { surface.endsWith(it) }) {
            listOf(Register.POLITE, Register.PLAIN, Register.HONORIFIC, Register.HUMBLE)
        } else {
            listOf(Register.PLAIN, Register.POLITE, Register.HONORIFIC, Register.HUMBLE)
        }
        for (reg in order) {
            val cell = Inflection.conjugate(word, form, reg) ?: continue
            if (cell.primary.text == surface || cell.alternatives.any { it.text == surface }) {
                return reg
            }
        }
        return if (POLITE_ENDINGS.any { surface.endsWith(it) }) Register.POLITE else Register.PLAIN
    }

    /** Maps a morphological [Inflection.Word] into its compact [PosBadge]. */
    fun posBadge(word: Inflection.Word): PosBadge = when (val k = word.kind) {
        is Kind.Godan -> PosBadge.GODAN
        is Kind.Ichidan -> PosBadge.ICHIDAN
        Kind.Kuru -> PosBadge.KURU
        is Kind.Suru -> PosBadge.SURU
        is Kind.Adjective -> PosBadge.ADJ_I
        Kind.NaAdjective -> PosBadge.ADJ_NA
        is Kind.Lexical -> when (k.category) {
            LexicalCategory.NOUN, LexicalCategory.PRONOUN -> PosBadge.NOUN
            LexicalCategory.ADVERB -> PosBadge.ADVERB
            LexicalCategory.EXPRESSION -> PosBadge.EXPR
        }
    }

    /** Maps dictionary [dictPos] or Mozc `id.def` [mozcPos] string into a compact [PosBadge]. */
    fun posBadgeFromText(dictPos: String?, mozcPos: String?): PosBadge {
        val dp = dictPos.orEmpty()
        return when {
            dp.contains("五段") -> PosBadge.GODAN
            dp.contains("一段") -> PosBadge.ICHIDAN
            dp.contains("サ変") -> PosBadge.SURU
            dp.contains("カ変") -> PosBadge.KURU
            dp.contains("い形") -> PosBadge.ADJ_I
            dp.contains("な形") -> PosBadge.ADJ_NA
            dp.contains("副词") || dp.contains("副詞") -> PosBadge.ADVERB
            dp.contains("感叹词") || dp.contains("感動詞") -> PosBadge.EXPR
            dp.isNotEmpty() -> PosBadge.NOUN
            else -> when (mozcPos.orEmpty().substringBefore(',')) {
                "形容詞" -> PosBadge.ADJ_I
                "副詞" -> PosBadge.ADVERB
                "感動詞", "接続詞" -> PosBadge.EXPR
                else -> PosBadge.NOUN
            }
        }
    }

    private fun containsKana(s: String): Boolean = s.any { ch ->
        ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\uFF66'..'\uFF9F'
    }

    private fun isPunctuationOrSymbol(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.CONNECTOR_PUNCTUATION.toInt() ||
            type == Character.DASH_PUNCTUATION.toInt() ||
            type == Character.START_PUNCTUATION.toInt() ||
            type == Character.END_PUNCTUATION.toInt() ||
            type == Character.OTHER_PUNCTUATION.toInt() ||
            type == Character.MATH_SYMBOL.toInt() ||
            type == Character.CURRENCY_SYMBOL.toInt() ||
            type == Character.OTHER_SYMBOL.toInt() ||
            ch == '。' || ch == '、' || ch == '！' || ch == '？' || ch == '・'
    }
}
