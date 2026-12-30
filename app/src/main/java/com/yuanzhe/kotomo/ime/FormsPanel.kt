package com.yuanzhe.kotomo.ime

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.ime.GrammarPatterns.JlptLevel
import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import com.yuanzhe.kotomo.ime.Inflection.ConjugationVariant
import com.yuanzhe.kotomo.ime.Inflection.Register
import com.yuanzhe.kotomo.ime.JapaneseResolver.ResolvedPanel
import com.yuanzhe.kotomo.settings.StudySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps page order independent of which word started the inspection. */
internal enum class PanelTab(@StringRes val title: Int, val icon: Int) {
    DICTIONARY(R.string.jp_btn_dict, R.drawable.art_book),
    CONJUGATION(R.string.jp_tab_conjugation, R.drawable.art_forms),
    PATTERNS(R.string.jp_tab_patterns, R.drawable.art_list),
}

/** One selectable result with all of the surface and reading pairs the user can preview. */
internal data class WordChoice(
    val form: ConjugationForm,
    val variants: List<ConjugationVariant>,
    val pattern: GrammarPatterns.Pattern? = null,
    val tones: List<String> = emptyList(),
) {
    val id get() = pattern?.id ?: form.key
}

/** Keeps choices and list anchors with the inspected word, independently of the current ComposeView. */
internal class FormsView(val resolved: ResolvedPanel) {
    val conjugation = resolved as? ResolvedPanel.Conjugation
    private val entry = resolved as? ResolvedPanel.Dictionary
    val lemma = conjugation?.baseLemma ?: requireNotNull(entry).lemma
    val reading = conjugation?.headerReading ?: requireNotNull(entry).reading
    val pitches = conjugation?.pitches ?: requireNotNull(entry).pitches
    val hits = conjugation?.dictEntries ?: requireNotNull(entry).dictEntries
    val pos = conjugation?.posBadge ?: requireNotNull(entry).posBadge
    val transitivity = conjugation?.transitivity ?: entry?.transitivity
    val chineseSwitch = conjugation?.chineseSwitch ?: entry?.chineseSwitch
    val bases = conjugation?.let { GrammarPatterns.availableBaseForms(it.target.word) }.orEmpty()
    var tab by mutableStateOf(if (conjugation == null) PanelTab.DICTIONARY else PanelTab.CONJUGATION)
    var register by mutableStateOf(conjugation?.initialRegister ?: Register.PLAIN)
    var form by mutableStateOf(conjugation?.initialForm ?: ConjugationForm.DICTIONARY)
    var formVariant by mutableIntStateOf(0)
    var base by mutableStateOf<ConjugationForm?>(null)
    var level by mutableStateOf(JlptLevel.ALL)
    var patternId by mutableStateOf<String?>(null)
    var patternVariant by mutableIntStateOf(0)
    var fromPatterns by mutableStateOf(false)
    var currentQuery by mutableStateOf(false)
    var kana by mutableStateOf<String?>(null)
    var chinese by mutableStateOf(false)
    var usage by mutableStateOf(false)
    var levels by mutableStateOf(false)
    val formGrid by lazy { LazyGridState() }
    val patternGrid by lazy { LazyGridState() }
    val meanings by lazy { LazyListState() }
    val currentMeanings by lazy { LazyListState() }

    /** Leaves browsing the dictionary independent of the pending form or pattern. */
    fun open(page: PanelTab) {
        tab = page
        if (page != PanelTab.DICTIONARY) fromPatterns = page == PanelTab.PATTERNS
        usage = false
        levels = false
        chinese = false
    }

    /** Selects a surface for the footer. Only its explicit Insert action reaches the editor. */
    fun choose(choice: WordChoice, variant: Int = 0) {
        if (choice.pattern == null) {
            form = choice.form
            formVariant = variant
        } else {
            patternId = choice.id
            patternVariant = variant
        }
        currentQuery = false
        usage = false
    }

    /** Keeps the same grammatical form while moving between politeness registers. */
    fun selectRegister(index: Int) {
        val next = Register.entries.getOrNull(index) ?: return
        if (next == register) return
        register = next
        formVariant = 0
        currentQuery = false
    }

