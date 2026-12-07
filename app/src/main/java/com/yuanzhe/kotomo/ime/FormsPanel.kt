package com.yuanzhe.kotomo.ime

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.GrammarPatterns.JlptLevel
import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import com.yuanzhe.kotomo.ime.Inflection.Form
import com.yuanzhe.kotomo.ime.Inflection.Kind
import com.yuanzhe.kotomo.ime.Inflection.LexicalCategory
import com.yuanzhe.kotomo.ime.Inflection.Register
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Top-level tab shown inside Kotomo's fused Japanese inspection and inflection panel. */
enum class PanelTab { CONJUGATION, PATTERNS, DICTIONARY }

/**
 * UI state driving [FormsPanel].
 *
 * Inputs: [resolved] holds either a conjugable target + optional dictionary metadata (`Category A`)
 * or a single dictionary-only Japanese word (`Category B`); [initialTab] selects the initial view.
 */
data class FormsView(
    val resolved: JapaneseResolver.ResolvedPanel,
    val initialTab: PanelTab = when (resolved) {
        is JapaneseResolver.ResolvedPanel.Conjugation -> PanelTab.CONJUGATION
        is JapaneseResolver.ResolvedPanel.Dictionary -> PanelTab.DICTIONARY
    },
)

/** Maps a politeness [register] tab to its legacy string resource (kept for compatibility). */
@StringRes
fun registerLabel(register: Register): Int = when (register) {
    Register.PLAIN -> R.string.register_plain
    Register.POLITE -> R.string.register_polite
    Register.HONORIFIC -> R.string.register_honorific
    Register.HUMBLE -> R.string.register_humble
}

/** Maps a 2D conjugation politeness [register] to its localized primary label string resource. */
@StringRes
fun registerTitleRes(register: Register): Int = when (register) {
    Register.PLAIN -> R.string.jp_reg_plain
    Register.POLITE -> R.string.jp_reg_polite
    Register.HONORIFIC -> R.string.jp_reg_honorific
    Register.HUMBLE -> R.string.jp_reg_humble
}

/** Maps a 2D conjugation politeness [register] to its optional explanatory subtitle resource, or null. */
@StringRes
fun registerSubtitleRes(register: Register): Int? = when (register) {
    Register.PLAIN, Register.POLITE -> null
    Register.HONORIFIC -> R.string.jp_reg_honorific_sub
    Register.HUMBLE -> R.string.jp_reg_humble_sub
}

