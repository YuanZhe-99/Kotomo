package com.yuanzhe.kotomo.ime

/**
 * Conjugates Japanese words and phrases across four politeness registers for [FormsPanel]
 * (PLAN §10.1): verbs, i-adjectives, na-adjectives, curated keigo nouns/pronouns/adverbs, and
 * polite expressions, plus whole-sentence predicate extraction preserving prefixes and
 * sentence-final particles.
 *
 * Notes: pure Kotlin; zero network or database access. Verb and adjective rules follow Mozc's
 * id.def conjugation types (including row inference for generic `五段動詞` entries) covered by
 * `InflectionTest` (T16); honorific, humble, and lexical keigo tables guard irregular verbs
 * (`行く`, `来る`, `死ぬ`, `知る`, `わかる`), Sino-Japanese `サ変` prefixes (`ご〜`), and 1-mora
 * Ichidan stems (`出る`).
 */
object Inflection {
    /** The four politeness registers shown as tabs in [FormsPanel], in tab order. */
    enum class Register { PLAIN, POLITE, HONORIFIC, HUMBLE }

    /**
     * Names one inflected or lexical variant of the panel.
     * Each entry carries a distinct enum constant within a word so lookups by [Form] stay unique.
     */
    enum class Form(val register: Register) {
        PLAIN(Register.PLAIN),
        NAI(Register.PLAIN),
        TA(Register.PLAIN),
        TE(Register.PLAIN),
        PAST_NEGATIVE(Register.PLAIN),
        BA(Register.PLAIN),
        POTENTIAL(Register.PLAIN),
        VOLITIONAL(Register.PLAIN),
        PASSIVE(Register.PLAIN),
        CAUSATIVE(Register.PLAIN),
        IMPERATIVE(Register.PLAIN),
        ADNOMINAL(Register.PLAIN),
        ADVERBIAL(Register.PLAIN),
        POLITE(Register.POLITE),
        MASU(Register.POLITE),
        MASEN(Register.POLITE),
        MASHITA(Register.POLITE),
        MASENDESHITA(Register.POLITE),
        MASHOU(Register.POLITE),
        POTENTIAL_POLITE(Register.POLITE),
        TE_KUDASAI(Register.POLITE),
        POLITE_NEGATIVE(Register.POLITE),
        HONORIFIC_PLAIN(Register.HONORIFIC),
        HONORIFIC(Register.HONORIFIC),
        HONORIFIC_ALT(Register.HONORIFIC),
        HONORIFIC_PAST(Register.HONORIFIC),
        HONORIFIC_PASSIVE(Register.HONORIFIC),
        HONORIFIC_REQUEST(Register.HONORIFIC),
        HUMBLE_PLAIN(Register.HUMBLE),
        HUMBLE(Register.HUMBLE),
        HUMBLE_ALT(Register.HUMBLE),
        HUMBLE_PAST(Register.HUMBLE),
    }

    /** Lexical category for non-inflecting words that carry register/keigo alternates. */
    enum class LexicalCategory { NOUN, PRONOUN, ADVERB, EXPRESSION }

    /** One form candidate: its surface [text], hiragana [reading], target [register], and optional label string resource. */
    data class Inflected(
        val form: Form,
        val text: String,
        val reading: String,
        val register: Register = form.register,
        val customLabel: Int? = null,
    )

    /** A dictionary form (or lexical base entry) and how it conjugates or substitutes. */
    data class Word(val text: String, val reading: String, val kind: Kind) {
        /** Dictionary headword without synthesized `する` on `サ変接続` nouns (e.g. `紹介`). */
        val baseLemma: String get() = if (kind is Kind.Suru && kind.noun) text.removeSuffix("する") else text

        /** Base kana reading without synthesized `する` on `サ変接続` nouns (e.g. `しょうかい`). */
        val baseReading: String get() = if (kind is Kind.Suru && kind.noun) reading.removeSuffix("する") else reading
    }

    /**
     * Named conjugation rows for the 2D conjugation matrix ([conjugate] × [Register]).
     * Distinct from [Form], which labels the legacy flat 1D form entries returned by [forms].
     */
    enum class ConjugationForm(val key: String) {
        DICTIONARY("dictionary"),
        MASU("masu"),
        TE("te"),
        TA("ta"),
        NAI("nai"),
        POTENTIAL("potential"),
        PASSIVE("passive"),
        CAUSATIVE("causative"),
        CAUSATIVE_PASSIVE("causative_passive"),
        VOLITIONAL("volitional"),
        IMPERATIVE("imperative"),
        CONDITIONAL("conditional"),
        TARA("tara"),
        PAST_NEGATIVE("past_negative"),
        ADNOMINAL("adnominal"),
        ADVERBIAL("adverbial"),
    }

    /** One committable surface/reading result inside a 2D conjugation cell. */
    data class ConjugationVariant(val text: String, val reading: String)

    /** One `(ConjugationForm, Register)` cell holding a primary form and optional alternatives. */
    data class ConjugationCell(
        val primary: ConjugationVariant,
        val alternatives: List<ConjugationVariant> = emptyList(),
    )

    /** How a word conjugates or substitutes across registers. */
    sealed interface Kind {
        data class Godan(val row: Char, val special: Special = Special.NONE) : Kind
        data class Ichidan(val kureru: Boolean = false) : Kind
        data object Kuru : Kind
        /** する and verbs ending in it; [noun] for a サ変 noun (勉強), which takes する. */
        data class Suru(val noun: Boolean = false) : Kind
        data class Adjective(val ii: Boolean = false) : Kind
        data object NaAdjective : Kind
        data class Lexical(val category: LexicalCategory, val entries: List<Inflected>) : Kind
    }

    /** The 五段 verbs that conjugate unlike their row. */
    enum class Special { NONE, IKU, U_ONBIN, RA_SPECIAL, ARU }

    /** Minimal dictionary description fields returned by Mozc's `Describe`. */
    data class DescribedWord(val entry: String, val reading: String, val pos: String)

    /**
     * Extracted target inside a single word or multi-segment sentence: everything before ([prefix])
     * and after ([suffix], such as sentence-final particles `か`/`ね`/`よ` and punctuation) stays
     * intact when replacing [currentSurface] with one of [forms].
     */
    data class Target(
        val prefix: String,
        val word: Word,
        val currentSurface: String,
        val suffix: String,
        val forms: List<Inflected>,
    )

    /**
     * Finds the dictionary form of an entry Mozc described: [text] and [reading] of the entry,
     * [pos] its id.def fields (`動詞,自立,*,*,五段・カ行促音便,連用タ接続`).
     * Returns: the word, or null for a part of speech that does not conjugate or a form these
     * tables do not cover.
     */
    fun word(text: String, reading: String, pos: String): Word? {
        val f = pos.split(',')
        if (f.size < 6 || text.isEmpty() || reading.isEmpty()) return null
        val type = f[4]
        val form = f[5]
        if (f[0] == "名詞" && f[1] == "サ変接続") return Word(text + "する", reading + "する", Kind.Suru(noun = true))
        if (f[0] == "名詞" && f[1] == "形容動詞語幹") {
            return if (text in NON_NA_ADJECTIVES) null else Word(text, reading, Kind.NaAdjective)
        }
        return when {
            f[0] == "動詞" && type.startsWith("五段") -> godan(text, reading, type, form)
            f[0] == "動詞" && type.startsWith("一段") -> {
                val tails = if (form == "未然ウ接続") listOf("よう", "よ") else listOfNotNull(ICHIDAN_TAILS[form])
                tails.firstNotNullOfOrNull { strip(text, reading, it) }
                    ?.let { (t, r) -> Word(t + "る", r + "る", Kind.Ichidan(kureru = type == "一段・クレル")) }
            }
            f[0] == "動詞" && type.startsWith("カ変") -> kuru(text, reading, form)
            f[0] == "動詞" && (type == "サ変・スル" || type == "サ変・−スル") -> SURU_TAILS[form]?.firstNotNullOfOrNull { strip(text, reading, it, emptyStem = true) }
                ?.let { (t, r) -> Word(t + "する", r + "する", Kind.Suru()) }
            f[0] == "形容詞" && type.startsWith("形容詞") -> adjective(text, reading, type, form)
            else -> null
        }
    }

    /**
     * Looks up a curated keigo noun, pronoun, adverb, or polite expression matching [surface] or
     * [reading].
     * Returns: a [Word] with [Kind.Lexical], or null when [surface] is not in the curated table.
     */
    fun lexical(surface: String, reading: String = ""): Word? {
        if (surface.isEmpty() && reading.isEmpty()) return null
        return LEXICAL_BY_KEY[surface] ?: reading.takeIf { it.isNotEmpty() }?.let { LEXICAL_BY_KEY[it] }
    }

    /**
     * Lists all forms of [word] across the four [Register]s in display order.
     * Notes: deduplicates within each register (`register to text`), so forms shared across
     * registers (such as potential polite and passive honorific) remain reachable in both tabs.
     */
    fun forms(word: Word): List<Inflected> {
        val all = when (val k = word.kind) {
            is Kind.Godan -> godanForms(word, k) + keigo(word)
            is Kind.Ichidan -> ichidanForms(word, k) + keigo(word)
            Kind.Kuru -> kuruForms(word) + keigo(word)
            is Kind.Suru -> suruForms(word) + keigo(word)
            is Kind.Adjective -> adjectiveForms(word, k) + keigo(word)
            Kind.NaAdjective -> naAdjectiveForms(word)
            is Kind.Lexical -> k.entries
        }
        return all.distinctBy { it.register to it.text }
    }

    /**
     * Lists the 2D conjugation rows applicable to [word] in display order.
     * Inputs: [word] resolved via [resolve] or [word].
     * Returns: non-empty list of [ConjugationForm]s that produce at least one register cell.
     */
    fun availableForms(word: Word): List<ConjugationForm> {
        val candidates = when (word.kind) {
            is Kind.Godan, is Kind.Ichidan, Kind.Kuru, is Kind.Suru -> VERB_MATRIX_FORMS
            is Kind.Adjective -> I_ADJ_MATRIX_FORMS
            Kind.NaAdjective -> NA_ADJ_MATRIX_FORMS
            is Kind.Lexical -> listOf(ConjugationForm.DICTIONARY)
        }
        return candidates.filter { form -> Register.entries.any { reg -> conjugate(word, form, reg) != null } }
    }

    /**
     * Conjugates [word] for the 2D cell `([form], [register])`.
     * Inputs: [word] dictionary base; [form] target conjugation form; [register] politeness tier.
     * Returns: a [ConjugationCell] holding primary and alternative variants, or null when that
     * combination is inapplicable (for instance, passive/imperative on `ある` or passive on keigo).
     */
    fun conjugate(word: Word, form: ConjugationForm, register: Register): ConjugationCell? = when (val k = word.kind) {
        is Kind.Godan, is Kind.Ichidan, Kind.Kuru, is Kind.Suru -> when (register) {
            Register.PLAIN, Register.POLITE -> plainPoliteVerb(word, form, register)
            Register.HONORIFIC, Register.HUMBLE -> conjugateKeigoVerb(word, form, register)
        }
        is Kind.Adjective -> adjectiveCell(word, k, form, register)
        Kind.NaAdjective -> naAdjectiveCell(word, form, register)
        is Kind.Lexical -> if (form != ConjugationForm.DICTIONARY) null else {
            val matching = k.entries.filter { it.register == register }
            if (matching.isEmpty()) null else ConjugationCell(
                primary = ConjugationVariant(matching.first().text, matching.first().reading),
                alternatives = matching.drop(1).map { ConjugationVariant(it.text, it.reading) },
            )
        }
    }

    /**
     * Builds the full 2D conjugation matrix of [word] keyed by [ConjugationForm] and [Register].
     */
    fun matrix(word: Word): Map<ConjugationForm, Map<Register, ConjugationCell>> = buildMap {
        for (form in availableForms(word)) {
            val row = buildMap {
                for (reg in Register.entries) {
                    conjugate(word, form, reg)?.let { put(reg, it) }
                }
            }
            if (row.isNotEmpty()) put(form, row)
        }
    }

    /**
     * Infers which [ConjugationForm] of [word] best matches [surface], defaulting to
     * [ConjugationForm.DICTIONARY].
     */
    fun detectForm(word: Word, surface: String): ConjugationForm {
        if (surface.isEmpty() || surface == word.text || surface == word.baseLemma) return ConjugationForm.DICTIONARY
        val forms = availableForms(word)
        // Prefer PLAIN cells first so `-ます` surfaces map to MASU instead of `(DICTIONARY, POLITE)`.
        for (form in forms) {
            val cell = conjugate(word, form, Register.PLAIN) ?: continue
            if (cell.primary.text == surface || cell.alternatives.any { it.text == surface }) {
                return form
            }
        }
        for (form in forms) {
            for (reg in Register.entries) {
                val cell = conjugate(word, form, reg) ?: continue
                if (cell.primary.text == surface || cell.alternatives.any { it.text == surface }) {
                    return form
                }
            }
        }
        return ConjugationForm.DICTIONARY
    }

    /**
     * Lists all forms including the dictionary/plain entry itself, filtered to exclude forms
     * grammatically incompatible with a trailing particle [suffix] (such as imperative + `か` or
     * `静かだか`).
     */
    fun formsFor(word: Word, suffix: String = ""): List<Inflected> {
        val base = when (word.kind) {
            is Kind.Lexical -> emptyList()
            Kind.NaAdjective -> emptyList()
            else -> listOf(Inflected(Form.PLAIN, word.text, word.reading))
        }
        val raw = (base + forms(word)).distinctBy { it.register to it.text }
        if (!suffix.startsWith("か")) return raw
        return raw.filterNot { f ->
            f.form == Form.IMPERATIVE ||
                f.form == Form.TE_KUDASAI ||
                f.form == Form.HONORIFIC_REQUEST ||
                f.form == Form.TE ||
                f.form == Form.ADNOMINAL ||
                f.form == Form.ADVERBIAL ||
                (word.kind == Kind.NaAdjective && f.form == Form.PLAIN)
        }
    }

    /**
     * Resolves a surface/reading pair using a Mozc [described] result first, falling back to
     * curated [lexical] entries and a pure-Kotlin suffix [deinflect] pass.
     */
    fun resolve(surface: String, reading: String, described: DescribedWord? = null): Word? {
        val fromMozc = described?.let { word(it.entry, it.reading, it.pos) }
        val fromLex = lexical(surface, reading)
        if (fromLex != null) {
            // For expressions and keigo nouns/pronouns, prefer the curated register set; if the
            // entry also inflects as a na-adjective (e.g. 大丈夫), merge them.
            if (fromMozc != null && fromMozc.kind == Kind.NaAdjective && fromLex.kind is Kind.Lexical) {
                val combined = (forms(fromMozc) + fromLex.kind.entries).distinctBy { it.register to it.text }
                return Word(fromMozc.text, fromMozc.reading, Kind.Lexical(LexicalCategory.EXPRESSION, combined))
            }
            if (fromMozc == null || fromLex.kind is Kind.Lexical) return fromLex
        }
        return fromMozc ?: deinflect(surface, reading)
    }