    /** Joins exactly the target predicate, preserving its prefix, suffix and original segment contract. */
    fun joined(variant: ConjugationVariant): ConjugationVariant {
        val target = conjugation?.target ?: return variant
        return ConjugationVariant(target.prefix + variant.text + target.suffix,
            if (target.prefix.isEmpty()) variant.reading + target.suffix else variant.reading)
    }
}

/** Maps a register to the label used by both the keyboard and the local exercise. */
@StringRes
private fun registerTitle(register: Register) = when (register) {
    Register.PLAIN -> R.string.jp_reg_plain
    Register.POLITE -> R.string.jp_reg_polite
    Register.HONORIFIC -> R.string.jp_reg_honorific
    Register.HUMBLE -> R.string.jp_reg_humble
}

/** Maps an engine form to its localized, user-facing name. */
@StringRes
internal fun conjugationFormLabel(form: ConjugationForm) = when (form) {
    ConjugationForm.DICTIONARY -> R.string.jp_cform_dictionary
    ConjugationForm.MASU -> R.string.jp_cform_masu
    ConjugationForm.TE -> R.string.jp_cform_te
    ConjugationForm.TA -> R.string.jp_cform_ta
    ConjugationForm.NAI -> R.string.jp_cform_nai
    ConjugationForm.POTENTIAL -> R.string.jp_cform_potential
    ConjugationForm.PASSIVE -> R.string.jp_cform_passive
    ConjugationForm.CAUSATIVE -> R.string.jp_cform_causative
    ConjugationForm.CAUSATIVE_PASSIVE -> R.string.jp_cform_causative_passive
    ConjugationForm.VOLITIONAL -> R.string.jp_cform_volitional
    ConjugationForm.IMPERATIVE -> R.string.jp_cform_imperative
    ConjugationForm.CONDITIONAL -> R.string.jp_cform_conditional
    ConjugationForm.TARA -> R.string.jp_cform_tara
    ConjugationForm.PAST_NEGATIVE -> R.string.jp_cform_past_negative
    ConjugationForm.ADNOMINAL -> R.string.jp_cform_adnominal
    ConjugationForm.ADVERBIAL -> R.string.jp_cform_adverbial
}

/** Identifies polite rows that share their result with a more specific form. */
private fun politeEquivalent(form: ConjugationForm) = when (form) {
    ConjugationForm.DICTIONARY -> ConjugationForm.MASU
    ConjugationForm.IMPERATIVE -> ConjugationForm.TE
    ConjugationForm.CONDITIONAL -> ConjugationForm.TARA
    else -> null
}

/** Builds available cells for this word and register, including lexical and kana alternatives. */
internal fun formChoices(target: Inflection.Target, register: Register): List<WordChoice> =
    Inflection.availableForms(target.word).mapNotNull { form ->
        val cell = Inflection.conjugate(target.word, form, register) ?: return@mapNotNull null
        // In polite speech the dictionary and imperative rows can repeat the -masu and -te results.
        // Keep distinct grammatical uses such as potential and passive even when their surfaces match.
        val equivalent = politeEquivalent(form)
        if (register == Register.POLITE && equivalent != null && cell.alternatives.isEmpty() &&
            cell.primary == Inflection.conjugate(target.word, equivalent, register)?.primary) return@mapNotNull null
        val variants = (listOf(cell.primary) + cell.alternatives).toMutableList()
        if (form == ConjugationForm.DICTIONARY) {
            if (register == Register.PLAIN) variants.sortByDescending { it.text == target.currentSurface }
            val reading = target.word.baseReading
            if (target.prefix.isEmpty() && target.suffix.isEmpty() && reading.any { it in 'ぁ'..'ヿ' }) {
                val hira = JapaneseDict.toHiragana(reading)
                val kata = buildString { for (c in hira) append(if (c in 'ぁ'..'ゖ') (c.code + 0x60).toChar() else c) }
                for (text in listOf(hira, kata, Inflection.halfWidthKatakana(kata))) {
                    if (text.isNotEmpty()) variants += ConjugationVariant(text, reading)
                }
            }
        }
        WordChoice(form, variants.distinctBy { it.text })
    }

