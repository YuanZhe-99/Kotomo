package com.yuanzhe.kotomo.ime

import android.os.UserManager
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.JpRefStore
import com.yuanzhe.kotomo.dictionary.StudyLexicon
import com.yuanzhe.kotomo.dictionary.StudySense
import com.yuanzhe.kotomo.settings.StudySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Keeps saved sense identity independent of the Chinese script selected for display. */
internal data class StudyLine(val sense: StudySense, val gloss: String, val translation: String)

/** Orders source-specific senses without aligning unrelated definitions or creating example translations. */
internal fun studyLines(source: Lang, settings: StudySettings, senses: List<StudySense>, script: KanjiScript?): List<StudyLine> =
    settings.languages(source).flatMap { target ->
        senses.filter { it.target == target.code && it.gloss.isNotBlank() }.map {
            if (target == Lang.ZH && script != null) StudyLine(it, script.gloss(it.gloss, settings.traditional),
                script.gloss(it.translation, settings.traditional)) else StudyLine(it, it.gloss, it.translation)
        }
    }.distinctBy { it.sense }

/** Looks up one word off the UI thread. A change of language, reading or layer cancels publication of stale results. */
@Composable
internal fun studyResults(source: Lang, word: String, reading: String, settings: StudySettings, script: KanjiScript?,
    layers: List<JapaneseDict.LayeredEntry>? = null, practice: Boolean = false): List<StudyLine>? {
    val context = LocalContext.current.applicationContext
    val builtin = stringResource(R.string.jp_dict_source_builtin)
    val references = remember(context, practice) { if (!practice && context.getSystemService(UserManager::class.java).isUserUnlocked) JpRefStore.get(context) else null }
    val generation = references?.state?.collectAsState()?.value?.generation
    val initialGeneration = remember(layers) { generation }
    if (settings.languages(source).isEmpty()) return emptyList()
    // Keep the result and its producer in the same composition group. Saving a sense redraws the
    // panel with equivalent preferences and must never reset the result without restarting lookup.
    return key(source, word, reading, settings, script, layers, generation, builtin) {
        produceState<List<StudyLine>?>(null) {
            value = withContext(Dispatchers.IO) {
                val direct = if (practice) emptyList() else runCatching { StudyLexicon.lookup(context, source.code, word, reading) }.getOrDefault(emptyList())
                val hits = layers?.takeIf { generation == initialGeneration } ?: if (source == Lang.JA) {
                    val installed = references?.openLayers().orEmpty()
                    val base = JapaneseDict.JapaneseDictStack.single(JapaneseDict.openAsset(context), builtin)
                    JapaneseDict.JapaneseDictStack(installed + base.layers).lookup(word, reading)
                } else emptyList()
                val senses = buildList {
                    for (layer in hits) {
                        val kana = reading.ifEmpty { layer.entry.preferredReading("")?.kana.orEmpty() }
                        for (sense in layer.entry.sensesFor(kana).sortedBy { it.readings.isEmpty() }) {
                            if (sense.zh.isNotBlank()) add(StudySense(word, kana, target = "zh", gloss = sense.zh, source = layer.sourceTitle))
                            if (sense.en.isNotBlank()) add(StudySense(word, kana, target = "en", gloss = sense.en, source = layer.sourceTitle))
                        }
                    }
                    addAll(direct)
                }
                studyLines(source, settings, senses, script)
            }
        }.value
    }
}

/** Maps known part-of-speech tags to local labels and omits unknown codes. */
@StringRes
private fun studyPos(tag: String): Int? = when (tag) {
    "noun" -> R.string.pos_noun
    "name" -> R.string.study_name
    "pron" -> R.string.study_pronoun
    "prep" -> R.string.study_preposition
    "num" -> R.string.study_numeral
    "det" -> R.string.study_determiner
    "verb" -> R.string.pos_verb
    "adj" -> R.string.pos_adjective
    "adv" -> R.string.pos_adverb
    "particle" -> R.string.pos_particle
    "conj" -> R.string.pos_conjunction
    "intj" -> R.string.pos_interjection
    "prefix" -> R.string.pos_prefix
    "phrase" -> R.string.jp_pos_badge_expr
    else -> null
}

/** Creates a word bookmark with at most one summary from each selected language. */
internal fun savedWord(lang: Lang, word: String, reading: String, pos: String, lines: List<StudyLine>) =
    VocabItem(word, reading, pos, language = lang.code,
        zhSummary = lines.firstOrNull { it.sense.target == "zh" }?.gloss.orEmpty(),
        enSummary = lines.firstOrNull { it.sense.target == "en" }?.gloss.orEmpty(),
        jaSummary = lines.firstOrNull { it.sense.target == "ja" }?.gloss.orEmpty())