    /**
     * Extracts the target predicate/word and its surrounding [Target.prefix] and [Target.suffix]
     * from a single-word or multi-segment sentence represented as `(surface, reading)` pairs.
     * Inputs: [segments] in sentence order; [describe] queries Mozc's dictionary on the engine thread.
     * Returns: a [Target] with at least one form different from [Target.currentSurface] (or any
     * valid form set for single words), or null when no conjugable/keigo target is found.
     */
    fun extractTarget(
        segments: List<Pair<String, String>>,
        describe: (surface: String, reading: String) -> DescribedWord?,
    ): Target? {
        if (segments.isEmpty()) return null
        val fullSurface = segments.joinToString("") { it.first }
        val fullReading = segments.joinToString("") { it.second }
        if (fullSurface.isEmpty()) return null

        lexical(fullSurface, fullReading)?.let { w ->
            val f = formsFor(w, "")
            if (f.isNotEmpty()) return Target("", w, fullSurface, "", f)
        }

        // Peel trailing punctuation and standalone sentence-final particle segments, keeping at
        // least one segment so the whole sentence never empties out.
        var bodyEnd = segments.size
        val suffixParts = ArrayDeque<String>()
        while (bodyEnd > 1) {
            val segText = segments[bodyEnd - 1].first
            if (segText.isEmpty() || segText.all { it in SENTENCE_PUNCTUATION } || segText in SENTENCE_PARTICLES) {
                suffixParts.addFirst(segText)
                bodyEnd--
            } else {
                break
            }
        }
        var suffix = suffixParts.joinToString("")
        val trimmed = segments.subList(0, bodyEnd)
        val trimmedSurface = trimmed.joinToString("") { it.first }
        val trimmedReading = trimmed.joinToString("") { it.second }
        lexical(trimmedSurface, trimmedReading)?.let { w ->
            val f = formsFor(w, suffix)
            if (f.isNotEmpty()) return Target("", w, trimmedSurface, suffix, f)
        }

        // Strip trailing punctuation stuck inside the last segment (e.g. `行くか？`).
        var (predSurface, predReading) = trimmed.last()
        var predPrefix = trimmed.dropLast(1).joinToString("") { it.first }
        while (predSurface.length > 1 && predSurface.last() in SENTENCE_PUNCTUATION) {
            val ch = predSurface.last()
            suffix = ch + suffix
            predSurface = predSurface.dropLast(1)
            if (predReading.endsWith(ch)) predReading = predReading.dropLast(1)
        }

        // Merge `<サ変接続> + <する conjugation>` across the last two segments (e.g. `勉強 + します`).
        if (trimmed.size >= 2) {
            val prev = trimmed[trimmed.size - 2]
            val prevDesc = if (prev.second.isNotEmpty()) describe(prev.first, prev.second) else null
            val prevPos = prevDesc?.pos?.split(',')
            val isSuruNoun = prevPos != null && prevPos.size >= 2 && prevPos[0] == "名詞" && prevPos[1] == "サ変接続" &&
                prevDesc.entry == prev.first
            val looksSuruTail = predSurface in SURU_AUX_SURFACES ||
                (describe(predSurface, predReading)?.pos?.contains("サ変・スル") == true)
            if (isSuruNoun && looksSuruTail) {
                val mergedSurface = prev.first + predSurface
                val mergedReading = prev.second + predReading
                val mergedDesc = describe(mergedSurface, mergedReading)
                resolve(mergedSurface, mergedReading, mergedDesc)?.let { w ->
                    val f = formsFor(w, suffix)
                    if (f.isNotEmpty()) {
                        return Target(
                            prefix = trimmed.dropLast(2).joinToString("") { it.first },
                            word = w,
                            currentSurface = mergedSurface,
                            suffix = suffix,
                            forms = f,
                        )
                    }
                }
            }
        }

        // Try resolving the final segment directly, or after stripping a stuck final particle
        // (`行くか`, `静かですね`, `行くよ`).
        resolve(predSurface, predReading, if (predReading.isNotEmpty()) describe(predSurface, predReading) else null)?.let { w ->
            val f = formsFor(w, suffix)
            if (f.isNotEmpty()) return Target(predPrefix, w, predSurface, suffix, f)
        }

        for (particle in ATTACHED_FINAL_PARTICLES) {
            if (predSurface.length > particle.length && predSurface.endsWith(particle)) {
                val stemS = predSurface.dropLast(particle.length)
                val stemR = if (predReading.length > particle.length && predReading.endsWith(particle)) {
                    predReading.dropLast(particle.length)
                } else {
                    stemS
                }
                val nextSuffix = particle + suffix
                val d = if (stemR.isNotEmpty()) describe(stemS, stemR) else null
                resolve(stemS, stemR, d)?.let { w ->
                    val f = formsFor(w, nextSuffix)
                    if (f.isNotEmpty()) return Target(predPrefix, w, stemS, nextSuffix, f)
                }
            }
        }

        return null
    }

    /**
     * Converts hiragana or full-width katakana into half-width katakana (`ｱ`–`ﾝ`, `ﾞ`, `ﾟ`, `ｰ`).
     * Used by [FormsPanel] for the script variants strip on single words.
     */
    fun halfWidthKatakana(kana: String): String {
        if (kana.isEmpty()) return ""
        val out = StringBuilder(kana.length * 2)
        for (raw in kana) {
            val ch = if (raw in '\u3041'..'\u3096') (raw.code + 0x60).toChar() else raw
            val mapped = HALF_KATA_MAP[ch]
            if (mapped != null) {
                out.append(mapped)
            } else {
                out.append(ch)
            }
        }
        return out.toString()
    }

    // --- dictionary forms -------------------------------------------------------------------

    private fun godan(text: String, reading: String, type: String, form: String): Word? {
        // Mozc's dictionary stores pre-inflected volitional tokens with trailing う (行こう, 書こう,
        // 飲もう) alongside bare 未然ウ接続 stems (行こ). Normalize trailing う before deriving row.
        val (t, r) = if (form == "未然ウ接続" && text.length >= 3 && reading.length >= 3 &&
            text.endsWith("う") && reading.endsWith("う") && reading[reading.length - 2] in GODAN_O_TO_ROW
        ) {
            text.dropLast(1) to reading.dropLast(1)
        } else {
            text to reading
        }
        var row = ROWS.entries.firstOrNull { type.contains(it.key) }?.value
        if (row == null && type == "五段動詞") {
            if (t.length < 2 || r.length < 2) return null
            val last = r.last()
            row = when (form) {
                "基本形" -> last.takeIf { it in COLUMNS }
                "未然形" -> GODAN_A_TO_ROW[last]
                "連用形" -> GODAN_I_TO_ROW[last]
                "仮定形", "命令ｅ" -> GODAN_E_TO_ROW[last]
                "未然ウ接続" -> GODAN_O_TO_ROW[last]
                else -> null
            } ?: return null
            if (form != "基本形" && t.last() != r.last()) return null
            return if (form == "基本形") {
                Word(t, r, Kind.Godan(row))
            } else {
                Word(t.dropLast(1) + row, r.dropLast(1) + row, Kind.Godan(row))
            }
        }
        if (row == null) return null
        val special = when {
            type.startsWith("五段・カ行促音便") -> Special.IKU
            type == "五段・ワ行ウ音便" -> Special.U_ONBIN
            type == "五段・ラ行特殊" -> Special.RA_SPECIAL
            type == "五段・ラ行アル" -> Special.ARU
            else -> Special.NONE
        }
        if (form == "基本形") return Word(t, r, Kind.Godan(row, special))
        if (form !in GODAN_FORMS || t.length < 2 || r.length < 2) return null
        return Word(t.dropLast(1) + row, r.dropLast(1) + row, Kind.Godan(row, special))
    }

    private fun kuru(text: String, reading: String, form: String): Word? {
        val tails = if (form == "未然ウ接続") listOf("こよう", "こよ") else listOfNotNull(KURU_TAILS[form])
        val tail = tails.firstOrNull { reading.endsWith(it) } ?: return null
        val readingStem = reading.dropLast(tail.length)
        val kanji = text.lastIndexOf('来')
        val textStem = when {
            kanji >= 0 -> text.substring(0, kanji)
            text.endsWith(tail) -> text.dropLast(tail.length)
            else -> return null
        }
        return Word(textStem + if (kanji >= 0) "来る" else "くる", readingStem + "くる", Kind.Kuru)
    }

    private fun adjective(text: String, reading: String, type: String, form: String): Word? {
        if (type == "形容詞・イイ") return Word(if (text.startsWith("良")) "良い" else "いい", "いい", Kind.Adjective(ii = true))
        val tail = ADJECTIVE_TAILS[form] ?: return null
        return strip(text, reading, tail)?.let { (t, r) -> Word(t + "い", r + "い", Kind.Adjective()) }
    }