/** Joins patterns before displaying them so every tile already shows what can be inserted. */
internal fun patternChoices(view: FormsView, patterns: List<GrammarPatterns.Pattern>): List<WordChoice> {
    val word = view.conjugation?.target?.word ?: return emptyList()
    return view.bases.filter { view.base == null || it == view.base }.flatMap { base ->
        GrammarPatterns.filter(patterns, word, base, view.level).map { pattern ->
            val joined = pattern.variants.mapNotNull { variant ->
                GrammarPatterns.join(word, pattern, variant)?.let { ConjugationVariant(it.first, it.second) to variant.register }
            }
            WordChoice(base, joined.map { it.first }, pattern, joined.map { it.second })
        }
    }
}

/** Provides the same adaptive inspection surface to the IME and the isolated practice conversation. */
@Composable
internal fun FormsPanel(
    current: FormsView,
    patterns: List<GrammarPatterns.Pattern>,
    savedVocab: List<VocabItem>,
    speakerState: JapaneseSpeaker.State,
    dictLookup: (String, String) -> List<JapaneseDict.LayeredEntry>,
    canExplainWithAi: Boolean = false,
    onExplainWithAi: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onPick: (String, String) -> Unit,
    onSwitchChinese: () -> Unit = {},
    onToggleBookmark: (VocabItem) -> Unit,
    onSpeak: (String) -> Unit,
    onClearSpeakerNotice: () -> Unit,
    onBack: () -> Unit,
    study: StudySettings,
    script: KanjiScript? = null,
    canSave: Boolean = true,
    speakChinese: (String) -> Unit = {},
    practice: Boolean = false,
) {
    val target = current.conjugation?.target
    val forms = remember(current, current.register) { target?.let { formChoices(it, current.register) }.orEmpty() }
    val choices = if (current.fromPatterns) remember(current, patterns, current.base, current.level) {
        patternChoices(current, patterns)
    } else forms
    val choice = if (current.fromPatterns) choices.firstOrNull { it.id == current.patternId } ?: choices.firstOrNull()
        else choices.firstOrNull { it.form == current.form }
            ?: choices.firstOrNull { current.register == Register.POLITE && it.form == politeEquivalent(current.form) }
            ?: choices.firstOrNull()
    val variantIndex = if (current.fromPatterns) current.patternVariant else current.formVariant
    val variant = choice?.variants?.let { it.getOrNull(variantIndex) ?: it.first() }
    val dictionary = current.tab == PanelTab.DICTIONARY
    val alternate = variant?.takeIf { it.text != current.lemma }
    val lookupForm = dictionary && current.currentQuery && alternate != null
    val word = if (lookupForm) requireNotNull(alternate).text else current.lemma
    val hint = if (lookupForm) requireNotNull(alternate).reading else current.reading
    val hits = if (!lookupForm) current.hits else key(current, word, hint) {
        produceState(emptyList<JapaneseDict.LayeredEntry>()) {
            value = withContext(Dispatchers.Default) { dictLookup(word, hint) }
        }.value
    }
    val readings = remember(hits) { hits.flatMap { it.entry.readings }.distinctBy { JapaneseDict.toHiragana(it.kana) } }
    val selected = if (lookupForm) hint else current.kana ?: hint
    val reading = readings.firstOrNull { JapaneseDict.toHiragana(it.kana) == JapaneseDict.toHiragana(selected) }
    val kana = reading?.kana ?: selected
    val pitches = reading?.pitches ?: if (!lookupForm) current.pitches else emptyList()
    val lines = studyResults(Lang.JA, word, kana, study, script, hits, practice)
    val badge = stringResource(current.pos.labelRes)
    val pos = listOfNotNull(badge, current.transitivity?.let { stringResource(it.labelRes) }).joinToString(" · ")
    val ink = kbColor(R.color.kb_ink)
    val muted = kbColor(R.color.kb_ink_secondary)
    val gap = dimensionResource(R.dimen.jp_panel_gap)
    val shared = !practice && script?.isSharedJapaneseKanji(word, com.yuanzhe.kotomo.settings.ChineseScript.SIMPLIFIED) == true
    if (current.chinese && shared) {
        val back = CandidateAction(stringResource(R.string.segment_lang_ja)) { current.chinese = false }
        StudyPanel(Lang.ZH, word, "", CandidateDetailsState(stringResource(R.string.source_chinese), listOf(back)), false,
            study, script, savedVocab, if (canSave) onToggleBookmark else null, speakerState,
            { text, _ -> speakChinese(text) }) { current.chinese = false }
        return
    }
    val preview = variant ?: if (target == null) ConjugationVariant(current.lemma, kana) else null
    BoxWithConstraints(Modifier.fillMaxSize().background(kbColor(R.color.kb_background))) {
        val wide = maxWidth >= dimensionResource(R.dimen.jp_split_width)
        val compact = maxHeight < dimensionResource(R.dimen.jp_compact_height)
        val large = LocalDensity.current.fontScale >= 1.5f
        val icon = dimensionResource(if (compact) R.dimen.jp_small_touch else R.dimen.jp_icon_circle)
        val sidebar = (maxWidth * .28f).coerceIn(dimensionResource(R.dimen.jp_context_min), dimensionResource(R.dimen.jp_context_max))
        val context: @Composable () -> Unit = {
            WordHeader(word, if (study.readings) kana else "", pitches, if (dictionary) pos else badge,
                lines?.firstOrNull()?.gloss, wide, compact,
                icon, speakerState, savedVocab.any { it.matches(word, kana, Lang.JA.code) },
                { onSpeak(kana.ifBlank { word }) }, if (canSave && lines != null) ({
                    onToggleBookmark(savedWord(Lang.JA, word, kana, pos, lines))
                }) else null)
            if (wide && choice != null && variant != null) Usage(current, choice, variant, study, compact || large)
        }
        val body: @Composable ColumnScope.() -> Unit = {
            if (dictionary) {
                if (alternate != null || shared || current.chineseSwitch != null || canExplainWithAi || (study.readings && readings.size > 1)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = gap / 2),
                        horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                        if (canExplainWithAi) StudyChip(stringResource(R.string.jp_dict_ai_explain)) {
                            val sentence = target?.let { it.prefix + it.currentSurface + it.suffix }.orEmpty()
                            onExplainWithAi(word, kana, pos, sentence.takeUnless { it == word }.orEmpty())
                        }
                        if (!lookupForm && study.readings && readings.size > 1) for (r in readings) {
                            StudyChip(r.kana, r.kana == kana) { current.kana = r.kana; current.meanings.requestScrollToItem(0) }
                        }
                        if (shared) StudyChip(stringResource(R.string.segment_lang_zh)) { current.chinese = true }
                        if (!lookupForm) current.chineseSwitch?.let { StudyChip(stringResource(R.string.candidate_to_chinese, it), click = onSwitchChinese) }
                        if (alternate != null) {
                            StudyChip(stringResource(R.string.jp_dict_query_base, current.lemma), !lookupForm) { current.currentQuery = false }
                            StudyChip(stringResource(R.string.jp_dict_query_current, alternate.text), lookupForm) { current.currentQuery = true }
                        }
                    }
                }
                StudyMeanings(Lang.JA, word, kana, lines, study, if (canSave) savedVocab else emptyList(),
                    if (canSave) onToggleBookmark else null, if (lookupForm) current.currentMeanings else current.meanings)
            } else {
                WordFilters(current, wide && !compact && !large)
                ChoiceGrid(current, choices, choice, variant, wide, compact)
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = gap)) {
            WordTabs(current, icon, wide, large, onClearSpeakerNotice, onBack)
            if (current.usage) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(gap),
                    verticalArrangement = Arrangement.spacedBy(gap)) {
                    StudyChip(stringResource(R.string.nav_back)) { current.usage = false }
                    if (choice != null && variant != null) Usage(current, choice, variant, study, false)
                    Text(stringResource(if (current.fromPatterns) R.string.jp_patterns_beta_hint else R.string.jp_conj_beta_hint),
                        color = muted, style = MaterialTheme.typography.bodySmall)
                }
            } else if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Column(Modifier.width(sidebar).fillMaxHeight().verticalScroll(rememberScrollState()).padding(gap),
                        verticalArrangement = Arrangement.spacedBy(gap)) { context() }
                    Box(Modifier.fillMaxHeight().width(1.dp).background(muted.copy(alpha = .18f)))
                    Column(Modifier.weight(1f).fillMaxHeight(), content = body)
                }
            } else {
                if (!compact) context()
                Column(Modifier.weight(1f).fillMaxWidth(), content = body)
            }
            if (preview != null) {
                val joined = current.joined(preview)
                Row(Modifier.fillMaxWidth().heightIn(min = icon).padding(vertical = gap / 2),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    if (wide && !large) Text(stringResource(R.string.word_preview), style = MaterialTheme.typography.labelMedium, color = muted)
                    val accent = kbColor(R.color.kb_accent)
                    val scroll = rememberScrollState()
                    LaunchedEffect(joined, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                    Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                        Text(buildAnnotatedString {
                            append(target?.prefix.orEmpty())
                            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(preview.text) }
                            append(target?.suffix.orEmpty())
                        }, color = ink, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        if (!large && study.readings && preview.reading.isNotBlank() && preview.reading != preview.text) {
                            Text(preview.reading, Modifier.padding(start = gap), style = MaterialTheme.typography.labelSmall, color = muted)
                        }
                    }
                    if (choice != null && !current.usage && !dictionary && (!wide || choice.variants.size > 1)) {
                        Text(stringResource(R.string.word_usage), Modifier.clickable(role = Role.Button) { current.usage = true }
                            .heightIn(min = icon).wrapContentHeight().padding(horizontal = gap), color = accent, style = MaterialTheme.typography.labelLarge)
                    }
                    Row(Modifier.clip(CircleShape).background(accent).clickable(role = Role.Button) { onPick(joined.text, joined.reading) }
                        .heightIn(min = icon).padding(horizontal = gap * 2), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(gap)) {
                        val on = kbColor(R.color.kb_on_accent)
                        Text(stringResource(R.string.preview_insert), color = on, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        if (!large) Icon(painterResource(R.drawable.art_enter), null, Modifier.size(icon / 2), tint = on)
                    }
                }
            }
        }
    }
}