/** Maps a 2D [ConjugationForm] to its localized label resource. */
@StringRes
fun conjugationFormLabel(form: ConjugationForm): Int = when (form) {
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

/** Maps a resolved word [kind] to its localized grammatical class summary. */
@StringRes
fun kindLabel(kind: Kind): Int = when (kind) {
    is Kind.Godan -> R.string.kind_godan
    is Kind.Ichidan -> R.string.kind_ichidan
    Kind.Kuru -> R.string.kind_kuru
    is Kind.Suru -> R.string.kind_suru
    is Kind.Adjective -> R.string.kind_adj_i
    Kind.NaAdjective -> R.string.kind_adj_na
    is Kind.Lexical -> when (kind.category) {
        LexicalCategory.NOUN -> R.string.kind_lex_noun
        LexicalCategory.PRONOUN -> R.string.kind_lex_pronoun
        LexicalCategory.ADVERB -> R.string.kind_lex_adverb
        LexicalCategory.EXPRESSION -> R.string.kind_lex_expression
    }
}

/** Maps a legacy flat [form] entry to its localized label resource. */
@StringRes
fun formLabel(form: Form): Int = when (form) {
    Form.PLAIN -> R.string.form_plain
    Form.POLITE -> R.string.form_polite
    Form.MASU -> R.string.form_masu
    Form.MASEN -> R.string.form_masen
    Form.MASHITA -> R.string.form_mashita
    Form.MASENDESHITA -> R.string.form_masendeshita
    Form.MASHOU -> R.string.form_mashou
    Form.POTENTIAL_POLITE -> R.string.form_potential_polite
    Form.TE_KUDASAI -> R.string.form_te_kudasai
    Form.POLITE_NEGATIVE -> R.string.form_polite_negative
    Form.TE -> R.string.form_te
    Form.TA -> R.string.form_ta
    Form.NAI -> R.string.form_nai
    Form.PAST_NEGATIVE -> R.string.form_past_negative
    Form.BA -> R.string.form_ba
    Form.POTENTIAL -> R.string.form_potential
    Form.PASSIVE -> R.string.form_passive
    Form.CAUSATIVE -> R.string.form_causative
    Form.VOLITIONAL -> R.string.form_volitional
    Form.IMPERATIVE -> R.string.form_imperative
    Form.ADNOMINAL -> R.string.form_adnominal
    Form.ADVERBIAL -> R.string.form_adverbial
    Form.HONORIFIC_PLAIN -> R.string.form_honorific_plain
    Form.HONORIFIC -> R.string.form_honorific
    Form.HONORIFIC_ALT -> R.string.form_honorific_alt
    Form.HONORIFIC_PAST -> R.string.form_honorific_past
    Form.HONORIFIC_PASSIVE -> R.string.form_honorific_passive
    Form.HONORIFIC_REQUEST -> R.string.form_honorific_request
    Form.HUMBLE_PLAIN -> R.string.form_humble_plain
    Form.HUMBLE -> R.string.form_humble
    Form.HUMBLE_ALT -> R.string.form_humble_alt
    Form.HUMBLE_PAST -> R.string.form_humble_past
}

private fun toHiragana(kana: String): String = JapaneseDict.toHiragana(kana)

private fun toKatakana(kana: String): String = buildString(kana.length) {
    for (ch in kana) {
        append(if (ch in '\u3041'..'\u3096') (ch.code + 0x60).toChar() else ch)
    }
}

private fun conjugationDisplayCell(
    target: Inflection.Target,
    form: ConjugationForm,
    register: Register,
): Inflection.ConjugationCell? {
    val word = target.word
    val raw = Inflection.conjugate(word, form, register) ?: return null
    if (form == ConjugationForm.DICTIONARY &&
        register == Register.PLAIN &&
        target.currentSurface == word.text &&
        word.text != word.baseLemma
    ) {
        val swapped = raw.alternatives.firstOrNull { it.text == word.text } ?: return raw
        val remaining = listOf(raw.primary) + raw.alternatives.filterNot { it == swapped }
        return Inflection.ConjugationCell(swapped, remaining)
    }
    return raw
}

/**
 * Fused three-view Japanese panel covering the candidate bar and key area without window height
 * jump:
 * 1. [PanelTab.CONJUGATION]: 2D conjugation matrix (`ConjugationForm` rail × swipeable 4-register
 *    cards + alternative forms + script variants).
 * 2. [PanelTab.PATTERNS]: Two-level grammar pattern filter (base-form strip × JLPT rail × patterns
 *    -> register/tone variants with live prefix/suffix joined preview).
 * 3. [PanelTab.DICTIONARY]: Built-in dictionary detail card with multi-reading capsules, aligned
 *    pitch-accent contour header, bookmark toggle, TTS pronunciation, and bilingual definitions.
 */
@Composable
fun FormsPanel(
    view: State<FormsView?>,
    patterns: State<List<GrammarPatterns.Pattern>>,
    savedVocab: State<List<VocabItem>>,
    speakerState: State<JapaneseSpeaker.State>,
    dictLookup: (surface: String, reading: String) -> List<JapaneseDict.LayeredEntry> = { _, _ -> emptyList() },
    canExplainWithAi: State<Boolean> = androidx.compose.runtime.mutableStateOf(false),
    onExplainWithAi: (word: String, reading: String, pos: String, context: String) -> Unit = { _, _, _, _ -> },
    onPick: (text: String, reading: String) -> Unit,
    onSwitchChinese: () -> Unit,
    onToggleBookmark: (VocabItem) -> Unit,
    onSpeak: (kana: String) -> Unit,
    onClearSpeakerNotice: () -> Unit,
    onBack: () -> Unit,
) {
    val current = view.value ?: return
    val resolved = current.resolved

    var activeTab by remember(current) { mutableStateOf(current.initialTab) }
    var dictReturnTab by remember(current) { mutableStateOf<PanelTab?>(null) }
    var selectedPattern by remember(current) { mutableStateOf<GrammarPatterns.Pattern?>(null) }

    val conjugable = resolved as? JapaneseResolver.ResolvedPanel.Conjugation
    val forms = remember(conjugable) {
        conjugable?.let { Inflection.availableForms(it.target.word) }.orEmpty()
    }
    var selectedForm by remember(current) {
        mutableStateOf(conjugable?.initialForm ?: ConjugationForm.DICTIONARY)
    }
    var selectedRegister by remember(current) {
        mutableStateOf(conjugable?.initialRegister ?: Register.PLAIN)
    }
    val patternBaseForms = remember(conjugable) {
        conjugable?.let { GrammarPatterns.availableBaseForms(it.target.word) }.orEmpty()
    }
    var selectedPatternBase by remember(current) {
        mutableStateOf(
            if (conjugable != null && conjugable.initialForm in patternBaseForms) {
                conjugable.initialForm
            } else {
                patternBaseForms.firstOrNull() ?: ConjugationForm.DICTIONARY
            },
        )
    }
    var selectedJlpt by remember(current) { mutableStateOf(JlptLevel.ALL) }

    val activeDisplayCell = remember(conjugable, selectedForm, selectedRegister) {
        conjugable?.let { conjugationDisplayCell(it.target, selectedForm, selectedRegister) }
    }

    val bgColor = kbColor(R.color.kb_background)
    val keyColor = kbColor(R.color.kb_key)
    val fnColor = kbColor(R.color.kb_key_function)
    val inkColor = kbColor(R.color.kb_ink)
    val secondaryColor = kbColor(R.color.kb_ink_secondary)
    val accentBg = kbColor(R.color.kb_accent_container)
    val accentFg = kbColor(R.color.kb_on_accent_container)
    val accentSolid = kbColor(R.color.kb_accent)

    val showFloatingToggle = conjugable != null &&
        conjugable.hasPatterns &&
        activeTab != PanelTab.DICTIONARY &&
        selectedPattern == null

    Box(
        Modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        when (activeTab) {
            PanelTab.CONJUGATION, PanelTab.PATTERNS -> {
                if (conjugable != null) {
                    Column(Modifier.fillMaxSize()) {
                        if (!(activeTab == PanelTab.PATTERNS && selectedPattern != null)) {
                            SharedWordHeader(
                                conjugable = conjugable,
                                inkColor = inkColor,
                                secondaryColor = secondaryColor,
                                fnColor = fnColor,
                                accentBg = accentBg,
                                accentFg = accentFg,
                                onOpenDict = {
                                    dictReturnTab = activeTab
                                    activeTab = PanelTab.DICTIONARY
                                },
                                onSwitchChinese = onSwitchChinese,
                                onClose = onBack,
                            )
                            HorizontalHairline(secondaryColor)
                        }

                        if (activeTab == PanelTab.CONJUGATION) {
                            ConjugationBody(
                                conjugable = conjugable,
                                availableForms = forms,
                                selectedForm = selectedForm,
                                onSelectForm = { selectedForm = it },
                                selectedRegister = selectedRegister,
                                onSelectRegister = { selectedRegister = it },
                                hasFloatingToggle = showFloatingToggle,
                                bgColor = bgColor,
                                keyColor = keyColor,
                                fnColor = fnColor,
                                inkColor = inkColor,
                                secondaryColor = secondaryColor,
                                accentBg = accentBg,
                                accentFg = accentFg,
                                accentSolid = accentSolid,
                                onPick = onPick,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        } else {
                            GrammarPatternsBody(
                                conjugable = conjugable,
                                patterns = patterns.value,
                                baseForms = patternBaseForms,
                                selectedBaseForm = selectedPatternBase,
                                onSelectBaseForm = { selectedPatternBase = it },
                                selectedJlpt = selectedJlpt,
                                onSelectJlpt = { selectedJlpt = it },
                                selectedPattern = selectedPattern,
                                onSelectPattern = { selectedPattern = it },
                                keyColor = keyColor,
                                fnColor = fnColor,
                                inkColor = inkColor,
                                secondaryColor = secondaryColor,
                                accentBg = accentBg,
                                accentFg = accentFg,
                                onPick = onPick,
                                onClose = onBack,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            PanelTab.DICTIONARY -> {
                DictionaryDetailView(
                    resolved = resolved,
                    activeConjugationText = activeDisplayCell?.primary?.text,
                    activeConjugationReading = activeDisplayCell?.primary?.reading,
                    dictLookup = dictLookup,
                    canExplainWithAi = canExplainWithAi.value,
                    savedVocab = savedVocab.value,
                    speakerState = speakerState.value,
                    keyColor = keyColor,
                    fnColor = fnColor,
                    inkColor = inkColor,
                    secondaryColor = secondaryColor,
                    accentBg = accentBg,
                    accentFg = accentFg,
                    accentSolid = accentSolid,
                    onExplainWithAi = onExplainWithAi,
                    onSwitchChinese = onSwitchChinese,
                    onToggleBookmark = onToggleBookmark,
                    onSpeak = onSpeak,
                    onClearNotice = onClearSpeakerNotice,
                    onClose = {
                        onClearSpeakerNotice()
                        val backTab = dictReturnTab
                        if (backTab != null) {
                            dictReturnTab = null
                            activeTab = backTab
                        } else {
                            onBack()
                        }
                    },
                )
            }
        }

        if (showFloatingToggle) {
            FloatingModeToggle(
                activeTab = activeTab,
                fnColor = fnColor,
                inkColor = inkColor,
                secondaryColor = secondaryColor,
                accentBg = accentBg,
                accentFg = accentFg,
                onSelect = { tab ->
                    selectedPattern = null
                    activeTab = tab
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun SharedWordHeader(
    conjugable: JapaneseResolver.ResolvedPanel.Conjugation,
    inkColor: Color,
    secondaryColor: Color,
    fnColor: Color,
    accentBg: Color,
    accentFg: Color,
    onOpenDict: () -> Unit,
    onSwitchChinese: () -> Unit,
    onClose: () -> Unit,
) {
    val word = conjugable.target.word
    val closeSize = dimensionResource(R.dimen.jp_icon_circle)
    val closeDesc = stringResource(R.string.candidate_details_close)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = conjugable.baseLemma,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = inkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                BadgePill(
                    text = stringResource(conjugable.posBadge.labelRes),
                    bgColor = accentBg,
                    fgColor = accentFg,
                )
                conjugable.chineseSwitch?.let { zh ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(fnColor)
                            .clickable(onClick = onSwitchChinese)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.candidate_to_chinese, zh),
                            fontSize = 11.sp,
                            color = inkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(fnColor)
                    .clickable(onClick = onOpenDict)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(R.string.jp_btn_dict),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = inkColor,
                    maxLines = 1,
                )
            }
            CircleIconButton(
                size = closeSize,
                bgColor = fnColor,
                iconRes = R.drawable.ic_clip_close,
                iconTint = inkColor,
                contentDesc = closeDesc,
                onClick = onClose,
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (conjugable.headerReading.isNotEmpty()) {
                PitchAccentText(
                    kana = conjugable.headerReading,
                    pitches = conjugable.pitches,
                    color = secondaryColor,
                    textStyle = TextStyle(fontSize = 12.sp),
                    contourHeight = 6.dp,
                )
            }
            if (conjugable.summaryZh.isNotEmpty()) {
                Text(
                    text = conjugable.summaryZh,
                    fontSize = 12.sp,
                    color = secondaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = if (conjugable.headerReading.isNotEmpty()) 5.dp else 0.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConjugationBody(
    conjugable: JapaneseResolver.ResolvedPanel.Conjugation,
    availableForms: List<ConjugationForm>,
    selectedForm: ConjugationForm,
    onSelectForm: (ConjugationForm) -> Unit,
    selectedRegister: Register,
    onSelectRegister: (Register) -> Unit,
    hasFloatingToggle: Boolean,
    bgColor: Color,
    keyColor: Color,
    fnColor: Color,
    inkColor: Color,
    secondaryColor: Color,
    accentBg: Color,
    accentFg: Color,
    accentSolid: Color,
    onPick: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = conjugable.target
    val word = target.word
    val density = LocalDensity.current
    val railWidth = dimensionResource(R.dimen.jp_rail_width)
    val resultSp = with(density) { dimensionResource(R.dimen.jp_card_result_text).toSp() }
    val cardTextSp = with(density) { dimensionResource(R.dimen.forms_text).toSp() }

    val cell = remember(target, selectedForm, selectedRegister) {
        conjugationDisplayCell(target, selectedForm, selectedRegister)
    }

    val rightScroll = rememberScrollState()
    LaunchedEffect(word, selectedForm, selectedRegister) {
        rightScroll.scrollTo(0)
    }

    val scriptVariants = remember(conjugable, selectedForm, selectedRegister) {
        if (target.prefix.isNotEmpty() || target.suffix.isNotEmpty() || selectedForm != ConjugationForm.DICTIONARY) {
            emptyList()
        } else {
            val reading = if (selectedRegister == Register.PLAIN && target.currentSurface != word.text) {
                conjugable.baseReading
            } else {
                word.reading
            }
            if (reading.none { it in '\u3041'..'\u3096' || it in '\u30A1'..'\u30F6' }) {
                emptyList()
            } else {
                listOf(
                    toHiragana(reading),
                    toKatakana(reading),
                    Inflection.halfWidthKatakana(reading),
                ).filter { it.isNotEmpty() && it != cell?.primary?.text }.distinct()
            }
        }
    }

    Row(modifier) {
        // Left scrollable conjugation form rail.
        LazyColumn(
            modifier = Modifier
                .width(railWidth)
                .fillMaxHeight()
                .background(fnColor.copy(alpha = 0.45f)),
            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(availableForms, key = { it.name }) { form ->
                val isSelected = form == selectedForm
                val label = stringResource(conjugationFormLabel(form))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) accentBg else Color.Transparent)
                        .clickable { onSelectForm(form) }
                        .semantics { selected = isSelected }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) accentFg else inkColor,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                    )
                }
            }
        }

        VerticalHairline(secondaryColor)

        // Right 4-register tabs + swipeable conjugation card region.
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.jp_conj_beta_hint),
                fontSize = 10.sp,
                color = secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(fnColor)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Register.entries.forEach { reg ->
                    val isSelected = reg == selectedRegister
                    val title = stringResource(registerTitleRes(reg))
                    val sub = registerSubtitleRes(reg)?.let { stringResource(it) }
                    Column(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (isSelected) accentBg else Color.Transparent)
                            .clickable(role = Role.Tab) { onSelectRegister(reg) }
                            .semantics { selected = isSelected }
                            .padding(horizontal = 3.dp, vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = title,
                            color = if (isSelected) accentFg else inkColor,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                        )
                        if (sub != null) {
                            Text(
                                text = sub,
                                color = if (isSelected) accentFg.copy(alpha = 0.85f) else secondaryColor,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(word, selectedForm, selectedRegister) {
                        var dragSum = 0f
                        val thresholdPx = with(density) { 42.dp.toPx() }
                        val all = Register.entries
                        detectHorizontalDragGestures(
                            onDragStart = { dragSum = 0f },
                            onDragCancel = { dragSum = 0f },
                            onHorizontalDrag = { _, dragAmount -> dragSum += dragAmount },
                            onDragEnd = {
                                val idx = all.indexOf(selectedRegister)
                                if (idx >= 0) {
                                    val next = when {
                                        dragSum <= -thresholdPx && idx < all.lastIndex -> idx + 1
                                        dragSum >= thresholdPx && idx > 0 -> idx - 1
                                        else -> idx
                                    }
                                    if (next != idx) onSelectRegister(all[next])
                                }
                                dragSum = 0f
                            },
                        )
                    },
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rightScroll)
                        .padding(bottom = if (hasFloatingToggle) 44.dp else 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (cell == null) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 96.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(bgColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.jp_conj_unavailable),
                                fontSize = 13.sp,
                                color = secondaryColor,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        val primary = cell.primary
                        if (target.prefix.isNotEmpty() || target.suffix.isNotEmpty()) {
                            val sentencePreview = buildAnnotatedString {
                                append(target.prefix)
                                withStyle(SpanStyle(color = accentSolid, fontWeight = FontWeight.SemiBold)) {
                                    append(primary.text)
                                }
                                append(target.suffix)
                            }
                            Text(
                                text = sentencePreview,
                                fontSize = 12.sp,
                                color = secondaryColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val fullPrimaryText = target.prefix + primary.text + target.suffix
                        val fullPrimaryReading = if (target.prefix.isEmpty()) primary.reading + target.suffix else primary.reading
                        Surface(
                            color = keyColor,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, secondaryColor.copy(alpha = 0.16f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 62.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onPick(fullPrimaryText, fullPrimaryReading) },
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = primary.text,
                                    color = inkColor,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    autoSize = TextAutoSize.StepBased(minFontSize = 15.sp, maxFontSize = resultSp),
                                )
                                if (primary.reading.isNotEmpty() && primary.reading != primary.text) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = primary.reading,
                                        fontSize = 13.sp,
                                        color = secondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (cell.alternatives.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = if (hasFloatingToggle) 168.dp else 0.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                cell.alternatives.forEach { alt ->
                                    val fullAltText = target.prefix + alt.text + target.suffix
                                    val fullAltReading = if (target.prefix.isEmpty()) alt.reading + target.suffix else alt.reading
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(keyColor)
                                            .border(1.dp, secondaryColor.copy(alpha = 0.15f), RoundedCornerShape(9.dp))
                                            .clickable { onPick(fullAltText, fullAltReading) }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = alt.text,
                                            fontSize = cardTextSp * 0.82f,
                                            color = inkColor,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }

                        if (scriptVariants.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = if (hasFloatingToggle) 168.dp else 0.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.Start),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                scriptVariants.forEach { variant ->
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(fnColor)
                                            .clickable { onPick(variant, word.reading) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            text = variant,
                                            fontSize = 12.sp,
                                            color = secondaryColor,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GrammarPatternsBody(
    conjugable: JapaneseResolver.ResolvedPanel.Conjugation,
    patterns: List<GrammarPatterns.Pattern>,
    baseForms: List<ConjugationForm>,
    selectedBaseForm: ConjugationForm,
    onSelectBaseForm: (ConjugationForm) -> Unit,
    selectedJlpt: JlptLevel,
    onSelectJlpt: (JlptLevel) -> Unit,
    selectedPattern: GrammarPatterns.Pattern?,
    onSelectPattern: (GrammarPatterns.Pattern?) -> Unit,
    keyColor: Color,
    fnColor: Color,
    inkColor: Color,
    secondaryColor: Color,
    accentBg: Color,
    accentFg: Color,
    onPick: (String, String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = conjugable.target
    val word = target.word
    val jlptWidth = dimensionResource(R.dimen.jp_jlpt_rail_width)

    if (selectedPattern != null) {
        val joinedVariants = remember(word, selectedPattern) {
            selectedPattern.variants.mapNotNull { variant ->
                GrammarPatterns.join(word, selectedPattern, variant)?.let { variant to it }
            }
        }
        val firstPreview = joinedVariants.firstOrNull()?.second?.first ?: target.currentSurface
        val closeSize = dimensionResource(R.dimen.jp_icon_circle)

        Column(modifier) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircleIconButton(
                    size = closeSize,
                    bgColor = fnColor,
                    iconRes = R.drawable.ic_dict_back,
                    iconTint = inkColor,
                    contentDesc = stringResource(R.string.jp_patterns_back),
                    onClick = { onSelectPattern(null) },
                )
                Text(
                    text = target.prefix + firstPreview + target.suffix,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = inkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = if (conjugable.headerReading.isNotEmpty()) 5.dp else 0.dp),
                )
                BadgePill(
                    text = selectedPattern.pattern,
                    bgColor = accentBg,
                    fgColor = accentFg,
                )
                CircleIconButton(
                    size = closeSize,
                    bgColor = fnColor,
                    iconRes = R.drawable.ic_clip_close,
                    iconTint = inkColor,
                    contentDesc = stringResource(R.string.candidate_details_close),
                    onClick = onClose,
                )
            }
            HorizontalHairline(secondaryColor)

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(joinedVariants) { _, (variant, joined) ->
                    val fullText = target.prefix + joined.first + target.suffix
                    val fullReading = if (target.prefix.isEmpty()) joined.second + target.suffix else joined.second
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(keyColor)
                            .border(1.dp, secondaryColor.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                            .clickable { onPick(fullText, fullReading) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BadgePill(
                            text = variant.register,
                            bgColor = accentBg,
                            fgColor = accentFg,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = fullText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = inkColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = "...${variant.suffix}",
                            fontSize = 13.sp,
                            color = secondaryColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        return
    }

    val filtered = remember(patterns, word, selectedBaseForm, selectedJlpt) {
        GrammarPatterns.filter(patterns, word, selectedBaseForm, selectedJlpt)
    }

    Column(modifier) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(fnColor.copy(alpha = 0.3f)),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(baseForms, key = { it.name }) { form ->
                val isSelected = form == selectedBaseForm
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isSelected) accentBg else keyColor)
                        .clickable { onSelectBaseForm(form) }
                        .semantics { selected = isSelected }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = stringResource(conjugationFormLabel(form)),
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) accentFg else inkColor,
                        maxLines = 1,
                    )
                }
            }
        }
        HorizontalHairline(secondaryColor)
        Text(
            text = stringResource(R.string.jp_patterns_beta_hint),
            fontSize = 10.sp,
            color = secondaryColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .background(fnColor.copy(alpha = 0.2f))
                .padding(horizontal = 10.dp, vertical = 2.dp),
        )
        HorizontalHairline(secondaryColor)

        Row(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                modifier = Modifier
                    .width(jlptWidth)
                    .fillMaxHeight()
                    .background(fnColor.copy(alpha = 0.45f)),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(JlptLevel.entries, key = { it.name }) { level ->
                    val isSelected = level == selectedJlpt
                    val label = if (level == JlptLevel.ALL) {
                        stringResource(R.string.jp_patterns_all_jlpt)
                    } else {
                        level.label
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) accentBg else Color.Transparent)
                            .clickable { onSelectJlpt(level) }
                            .semantics { selected = isSelected }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) accentFg else inkColor,
                            maxLines = 1,
                        )
                    }
                }
            }

            VerticalHairline(secondaryColor)

            if (filtered.isEmpty()) {
                Box(
                    Modifier.weight(1f).fillMaxHeight().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.jp_patterns_empty),
                        fontSize = 13.sp,
                        color = secondaryColor,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 50.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filtered, key = { it.id }) { pattern ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(keyColor)
                                .border(1.dp, secondaryColor.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                                .clickable { onSelectPattern(pattern) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = pattern.pattern,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = inkColor,
                                        maxLines = 1,
                                    )
                                    BadgePill(
                                        text = pattern.jlptLevel.label,
                                        bgColor = accentBg,
                                        fgColor = accentFg,
                                    )
                                    pattern.tags.firstOrNull()?.let { tag ->
                                        BadgePill(
                                            text = tag,
                                            bgColor = fnColor,
                                            fgColor = secondaryColor,
                                        )
                                    }
                                }
                                Text(
                                    text = pattern.meaningZh,
                                    fontSize = 12.sp,
                                    color = secondaryColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Image(
                                painter = painterResource(R.drawable.ic_dict_chevron),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(secondaryColor),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DictionaryDetailView(
    resolved: JapaneseResolver.ResolvedPanel,
    activeConjugationText: String? = null,
    activeConjugationReading: String? = null,
    dictLookup: (surface: String, reading: String) -> List<JapaneseDict.LayeredEntry> = { _, _ -> emptyList() },
    canExplainWithAi: Boolean = false,
    savedVocab: List<VocabItem>,
    speakerState: JapaneseSpeaker.State,
    keyColor: Color,
    fnColor: Color,
    inkColor: Color,
    secondaryColor: Color,
    accentBg: Color,
    accentFg: Color,
    accentSolid: Color,
    onExplainWithAi: (word: String, reading: String, pos: String, context: String) -> Unit = { _, _, _, _ -> },
    onSwitchChinese: () -> Unit,
    onToggleBookmark: (VocabItem) -> Unit,
    onSpeak: (String) -> Unit,
    onClearNotice: () -> Unit,
    onClose: () -> Unit,
) {
    val baseLemma: String
    val baseReading: String
    val basePitches: List<Int>
    val posBadge: PosBadge
    val transitivity: Transitivity?
    val baseEntry: JapaneseDict.Entry?
    val baseSummaryZh: String
    val chineseSwitch: String?

    when (resolved) {
        is JapaneseResolver.ResolvedPanel.Conjugation -> {
            baseLemma = resolved.baseLemma
            baseReading = resolved.headerReading
            basePitches = resolved.pitches
            posBadge = resolved.posBadge
            transitivity = resolved.transitivity
            baseEntry = resolved.dictEntry
            baseSummaryZh = resolved.summaryZh
            chineseSwitch = resolved.chineseSwitch
        }
        is JapaneseResolver.ResolvedPanel.Dictionary -> {
            baseLemma = resolved.lemma
            baseReading = resolved.reading
            basePitches = resolved.pitches
            posBadge = resolved.posBadge
            transitivity = resolved.transitivity
            baseEntry = resolved.dictEntry
            baseSummaryZh = resolved.summaryZh
            chineseSwitch = resolved.chineseSwitch
        }
    }

    val builtinTitle = stringResource(R.string.jp_dict_source_builtin)
    val baseHits: List<JapaneseDict.LayeredEntry> = remember(resolved, builtinTitle) {
        val layered = when (resolved) {
            is JapaneseResolver.ResolvedPanel.Conjugation -> resolved.dictEntries
            is JapaneseResolver.ResolvedPanel.Dictionary -> resolved.dictEntries
        }
        when {
            layered.isNotEmpty() -> layered
            baseEntry != null -> listOf(
                JapaneseDict.LayeredEntry(
                    sourceId = JapaneseDict.JapaneseDictStack.BUILTIN_ID,
                    sourceTitle = builtinTitle,
                    builtIn = true,
                    entry = baseEntry,
                ),
            )
            else -> emptyList()
        }
    }

    val alternateQuery = remember(resolved, baseLemma, activeConjugationText, activeConjugationReading) {
        if (resolved is JapaneseResolver.ResolvedPanel.Conjugation &&
            !activeConjugationText.isNullOrEmpty() &&
            activeConjugationText != baseLemma
        ) {
            activeConjugationText to activeConjugationReading.orEmpty()
        } else {
            null
        }
    }
    var queryVariant by remember(resolved, alternateQuery) { mutableIntStateOf(0) }
    val lemma = if (queryVariant == 1 && alternateQuery != null) alternateQuery.first else baseLemma
    val defaultReading = if (queryVariant == 1 && alternateQuery != null) alternateQuery.second else baseReading
    var altHits by remember(resolved, alternateQuery) {
        mutableStateOf<Pair<String, List<JapaneseDict.LayeredEntry>>?>(null)
    }
    LaunchedEffect(resolved, queryVariant, alternateQuery) {
        if (queryVariant == 1 && altHits?.first != lemma) {
            val found = withContext(Dispatchers.Default) {
                dictLookup(lemma, defaultReading)
            }
            altHits = lemma to found
        }
    }
    val activeHits = if (queryVariant == 0) baseHits else altHits?.takeIf { it.first == lemma }?.second.orEmpty()
    val entry = activeHits.firstOrNull()?.entry
    val defaultPitches = if (queryVariant == 0) {
        basePitches
    } else {
        JapaneseDict.JapaneseDictStack.preferredReading(activeHits, defaultReading)?.pitches.orEmpty()
    }
    val summaryZh = if (queryVariant == 0) {
        baseSummaryZh
    } else {
        JapaneseDict.JapaneseDictStack.bestSummary(activeHits, defaultReading)
    }

    val readings = remember(activeHits) {
        val byHira = LinkedHashMap<String, JapaneseDict.Reading>()
        for (hit in activeHits) {
            for (r in hit.entry.readings) {
                val hira = JapaneseDict.toHiragana(r.kana)
                val prev = byHira[hira]
                if (prev == null || (prev.pitches.isEmpty() && r.pitches.isNotEmpty())) {
                    byHira[hira] = r
                }
            }
        }
        byHira.values.toList()
    }
    var selectedKana by remember(resolved, queryVariant, entry) {
        mutableStateOf(
            JapaneseDict.JapaneseDictStack.preferredReading(activeHits, defaultReading)?.kana
                ?: entry?.preferredReading(defaultReading)?.kana
                ?: defaultReading,
        )
    }
    val activeReadingObj = remember(readings, selectedKana) {
        readings.firstOrNull { JapaneseDict.toHiragana(it.kana) == JapaneseDict.toHiragana(selectedKana) }
            ?: readings.firstOrNull()
    }
    val activeKana = activeReadingObj?.kana ?: selectedKana
    val activePitches = activeReadingObj?.pitches?.takeIf { it.isNotEmpty() } ?: defaultPitches
    val showSourceHeaders = remember(activeHits) {
        activeHits.size > 1 || activeHits.any { !it.builtIn }
    }
    val senseSections = remember(activeHits, activeKana) {
        activeHits.mapNotNull { hit ->
            val filtered = hit.entry.sensesFor(activeKana).filter { it.zh.isNotEmpty() || it.en.isNotEmpty() }
            if (filtered.isEmpty()) null else hit to filtered
        }
    }

    val posText = stringResource(posBadge.labelRes)
    val transText = transitivity?.let { stringResource(it.labelRes) }
    val posFullText = if (transText != null) "$posText・$transText" else posText

    val isBookmarked = remember(savedVocab, lemma, activeKana) {
        val hira = JapaneseDict.toHiragana(activeKana)
        savedVocab.any { it.lemma == lemma && JapaneseDict.toHiragana(it.reading) == hira }
    }

    val circleSize = dimensionResource(R.dimen.jp_icon_circle)
    val lemmaSp = with(LocalDensity.current) { dimensionResource(R.dimen.jp_dict_lemma_text).toSp() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = lemma,
                        fontSize = lemmaSp,
                        fontWeight = FontWeight.Bold,
                        color = inkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (canExplainWithAi) {
                        val explainContext = remember(resolved, lemma) {
                            when (resolved) {
                                is JapaneseResolver.ResolvedPanel.Conjugation -> {
                                    val whole = resolved.target.prefix + resolved.target.currentSurface + resolved.target.suffix
                                    if (whole != lemma && whole.isNotBlank()) whole else ""
                                }
                                is JapaneseResolver.ResolvedPanel.Dictionary -> ""
                            }
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(accentBg)
                                .clickable { onExplainWithAi(lemma, activeKana, posFullText, explainContext) }
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.jp_dict_ai_explain),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = accentFg,
                                maxLines = 1,
                            )
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (activeKana.isNotEmpty()) {
                        PitchAccentText(
                            kana = activeKana,
                            pitches = activePitches,
                            color = secondaryColor,
                            textStyle = TextStyle(fontSize = 13.sp),
                        )
                    }
                    Text(
                        text = "· $posFullText",
                        fontSize = 13.sp,
                        color = secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (alternateQuery != null || (chineseSwitch != null && queryVariant == 0)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (alternateQuery != null) {
                            listOf(
                                0 to stringResource(R.string.jp_dict_query_base, baseLemma),
                                1 to stringResource(R.string.jp_dict_query_current, alternateQuery.first),
                            ).forEach { (idx, pillLabel) ->
                                val isSelected = queryVariant == idx
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (isSelected) accentBg else fnColor)
                                        .clickable {
                                            onClearNotice()
                                            queryVariant = idx
                                        }
                                        .semantics { selected = isSelected }
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = pillLabel,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) accentFg else inkColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (chineseSwitch != null && queryVariant == 0) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(fnColor)
                                    .clickable(onClick = onSwitchChinese)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.candidate_to_chinese, chineseSwitch),
                                    fontSize = 11.sp,
                                    color = inkColor,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(
                    size = circleSize,
                    bgColor = if (isBookmarked) accentBg else fnColor,
                    iconRes = if (isBookmarked) R.drawable.ic_dict_bookmark else R.drawable.ic_dict_bookmark_outline,
                    iconTint = if (isBookmarked) accentSolid else inkColor,
                    contentDesc = stringResource(
                        if (isBookmarked) R.string.jp_dict_bookmark_remove else R.string.jp_dict_bookmark_add,
                    ),
                    onClick = {
                        onToggleBookmark(
                            VocabItem(
                                lemma = lemma,
                                reading = activeKana,
                                pos = posText,
                                zhSummary = entry?.summaryZh(activeKana)?.ifEmpty { summaryZh } ?: summaryZh,
                            ),
                        )
                    },
                )
                CircleIconButton(
                    size = circleSize,
                    bgColor = if (speakerState.active) accentBg else fnColor,
                    iconRes = R.drawable.ic_dict_speaker,
                    iconTint = if (speakerState.active) accentFg else inkColor,
                    contentDesc = stringResource(R.string.jp_dict_speak),
                    onClick = { onSpeak(activeKana.ifEmpty { lemma }) },
                )
                CircleIconButton(
                    size = circleSize,
                    bgColor = fnColor,
                    iconRes = R.drawable.ic_clip_close,
                    iconTint = inkColor,
                    contentDesc = stringResource(R.string.jp_dict_back),
                    onClick = onClose,
                )
            }
        }

        speakerState.noticeResId?.let { noticeRes ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(fnColor.copy(alpha = 0.7f))
                    .clickable(onClick = onClearNotice)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(noticeRes),
                    fontSize = 11.sp,
                    color = secondaryColor,
                    maxLines = 2,
                )
            }
        }

        if (readings.size > 1) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(readings, key = { it.kana }) { readingItem ->
                    val isSelected = JapaneseDict.toHiragana(readingItem.kana) == JapaneseDict.toHiragana(activeKana)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isSelected) accentBg else fnColor)
                            .clickable {
                                onClearNotice()
                                selectedKana = readingItem.kana
                            }
                            .semantics { selected = isSelected }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = readingItem.kana,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) accentFg else inkColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        HorizontalHairline(secondaryColor)

        if (senseSections.isEmpty()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.jp_dict_senses_empty),
                        fontSize = 13.sp,
                        color = secondaryColor,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.jp_dict_install_hint),
                        fontSize = 11.sp,
                        color = secondaryColor.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                senseSections.forEachIndexed { hitIdx, (hit, sectionSenses) ->
                    if (showSourceHeaders && hit.sourceTitle.isNotEmpty()) {
                        item(key = "hdr-$hitIdx-${hit.sourceId}") {
                            BadgePill(
                                text = hit.sourceTitle,
                                bgColor = fnColor,
                                fgColor = secondaryColor,
                            )
                        }
                    }
                    itemsIndexed(
                        sectionSenses,
                        key = { idx, _ -> "s-$hitIdx-$idx-${hit.sourceId}" },
                    ) { idx, sense ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${idx + 1}.",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = secondaryColor,
                            )
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                if (sense.zh.isNotEmpty()) {
                                    Text(
                                        text = sense.zh,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = inkColor,
                                    )
                                }
                                if (sense.en.isNotEmpty()) {
                                    val primaryEn = sense.zh.isEmpty()
                                    Text(
                                        text = sense.en,
                                        fontSize = if (primaryEn) 14.sp else 12.sp,
                                        fontWeight = if (primaryEn) FontWeight.Medium else FontWeight.Normal,
                                        color = if (primaryEn) inkColor else secondaryColor,
                                        modifier = if (primaryEn) Modifier else Modifier.padding(start = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingModeToggle(
    activeTab: PanelTab,
    fnColor: Color,
    inkColor: Color,
    secondaryColor: Color,
    accentBg: Color,
    accentFg: Color,
    onSelect: (PanelTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val toggleHeight = dimensionResource(R.dimen.jp_floating_toggle_height)
    val betaLabel = stringResource(R.string.jp_beta_badge)
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = fnColor,
        shadowElevation = 3.dp,
        border = BorderStroke(1.dp, secondaryColor.copy(alpha = 0.25f)),
        modifier = modifier.height(toggleHeight),
    ) {
        Row(
            Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            listOf(
                PanelTab.CONJUGATION to stringResource(R.string.jp_tab_conjugation),
                PanelTab.PATTERNS to stringResource(R.string.jp_tab_patterns),
            ).forEach { (tab, label) ->
                val isSelected = activeTab == tab
                Row(
                    Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isSelected) accentBg else Color.Transparent)
                        .clickable(role = Role.Tab) { onSelect(tab) }
                        .semantics { selected = isSelected }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) accentFg else inkColor,
                        maxLines = 1,
                    )
                    Text(
                        text = betaLabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) accentFg.copy(alpha = 0.85f) else secondaryColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun BadgePill(
    text: String,
    bgColor: Color,
    fgColor: Color,
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun CircleIconButton(
    size: Dp,
    bgColor: Color,
    iconRes: Int,
    iconTint: Color,
    contentDesc: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            colorFilter = ColorFilter.tint(iconTint),
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

@Composable
private fun HorizontalHairline(secondaryColor: Color) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(secondaryColor.copy(alpha = 0.14f)),
    )
}

@Composable
private fun VerticalHairline(secondaryColor: Color) {
    Box(
        Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(secondaryColor.copy(alpha = 0.14f)),
    )
}