    /**
     * Pure-Kotlin suffix fallback when Mozc has no direct dictionary stem for an inflected piece
     * (for instance, `行こう` / `行きます` / `食べません` / `静かでした` inside a Mixed segment).
     */
    private fun deinflect(surface: String, reading: String): Word? {
        if (surface.isEmpty()) return null
        val r = reading.ifEmpty { surface }
        // Na-adjective endings when surface ends with copula/particle.
        for (tail in NA_DEINFLECT_TAILS) {
            if (surface.length > tail.length && surface.endsWith(tail)) {
                val stemT = surface.dropLast(tail.length)
                val stemR = if (r.endsWith(tail) && r.length > tail.length) r.dropLast(tail.length) else stemT
                if (stemT !in NON_NA_ADJECTIVES &&
                    (lexical(stemT, stemR)?.kind is Kind.NaAdjective || stemT in COMMON_NA_ADJECTIVES)
                ) {
                    return Word(stemT, COMMON_NA_ADJECTIVES[stemT] ?: stemR, Kind.NaAdjective)
                }
            }
        }
        COMMON_NA_ADJECTIVES[surface]?.let { naReading ->
            return Word(surface, if (reading.isNotEmpty()) reading else naReading, Kind.NaAdjective)
        }
        // Irregular high-frequency verb/adjective inflections (`行こう`, `買いに`, `来ましょう`, etc.).
        DEINFLECT_EXACT[surface]?.let { (baseText, baseReading, kind) ->
            return Word(baseText, baseReading, kind)
        }
        if (surface.length < 2) return null
        // Suru compounds (`勉強しましょう`, `勉強しました`, `勉強しています`; >= 2 kanji avoids Godan す stems like `話して` or `見出す`).
        for (tail in SURU_COMPOUND_TAILS) {
            if (surface.length > tail.length && surface.endsWith(tail)) {
                val stemT = surface.dropLast(tail.length)
                val stemR = if (r.endsWith(tail) && r.length > tail.length) r.dropLast(tail.length) else stemT
                if (stemT.length >= 2 &&
                    stemT !in GODAN_SU_COMPOUND_STEMS &&
                    stemT.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
                ) {
                    return Word(stemT + "する", stemR + "する", Kind.Suru(noun = true))
                }
            }
        }
        // Generic `〜ます` / `〜ません` / `〜ました` / `〜ましょう` / `〜ませんでした` endings.
        for (masuTail in MASU_TAILS) {
            if (surface.length > masuTail.length && surface.endsWith(masuTail) && r.endsWith(masuTail)) {
                val masuStemT = surface.dropLast(masuTail.length)
                val masuStemR = r.dropLast(masuTail.length)
                if (masuStemT.isNotEmpty() && masuStemR.isNotEmpty()) {
                    if (masuStemT in ICHIDAN_I_STEMS) {
                        return Word(masuStemT + "る", masuStemR + "る", Kind.Ichidan())
                    }
                    val last = masuStemR.last()
                    // Check common Godan i-column stem (e.g. `買い`, `行き`, `飲み`, `読み`, `待ち`).
                    val godanRow = if (masuStemT != "し" && masuStemR != "き" && masuStemR.length >= 2) GODAN_I_TO_ROW[last] else null
                    if (godanRow != null && masuStemT.last() == last) {
                        val special = when {
                            masuStemT == "行き" || masuStemT == "いき" -> Special.IKU
                            masuStemT == "あり" || masuStemT == "有り" || masuStemT == "在り" -> Special.ARU
                            else -> Special.NONE
                        }
                        return Word(masuStemT.dropLast(1) + godanRow, masuStemR.dropLast(1) + godanRow, Kind.Godan(godanRow, special))
                    }
                    // Ichidan e/i-stem (`食べ`, `見`, `起き`).
                    if (last in "えけせてねへめれげぜでべぺいきしちにひみりぎじぢびぴ") {
                        return Word(masuStemT + "る", masuStemR + "る", Kind.Ichidan())
                    }
                }
            }
        }
        // Kanji-stem productive fallback for i-adjectives and verbs (`高かった`, `習わない`, `飲んで`, `食べて`).
        val hasKanji = surface.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        if (hasKanji && r.length >= 2) {
            for (tail in I_ADJ_DEINFLECT_TAILS) {
                if (surface.length > tail.length && surface.endsWith(tail) && r.endsWith(tail)) {
                    val stemT = surface.dropLast(tail.length)
                    val stemR = r.dropLast(tail.length)
                    if (stemT.isNotEmpty() && Character.UnicodeScript.of(stemT.first().code) == Character.UnicodeScript.HAN) {
                        return Word(stemT + "い", stemR + "い", Kind.Adjective())
                    }
                }
            }
            if (surface.length >= 2 && surface.endsWith("い") && r.endsWith("い") && surface !in NON_I_ADJECTIVES) {
                val stemChar = surface[surface.length - 2]
                if (Character.UnicodeScript.of(stemChar.code) == Character.UnicodeScript.HAN || stemChar in "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをがぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽ") {
                    if (surface in COMMON_I_ADJECTIVES) return Word(surface, r, Kind.Adjective())
                }
            }
            for ((tail, row) in GODAN_ONBIN_DEINFLECT) {
                if (surface.length > tail.length && surface.endsWith(tail) && r.endsWith(tail)) {
                    val stemT = surface.dropLast(tail.length)
                    val stemR = r.dropLast(tail.length)
                    if (stemT.isNotEmpty() && stemT.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) {
                        if (stemT == "行" && (row == 'う' || row == 'る')) return Word("行く", "いく", Kind.Godan('く', Special.IKU))
                        val chosenRow = when {
                            tail.startsWith("っ") && stemT in TSU_ENDING_STEMS -> 'つ'
                            tail.startsWith("っ") && stemT in U_ENDING_STEMS -> 'う'
                            tail.startsWith("ん") && stemT in NU_ENDING_STEMS -> 'ぬ'
                            tail.startsWith("ん") && stemT in BU_ENDING_STEMS -> 'ぶ'
                            else -> row
                        }
                        return Word(stemT + chosenRow, stemR + chosenRow, Kind.Godan(chosenRow))
                    }
                }
            }
            for (tail in NAI_AND_BA_TAILS) {
                if (surface.length > tail.length && surface.endsWith(tail) && r.endsWith(tail)) {
                    val stemT = surface.dropLast(tail.length)
                    val stemR = r.dropLast(tail.length)
                    if (stemT.length >= 2 && stemT.last() == stemR.last() &&
                        Character.UnicodeScript.of(stemT.first().code) == Character.UnicodeScript.HAN
                    ) {
                        val row = when (tail) {
                            "ば" -> GODAN_E_TO_ROW[stemR.last()]
                            "う" -> if (!surface.endsWith("よう")) GODAN_O_TO_ROW[stemR.last()] else null
                            "ない", "なかった" -> GODAN_A_TO_ROW[stemR.last()]
                            else -> null
                        }
                        if (row != null) {
                            val sp = if (stemT.dropLast(1) == "行" && row == 'く') Special.IKU else Special.NONE
                            return Word(stemT.dropLast(1) + row, stemR.dropLast(1) + row, Kind.Godan(row, sp))
                        }
                        if (tail in ICHIDAN_DEINFLECT_TAILS &&
                            stemR.last() in "えけせてねへめれげぜでべぺいきしちにひみりぎじぢびぴ"
                        ) {
                            return Word(stemT + "る", stemR + "る", Kind.Ichidan())
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * Drops [tail] from both [text] and [reading]; null when either does not end with it, or when
     * nothing is left unless [emptyStem] (する itself).
     */
    private fun strip(text: String, reading: String, tail: String, emptyStem: Boolean = false): Pair<String, String>? {
        if (!text.endsWith(tail) || !reading.endsWith(tail)) return null
        val t = text.dropLast(tail.length)
        val r = reading.dropLast(tail.length)
        return if (!emptyStem && (t.isEmpty() || r.isEmpty())) null else t to r
    }

    // --- forms ------------------------------------------------------------------------------

    private fun godanForms(w: Word, k: Kind.Godan): List<Inflected> {
        val (a, i, e, o) = COLUMNS.getValue(k.row)
        val voiced = k.row in "ぐぬぶむ"
        val onbin = when {
            k.special == Special.IKU -> 'っ'
            k.special == Special.U_ONBIN -> 'う'
            else -> ONBIN.getValue(k.row)
        }
        val stemText = w.text.dropLast(1)
        val stemReading = w.reading.dropLast(1)
        fun of(form: Form, tail: String) = Inflected(form, stemText + tail, stemReading + tail)
        val masuStemText = if (k.special == Special.RA_SPECIAL) "い" else i.toString()
        val masuStemReading = if (k.special == Special.RA_SPECIAL) "い" else i.toString()
        val naiStemText = if (k.special == Special.ARU) "" else a.toString()
        val naiText = if (k.special == Special.ARU) "ない" else "$stemText${a}ない"
        val naiReading = if (k.special == Special.ARU) "ない" else "$stemReading${a}ない"
        val teText = "$stemText$onbin" + if (voiced) "で" else "て"
        val teReading = "$stemReading$onbin" + if (voiced) "で" else "て"
        val allowPotential = k.special != Special.ARU && w.text !in NO_POTENTIAL_VERBS
        val allowRequest = k.special != Special.ARU && w.text !in NO_REQUEST_VERBS
        return buildList {
            // Plain register
            add(Inflected(Form.NAI, naiText, naiReading))
            add(of(Form.TA, "$onbin" + if (voiced) "だ" else "た"))
            add(Inflected(Form.TE, teText, teReading))
            add(Inflected(Form.PAST_NEGATIVE, if (k.special == Special.ARU) "なかった" else "$stemText${naiStemText}なかった", if (k.special == Special.ARU) "なかった" else "$stemReading${naiStemText}なかった"))
            add(of(Form.BA, "${e}ば"))
            if (allowPotential) add(of(Form.POTENTIAL, "${e}る"))
            add(of(Form.VOLITIONAL, "${o}う"))
            add(of(Form.PASSIVE, "${a}れる"))
            add(of(Form.CAUSATIVE, "${a}せる"))
            if (k.special != Special.ARU) add(of(Form.IMPERATIVE, if (k.special == Special.RA_SPECIAL) "い" else e.toString()))
            // Polite register
            add(Inflected(Form.MASU, "$stemText${masuStemText}ます", "$stemReading${masuStemReading}ます"))
            add(Inflected(Form.MASEN, "$stemText${masuStemText}ません", "$stemReading${masuStemReading}ません"))
            add(Inflected(Form.MASHITA, "$stemText${masuStemText}ました", "$stemReading${masuStemReading}ました"))
            add(Inflected(Form.MASENDESHITA, "$stemText${masuStemText}ませんでした", "$stemReading${masuStemReading}ませんでした"))
            add(Inflected(Form.MASHOU, "$stemText${masuStemText}ましょう", "$stemReading${masuStemReading}ましょう"))
            if (allowPotential) add(of(Form.POTENTIAL_POLITE, "${e}ます"))
            if (allowRequest) add(Inflected(Form.TE_KUDASAI, "${teText}ください", "${teReading}ください"))
        }
    }

    private fun ichidanForms(w: Word, k: Kind.Ichidan): List<Inflected> {
        val stemText = w.text.dropLast(1)
        val stemReading = w.reading.dropLast(1)
        fun of(form: Form, tail: String) = Inflected(form, stemText + tail, stemReading + tail)
        val allowPotential = w.text !in NO_POTENTIAL_VERBS
        val allowRequest = w.text !in NO_REQUEST_VERBS
        return buildList {
            // Plain register
            add(of(Form.NAI, "ない"))
            add(of(Form.TA, "た"))
            add(of(Form.TE, "て"))
            add(of(Form.PAST_NEGATIVE, "なかった"))
            add(of(Form.BA, "れば"))
            if (allowPotential) add(of(Form.POTENTIAL, "られる"))
            add(of(Form.VOLITIONAL, "よう"))
            add(of(Form.PASSIVE, "られる"))
            add(of(Form.CAUSATIVE, "させる"))
            add(of(Form.IMPERATIVE, if (k.kureru) "" else "ろ"))
            // Polite register
            add(of(Form.MASU, "ます"))
            add(of(Form.MASEN, "ません"))
            add(of(Form.MASHITA, "ました"))
            add(of(Form.MASENDESHITA, "ませんでした"))
            add(of(Form.MASHOU, "ましょう"))
            if (allowPotential) add(of(Form.POTENTIAL_POLITE, "られます"))
            if (allowRequest && !k.kureru) add(of(Form.TE_KUDASAI, "てください"))
        }
    }

    private fun kuruForms(w: Word): List<Inflected> {
        val kanji = w.text.endsWith("来る")
        val stemText = w.text.dropLast(2)
        val stemReading = w.reading.dropLast(2)
        fun of(form: Form, kuruKana: String, rest: String) =
            Inflected(form, stemText + (if (kanji) "来" else kuruKana) + rest, stemReading + kuruKana + rest)
        return listOf(
            // Plain
            of(Form.NAI, "こ", "ない"),
            of(Form.TA, "き", "た"),
            of(Form.TE, "き", "て"),
            of(Form.PAST_NEGATIVE, "こ", "なかった"),
            of(Form.BA, "く", "れば"),
            of(Form.POTENTIAL, "こ", "られる"),
            of(Form.VOLITIONAL, "こ", "よう"),
            of(Form.PASSIVE, "こ", "られる"),
            of(Form.CAUSATIVE, "こ", "させる"),
            of(Form.IMPERATIVE, "こ", "い"),
            // Polite
            of(Form.MASU, "き", "ます"),
            of(Form.MASEN, "き", "ません"),
            of(Form.MASHITA, "き", "ました"),
            of(Form.MASENDESHITA, "き", "ませんでした"),
            of(Form.MASHOU, "き", "ましょう"),
            of(Form.POTENTIAL_POLITE, "こ", "られます"),
            of(Form.TE_KUDASAI, "き", "てください"),
        )
    }

    private fun suruForms(w: Word): List<Inflected> {
        val stemText = w.text.removeSuffix("する")
        val stemReading = w.reading.removeSuffix("する")
        fun of(form: Form, tail: String, readingTail: String = tail) = Inflected(form, stemText + tail, stemReading + readingTail)
        return listOf(
            // Plain
            of(Form.NAI, "しない"),
            of(Form.TA, "した"),
            of(Form.TE, "して"),
            of(Form.PAST_NEGATIVE, "しなかった"),
            of(Form.BA, "すれば"),
            of(Form.POTENTIAL, "できる"),
            of(Form.VOLITIONAL, "しよう"),
            of(Form.PASSIVE, "される"),
            of(Form.CAUSATIVE, "させる"),
            of(Form.IMPERATIVE, "しろ"),
            // Polite
            of(Form.MASU, "します"),
            of(Form.MASEN, "しません"),
            of(Form.MASHITA, "しました"),
            of(Form.MASENDESHITA, "しませんでした"),
            of(Form.MASHOU, "しましょう"),
            of(Form.POTENTIAL_POLITE, "できます"),
            of(Form.TE_KUDASAI, "してください"),
        )
    }

    private fun adjectiveForms(w: Word, k: Kind.Adjective): List<Inflected> {
        val stemText = if (k.ii) (if (w.text.startsWith("良")) "良" else "よ") else w.text.dropLast(1)
        val stemReading = if (k.ii) "よ" else w.reading.dropLast(1)
        fun of(form: Form, tail: String) = Inflected(form, stemText + tail, stemReading + tail)
        return listOf(
            // Plain
            of(Form.NAI, "くない"),
            of(Form.TA, "かった"),
            of(Form.TE, "くて"),
            of(Form.PAST_NEGATIVE, "くなかった"),
            of(Form.BA, "ければ"),
            of(Form.ADVERBIAL, "く"),
            // Polite
            Inflected(Form.POLITE, w.text + "です", w.reading + "です"),
            of(Form.MASEN, "くないです"),
            of(Form.POLITE_NEGATIVE, "くありません"),
            of(Form.MASHITA, "かったです"),
            of(Form.MASENDESHITA, "くありませんでした"),
        )
    }

    private fun naAdjectiveForms(w: Word): List<Inflected> {
        val stem = w.text
        val r = w.reading
        fun of(form: Form, tail: String) = Inflected(form, stem + tail, r + tail)
        return listOf(
            // Plain
            of(Form.PLAIN, "だ"),
            of(Form.ADNOMINAL, "な"),
            of(Form.ADVERBIAL, "に"),
            of(Form.TE, "で"),
            of(Form.TA, "だった"),
            of(Form.NAI, "ではない"),
            of(Form.PAST_NEGATIVE, "ではなかった"),
            of(Form.BA, "なら"),
            // Polite
            of(Form.POLITE, "です"),
            of(Form.MASHITA, "でした"),
            of(Form.MASEN, "ではありません"),
            of(Form.MASENDESHITA, "ではありませんでした"),
        )
    }

    /** Honorific and humble forms across [KEIGO] and productive rules. */
    private fun keigo(w: Word): List<Inflected> {
        KEIGO[w.text]?.let { return it }
        if (w.kind is Kind.Adjective && w.kind.ii) {
            return listOf(
                Inflected(Form.HONORIFIC, "よろしいです", "よろしいです"),
                Inflected(Form.HONORIFIC_PLAIN, "よろしい", "よろしい"),
                Inflected(Form.HONORIFIC_ALT, "よろしければ", "よろしければ"),
                Inflected(Form.HONORIFIC_REQUEST, "結構です", "けっこうです"),
            )
        }
        return when (val k = w.kind) {
            is Kind.Suru -> if (!k.noun) emptyList() else {
                val noun = w.text.removeSuffix("する")
                val nounReading = w.reading.removeSuffix("する")
                val hasPrefix = noun.startsWith("お") || noun.startsWith("ご")
                val prefix = suruKeigoPrefix(noun)
                buildList {
                    add(Inflected(Form.HONORIFIC, noun + "なさいます", nounReading + "なさいます"))
                    add(Inflected(Form.HONORIFIC_PASSIVE, noun + "されます", nounReading + "されます"))
                    if (prefix.isNotEmpty() || hasPrefix) {
                        add(Inflected(Form.HONORIFIC_ALT, "$prefix${noun}になります", "$prefix${nounReading}になります"))
                        add(Inflected(Form.HONORIFIC_PLAIN, "$prefix${noun}になる", "$prefix${nounReading}になる"))
                        add(Inflected(Form.HONORIFIC_REQUEST, "$prefix${noun}ください", "$prefix${nounReading}ください"))
                    }
                    add(Inflected(Form.HUMBLE, noun + "いたします", nounReading + "いたします"))
                    if (prefix.isNotEmpty() || hasPrefix) {
                        add(Inflected(Form.HUMBLE_ALT, "$prefix${noun}いたします", "$prefix${nounReading}いたします"))
                        add(Inflected(Form.HUMBLE_PLAIN, "$prefix${noun}します", "$prefix${nounReading}します"))
                    }
                }
            }
            is Kind.Godan, is Kind.Ichidan -> {
                val masu = plainFormsOnly(w.kind, w).firstOrNull { it.form == Form.MASU } ?: return emptyList()
                val passive = plainFormsOnly(w.kind, w).firstOrNull { it.form == Form.PASSIVE }
                val stemText = masu.text.removeSuffix("ます")
                val stemReading = masu.reading.removeSuffix("ます")
                val hasKanji = masu.text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
                val oneMoraIchidan = w.kind is Kind.Ichidan && w.reading.removeSuffix("る").length <= 1
                buildList {
                    if (hasKanji && !oneMoraIchidan && w.text !in NO_O_KEIGO_VERBS) {
                        add(Inflected(Form.HONORIFIC, "お${stemText}になります", "お${stemReading}になります"))
                        add(Inflected(Form.HONORIFIC_PLAIN, "お${stemText}になる", "お${stemReading}になる"))
                        add(Inflected(Form.HONORIFIC_PAST, "お${stemText}になりました", "お${stemReading}になりました"))
                        if (w.text !in NO_REQUEST_VERBS) {
                            add(Inflected(Form.HONORIFIC_REQUEST, "お${stemText}ください", "お${stemReading}ください"))
                        }
                        if (passive != null) {
                            val passStemT = passive.text.removeSuffix("る")
                            val passStemR = passive.reading.removeSuffix("る")
                            add(Inflected(Form.HONORIFIC_PASSIVE, "${passStemT}ます", "${passStemR}ます"))
                        }
                        add(Inflected(Form.HUMBLE, "お${stemText}します", "お${stemReading}します"))
                        add(Inflected(Form.HUMBLE_ALT, "お${stemText}いたします", "お${stemReading}いたします"))
                        add(Inflected(Form.HUMBLE_PLAIN, "お${stemText}する", "お${stemReading}する"))
                        add(Inflected(Form.HUMBLE_PAST, "お${stemText}しました", "お${stemReading}しました"))
                    } else if (passive != null && w.text !in NO_O_KEIGO_VERBS) {
                        val passStemT = passive.text.removeSuffix("る")
                        val passStemR = passive.reading.removeSuffix("る")
                        add(Inflected(Form.HONORIFIC_PASSIVE, "${passStemT}ます", "${passStemR}ます"))
                    }
                }
            }
            else -> emptyList()
        }
    }

    /** Plain verb forms alone (no keigo), for deriving the `お…になる` / passive stems without recursion. */
    private fun plainFormsOnly(kind: Kind, w: Word): List<Inflected> = when (kind) {
        is Kind.Godan -> godanForms(w, kind)
        is Kind.Ichidan -> ichidanForms(w, kind)
        else -> emptyList()
    }

    // --- 2D conjugation matrix --------------------------------------------------------------

    private data class VerbStems(
        val stemText: String,
        val stemReading: String,
        val masuText: String,
        val masuReading: String,
        val naiStemText: String,
        val naiStemReading: String,
        val teText: String,
        val teReading: String,
        val taText: String,
        val taReading: String,
        val potentialText: String?,
        val potentialReading: String?,
        val potentialAlt: ConjugationVariant?,
        val passiveText: String?,
        val passiveReading: String?,
        val causativeText: String?,
        val causativeReading: String?,
        val causativePassivePrimary: ConjugationVariant?,
        val causativePassiveAlt: ConjugationVariant?,
        val volitionalPlain: ConjugationVariant?,
        val imperativePlain: ConjugationVariant?,
        val imperativeAlt: ConjugationVariant?,
        val baPlain: ConjugationVariant,
        val allowRequest: Boolean,
        val isAru: Boolean,
    )

    private fun verbStems(w: Word): VerbStems? = when (val k = w.kind) {
        is Kind.Godan -> {
            val (a, i, e, o) = COLUMNS.getValue(k.row)
            val voiced = k.row in "ぐぬぶむ"
            val onbin = when (k.special) {
                Special.IKU -> 'っ'
                Special.U_ONBIN -> 'う'
                else -> ONBIN.getValue(k.row)
            }
            val st = w.text.dropLast(1)
            val sr = w.reading.dropLast(1)
            val isAru = k.special == Special.ARU
            val masuCol = if (k.special == Special.RA_SPECIAL) 'い' else i
            val naiT = if (isAru) "" else "$st$a"
            val naiR = if (isAru) "" else "$sr$a"
            val teT = "$st$onbin" + if (voiced) "で" else "て"
            val teR = "$sr$onbin" + if (voiced) "で" else "て"
            val taT = "$st$onbin" + if (voiced) "だ" else "た"
            val taR = "$sr$onbin" + if (voiced) "だ" else "た"
            val allowPotential = !isAru && w.text !in NO_POTENTIAL_VERBS
            val allowRequest = !isAru && w.text !in NO_REQUEST_VERBS
            val cpPrimary = when {
                isAru -> null
                k.row == 'す' -> ConjugationVariant("${st}させられる", "${sr}させられる")
                else -> ConjugationVariant("$st${a}される", "$sr${a}される")
            }
            val cpAlt = if (!isAru && k.row != 'す') ConjugationVariant("$st${a}せられる", "$sr${a}せられる") else null
            VerbStems(
                stemText = st,
                stemReading = sr,
                masuText = "$st$masuCol",
                masuReading = "$sr$masuCol",
                naiStemText = naiT,
                naiStemReading = naiR,
                teText = teT,
                teReading = teR,
                taText = taT,
                taReading = taR,
                potentialText = if (allowPotential) "$st${e}る" else null,
                potentialReading = if (allowPotential) "$sr${e}る" else null,
                potentialAlt = null,
                passiveText = if (isAru) null else "$st${a}れる",
                passiveReading = if (isAru) null else "$sr${a}れる",
                causativeText = if (isAru) null else "$st${a}せる",
                causativeReading = if (isAru) null else "$sr${a}せる",
                causativePassivePrimary = cpPrimary,
                causativePassiveAlt = cpAlt,
                volitionalPlain = if (isAru) null else ConjugationVariant("$st${o}う", "$sr${o}う"),
                imperativePlain = if (isAru) null else ConjugationVariant(
                    st + (if (k.special == Special.RA_SPECIAL) 'い' else e),
                    sr + (if (k.special == Special.RA_SPECIAL) 'い' else e),
                ),
                imperativeAlt = null,
                baPlain = ConjugationVariant("$st${e}ば", "$sr${e}ば"),
                allowRequest = allowRequest,
                isAru = isAru,
            )
        }
        is Kind.Ichidan -> {
            val st = w.text.dropLast(1)
            val sr = w.reading.dropLast(1)
            val allowPotential = w.text !in NO_POTENTIAL_VERBS
            val allowRequest = w.text !in NO_REQUEST_VERBS && !k.kureru
            VerbStems(
                stemText = st,
                stemReading = sr,
                masuText = st,
                masuReading = sr,
                naiStemText = st,
                naiStemReading = sr,
                teText = "${st}て",
                teReading = "${sr}て",
                taText = "${st}た",
                taReading = "${sr}た",
                potentialText = if (allowPotential) "${st}られる" else null,
                potentialReading = if (allowPotential) "${sr}られる" else null,
                potentialAlt = if (allowPotential && st.isNotEmpty()) ConjugationVariant("${st}れる", "${sr}れる") else null,
                passiveText = "${st}られる",
                passiveReading = "${sr}られる",
                causativeText = "${st}させる",
                causativeReading = "${sr}させる",
                causativePassivePrimary = ConjugationVariant("${st}させられる", "${sr}させられる"),
                causativePassiveAlt = null,
                volitionalPlain = ConjugationVariant("${st}よう", "${sr}よう"),
                imperativePlain = ConjugationVariant(if (k.kureru) st else "${st}ろ", if (k.kureru) sr else "${sr}ろ"),
                imperativeAlt = if (k.kureru) null else ConjugationVariant("${st}よ", "${sr}よ"),
                baPlain = ConjugationVariant("${st}れば", "${sr}れば"),
                allowRequest = allowRequest,
                isAru = false,
            )
        }
        Kind.Kuru -> {
            val kanji = w.text.endsWith("来る")
            val st = w.text.dropLast(2)
            val sr = w.reading.dropLast(2)
            fun v(kuruKana: String, rest: String) =
                ConjugationVariant(st + (if (kanji) "来" else kuruKana) + rest, sr + kuruKana + rest)
            val pot = v("こ", "られる")
            val pass = v("こ", "られる")
            val caus = v("こ", "させる")
            val cp = v("こ", "させられる")
            VerbStems(
                stemText = st,
                stemReading = sr,
                masuText = v("き", "").text,
                masuReading = v("き", "").reading,
                naiStemText = v("こ", "").text,
                naiStemReading = v("こ", "").reading,
                teText = v("き", "て").text,
                teReading = v("き", "て").reading,
                taText = v("き", "た").text,
                taReading = v("き", "た").reading,
                potentialText = pot.text,
                potentialReading = pot.reading,
                potentialAlt = v("こ", "れる"),
                passiveText = pass.text,
                passiveReading = pass.reading,
                causativeText = caus.text,
                causativeReading = caus.reading,
                causativePassivePrimary = cp,
                causativePassiveAlt = null,
                volitionalPlain = v("こ", "よう"),
                imperativePlain = v("こ", "い"),
                imperativeAlt = null,
                baPlain = v("く", "れば"),
                allowRequest = true,
                isAru = false,
            )
        }
        is Kind.Suru -> {
            val st = w.text.removeSuffix("する")
            val sr = w.reading.removeSuffix("する")
            VerbStems(
                stemText = st,
                stemReading = sr,
                masuText = "${st}し",
                masuReading = "${sr}し",
                naiStemText = "${st}し",
                naiStemReading = "${sr}し",
                teText = "${st}して",
                teReading = "${sr}して",
                taText = "${st}した",
                taReading = "${sr}した",
                potentialText = "${st}できる",
                potentialReading = "${sr}できる",
                potentialAlt = null,
                passiveText = "${st}される",
                passiveReading = "${sr}される",
                causativeText = "${st}させる",
                causativeReading = "${sr}させる",
                causativePassivePrimary = ConjugationVariant("${st}させられる", "${sr}させられる"),
                causativePassiveAlt = null,
                volitionalPlain = ConjugationVariant("${st}しよう", "${sr}しよう"),
                imperativePlain = ConjugationVariant("${st}しろ", "${sr}しろ"),
                imperativeAlt = ConjugationVariant("${st}せよ", "${sr}せよ"),
                baPlain = ConjugationVariant("${st}すれば", "${sr}すれば"),
                allowRequest = true,
                isAru = false,
            )
        }
        else -> null
    }

    private fun toPoliteRu(v: ConjugationVariant): ConjugationVariant =
        if (v.text.endsWith("る") && v.reading.endsWith("る")) {
            ConjugationVariant(v.text.dropLast(1) + "ます", v.reading.dropLast(1) + "ます")
        } else {
            v
        }

    private fun plainPoliteVerb(w: Word, form: ConjugationForm, register: Register): ConjugationCell? {
        val s = verbStems(w) ?: return null
        val polite = register == Register.POLITE
        val masu = ConjugationVariant("${s.masuText}ます", "${s.masuReading}ます")
        val mashita = ConjugationVariant("${s.masuText}ました", "${s.masuReading}ました")
        val mashou = ConjugationVariant("${s.masuText}ましょう", "${s.masuReading}ましょう")
        val mashite = ConjugationVariant("${s.masuText}まして", "${s.masuReading}まして")
        val mashitara = ConjugationVariant("${s.masuText}ましたら", "${s.masuReading}ましたら")
        return when (form) {
            ConjugationForm.DICTIONARY -> when {
                polite -> ConjugationCell(masu)
                w.kind is Kind.Suru && w.kind.noun -> ConjugationCell(
                    ConjugationVariant(w.baseLemma, w.baseReading),
                    listOf(ConjugationVariant(w.text, w.reading)),
                )
                else -> ConjugationCell(ConjugationVariant(w.text, w.reading))
            }
            ConjugationForm.MASU -> ConjugationCell(masu)
            ConjugationForm.TE -> if (polite) {
                if (s.allowRequest) {
                    ConjugationCell(
                        ConjugationVariant("${s.teText}ください", "${s.teReading}ください"),
                        listOf(mashite),
                    )
                } else {
                    ConjugationCell(mashite)
                }
            } else {
                ConjugationCell(ConjugationVariant(s.teText, s.teReading))
            }
            ConjugationForm.TA -> ConjugationCell(if (polite) mashita else ConjugationVariant(s.taText, s.taReading))
            ConjugationForm.NAI -> {
                val plainNai = ConjugationVariant("${s.naiStemText}ない", "${s.naiStemReading}ない")
                if (polite) {
                    ConjugationCell(
                        ConjugationVariant("${s.masuText}ません", "${s.masuReading}ません"),
                        listOf(ConjugationVariant("${plainNai.text}です", "${plainNai.reading}です")),
                    )
                } else {
                    ConjugationCell(plainNai)
                }
            }
            ConjugationForm.POTENTIAL -> {
                val pt = s.potentialText ?: return null
                val pr = s.potentialReading ?: return null
                val p = ConjugationVariant(pt, pr)
                val alt = s.potentialAlt
                if (polite) {
                    ConjugationCell(toPoliteRu(p), listOfNotNull(alt?.let(::toPoliteRu)))
                } else {
                    ConjugationCell(p, listOfNotNull(alt))
                }
            }
            ConjugationForm.PASSIVE -> {
                val pt = s.passiveText ?: return null
                val pr = s.passiveReading ?: return null
                val p = ConjugationVariant(pt, pr)
                ConjugationCell(if (polite) toPoliteRu(p) else p)
            }
            ConjugationForm.CAUSATIVE -> {
                val ct = s.causativeText ?: return null
                val cr = s.causativeReading ?: return null
                val p = ConjugationVariant(ct, cr)
                ConjugationCell(if (polite) toPoliteRu(p) else p)
            }
            ConjugationForm.CAUSATIVE_PASSIVE -> {
                val p = s.causativePassivePrimary ?: return null
                val alt = s.causativePassiveAlt
                if (polite) {
                    ConjugationCell(toPoliteRu(p), listOfNotNull(alt?.let(::toPoliteRu)))
                } else {
                    ConjugationCell(p, listOfNotNull(alt))
                }
            }
            ConjugationForm.VOLITIONAL -> if (polite) {
                ConjugationCell(mashou)
            } else {
                s.volitionalPlain?.let { ConjugationCell(it) }
            }
            ConjugationForm.IMPERATIVE -> if (polite) {
                if (s.allowRequest) ConjugationCell(ConjugationVariant("${s.teText}ください", "${s.teReading}ください")) else null
            } else {
                s.imperativePlain?.let { ConjugationCell(it, listOfNotNull(s.imperativeAlt)) }
            }
            ConjugationForm.CONDITIONAL -> ConjugationCell(if (polite) mashitara else s.baPlain)
            ConjugationForm.TARA -> ConjugationCell(
                if (polite) mashitara else ConjugationVariant("${s.taText}ら", "${s.taReading}ら"),
            )
            else -> null
        }
    }

    private data class KeigoBaseSpec(
        val bases: List<Word>,
        val imperative: ConjugationVariant? = null,
        val extraAlts: Map<ConjugationForm, List<ConjugationVariant>> = emptyMap(),
    )

    private fun keigoSpecFor(w: Word, register: Register): KeigoBaseSpec? {
        if (register == Register.HONORIFIC) {
            KEIGO_HONORIFIC_SPECS[w.text]?.let { return it }
            return when (val k = w.kind) {
                is Kind.Suru -> if (!k.noun) null else {
                    val noun = w.text.removeSuffix("する")
                    val nr = w.reading.removeSuffix("する")
                    val hasPrefix = noun.startsWith("お") || noun.startsWith("ご")
                    val prefix = suruKeigoPrefix(noun)
                    val bases = buildList {
                        add(Word("${noun}なさる", "${nr}なさる", Kind.Godan('る', Special.RA_SPECIAL)))
                        if (prefix.isNotEmpty() || hasPrefix) {
                            add(Word("$prefix${noun}になる", "$prefix${nr}になる", Kind.Godan('る')))
                        }
                        add(Word("${noun}される", "${nr}される", Kind.Ichidan()))
                    }
                    val imp = if (prefix.isNotEmpty() || hasPrefix) ConjugationVariant("$prefix${noun}ください", "$prefix${nr}ください") else null
                    KeigoBaseSpec(bases, imperative = imp)
                }
                is Kind.Godan, is Kind.Ichidan -> {
                    if (w.text in NO_O_KEIGO_VERBS) return null
                    val s = verbStems(w) ?: return null
                    val hasKanji = w.text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
                    val oneMoraIchidan = w.kind is Kind.Ichidan && w.reading.removeSuffix("る").length <= 1
                    val passiveWord = s.passiveText?.let { pt -> s.passiveReading?.let { pr -> Word(pt, pr, Kind.Ichidan()) } }
                    if (hasKanji && !oneMoraIchidan) {
                        val bases = buildList {
                            add(Word("お${s.masuText}になる", "お${s.masuReading}になる", Kind.Godan('る')))
                            if (passiveWord != null) add(passiveWord)
                        }
                        val imp = if (w.text !in NO_REQUEST_VERBS) ConjugationVariant("お${s.masuText}ください", "お${s.masuReading}ください") else null
                        KeigoBaseSpec(bases, imperative = imp)
                    } else if (passiveWord != null) {
                        KeigoBaseSpec(listOf(passiveWord))
                    } else null
                }
                else -> null
            }
        }
        if (register == Register.HUMBLE) {
            KEIGO_HUMBLE_SPECS[w.text]?.let { return it }
            return when (val k = w.kind) {
                is Kind.Suru -> if (!k.noun) null else {
                    val noun = w.text.removeSuffix("する")
                    val nr = w.reading.removeSuffix("する")
                    val hasPrefix = noun.startsWith("お") || noun.startsWith("ご")
                    val prefix = suruKeigoPrefix(noun)
                    val bases = buildList {
                        add(Word("${noun}いたす", "${nr}いたす", Kind.Godan('す')))
                        if (prefix.isNotEmpty() || hasPrefix) {
                            add(Word("$prefix${noun}いたす", "$prefix${nr}いたす", Kind.Godan('す')))
                            add(Word("$prefix${noun}する", "$prefix${nr}する", Kind.Suru()))
                        }
                    }
                    KeigoBaseSpec(bases)
                }
                is Kind.Godan, is Kind.Ichidan -> {
                    if (w.text in NO_O_KEIGO_VERBS) return null
                    val s = verbStems(w) ?: return null
                    val hasKanji = w.text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
                    val oneMoraIchidan = w.kind is Kind.Ichidan && w.reading.removeSuffix("る").length <= 1
                    if (hasKanji && !oneMoraIchidan) {
                        KeigoBaseSpec(
                            listOf(
                                Word("お${s.masuText}する", "お${s.masuReading}する", Kind.Suru()),
                                Word("お${s.masuText}いたす", "お${s.masuReading}いたす", Kind.Godan('す')),
                            ),
                        )
                    } else null
                }
                else -> null
            }
        }
        return null
    }

    private fun conjugateKeigoVerb(w: Word, form: ConjugationForm, register: Register): ConjugationCell? {
        val spec = keigoSpecFor(w, register) ?: return null
        if (form !in KEIGO_ALLOWED_FORMS) return null
        if (form == ConjugationForm.IMPERATIVE && register != Register.HONORIFIC) return null
        val primaryBase = spec.bases.first()
        if (primaryBase.kind == Kind.NaAdjective) {
            val primaryCell = naAdjectiveCell(primaryBase, form, Register.PLAIN)
                ?: naAdjectiveCell(primaryBase, form, Register.POLITE)
                ?: return null
            val alts = buildList {
                addAll(primaryCell.alternatives)
                naAdjectiveCell(primaryBase, form, Register.POLITE)?.let { add(it.primary); addAll(it.alternatives) }
                spec.extraAlts[form]?.let(::addAll)
            }.distinct().filter { it != primaryCell.primary }
            return ConjugationCell(primaryCell.primary, alts)
        }
        if (form == ConjugationForm.IMPERATIVE) {
            val all = buildList {
                spec.imperative?.let(::add)
                for (b in spec.bases) {
                    if ((b.kind as? Kind.Godan)?.special == Special.RA_SPECIAL) {
                        plainPoliteVerb(b, ConjugationForm.IMPERATIVE, Register.PLAIN)?.let { add(it.primary) }
                    }
                }
                spec.extraAlts[form]?.let(::addAll)
            }.distinct()
            return if (all.isEmpty()) null else ConjugationCell(all.first(), all.drop(1))
        }
        val variants = buildList {
            when (form) {
                ConjugationForm.MASU -> {
                    for (b in spec.bases) {
                        plainPoliteVerb(b, ConjugationForm.MASU, Register.POLITE)?.let { add(it.primary); addAll(it.alternatives) }
                    }
                }
                ConjugationForm.DICTIONARY -> {
                    plainPoliteVerb(primaryBase, ConjugationForm.DICTIONARY, Register.PLAIN)?.let { add(it.primary) }
                    plainPoliteVerb(primaryBase, ConjugationForm.DICTIONARY, Register.POLITE)?.let { add(it.primary) }
                    for (b in spec.bases.drop(1)) {
                        plainPoliteVerb(b, ConjugationForm.DICTIONARY, Register.PLAIN)?.let { add(it.primary) }
                        plainPoliteVerb(b, ConjugationForm.DICTIONARY, Register.POLITE)?.let { add(it.primary) }
                    }
                }
                ConjugationForm.TE -> {
                    for (b in spec.bases) {
                        plainPoliteVerb(b, ConjugationForm.TE, Register.PLAIN)?.let { add(it.primary) }
                    }
                }
                ConjugationForm.TA, ConjugationForm.NAI, ConjugationForm.VOLITIONAL, ConjugationForm.CONDITIONAL, ConjugationForm.TARA -> {
                    plainPoliteVerb(primaryBase, form, Register.PLAIN)?.let { add(it.primary) }
                    plainPoliteVerb(primaryBase, form, Register.POLITE)?.let { add(it.primary); addAll(it.alternatives) }
                    for (b in spec.bases.drop(1)) {
                        plainPoliteVerb(b, form, Register.PLAIN)?.let { add(it.primary) }
                        plainPoliteVerb(b, form, Register.POLITE)?.let { add(it.primary) }
                    }
                }
                else -> Unit
            }
            spec.extraAlts[form]?.let(::addAll)
        }.distinct()
        return if (variants.isEmpty()) null else ConjugationCell(variants.first(), variants.drop(1))
    }

    private fun adjectiveCell(w: Word, k: Kind.Adjective, form: ConjugationForm, register: Register): ConjugationCell? {
        if (register == Register.HUMBLE) return null
        if (register == Register.HONORIFIC) {
            if (!k.ii) return null
            return when (form) {
                ConjugationForm.DICTIONARY -> ConjugationCell(
                    ConjugationVariant("よろしいです", "よろしいです"),
                    listOf(ConjugationVariant("よろしい", "よろしい"), ConjugationVariant("結構です", "けっこうです")),
                )
                ConjugationForm.CONDITIONAL -> ConjugationCell(ConjugationVariant("よろしければ", "よろしければ"))
                ConjugationForm.TARA -> ConjugationCell(ConjugationVariant("よろしかったら", "よろしかったら"))
                ConjugationForm.NAI -> ConjugationCell(ConjugationVariant("よろしくありません", "よろしくありません"))
                ConjugationForm.TA -> ConjugationCell(ConjugationVariant("よろしかったです", "よろしかったです"))
                else -> null
            }
        }
        val polite = register == Register.POLITE
        val st = if (k.ii) (if (w.text.startsWith("良")) "良" else "よ") else w.text.dropLast(1)
        val sr = if (k.ii) "よ" else w.reading.dropLast(1)
        fun v(tail: String) = ConjugationVariant(st + tail, sr + tail)
        return when (form) {
            ConjugationForm.DICTIONARY -> if (polite) {
                ConjugationCell(ConjugationVariant("${w.text}です", "${w.reading}です"))
            } else {
                ConjugationCell(ConjugationVariant(w.text, w.reading))
            }
            ConjugationForm.NAI -> if (polite) {
                ConjugationCell(v("くありません"), listOf(v("くないです")))
            } else {
                ConjugationCell(v("くない"))
            }
            ConjugationForm.TA -> ConjugationCell(if (polite) v("かったです") else v("かった"))
            ConjugationForm.PAST_NEGATIVE -> if (polite) {
                ConjugationCell(v("くありませんでした"), listOf(v("くなかったです")))
            } else {
                ConjugationCell(v("くなかった"))
            }
            ConjugationForm.TE -> if (polite) {
                ConjugationCell(v("くて"))
            } else {
                ConjugationCell(v("くて"))
            }
            ConjugationForm.CONDITIONAL -> if (polite) null else ConjugationCell(v("ければ"))
            ConjugationForm.TARA -> ConjugationCell(if (polite) v("かったら") else v("かったら"))
            ConjugationForm.ADVERBIAL -> if (polite) null else ConjugationCell(v("く"))
            else -> null
        }
    }

    private fun naAdjectiveCell(w: Word, form: ConjugationForm, register: Register): ConjugationCell? {
        if (register != Register.PLAIN && register != Register.POLITE) return null
        val polite = register == Register.POLITE
        val st = w.text
        val sr = w.reading
        fun v(tail: String) = ConjugationVariant(st + tail, sr + tail)
        return when (form) {
            ConjugationForm.DICTIONARY -> if (polite) {
                ConjugationCell(v("です"), listOf(v("でございます")))
            } else {
                ConjugationCell(ConjugationVariant(st, sr), listOf(v("だ")))
            }
            ConjugationForm.MASU -> if (polite) ConjugationCell(v("です")) else null
            ConjugationForm.ADNOMINAL -> if (polite) null else ConjugationCell(v("な"))
            ConjugationForm.ADVERBIAL -> if (polite) null else ConjugationCell(v("に"))
            ConjugationForm.TE -> if (polite) ConjugationCell(v("でして"), listOf(v("で"))) else ConjugationCell(v("で"))
            ConjugationForm.TA -> ConjugationCell(if (polite) v("でした") else v("だった"))
            ConjugationForm.NAI -> if (polite) {
                ConjugationCell(v("ではありません"), listOf(v("じゃありません"), v("ではないです")))
            } else {
                ConjugationCell(v("ではない"), listOf(v("じゃない")))
            }
            ConjugationForm.PAST_NEGATIVE -> if (polite) {
                ConjugationCell(v("ではありませんでした"), listOf(v("じゃありませんでした"), v("ではなかったです")))
            } else {
                ConjugationCell(v("ではなかった"), listOf(v("じゃなかった")))
            }
            ConjugationForm.CONDITIONAL -> if (polite) null else ConjugationCell(v("なら"), listOf(v("ならば")))
            ConjugationForm.TARA -> ConjugationCell(if (polite) v("でしたら") else v("だったら"))
            else -> null
        }
    }

    /** 五段 rows by the kana id.def names in the conjugation type. */
    private val ROWS = linkedMapOf(
        "カ行" to 'く', "ガ行" to 'ぐ', "サ行" to 'す', "タ行" to 'つ', "ナ行" to 'ぬ',
        "バ行" to 'ぶ', "マ行" to 'む', "ラ行" to 'る', "ワ行" to 'う',
    )

    private val GODAN_A_TO_ROW = mapOf('か' to 'く', 'が' to 'ぐ', 'さ' to 'す', 'た' to 'つ', 'な' to 'ぬ', 'ば' to 'ぶ', 'ま' to 'む', 'ら' to 'る', 'わ' to 'う')
    private val GODAN_I_TO_ROW = mapOf('き' to 'く', 'ぎ' to 'ぐ', 'し' to 'す', 'ち' to 'つ', 'に' to 'ぬ', 'び' to 'ぶ', 'み' to 'む', 'り' to 'る', 'い' to 'う')
    private val GODAN_E_TO_ROW = mapOf('け' to 'く', 'げ' to 'ぐ', 'せ' to 'す', 'て' to 'つ', 'ね' to 'ぬ', 'べ' to 'ぶ', 'め' to 'む', 'れ' to 'る', 'え' to 'う')
    private val GODAN_O_TO_ROW = mapOf('こ' to 'く', 'ご' to 'ぐ', 'そ' to 'す', 'と' to 'つ', 'の' to 'ぬ', 'ぼ' to 'ぶ', 'も' to 'む', 'ろ' to 'る', 'お' to 'う')

    /** A 五段 row's あ, い, え and お columns. */
    private val COLUMNS = mapOf(
        'く' to "かきけこ", 'ぐ' to "がぎげご", 'す' to "さしせそ", 'つ' to "たちてと", 'ぬ' to "なにねの",
        'ぶ' to "ばびべぼ", 'む' to "まみめも", 'る' to "らりれろ", 'う' to "わいえお",
    ).mapValues { (_, c) -> listOf(c[0], c[1], c[2], c[3]) }

    /** The sound before て and た (音便) per 五段 row. */
    private val ONBIN = mapOf('く' to 'い', 'ぐ' to 'い', 'す' to 'し', 'つ' to 'っ', 'ぬ' to 'ん', 'ぶ' to 'ん', 'む' to 'ん', 'る' to 'っ', 'う' to 'っ')

    /** The 五段 forms (id.def names) whose last kana replaces the dictionary form's. */
    private val GODAN_FORMS = setOf("未然形", "未然ウ接続", "連用形", "連用タ接続", "仮定形", "命令ｅ")

    /** The kana after a 一段 stem per form. */
    private val ICHIDAN_TAILS = mapOf("基本形" to "る", "未然形" to "", "連用形" to "", "仮定形" to "れ", "命令ｒｏ" to "ろ", "命令ｙｏ" to "よ", "未然ウ接続" to "よ")

    /** The reading after the stem of a カ変 verb per form. */
    private val KURU_TAILS = mapOf("基本形" to "くる", "連用形" to "き", "未然形" to "こ", "仮定形" to "くれ", "命令ｉ" to "こい", "命令ｙｏ" to "こよ", "未然ウ接続" to "こよ")

    /** The kana after a サ変 stem per form (未然形 has three). */
    private val SURU_TAILS = mapOf(
        "基本形" to listOf("する"), "連用形" to listOf("し"), "未然形" to listOf("し", "さ", "せ"),
        "仮定形" to listOf("すれ"), "命令ｒｏ" to listOf("しろ"), "命令ｙｏ" to listOf("せよ"), "未然ウ接続" to listOf("しよう", "しよ"),
    )

    /** The kana after an adjective's stem per form. */
    private val ADJECTIVE_TAILS = mapOf("基本形" to "い", "連用テ接続" to "く", "連用タ接続" to "かっ", "仮定形" to "けれ", "未然ウ接続" to "かろ", "ガル接続" to "", "体言接続" to "き")

    private val NON_NA_ADJECTIVES = setOf("こんな", "そんな", "あんな", "どんな", "同じ")
    private val NO_POTENTIAL_VERBS = setOf("ある", "有る", "在る", "わかる", "分かる", "できる", "出来る", "見える", "聞こえる")
    private val NO_REQUEST_VERBS = setOf("ある", "有る", "在る", "わかる", "分かる", "できる", "出来る", "要る", "いる", "居る")
    private val NO_O_KEIGO_VERBS = setOf("ある", "有る", "在る")
    private fun suruKeigoPrefix(noun: String): String {
        if (noun.startsWith("お") || noun.startsWith("ご")) return ""
        if (noun.any { it in '\u30A0'..'\u30FF' }) return ""
        if (noun in O_SURU_NOUNS || noun.any { it in '\u3040'..'\u309F' }) return "お"
        if (noun.length >= 2 && noun.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) return "ご"
        return ""
    }

    private val O_SURU_NOUNS = setOf("電話", "返事", "仕事", "話", "礼", "願い", "祝い", "詫び", "世話", "手伝い", "迎え", "見舞い", "買い物", "掃除", "洗濯")

    private val SENTENCE_PUNCTUATION = setOf('。', '、', '！', '？', '!', '?', '.', '，')
    private val SENTENCE_PARTICLES = setOf("か", "ね", "よ", "よね", "わ", "かな", "な", "ぞ", "ぜ")
    private val ATTACHED_FINAL_PARTICLES = listOf("よね", "かな", "か", "ね", "よ", "わ")

    private val SURU_AUX_SURFACES = setOf("する", "しない", "した", "して", "します", "しません", "しました", "しませんでした", "しましょう", "できる", "できます", "される", "させる", "しよう", "しろ", "いたします")
    private val SURU_COMPOUND_TAILS = listOf("しませんでした", "しましょう", "いたします", "しません", "しました", "します", "した", "して", "しない", "すれば", "できる", "できます", "しよう", "しろ", "する")
    private val MASU_TAILS = listOf("ませんでした", "ましょう", "ません", "ました", "ます")
    private val NA_DEINFLECT_TAILS = listOf("ではありませんでした", "ではありません", "ではなかった", "ではない", "でした", "だった", "です", "なら", "だ", "な", "に", "で")
    private val I_ADJ_DEINFLECT_TAILS = listOf("くありませんでした", "くありません", "くなかった", "くないです", "かったです", "かったら", "かった", "くない", "くて", "ければ")
    private val NON_I_ADJECTIVES = setOf("嫌い", "きらい", "お願い", "おねがい", "手伝い", "てつだい", "買い", "習い")
    private val COMMON_I_ADJECTIVES = setOf("高い", "安い", "大きい", "小さい", "新しい", "古い", "良い", "悪い", "多い", "少ない", "早い", "遅い", "長い", "短い", "広い", "狭い", "近い", "遠い", "難しい", "易しい", "楽しい", "嬉しい", "悲しい", "面白い", "美味しい", "暑い", "寒い", "熱い", "冷たい", "強い", "弱い", "若い", "忙しい", "危ない", "可愛い", "欲しい", "美しい")
    private val COMMON_NA_ADJECTIVES = mapOf(
        "静か" to "しずか", "綺麗" to "きれい", "元気" to "げんき", "便利" to "べんり",
        "不便" to "ふべん", "大切" to "たいせつ", "大事" to "だいじ", "有名" to "ゆうめい",
        "好き" to "すき", "嫌い" to "きらい", "上手" to "じょうず", "下手" to "へた",
        "簡単" to "かんたん", "安全" to "あんぜん", "危険" to "きけん", "親切" to "しんせつ",
        "自由" to "じゆう", "必要" to "ひつよう", "無理" to "むり", "暇" to "ひま",
        "立派" to "りっぱ", "丁寧" to "ていねい", "真面目" to "まじめ", "賑やか" to "にぎやか",
        "素敵" to "すてき", "特別" to "とくべつ",
    )
    private val U_ENDING_STEMS = setOf("習", "買", "会", "言", "思", "使", "笑", "歌", "洗", "違", "手伝", "払", "拾", "追", "吸", "問", "請")
    private val TSU_ENDING_STEMS = setOf("待", "立", "持", "勝", "打", "育", "放", "保", "経")
    private val NU_ENDING_STEMS = setOf("死")
    private val BU_ENDING_STEMS = setOf("飛", "遊", "呼", "運", "選", "並", "学", "結", "喜", "叫", "転", "伸")
    private val GODAN_SU_COMPOUND_STEMS = setOf("見出", "取出", "呼出", "言出", "引出", "送出", "飛出", "差出", "申出", "繰返")
    private val ICHIDAN_I_STEMS = setOf("借り", "降り", "起き", "落ち", "過ぎ", "浴び", "足り", "信じ", "感じ", "閉じ", "生き", "着", "見", "居")
    private val GODAN_ONBIN_DEINFLECT = listOf(
        "いたら" to 'く', "いて" to 'く', "いた" to 'く',
        "いだら" to 'ぐ', "いで" to 'ぐ', "いだ" to 'ぐ',
        "したら" to 'す', "して" to 'す', "した" to 'す',
        "ったら" to 'る', "って" to 'る', "った" to 'る',
        "んだら" to 'む', "んで" to 'む', "んだ" to 'む',
    )
    private val NAI_AND_BA_TAILS = listOf("させられる", "なかった", "られる", "させる", "ない", "れば", "たら", "よう", "て", "た", "ば", "う")
    private val ICHIDAN_DEINFLECT_TAILS = setOf("ない", "なかった", "て", "た", "たら", "よう", "れば", "られる", "させる", "させられる")

    private val VERB_MATRIX_FORMS = listOf(
        ConjugationForm.DICTIONARY, ConjugationForm.MASU, ConjugationForm.TE, ConjugationForm.TA,
        ConjugationForm.NAI, ConjugationForm.POTENTIAL, ConjugationForm.PASSIVE, ConjugationForm.CAUSATIVE,
        ConjugationForm.CAUSATIVE_PASSIVE, ConjugationForm.VOLITIONAL, ConjugationForm.IMPERATIVE,
        ConjugationForm.CONDITIONAL, ConjugationForm.TARA,
    )
    private val I_ADJ_MATRIX_FORMS = listOf(
        ConjugationForm.DICTIONARY, ConjugationForm.NAI, ConjugationForm.TA, ConjugationForm.PAST_NEGATIVE,
        ConjugationForm.TE, ConjugationForm.CONDITIONAL, ConjugationForm.TARA, ConjugationForm.ADVERBIAL,
    )
    private val NA_ADJ_MATRIX_FORMS = listOf(
        ConjugationForm.DICTIONARY, ConjugationForm.ADNOMINAL, ConjugationForm.ADVERBIAL,
        ConjugationForm.TE, ConjugationForm.TA, ConjugationForm.NAI, ConjugationForm.PAST_NEGATIVE,
        ConjugationForm.CONDITIONAL, ConjugationForm.TARA,
    )
    private val KEIGO_ALLOWED_FORMS = setOf(
        ConjugationForm.DICTIONARY, ConjugationForm.MASU, ConjugationForm.TE, ConjugationForm.TA,
        ConjugationForm.NAI, ConjugationForm.VOLITIONAL, ConjugationForm.IMPERATIVE,
        ConjugationForm.CONDITIONAL, ConjugationForm.TARA,
    )

    /** High-frequency whole-word / irregular inflections when Mozc isn't holding the segment stem separately. */
    private val DEINFLECT_EXACT: Map<String, Triple<String, String, Kind>> = mapOf(
        "行く" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "ゆく" to Triple("行く", "ゆく", Kind.Godan('く', Special.IKU)),
        "行こう" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "いこう" to Triple("いく", "いく", Kind.Godan('く', Special.IKU)),
        "行って" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "行った" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "行きます" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "行かない" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "行ける" to Triple("行く", "いく", Kind.Godan('く', Special.IKU)),
        "習う" to Triple("習う", "ならう", Kind.Godan('う')),
        "ならう" to Triple("習う", "ならう", Kind.Godan('う')),
        "習って" to Triple("習う", "ならう", Kind.Godan('う')),
        "習った" to Triple("習う", "ならう", Kind.Godan('う')),
        "習える" to Triple("習う", "ならう", Kind.Godan('う')),
        "来る" to Triple("来る", "くる", Kind.Kuru),
        "来よう" to Triple("来る", "くる", Kind.Kuru),
        "来ない" to Triple("来る", "くる", Kind.Kuru),
        "来ます" to Triple("来る", "くる", Kind.Kuru),
        "来て" to Triple("来る", "くる", Kind.Kuru),
        "来た" to Triple("来る", "くる", Kind.Kuru),
        "する" to Triple("する", "する", Kind.Suru()),
        "しよう" to Triple("する", "する", Kind.Suru()),
        "します" to Triple("する", "する", Kind.Suru()),
        "しない" to Triple("する", "する", Kind.Suru()),
        "した" to Triple("する", "する", Kind.Suru()),
        "して" to Triple("する", "する", Kind.Suru()),
        "できる" to Triple("する", "する", Kind.Suru()),
        "食べる" to Triple("食べる", "たべる", Kind.Ichidan()),
        "食べよう" to Triple("食べる", "たべる", Kind.Ichidan()),
        "見る" to Triple("見る", "みる", Kind.Ichidan()),
        "見て" to Triple("見る", "みる", Kind.Ichidan()),
        "見た" to Triple("見る", "みる", Kind.Ichidan()),
        "見ない" to Triple("見る", "みる", Kind.Ichidan()),
        "見ます" to Triple("見る", "みる", Kind.Ichidan()),
        "ある" to Triple("ある", "ある", Kind.Godan('る', Special.ARU)),
        "あります" to Triple("ある", "ある", Kind.Godan('る', Special.ARU)),
        "あった" to Triple("ある", "ある", Kind.Godan('る', Special.ARU)),
        "あって" to Triple("ある", "ある", Kind.Godan('る', Special.ARU)),
        "問う" to Triple("問う", "とう", Kind.Godan('う', Special.U_ONBIN)),
        "問うて" to Triple("問う", "とう", Kind.Godan('う', Special.U_ONBIN)),
        "問うた" to Triple("問う", "とう", Kind.Godan('う', Special.U_ONBIN)),
        "請う" to Triple("請う", "こう", Kind.Godan('う', Special.U_ONBIN)),
        "請うて" to Triple("請う", "こう", Kind.Godan('う', Special.U_ONBIN)),
        "請うた" to Triple("請う", "こう", Kind.Godan('う', Special.U_ONBIN)),
        "買いに" to Triple("買う", "かう", Kind.Godan('う')),
        "買おう" to Triple("買う", "かう", Kind.Godan('う')),
        "いい" to Triple("いい", "いい", Kind.Adjective(ii = true)),
        "良い" to Triple("良い", "いい", Kind.Adjective(ii = true)),
        "よかった" to Triple("いい", "いい", Kind.Adjective(ii = true)),
        "よくない" to Triple("いい", "いい", Kind.Adjective(ii = true)),
        "よくて" to Triple("いい", "いい", Kind.Adjective(ii = true)),
        "よければ" to Triple("いい", "いい", Kind.Adjective(ii = true)),
        "良かった" to Triple("良い", "いい", Kind.Adjective(ii = true)),
        "良くない" to Triple("良い", "いい", Kind.Adjective(ii = true)),
    )

    private val KEIGO_HONORIFIC_SPECS: Map<String, KeigoBaseSpec> = buildMap {
        fun add(keys: List<String>, spec: KeigoBaseSpec) = keys.forEach { put(it, spec) }
        val irassharu = Word("いらっしゃる", "いらっしゃる", Kind.Godan('る', Special.RA_SPECIAL))
        val oide = Word("おいでになる", "おいでになる", Kind.Godan('る'))
        add(
            listOf("行く", "いく"),
            KeigoBaseSpec(
                bases = listOf(irassharu, oide, Word("行かれる", "いかれる", Kind.Ichidan())),
                imperative = ConjugationVariant("いらっしゃい", "いらっしゃい"),
                extraAlts = mapOf(
                    ConjugationForm.IMPERATIVE to listOf(ConjugationVariant("おいでください", "おいでください")),
                    ConjugationForm.MASU to listOf(ConjugationVariant("おいでになります", "おいでになります"), ConjugationVariant("行かれます", "いかれます")),
                ),
            ),
        )
        add(
            listOf("来る", "くる"),
            KeigoBaseSpec(
                bases = listOf(irassharu, oide, Word("来られる", "こられる", Kind.Ichidan())),
                imperative = ConjugationVariant("いらっしゃい", "いらっしゃい"),
                extraAlts = mapOf(ConjugationForm.IMPERATIVE to listOf(ConjugationVariant("おいでください", "おいでください"))),
            ),
        )
        add(
            listOf("いる", "居る"),
            KeigoBaseSpec(
                bases = listOf(irassharu, oide),
                imperative = ConjugationVariant("いらっしゃい", "いらっしゃい"),
            ),
        )
        add(
            listOf("言う", "いう"),
            KeigoBaseSpec(
                bases = listOf(Word("おっしゃる", "おっしゃる", Kind.Godan('る', Special.RA_SPECIAL))),
                imperative = ConjugationVariant("おっしゃい", "おっしゃい"),
                extraAlts = mapOf(ConjugationForm.IMPERATIVE to listOf(ConjugationVariant("おっしゃってください", "おっしゃってください"))),
            ),
        )
        add(
            listOf("する"),
            KeigoBaseSpec(
                bases = listOf(Word("なさる", "なさる", Kind.Godan('る', Special.RA_SPECIAL)), Word("される", "される", Kind.Ichidan())),
                imperative = ConjugationVariant("なさい", "なさい"),
                extraAlts = mapOf(ConjugationForm.IMPERATIVE to listOf(ConjugationVariant("なさってください", "なさってください"))),
            ),
        )
        add(
            listOf("食べる", "飲む"),
            KeigoBaseSpec(
                bases = listOf(Word("召し上がる", "めしあがる", Kind.Godan('る'))),
                imperative = ConjugationVariant("召し上がれ", "めしあがれ"),
                extraAlts = mapOf(ConjugationForm.IMPERATIVE to listOf(ConjugationVariant("お召し上がりください", "おめしあがりください"))),
            ),
        )
        add(
            listOf("見る"),
            KeigoBaseSpec(
                bases = listOf(Word("ご覧になる", "ごらんになる", Kind.Godan('る')), Word("見られる", "みられる", Kind.Ichidan())),
                imperative = ConjugationVariant("ご覧ください", "ごらんください"),
            ),
        )
        add(
            listOf("読む"),
            KeigoBaseSpec(
                bases = listOf(Word("お読みになる", "およみになる", Kind.Godan('る')), Word("読まれる", "よまれる", Kind.Ichidan())),
                imperative = ConjugationVariant("お読みください", "およみください"),
            ),
        )
        add(
            listOf("借りる"),
            KeigoBaseSpec(
                bases = listOf(Word("お借りになる", "おかりになる", Kind.Godan('る'))),
                imperative = ConjugationVariant("お借りください", "おかりください"),
            ),
        )
        add(
            listOf("知る"),
            KeigoBaseSpec(bases = listOf(Word("ご存じ", "ごぞんじ", Kind.NaAdjective))),
        )
        add(
            listOf("わかる", "分かる"),
            KeigoBaseSpec(bases = listOf(Word("お分かりになる", "おわかりになる", Kind.Godan('る')))),
        )
        add(
            listOf("会う"),
            KeigoBaseSpec(
                bases = listOf(Word("お会いになる", "おあいになる", Kind.Godan('る'))),
                imperative = ConjugationVariant("お会いください", "おあいください"),
            ),
        )
        add(
            listOf("聞く"),
            KeigoBaseSpec(
                bases = listOf(Word("お聞きになる", "おききになる", Kind.Godan('る'))),
                imperative = ConjugationVariant("お聞きください", "おききください"),
            ),
        )
        add(
            listOf("尋ねる", "訪ねる"),
            KeigoBaseSpec(bases = listOf(Word("お訪ねになる", "おたずねになる", Kind.Godan('る')))),
        )
        add(
            listOf("思う"),
            KeigoBaseSpec(bases = listOf(Word("お思いになる", "おおもいになる", Kind.Godan('る')), Word("思われる", "おもわれる", Kind.Ichidan()))),
        )
        add(
            listOf("くれる", "呉れる"),
            KeigoBaseSpec(
                bases = listOf(Word("くださる", "くださる", Kind.Godan('る', Special.RA_SPECIAL))),
                imperative = ConjugationVariant("ください", "ください"),
            ),
        )
        add(
            listOf("寝る"),
            KeigoBaseSpec(
                bases = listOf(Word("お休みになる", "おやすみになる", Kind.Godan('る'))),
                imperative = ConjugationVariant("お休みください", "おやすみください"),
            ),
        )
        add(
            listOf("着る"),
            KeigoBaseSpec(bases = listOf(Word("お召しになる", "おめしになる", Kind.Godan('る')))),
        )
        add(
            listOf("死ぬ", "しぬ"),
            KeigoBaseSpec(bases = listOf(Word("お亡くなりになる", "おなくなりになる", Kind.Godan('る')))),
        )
    }

    private val KEIGO_HUMBLE_SPECS: Map<String, KeigoBaseSpec> = buildMap {
        fun add(keys: List<String>, spec: KeigoBaseSpec) = keys.forEach { put(it, spec) }
        val mairu = Word("参る", "まいる", Kind.Godan('る'))
        val ukagau = Word("伺う", "うかがう", Kind.Godan('う'))
        add(listOf("行く", "いく", "来る", "くる"), KeigoBaseSpec(bases = listOf(mairu, ukagau)))
        add(listOf("いる", "居る"), KeigoBaseSpec(bases = listOf(Word("おる", "おる", Kind.Godan('る')))))
        add(listOf("言う", "いう"), KeigoBaseSpec(bases = listOf(Word("申す", "もうす", Kind.Godan('す')), Word("申し上げる", "もうしあげる", Kind.Ichidan()))))
        add(listOf("する"), KeigoBaseSpec(bases = listOf(Word("いたす", "いたす", Kind.Godan('す')))))
        add(listOf("食べる", "飲む"), KeigoBaseSpec(bases = listOf(Word("いただく", "いただく", Kind.Godan('く')), Word("頂戴する", "ちょうだいする", Kind.Suru()))))
        add(listOf("見る"), KeigoBaseSpec(bases = listOf(Word("拝見する", "はいけんする", Kind.Suru()), Word("拝見いたす", "はいけんいたす", Kind.Godan('す')))))
        add(listOf("読む"), KeigoBaseSpec(bases = listOf(Word("拝読する", "はいどくする", Kind.Suru()), Word("拝読いたす", "はいどくいたす", Kind.Godan('す')))))
        add(listOf("借りる"), KeigoBaseSpec(bases = listOf(Word("拝借する", "はいしゃくする", Kind.Suru()), Word("お借りする", "おかりする", Kind.Suru()), Word("拝借いたす", "はいしゃくいたす", Kind.Godan('す')))))
        add(
            listOf("知る"),
            KeigoBaseSpec(
                bases = listOf(Word("存じる", "ぞんじる", Kind.Ichidan()), Word("存じ上げる", "ぞんじあげる", Kind.Ichidan())),
                extraAlts = mapOf(
                    ConjugationForm.MASU to listOf(ConjugationVariant("存じております", "ぞんじております"), ConjugationVariant("存じ上げております", "ぞんじあげております")),
                    ConjugationForm.DICTIONARY to listOf(ConjugationVariant("存じておる", "ぞんじておる")),
                ),
            ),
        )
        add(
            listOf("わかる", "分かる"),
            KeigoBaseSpec(
                bases = listOf(Word("承知する", "しょうちする", Kind.Suru()), Word("承知いたす", "しょうちいたす", Kind.Godan('す'))),
                extraAlts = mapOf(
                    ConjugationForm.MASU to listOf(ConjugationVariant("かしこまりました", "かしこまりました")),
                    ConjugationForm.TA to listOf(ConjugationVariant("かしこまりました", "かしこまりました")),
                ),
            ),
        )
        add(listOf("会う"), KeigoBaseSpec(bases = listOf(Word("お目にかかる", "おめにかかる", Kind.Godan('る')))))
        add(listOf("聞く"), KeigoBaseSpec(bases = listOf(ukagau, Word("拝聴する", "はいちょうする", Kind.Suru()), Word("お聞きする", "おききする", Kind.Suru()))))
        add(listOf("尋ねる", "訪ねる"), KeigoBaseSpec(bases = listOf(ukagau)))
        add(listOf("思う"), KeigoBaseSpec(bases = listOf(Word("存じる", "ぞんじる", Kind.Ichidan()), Word("存じ上げる", "ぞんじあげる", Kind.Ichidan()))))
        add(listOf("あげる", "上げる", "やる"), KeigoBaseSpec(bases = listOf(Word("差し上げる", "さしあげる", Kind.Ichidan()))))
        add(listOf("もらう", "貰う", "受ける"), KeigoBaseSpec(bases = listOf(Word("いただく", "いただく", Kind.Godan('く')), Word("頂戴する", "ちょうだいする", Kind.Suru()))))
    }

    /** Irregular & contextual keigo verbs across honorific and humble registers (distinct [Form] keys per verb). */
    private val KEIGO: Map<String, List<Inflected>> = buildMap {
        fun add(words: List<String>, items: List<Inflected>) = words.forEach { put(it, items) }
        val irassharu = listOf(
            Inflected(Form.HONORIFIC, "いらっしゃいます", "いらっしゃいます"),
            Inflected(Form.HONORIFIC_PLAIN, "いらっしゃる", "いらっしゃる"),
            Inflected(Form.HONORIFIC_PAST, "いらっしゃいました", "いらっしゃいました"),
            Inflected(Form.HONORIFIC_ALT, "おいでになります", "おいでになります"),
        )
        add(
            listOf("行く", "いく"),
            irassharu + listOf(
                Inflected(Form.HONORIFIC_PASSIVE, "行かれます", "いかれます"),
                Inflected(Form.HUMBLE, "参ります", "まいります"),
                Inflected(Form.HUMBLE_PLAIN, "参る", "まいる"),
                Inflected(Form.HUMBLE_PAST, "参りました", "まいりました"),
                Inflected(Form.HUMBLE_ALT, "伺います", "うかがいます"),
            ),
        )
        add(
            listOf("来る", "くる"),
            irassharu + listOf(
                Inflected(Form.HONORIFIC_PASSIVE, "来られます", "こられます"),
                Inflected(Form.HUMBLE, "参ります", "まいります"),
                Inflected(Form.HUMBLE_PLAIN, "参る", "まいる"),
                Inflected(Form.HUMBLE_PAST, "参りました", "まいりました"),
                Inflected(Form.HUMBLE_ALT, "伺います", "うかがいます"),
            ),
        )
        add(
            listOf("いる", "居る"),
            irassharu + listOf(
                Inflected(Form.HUMBLE, "おります", "おります"),
                Inflected(Form.HUMBLE_PLAIN, "おる", "おる"),
                Inflected(Form.HUMBLE_PAST, "おりました", "おりました"),
            ),
        )
        add(
            listOf("言う", "いう"),
            listOf(
                Inflected(Form.HONORIFIC, "おっしゃいます", "おっしゃいます"),
                Inflected(Form.HONORIFIC_PLAIN, "おっしゃる", "おっしゃる"),
                Inflected(Form.HONORIFIC_PAST, "おっしゃいました", "おっしゃいました"),
                Inflected(Form.HUMBLE, "申します", "もうします"),
                Inflected(Form.HUMBLE_PLAIN, "申す", "もうす"),
                Inflected(Form.HUMBLE_ALT, "申し上げます", "もうしあげます"),
                Inflected(Form.HUMBLE_PAST, "申しました", "もうしました"),
            ),
        )
        add(
            listOf("する"),
            listOf(
                Inflected(Form.HONORIFIC, "なさいます", "なさいます"),
                Inflected(Form.HONORIFIC_PLAIN, "なさる", "なさる"),
                Inflected(Form.HONORIFIC_PAST, "なさいました", "なさいました"),
                Inflected(Form.HONORIFIC_PASSIVE, "されます", "されます"),
                Inflected(Form.HUMBLE, "いたします", "いたします"),
                Inflected(Form.HUMBLE_PLAIN, "いたす", "いたす"),
                Inflected(Form.HUMBLE_PAST, "いたしました", "いたしました"),
            ),
        )
        add(
            listOf("食べる", "飲む"),
            listOf(
                Inflected(Form.HONORIFIC, "召し上がります", "めしあがります"),
                Inflected(Form.HONORIFIC_PLAIN, "召し上がる", "めしあがる"),
                Inflected(Form.HONORIFIC_PAST, "召し上がりました", "めしあがりました"),
                Inflected(Form.HUMBLE, "いただきます", "いただきます"),
                Inflected(Form.HUMBLE_PLAIN, "いただく", "いただく"),
                Inflected(Form.HUMBLE_PAST, "いただきました", "いただきました"),
            ),
        )
        add(
            listOf("見る"),
            listOf(
                Inflected(Form.HONORIFIC, "ご覧になります", "ごらんになります"),
                Inflected(Form.HONORIFIC_PLAIN, "ご覧になる", "ごらんになる"),
                Inflected(Form.HONORIFIC_PAST, "ご覧になりました", "ごらんになりました"),
                Inflected(Form.HONORIFIC_REQUEST, "ご覧ください", "ごらんください"),
                Inflected(Form.HUMBLE, "拝見します", "はいけんします"),
                Inflected(Form.HUMBLE_PLAIN, "拝見する", "はいけんする"),
                Inflected(Form.HUMBLE_ALT, "拝見いたします", "はいけんいたします"),
            ),
        )
        add(
            listOf("読む"),
            listOf(
                Inflected(Form.HONORIFIC, "お読みになります", "およみになります"),
                Inflected(Form.HONORIFIC_PLAIN, "お読みになる", "およみになる"),
                Inflected(Form.HONORIFIC_REQUEST, "お読みください", "およみください"),
                Inflected(Form.HUMBLE, "拝読します", "はいどくします"),
                Inflected(Form.HUMBLE_ALT, "拝読いたします", "はいどくいたします"),
                Inflected(Form.HUMBLE_PLAIN, "拝読する", "はいどくする"),
            ),
        )
        add(
            listOf("借りる"),
            listOf(
                Inflected(Form.HONORIFIC, "お借りになります", "おかりになります"),
                Inflected(Form.HUMBLE, "拝借します", "はいしゃくします"),
                Inflected(Form.HUMBLE_ALT, "拝借いたします", "はいしゃくいたします"),
                Inflected(Form.HUMBLE_PLAIN, "お借りします", "おかりします"),
            ),
        )
        add(
            listOf("知る"),
            listOf(
                Inflected(Form.HONORIFIC, "ご存じです", "ごぞんじです"),
                Inflected(Form.HUMBLE, "存じております", "ぞんじております"),
                Inflected(Form.HUMBLE_ALT, "存じ上げております", "ぞんじあげております"),
            ),
        )
        add(
            listOf("わかる", "分かる"),
            listOf(
                Inflected(Form.HONORIFIC, "お分かりになります", "おわかりになります"),
                Inflected(Form.HUMBLE, "承知いたしました", "しょうちいたしました"),
                Inflected(Form.HUMBLE_ALT, "かしこまりました", "かしこまりました"),
                Inflected(Form.HUMBLE_PAST, "承知しました", "しょうちしました"),
            ),
        )
        add(
            listOf("会う"),
            listOf(
                Inflected(Form.HONORIFIC, "お会いになります", "おあいになります"),
                Inflected(Form.HONORIFIC_PLAIN, "お会いになる", "おあいになる"),
                Inflected(Form.HUMBLE, "お目にかかります", "おめにかかります"),
                Inflected(Form.HUMBLE_PLAIN, "お目にかかる", "おめにかかる"),
            ),
        )
        add(
            listOf("聞く"),
            listOf(
                Inflected(Form.HONORIFIC, "お聞きになります", "おききになります"),
                Inflected(Form.HONORIFIC_REQUEST, "お聞きください", "おききください"),
                Inflected(Form.HUMBLE, "伺います", "うかがいます"),
                Inflected(Form.HUMBLE_PLAIN, "伺う", "うかがう"),
                Inflected(Form.HUMBLE_ALT, "拝聴いたします", "はいちょういたします"),
            ),
        )
        add(
            listOf("尋ねる", "訪ねる"),
            listOf(
                Inflected(Form.HONORIFIC, "お訪ねになります", "おたずねになります"),
                Inflected(Form.HUMBLE, "伺います", "うかがいます"),
                Inflected(Form.HUMBLE_PLAIN, "伺う", "うかがう"),
                Inflected(Form.HUMBLE_PAST, "伺いました", "うかがいました"),
            ),
        )
        add(
            listOf("思う"),
            listOf(
                Inflected(Form.HONORIFIC, "お思いになります", "おおもいになります"),
                Inflected(Form.HONORIFIC_PASSIVE, "思われます", "おもわれます"),
                Inflected(Form.HUMBLE, "存じます", "ぞんじます"),
                Inflected(Form.HUMBLE_PLAIN, "存じる", "ぞんじる"),
                Inflected(Form.HUMBLE_ALT, "存じ上げます", "ぞんじあげます"),
            ),
        )
        add(
            listOf("あげる", "上げる", "やる"),
            listOf(
                Inflected(Form.HUMBLE, "差し上げます", "さしあげます"),
                Inflected(Form.HUMBLE_PLAIN, "差し上げる", "さしあげる"),
                Inflected(Form.HUMBLE_PAST, "差し上げました", "さしあげました"),
            ),
        )
        add(
            listOf("もらう", "貰う", "受ける"),
            listOf(
                Inflected(Form.HUMBLE, "いただきます", "いただきます"),
                Inflected(Form.HUMBLE_PLAIN, "いただく", "いただく"),
                Inflected(Form.HUMBLE_ALT, "頂戴いたします", "ちょうだいいたします"),
                Inflected(Form.HUMBLE_PAST, "いただきました", "いただきました"),
            ),
        )
        add(
            listOf("くれる", "呉れる"),
            listOf(
                Inflected(Form.HONORIFIC, "くださいます", "くださいます"),
                Inflected(Form.HONORIFIC_PLAIN, "くださる", "くださる"),
                Inflected(Form.HONORIFIC_PAST, "くださいました", "くださいました"),
            ),
        )
        add(
            listOf("寝る"),
            listOf(
                Inflected(Form.HONORIFIC, "お休みになります", "おやすみになります"),
                Inflected(Form.HONORIFIC_PLAIN, "お休みになる", "おやすみになる"),
                Inflected(Form.HONORIFIC_PAST, "お休みになりました", "おやすみになりました"),
            ),
        )
        add(
            listOf("着る"),
            listOf(
                Inflected(Form.HONORIFIC, "お召しになります", "おめしになります"),
                Inflected(Form.HONORIFIC_PLAIN, "お召しになる", "おめしになる"),
            ),
        )
        add(
            listOf("死ぬ", "しぬ"),
            listOf(
                Inflected(Form.HONORIFIC, "お亡くなりになります", "おなくなりになります"),
                Inflected(Form.HONORIFIC_PLAIN, "お亡くなりになる", "おなくなりになる"),
                Inflected(Form.HONORIFIC_PAST, "お亡くなりになりました", "おなくなりになりました"),
            ),
        )
    }

    /** Curated keigo nouns, pronouns, adverbs, and high-frequency polite expressions. */
    private val LEXICAL_BY_KEY: Map<String, Word> = buildMap {
        fun add(keys: List<String>, baseText: String, baseReading: String, cat: LexicalCategory, vararg entries: Inflected) {
            val word = Word(baseText, baseReading, Kind.Lexical(cat, entries.toList()))
            keys.forEach { put(it, word) }
        }
        fun beautifiedNoun(noun: String, reading: String, prefix: String) {
            add(
                listOf(noun, reading, "$prefix$noun", "$prefix$reading"),
                noun,
                reading,
                LexicalCategory.NOUN,
                Inflected(Form.PLAIN, noun, reading),
                Inflected(Form.POLITE, "$prefix$noun", "$prefix$reading"),
                Inflected(Form.HONORIFIC, "${prefix}${noun}です", "${prefix}${reading}です"),
                Inflected(Form.HONORIFIC_REQUEST, "${prefix}${noun}ください", "${prefix}${reading}ください"),
            )
        }

        // Nouns & Pronouns
        add(
            listOf("会社", "かいしゃ", "御社", "おんしゃ", "貴社", "きしゃ", "弊社", "へいしゃ"),
            "会社", "かいしゃ", LexicalCategory.NOUN,
            Inflected(Form.PLAIN, "会社", "かいしゃ"),
            Inflected(Form.POLITE, "会社です", "かいしゃです"),
            Inflected(Form.HONORIFIC, "御社", "おんしゃ"),
            Inflected(Form.HONORIFIC_ALT, "貴社", "きしゃ"),
            Inflected(Form.HUMBLE, "弊社", "へいしゃ"),
            Inflected(Form.HUMBLE_ALT, "当社", "とうしゃ"),
        )
        add(
            listOf("人", "ひと", "方", "かた"),
            "人", "ひと", LexicalCategory.NOUN,
            Inflected(Form.PLAIN, "人", "ひと"),
            Inflected(Form.POLITE, "方", "かた"),
            Inflected(Form.HONORIFIC, "方々", "かたがた"),
            Inflected(Form.HONORIFIC_ALT, "皆様", "みなさま"),
        )
        add(
            listOf("誰", "だれ", "どなた"),
            "誰", "だれ", LexicalCategory.PRONOUN,
            Inflected(Form.PLAIN, "誰", "だれ"),
            Inflected(Form.POLITE, "どなたですか", "どなたですか"),
            Inflected(Form.HONORIFIC, "どなた", "どなた"),
            Inflected(Form.HONORIFIC_ALT, "どなた様", "どなたさま"),
        )
        add(
            listOf("私", "わたし", "僕", "ぼく", "俺", "おれ", "自分", "じぶん"),
            "私", "わたし", LexicalCategory.PRONOUN,
            Inflected(Form.PLAIN, "私", "わたし"),
            Inflected(Form.TA, "僕", "ぼく"),
            Inflected(Form.POLITE, "私です", "わたしです"),
            Inflected(Form.HUMBLE, "わたくし", "わたくし"),
            Inflected(Form.HUMBLE_ALT, "私ども", "わたくしども"),
        )
        add(
            listOf("みんな", "皆", "みな", "皆さん", "みなさん", "皆様", "みなさま"),
            "みんな", "みんな", LexicalCategory.PRONOUN,
            Inflected(Form.PLAIN, "みんな", "みんな"),
            Inflected(Form.POLITE, "皆さん", "みなさん"),
            Inflected(Form.HONORIFIC, "皆様", "みなさま"),
            Inflected(Form.HONORIFIC_ALT, "皆様方", "みなさまがた"),
        )
        add(
            listOf("名前", "なまえ", "お名前", "おなまえ", "ご芳名", "ごほうめい"),
            "名前", "なまえ", LexicalCategory.NOUN,
            Inflected(Form.PLAIN, "名前", "なまえ"),
            Inflected(Form.POLITE, "お名前", "おなまえ"),
            Inflected(Form.HONORIFIC, "お名前様", "おなまえさま"),
            Inflected(Form.HONORIFIC_ALT, "ご芳名", "ごほうめい"),
        )

        // Time, place & adverbials
        add(
            listOf("今日", "きょう", "本日", "ほんじつ"),
            "今日", "きょう", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "今日", "きょう"),
            Inflected(Form.POLITE, "本日", "ほんじつ"),
        )
        add(
            listOf("明日", "あした", "あす", "みょうにち"),
            "明日", "あした", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "明日", "あした"),
            Inflected(Form.POLITE, "みょうにち", "みょうにち"),
            Inflected(Form.MASU, "翌日", "よくじつ"),
        )
        add(
            listOf("今", "いま", "ただいま"),
            "今", "いま", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "今", "いま"),
            Inflected(Form.POLITE, "現在", "げんざい"),
            Inflected(Form.HUMBLE, "ただいま", "ただいま"),
        )
        add(
            listOf("さっき", "先ほど", "さきほど"),
            "さっき", "さっき", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "さっき", "さっき"),
            Inflected(Form.POLITE, "先ほど", "さきほど"),
        )
        add(
            listOf("後で", "あとで", "後ほど", "のちほど"),
            "後で", "あとで", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "後で", "あとで"),
            Inflected(Form.POLITE, "のちほど", "のちほど"),
            Inflected(Form.MASU, "後ほど", "のちほど"),
        )
        add(listOf("ここ"), "ここ", "ここ", LexicalCategory.PRONOUN, Inflected(Form.PLAIN, "ここ", "ここ"), Inflected(Form.POLITE, "こちら", "こちら"))
        add(listOf("そこ"), "そこ", "そこ", LexicalCategory.PRONOUN, Inflected(Form.PLAIN, "そこ", "そこ"), Inflected(Form.POLITE, "そちら", "そちら"))
        add(listOf("あそこ"), "あそこ", "あそこ", LexicalCategory.PRONOUN, Inflected(Form.PLAIN, "あそこ", "あそこ"), Inflected(Form.POLITE, "あちら", "あちら"))
        add(listOf("どこ", "どちら"), "どこ", "どこ", LexicalCategory.PRONOUN, Inflected(Form.PLAIN, "どこ", "どこ"), Inflected(Form.POLITE, "どちら", "どちら"))
        add(
            listOf("少し", "すこし", "ちょっと", "少々", "しょうしょう"),
            "少し", "すこし", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "少し", "すこし"),
            Inflected(Form.TA, "ちょっと", "ちょっと"),
            Inflected(Form.POLITE, "少々", "しょうしょう"),
        )
        add(
            listOf("とても", "すごく", "大変", "たいへん", "誠に", "まことに"),
            "とても", "とても", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "とても", "とても"),
            Inflected(Form.POLITE, "大変", "たいへん"),
            Inflected(Form.HONORIFIC, "誠に", "まことに"),
            Inflected(Form.HUMBLE, "非常に", "ひじょうに"),
        )
        add(
            listOf("どう", "いかが"),
            "どう", "どう", LexicalCategory.ADVERB,
            Inflected(Form.PLAIN, "どう", "どう"),
            Inflected(Form.POLITE, "いかがですか", "いかがですか"),
            Inflected(Form.HONORIFIC, "いかが", "いかが"),
            Inflected(Form.HONORIFIC_ALT, "いかがでしょうか", "いかがでしょうか"),
        )