/** Shows the three word tools above the content, with distinct back and keyboard actions. */
@Composable
private fun WordTabs(view: FormsView, size: Dp, wide: Boolean, large: Boolean, clear: () -> Unit, close: () -> Unit) {
    val gap = dimensionResource(R.dimen.jp_panel_gap)
    val ink = kbColor(R.color.kb_ink)
    val muted = kbColor(R.color.kb_ink_secondary)
    val accent = kbColor(R.color.kb_accent)
    val dictionary = view.tab == PanelTab.DICTIONARY
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (dictionary) CircleIconButton(size, Color.Transparent, R.drawable.art_back, ink, stringResource(R.string.jp_dict_back)) {
            clear()
            if (view.conjugation == null) close() else view.open(if (view.fromPatterns) PanelTab.PATTERNS else PanelTab.CONJUGATION)
        }
        if (view.conjugation != null) {
            val scrolling = large && !wide && LocalResources.current.configuration.locales[0].language == "en"
            Row(Modifier.weight(1f).then(if (scrolling) Modifier.horizontalScroll(rememberScrollState()) else Modifier)) {
                for (page in PanelTab.entries) {
                    if (page == PanelTab.PATTERNS && !view.conjugation.hasPatterns) continue
                    val active = page == view.tab
                    val color = if (active) accent else muted
                    val width = when {
                        scrolling -> Modifier.wrapContentWidth()
                        large -> Modifier.weight(1f)
                        wide -> Modifier.width(dimensionResource(R.dimen.jp_grid_cell))
                        else -> Modifier.weight(1f)
                    }
                    Box(width.heightIn(min = size).clickable(role = Role.Tab) { clear(); view.open(page) }
                        .semantics { selected = active }, contentAlignment = Alignment.Center) {
                        Row(Modifier.padding(horizontal = gap / 2), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(gap)) {
                            if (!large && (wide || !dictionary)) Icon(painterResource(page.icon), null, Modifier.size(size / 2), tint = color)
                            Text(stringResource(page.title), color = color, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                        }
                        if (active) Box(Modifier.align(Alignment.BottomCenter).then(if (scrolling) Modifier.width(size) else Modifier.fillMaxWidth(.8f))
                            .height(dimensionResource(R.dimen.jp_panel_rule)).background(accent, CircleShape))
                    }
                }
            }
            if (!dictionary) {
                if (wide && !large) Text(stringResource(R.string.jp_beta_badge), style = MaterialTheme.typography.labelSmall, color = muted)
                CircleIconButton(size, Color.Transparent, R.drawable.art_info, muted, stringResource(R.string.jp_beta_badge)) {
                    view.usage = !view.usage
                }
            }
            val closeLabel = stringResource(R.string.candidate_details_close)
            Row(Modifier.heightIn(min = size).widthIn(min = size).clickable(role = Role.Button, onClick = close)
                .semantics { contentDescription = closeLabel }, horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.art_keyboard), null, Modifier.size(size * .56f), tint = ink)
                if (wide && !large) Text(stringResource(R.string.emoji_back), Modifier.padding(horizontal = gap),
                    style = MaterialTheme.typography.labelMedium, color = ink)
            }
        } else Text(stringResource(R.string.jp_btn_dict), color = ink, fontWeight = FontWeight.Bold)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(muted.copy(alpha = .18f)))
}