/** Renders numbered, independently saveable meanings, preserving each example's provenance. */
@Composable
internal fun ColumnScope.StudyMeanings(lang: Lang, word: String, reading: String, lines: List<StudyLine>?,
    settings: StudySettings, saved: List<VocabItem>, toggle: ((VocabItem) -> Unit)?, state: LazyListState = rememberLazyListState()) {
    val ink = kbColor(R.color.kb_ink)
    val muted = kbColor(R.color.kb_ink_secondary)
    val gap = dimensionResource(R.dimen.panel_collapsed_inset)
    val inset = dimensionResource(R.dimen.panel_candidate_inset)
    val enabled = settings.languages(lang).isNotEmpty()
    // Do not measure the saved anchor against an empty list while a new view reloads its definitions.
    if (lines == null) return
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = gap, vertical = gap / 2)
        .clip(RoundedCornerShape(dimensionResource(R.dimen.panel_candidate_radius))).background(kbColor(R.color.kb_key)),
        state = state, contentPadding = PaddingValues(inset), verticalArrangement = Arrangement.spacedBy(inset)) {
        if (lines.isEmpty()) item {
            Text(stringResource(if (enabled) R.string.study_empty else R.string.study_disabled), color = muted,
                style = MaterialTheme.typography.bodyMedium)
        }
        itemsIndexed(lines) { index, line ->
            val sense = line.sense
            val pos = studyPos(sense.pos)?.let { stringResource(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Text((index + 1).toString(), Modifier.background(kbColor(R.color.kb_accent_container), CircleShape)
                    .padding(horizontal = gap, vertical = gap / 3), color = kbColor(R.color.kb_on_accent_container),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap / 2)) {
                    Text(line.gloss, color = ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(pos, sense.source.takeIf { it.isNotEmpty() }).joinToString(" · "), color = muted,
                        style = MaterialTheme.typography.labelSmall)
                    if (sense.forms.isNotBlank() && index == lines.indexOfFirst { it.sense.forms == sense.forms }) {
                        Text(stringResource(R.string.study_forms) + " · " + sense.forms, color = ink, style = MaterialTheme.typography.bodySmall)
                    }
                    if (settings.examples && sense.example.isNotBlank()) {
                        Text(sense.example, color = ink, style = MaterialTheme.typography.bodyMedium)
                        if (line.translation.isNotBlank()) Text(line.translation, color = muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (toggle != null) {
                    val marked = saved.any { it.matches(word, reading, lang.code, sense.target, sense.gloss) }
                    CircleIconButton(dimensionResource(R.dimen.jp_icon_circle), kbColor(R.color.kb_key_function),
                        if (marked) R.drawable.ic_dict_bookmark else R.drawable.ic_dict_bookmark_outline,
                        if (marked) kbColor(R.color.kb_accent) else muted,
                        stringResource(if (marked) R.string.study_remove_sense else R.string.study_save_sense)) {
                        toggle(VocabItem(word, reading, pos.orEmpty(), language = lang.code, senseTarget = sense.target,
                            senseGloss = sense.gloss, source = sense.source, example = sense.example, translation = sense.translation))
                    }
                }
            }
        }
    }
}

/** Renders a selectable reading, language, or explicit candidate action. */
@Composable
internal fun StudyChip(label: String, active: Boolean? = null, click: () -> Unit) {
    val gap = dimensionResource(R.dimen.panel_collapsed_inset)
    Text(label, Modifier.clip(CircleShape).background(kbColor(if (active == true) R.color.kb_accent_container else R.color.kb_key_function))
        .clickable(role = if (active == null) Role.Button else Role.Tab, onClick = click)
        .semantics { if (active != null) selected = active }.heightIn(min = dimensionResource(R.dimen.jp_small_touch))
        .wrapContentHeight().padding(horizontal = gap * 2, vertical = gap / 2),
        color = kbColor(if (active == true) R.color.kb_on_accent_container else R.color.kb_ink), style = MaterialTheme.typography.labelLarge)
}

/** Keeps the language, pronunciation and reading position with this word across window changes. */
internal class StudySelection(initial: Lang) {
    var language by mutableStateOf(initial)
    var reading by mutableStateOf<String?>(null)
    val list = LazyListState()
}

/** Shows a word without editing the field. Only the candidate's explicit actions can commit text. */
@Composable
internal fun StudyPanel(
    initial: Lang, word: String, reading: String, details: CandidateDetailsState, shared: Boolean,
    settings: StudySettings, script: KanjiScript?, saved: List<VocabItem>, toggle: ((VocabItem) -> Unit)?,
    speaker: JapaneseSpeaker.State, speak: (String, Locale) -> Unit, selection: StudySelection = remember(initial, word) { StudySelection(initial) },
    close: () -> Unit,
) {
    val lang = selection.language
    val hint = reading.takeIf { lang == initial }.orEmpty()
    val results = studyResults(lang, word, if (lang == Lang.JA) hint else "", settings, script)
    val readings = remember(results) { results.orEmpty().map { it.sense.reading }.filter(String::isNotBlank).distinctBy { studyReading(lang, it) } }
    val pronunciation = selection.reading?.takeIf { it in readings } ?:
        readings.firstOrNull { studyReading(lang, it) == studyReading(lang, hint) } ?: readings.firstOrNull() ?: hint
    val lines = remember(results, pronunciation) {
        val key = studyReading(lang, pronunciation)
        results?.filter { it.sense.reading.isBlank() || studyReading(lang, it.sense.reading) == key }
    }
    val marked = remember(saved, word, pronunciation, lang) { saved.any { it.matches(word, pronunciation, lang.code) } }
    val pos = lines?.firstNotNullOfOrNull { studyPos(it.sense.pos) }?.let { stringResource(it) }.orEmpty()
    val gap = dimensionResource(R.dimen.panel_collapsed_inset)
    val circle = dimensionResource(R.dimen.jp_icon_circle)
    val ink = kbColor(R.color.kb_ink)
    val muted = kbColor(R.color.kb_ink_secondary)
    val function = kbColor(R.color.kb_key_function)
    val accent = kbColor(R.color.kb_accent_container)
    val accentInk = kbColor(R.color.kb_on_accent_container)
    val header: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
            CircleIconButton(circle, function, R.drawable.art_back, ink, stringResource(R.string.jp_dict_back), close)
            Column(Modifier.weight(1f)) {
                Text(word, color = ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val source = if (lang == initial) details.info else stringResource(if (lang == Lang.JA) R.string.source_japanese else R.string.source_chinese)
                Text(listOfNotNull(pronunciation.takeIf { settings.readings && it.isNotBlank() }, source.takeIf { it.isNotBlank() })
                    .joinToString(" · "), color = muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CircleIconButton(circle, if (speaker.active) accent else function, R.drawable.art_audio, ink, stringResource(R.string.jp_dict_speak)) {
                when (lang) {
                    Lang.ZH -> speak(word, if (settings.traditional) Locale.TAIWAN else Locale.CHINA)
                    Lang.EN -> speak(word, Locale.US)
                    Lang.JA -> speak(pronunciation.ifBlank { word }, Locale.JAPAN)
                }
            }
            if (toggle != null && lines != null) CircleIconButton(circle, if (marked) accent else function,
                if (marked) R.drawable.study_star_filled else R.drawable.art_star,
                if (marked) accentInk else ink, stringResource(if (marked) R.string.jp_dict_bookmark_remove else R.string.jp_dict_bookmark_add)) {
                toggle(savedWord(lang, word, pronunciation, pos, lines))
            }
        }
        speaker.noticeResId?.let { Text(stringResource(it), color = muted, style = MaterialTheme.typography.bodySmall) }
        if (shared || (settings.readings && readings.size > 1) || details.actions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                if (shared) {
                    for (option in listOf(Lang.ZH, Lang.JA)) {
                        StudyChip(stringResource(if (option == Lang.ZH) R.string.segment_lang_zh else R.string.segment_lang_ja), lang == option) {
                            selection.language = option
                            selection.reading = null
                            selection.list.requestScrollToItem(0)
                        }
                    }
                }
                for (action in details.actions) StudyChip(action.label) { close(); action.onClick() }
                if (settings.readings && readings.size > 1) for (value in readings) StudyChip(value, value == pronunciation) {
                    selection.reading = value
                    selection.list.requestScrollToItem(0)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(kbColor(R.color.kb_background)).padding(gap)) {
        val sidebar = maxWidth * .36f
        val headerLimit = maxHeight * .55f
        if (maxWidth >= dimensionResource(R.dimen.jp_split_width)) Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(sidebar).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(gap), content = header)
            Column(Modifier.weight(1f)) { StudyMeanings(lang, word, pronunciation, lines, settings, saved, toggle, selection.list) }
        } else Column(Modifier.fillMaxSize()) {
            Column(Modifier.heightIn(max = headerLimit).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(gap), content = header)
            StudyMeanings(lang, word, pronunciation, lines, settings, saved, toggle, selection.list)
        }
    }
}