        // Common beautified nouns (お / ご)
        beautifiedNoun("電話", "でんわ", "お")
        beautifiedNoun("時間", "じかん", "お")
        beautifiedNoun("返事", "へんじ", "お")
        beautifiedNoun("仕事", "しごと", "お")
        beautifiedNoun("話", "はなし", "お")
        beautifiedNoun("手紙", "てがみ", "お")
        beautifiedNoun("願い", "ねがい", "お")
        beautifiedNoun("連絡", "れんらく", "ご")
        beautifiedNoun("都合", "つごう", "ご")
        beautifiedNoun("予定", "よてい", "ご")
        beautifiedNoun("質問", "しつもん", "ご")
        beautifiedNoun("意見", "いけん", "ご")
        beautifiedNoun("回答", "かいとう", "ご")
        beautifiedNoun("確認", "かくにん", "ご")
        beautifiedNoun("案内", "あんない", "ご")
        beautifiedNoun("相談", "そうだん", "ご")
        beautifiedNoun("家族", "かぞく", "ご")

        // Curated polite expressions
        add(
            listOf("ありがとう", "ありがとうございます", "ありがとうございました", "有難う", "有り難うございます"),
            "ありがとう", "ありがとう", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "ありがとう", "ありがとう"),
            Inflected(Form.POLITE, "ありがとうございます", "ありがとうございます"),
            Inflected(Form.MASHITA, "ありがとうございました", "ありがとうございました"),
            Inflected(Form.HONORIFIC, "誠にありがとうございます", "まことにありがとうございます"),
            Inflected(Form.HUMBLE, "感謝申し上げます", "かんしゃもうしあげます"),
            Inflected(Form.HUMBLE_ALT, "厚く御礼申し上げます", "あつくおんれいもうしあげます"),
        )
        add(
            listOf("すみません", "すいません", "ごめん", "ごめんなさい", "申し訳ありません", "申し訳ございません", "失礼します"),
            "すみません", "すみません", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "ごめん", "ごめん"),
            Inflected(Form.TA, "ごめんなさい", "ごめんなさい"),
            Inflected(Form.POLITE, "すみません", "すみません"),
            Inflected(Form.MASU, "失礼します", "しつれいします"),
            Inflected(Form.MASHITA, "失礼しました", "しつれいしました"),
            Inflected(Form.HUMBLE, "申し訳ございません", "もうしわけございません"),
            Inflected(Form.HUMBLE_ALT, "申し訳ありません", "もうしわけありません"),
            Inflected(Form.HUMBLE_PLAIN, "恐れ入ります", "おそれいります"),
        )
        add(
            listOf("お願い", "おねがい", "お願いします", "おねがいします", "お願いいたします"),
            "お願いします", "おねがいします", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "お願い", "おねがい"),
            Inflected(Form.POLITE, "お願いします", "おねがいします"),
            Inflected(Form.HONORIFIC, "お願いいたします", "おねがいいたします"),
            Inflected(Form.HONORIFIC_ALT, "よろしくお願いいたします", "よろしくおねがいいたします"),
            Inflected(Form.HUMBLE, "お願い申し上げます", "おねがいもうしあげます"),
            Inflected(Form.HUMBLE_ALT, "何卒よろしくお願い申し上げます", "なにとぞよろしくおねがいもうしあげます"),
        )
        add(
            listOf("よろしく", "よろしくお願いします", "よろしくお願いいたします"),
            "よろしく", "よろしく", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "よろしく", "よろしく"),
            Inflected(Form.POLITE, "よろしくお願いします", "よろしくおねがいします"),
            Inflected(Form.HONORIFIC, "よろしくお願いいたします", "よろしくおねがいいたします"),
            Inflected(Form.HUMBLE, "何卒よろしくお願い申し上げます", "なにとぞよろしくおねがいもうしあげます"),
        )
        add(
            listOf("わかった", "分かった", "わかりました", "分かりました", "了解", "りょうかい", "承知しました", "承知いたしました", "かしこまりました"),
            "わかった", "わかった", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "わかった", "わかった"),
            Inflected(Form.TA, "了解", "りょうかい"),
            Inflected(Form.POLITE, "わかりました", "わかりました"),
            Inflected(Form.MASU, "了解しました", "りょうかいしました"),
            Inflected(Form.HUMBLE, "承知いたしました", "しょうちいたしました"),
            Inflected(Form.HUMBLE_ALT, "かしこまりました", "かしこまりました"),
            Inflected(Form.HUMBLE_PAST, "承知しました", "しょうちしました"),
        )
        add(
            listOf("大丈夫", "だいじょうぶ", "大丈夫です", "問題ありません"),
            "大丈夫", "だいじょうぶ", LexicalCategory.EXPRESSION,
            Inflected(Form.POLITE_NEGATIVE, "問題ありません", "もんだいありません"),
            Inflected(Form.HONORIFIC, "結構です", "けっこうです"),
            Inflected(Form.HONORIFIC_ALT, "差し支えありません", "さしつかえありません"),
            Inflected(Form.HUMBLE, "問題ございません", "もんだいございません"),
            Inflected(Form.HUMBLE_ALT, "差し支えございません", "さしつかえございません"),
        )
        add(
            listOf("待って", "まって", "ちょっと待って", "ちょっとまって", "待ってください"),
            "待って", "まって", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "待って", "まって"),
            Inflected(Form.TA, "ちょっと待って", "ちょっとまって"),
            Inflected(Form.POLITE, "待ってください", "まってください"),
            Inflected(Form.TE_KUDASAI, "少し待ってください", "すこしまってください"),
            Inflected(Form.HONORIFIC_REQUEST, "お待ちください", "おまちください"),
            Inflected(Form.HONORIFIC, "少々お待ちください", "しょうしょうおまちください"),
            Inflected(Form.HUMBLE, "少々お待ちくださいませ", "しょうしょうおまちくださいませ"),
        )
        add(
            listOf("お疲れ", "おつかれ", "お疲れ様", "おつかれさま", "お疲れ様です", "お疲れ様でした"),
            "お疲れ様", "おつかれさま", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "お疲れ", "おつかれ"),
            Inflected(Form.POLITE, "お疲れ様です", "おつかれさまです"),
            Inflected(Form.MASHITA, "お疲れ様でした", "おつかれさまでした"),
            Inflected(Form.HONORIFIC, "大変お疲れ様でございます", "たいへんおつかれさまでございます"),
        )
        add(
            listOf("おはよう", "おはようございます"),
            "おはよう", "おはよう", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "おはよう", "おはよう"),
            Inflected(Form.POLITE, "おはようございます", "おはようございます"),
        )
        add(
            listOf("おやすみ", "おやすみなさい"),
            "おやすみ", "おやすみ", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "おやすみ", "おやすみ"),
            Inflected(Form.POLITE, "おやすみなさい", "おやすみなさい"),
            Inflected(Form.HONORIFIC, "お休みなさいませ", "おやすみなさいませ"),
        )
        add(
            listOf("どういたしまして", "いいえ", "とんでもございません"),
            "どういたしまして", "どういたしまして", LexicalCategory.EXPRESSION,
            Inflected(Form.PLAIN, "いいえ", "いいえ"),
            Inflected(Form.POLITE, "どういたしまして", "どういたしまして"),
            Inflected(Form.HUMBLE, "とんでもございません", "とんでもございません"),
            Inflected(Form.HUMBLE_ALT, "恐れ入ります", "おそれいります"),
        )
    }

    /** Full-width katakana to half-width katakana mapping (`ｱ`–`ﾝ`, voiced marks, small kana). */
    private val HALF_KATA_MAP: Map<Char, String> = mapOf(
        'ア' to "ｱ", 'イ' to "ｲ", 'ウ' to "ｳ", 'エ' to "ｴ", 'オ' to "ｵ",
        'ァ' to "ｧ", 'ィ' to "ｨ", 'ゥ' to "ｩ", 'ェ' to "ｪ", 'ォ' to "ｫ",
        'カ' to "ｶ", 'キ' to "ｷ", 'ク' to "ｸ", 'ケ' to "ｹ", 'コ' to "ｺ",
        'ガ' to "ｶﾞ", 'ギ' to "ｷﾞ", 'グ' to "ｸﾞ", 'ゲ' to "ｹﾞ", 'ゴ' to "ｺﾞ",
        'サ' to "ｻ", 'シ' to "ｼ", 'ス' to "ｽ", 'セ' to "ｾ", 'ソ' to "ｿ",
        'ザ' to "ｻﾞ", 'ジ' to "ｼﾞ", 'ズ' to "ｽﾞ", 'ゼ' to "ｾﾞ", 'ゾ' to "ｿﾞ",
        'タ' to "ﾀ", 'チ' to "ﾁ", 'ツ' to "ﾂ", 'テ' to "ﾃ", 'ト' to "ﾄ", 'ッ' to "ｯ",
        'ダ' to "ﾀﾞ", 'ヂ' to "ﾁﾞ", 'ヅ' to "ﾂﾞ", 'デ' to "ﾃﾞ", 'ド' to "ﾄﾞ",
        'ナ' to "ﾅ", 'ニ' to "ﾆ", 'ヌ' to "ﾇ", 'ネ' to "ﾈ", 'ノ' to "ﾉ",
        'ハ' to "ﾊ", 'ヒ' to "ﾋ", 'フ' to "ﾌ", 'ヘ' to "ﾍ", 'ホ' to "ﾎ",
        'バ' to "ﾊﾞ", 'ビ' to "ﾋﾞ", 'ブ' to "ﾌﾞ", 'ベ' to "ﾍﾞ", 'ボ' to "ﾎﾞ",
        'パ' to "ﾊﾟ", 'ピ' to "ﾋﾟ", 'プ' to "ﾌﾟ", 'ペ' to "ﾍﾟ", 'ポ' to "ﾎﾟ",
        'マ' to "ﾏ", 'ミ' to "ﾐ", 'ム' to "ﾑ", 'メ' to "ﾒ", 'モ' to "ﾓ",
        'ヤ' to "ﾔ", 'ユ' to "ﾕ", 'ヨ' to "ﾖ", 'ャ' to "ｬ", 'ュ' to "ｭ", 'ョ' to "ｮ",
        'ラ' to "ﾗ", 'リ' to "ﾘ", 'ル' to "ﾙ", 'レ' to "ﾚ", 'ロ' to "ﾛ",
        'ワ' to "ﾜ", 'ヲ' to "ｦ", 'ン' to "ﾝ", 'ヴ' to "ｳﾞ",
        'ー' to "ｰ", '。' to "｡", '、' to "､", '「' to "｢", '」' to "｣", '・' to "･",
    )
}