/** Keeps pronunciation and saving in fixed positions while the word and gloss can scroll. */
@Composable
private fun WordHeader(word: String, reading: String, pitches: List<Int>, pos: String, gloss: String?, wide: Boolean,
    compact: Boolean, size: Dp, speaker: JapaneseSpeaker.State, marked: Boolean, speak: () -> Unit, save: (() -> Unit)?) {
    val ink = kbColor(R.color.kb_ink)
    val muted = kbColor(R.color.kb_ink_secondary)
    val accent = kbColor(R.color.kb_accent)
    val gap = dimensionResource(R.dimen.jp_panel_gap)
    val large = LocalDensity.current.fontScale >= 1.5f
    val tools: @Composable () -> Unit = {
        CircleIconButton(size, Color.Transparent, R.drawable.art_audio, if (speaker.active) accent else ink, stringResource(R.string.jp_dict_speak), speak)
        if (save != null) CircleIconButton(size, Color.Transparent, if (marked) R.drawable.study_star_filled else R.drawable.art_star,
            if (marked) accent else ink, stringResource(if (marked) R.string.jp_dict_bookmark_remove else R.string.jp_dict_bookmark_add), save)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = size), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(start = gap),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                Text(word, color = ink, style = if (wide && !compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                if (!large) Text(pos, Modifier.background(kbColor(R.color.kb_accent_container), RoundedCornerShape(gap)).padding(horizontal = gap),
                    color = kbColor(R.color.kb_on_accent_container), style = MaterialTheme.typography.labelMedium)
                if (reading.isNotEmpty()) PitchAccentText(reading, pitches, muted)
            }
            if (!wide && !large && gloss != null) Text(gloss, Modifier.weight(.48f), color = muted,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!wide || compact) tools()
    }
    if (wide && !compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(gloss.orEmpty(), Modifier.weight(1f), color = muted, style = MaterialTheme.typography.bodySmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        tools()
    }
    speaker.noticeResId?.let { Text(stringResource(it), color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
}

/** Selects a register, a joining form or a JLPT filter without committing anything. */
@Composable
private fun WordFilters(view: FormsView, hints: Boolean) {
    val gap = dimensionResource(R.dimen.jp_panel_gap)
    val height = dimensionResource(R.dimen.jp_small_touch)
    val patterns = view.fromPatterns
    val options = if (patterns && view.levels) JlptLevel.entries.map { if (it == JlptLevel.ALL) stringResource(R.string.jp_patterns_all_jlpt) else it.label }
        else if (patterns) listOf(stringResource(R.string.jp_patterns_all_jlpt)) + view.bases.map { stringResource(conjugationFormLabel(it)) }
        else Register.entries.map { stringResource(registerTitle(it)) }
    val selectedIndex = when {
        !patterns -> view.register.ordinal
        view.levels -> view.level.ordinal
        else -> view.bases.indexOf(view.base) + 1
    }
    val scroll = rememberScrollState()
    val scrolling = patterns || (LocalDensity.current.fontScale >= 1.5f && LocalResources.current.configuration.locales[0].language == "en")
    Row(Modifier.fillMaxWidth().padding(vertical = gap / 2), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).background(kbColor(R.color.kb_key_function), CircleShape)
            .then(if (scrolling) Modifier.horizontalScroll(scroll) else Modifier)) {
            options.forEachIndexed { index, label ->
                val active = selectedIndex == index
                val width = if (scrolling) Modifier.widthIn(min = dimensionResource(R.dimen.panel_touch)) else Modifier.weight(1f)
                Row(width.heightIn(min = height).clip(CircleShape).clickable(role = Role.Tab) {
                    if (patterns) {
                        if (view.levels) { view.level = JlptLevel.entries[index]; view.levels = false }
                        else view.base = view.bases.getOrNull(index - 1)
                        view.patternId = null
                        view.patternVariant = 0
                        view.patternGrid.requestScrollToItem(0)
                    } else view.selectRegister(index)
                    view.currentQuery = false
                }.semantics { selected = active }.padding(gap / 2)
                    .background(if (active) kbColor(R.color.kb_key) else Color.Transparent, CircleShape)
                    .padding(horizontal = gap), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    Text(label, color = kbColor(if (active) R.color.kb_accent else R.color.kb_ink),
                        style = MaterialTheme.typography.labelMedium, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                    if (!patterns && hints && index >= 2) Text(stringResource(if (index == 2) R.string.jp_reg_honorific_sub else R.string.jp_reg_humble_sub),
                        Modifier.padding(start = gap), style = MaterialTheme.typography.labelSmall, color = kbColor(R.color.kb_ink_secondary))
                }
            }
        }
        if (patterns) StudyChip(stringResource(R.string.word_level, if (view.level == JlptLevel.ALL) stringResource(R.string.jp_patterns_all_jlpt)
            else view.level.label), view.levels) { view.levels = !view.levels }
    }
}

/** Uses row identities and independent scroll states to keep both grids navigable across width changes. */
@Composable
private fun ColumnScope.ChoiceGrid(view: FormsView, choices: List<WordChoice>, choice: WordChoice?,
    variant: ConjugationVariant?, wide: Boolean, compact: Boolean) {
    val ink = kbColor(R.color.kb_ink)
    val muted = kbColor(R.color.kb_ink_secondary)
    val mark = kbColor(R.color.kb_accent)
    val selectedInk = kbColor(R.color.kb_on_accent_container)
    val shape = RoundedCornerShape(dimensionResource(R.dimen.jp_tile_radius))
    val gap = dimensionResource(R.dimen.jp_panel_gap)
    val state = if (view.fromPatterns) view.patternGrid else view.formGrid
    if (choices.isEmpty()) {
        Text(stringResource(if (view.fromPatterns) R.string.jp_patterns_empty else R.string.jp_conj_unavailable),
            Modifier.weight(1f).fillMaxWidth().wrapContentHeight(), textAlign = TextAlign.Center, color = muted)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val long = view.fromPatterns || view.register == Register.HONORIFIC
        val cell = dimensionResource(if (long) R.dimen.jp_grid_pattern else R.dimen.jp_grid_cell)
        val columns = (maxWidth / (cell * LocalDensity.current.fontScale.coerceIn(1f, 1.45f))).toInt()
            .coerceIn(1, if (long) 3 else if (wide) 4 else 3)
        LaunchedEffect(state, columns, view.register, choice?.id) {
            val index = choices.indexOf(choice)
            val layout = state.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
            if (index >= 0 && (item == null || item.offset.y < 0 || item.offset.y + item.size.height > layout.viewportEndOffset)) {
                state.scrollToItem(index)
            }
        }
        val distance = dimensionResource(R.dimen.jp_tile_min)
        val swipe = if (view.fromPatterns) Modifier else Modifier.pointerInput(view, distance) {
            var drag = 0f
            detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                if (kotlin.math.abs(drag) >= distance.toPx()) view.selectRegister(view.register.ordinal + if (drag < 0) 1 else -1)
            }) { _, delta -> drag += delta }
        }
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().then(swipe), state,
            verticalArrangement = Arrangement.spacedBy(gap * .7f), horizontalArrangement = Arrangement.spacedBy(gap)) {
            items(choices, key = { it.id }) { row ->
                val active = row == choice
                val surface = if (active && variant != null) variant.text else row.variants.first().text
                val pattern = row.pattern
                val label = if (pattern == null) stringResource(conjugationFormLabel(row.form)) else {
                    val meaning = if (LocalResources.current.configuration.locales[0].language == "zh") pattern.meaningZh else pattern.pattern
                    "${pattern.jlptLevel.label} · $meaning"
                }
                val minimum = if (compact) R.dimen.jp_small_touch else if (wide) R.dimen.jp_tile_min else R.dimen.jp_icon_circle
                Column(Modifier.fillMaxWidth().heightIn(min = dimensionResource(minimum))
                    .clip(shape).background(kbColor(if (active) R.color.kb_accent_container else R.color.kb_key))
                    .then(if (active) Modifier.border(dimensionResource(R.dimen.jp_panel_rule), mark, shape) else Modifier)
                    .clickable(role = Role.Button) { view.choose(row) }.semantics { selected = active }
                    .padding(horizontal = gap / 2, vertical = if (wide) gap / 3 else 0.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(surface, color = if (active) selectedInk else ink, style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (active) Icon(painterResource(R.drawable.art_check), null, Modifier.size(gap * 2), tint = selectedInk)
                        Text(label, color = if (active) selectedInk else muted, style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** Shows a form explanation and lets the user preview other spellings and tones explicitly. */
@Composable
private fun Usage(view: FormsView, choice: WordChoice, variant: ConjugationVariant, study: StudySettings, compact: Boolean) {
    val gap = dimensionResource(R.dimen.jp_panel_gap)
    val pattern = choice.pattern
    val title = if (pattern == null) stringResource(registerTitle(view.register)) else pattern.jlptLevel.label
    val help = if (pattern == null) stringArrayResource(R.array.word_form_usage)[choice.form.ordinal]
        else if (LocalResources.current.configuration.locales[0].language == "zh") pattern.meaningZh else pattern.pattern
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap / 2)) {
        Text("$title · ${stringResource(conjugationFormLabel(choice.form))}", color = kbColor(R.color.kb_accent),
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        if (!compact) Text(listOfNotNull(variant.text, variant.reading.takeIf { study.readings && it != variant.text }).joinToString("  "),
            color = kbColor(R.color.kb_ink), style = MaterialTheme.typography.titleMedium)
        Text(help, color = kbColor(R.color.kb_ink_secondary), style = MaterialTheme.typography.bodySmall)
        if (choice.variants.size > 1) {
            Text(stringResource(R.string.word_other_forms), color = kbColor(R.color.kb_ink_secondary), style = MaterialTheme.typography.labelSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                choice.variants.forEachIndexed { index, option ->
                    val tone = choice.tones.getOrNull(index)
                    StudyChip(if (tone == null) option.text else "${option.text} · $tone", option == variant) { view.choose(choice, index) }
                }
            }
        }
    }
}

/** Draws a labeled icon action in the keyboard palette. */
@Composable
internal fun CircleIconButton(size: Dp, bgColor: Color, iconRes: Int, iconTint: Color, contentDesc: String, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(bgColor).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = contentDesc }, contentAlignment = Alignment.Center) {
        Image(painterResource(iconRes), null, Modifier.size(size * .56f), colorFilter = ColorFilter.tint(iconTint))
    }
}
