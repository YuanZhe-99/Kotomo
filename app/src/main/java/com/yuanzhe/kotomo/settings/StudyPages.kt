package com.yuanzhe.kotomo.settings

import android.app.LocaleManager
import android.content.res.Resources
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.ime.CandidateDetailsState
import com.yuanzhe.kotomo.ime.JapaneseSpeaker
import com.yuanzhe.kotomo.ime.KanjiScript
import com.yuanzhe.kotomo.ime.RimeFiles
import com.yuanzhe.kotomo.ime.StudyPanel
import com.yuanzhe.kotomo.ime.VocabItem
import com.yuanzhe.kotomo.ime.VocabStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val BOOKMARK_BATCH = 30

/** Resolves the device language independently of Kotomo's app-specific display language. */
@Composable
internal fun StudySettings.resolved(): StudySettings {
    if (nativeLanguage != null) return this
    val context = LocalContext.current
    val locale = remember(LocalConfiguration.current) {
        val locales = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).systemLocales
            else Resources.getSystem().configuration.locales
        Lang.of(locales[0]?.language) ?: Lang.EN
    }
    return remember(this, locale) { copy(nativeLanguage = locale) }
}

/** Selects one or more gloss languages independently of the keyboard and interface languages. */
@Composable
internal fun LearningPage(settings: Settings, store: SettingsStore) {
    val resolved = settings.study.resolved()
    Group(stringResource(R.string.study_native)) {
        Inset {
            val native = settings.study.nativeLanguage
            Choice(listOf(stringResource(R.string.language_system)) + Lang.entries.map { stringResource(it.catalogLabel) },
                if (native == null) 0 else native.ordinal + 1) { position ->
                store.set { it.copy(study = it.study.copy(nativeLanguage = Lang.entries.getOrNull(position - 1))) }
            }
            Note(stringResource(R.string.study_native_note))
        }
    }
    Group(stringResource(R.string.study_languages)) {
        Inset {
            Note(stringResource(R.string.study_languages_note))
            Note(stringResource(R.string.study_instructions))
        }
        for (source in Lang.entries) {
            RowDivider()
            Inset {
                val targets = resolved.languages(source)
                val choices = Lang.entries.filter { it != source }
                Label(stringResource(R.string.study_primary, stringResource(source.catalogLabel)))
                Choice(listOf(stringResource(R.string.study_auto)) + choices.map { stringResource(it.catalogLabel) } + stringResource(R.string.home_off),
                    if (source !in settings.study.overrides) 0 else (targets.firstOrNull()?.let(choices::indexOf) ?: choices.size) + 1) { index ->
                    store.set { it.copy(study = if (index == 0) it.study.copy(overrides = it.study.overrides - source)
                        else it.study.choose(source, choices.getOrNull(index - 1), targets.size > 1)) }
                }
                if (targets.isNotEmpty()) {
                    val other = choices.first { it != targets.first() }
                    FilterChip(selected = other in targets, onClick = {
                        store.set { it.copy(study = it.study.choose(source, targets.first(), other !in targets)) }
                    }, label = { Text(stringResource(R.string.study_secondary, stringResource(other.catalogLabel))) })
                }
            }
        }
    }
    Group(null) {
        Inset {
            Label(stringResource(R.string.study_script))
            Choice(listOf(stringResource(R.string.script_simplified), stringResource(R.string.script_traditional)),
                if (settings.study.traditional) 1 else 0) { index ->
                store.set { it.copy(study = it.study.copy(traditional = index == 1)) }
            }
        }
        RowDivider()
        SwitchRow(R.string.study_readings, R.string.study_readings_note, settings.study.readings) { value ->
            store.set { it.copy(study = it.study.copy(readings = value)) }
        }
        RowDivider()
        SwitchRow(R.string.study_examples, R.string.study_examples_note, settings.study.examples) { value ->
            store.set { it.copy(study = it.study.copy(examples = value)) }
        }
    }
}

/** Searches saved words locally, limiting rendered rows inside the detail pane's scrolling column. */
@Composable
internal fun VocabularyPage() {
    val store = VocabStore.get(LocalContext.current)
    val items by store.items.collectAsState()
    var opened by remember { mutableStateOf<VocabItem?>(null) }
    val prefs by SettingsStore.get(LocalContext.current).flow.collectAsState()
    var query by remember { mutableStateOf("") }
    var language by remember { mutableStateOf<Lang?>(null) }
    var limit by remember(query, language) { mutableIntStateOf(BOOKMARK_BATCH) }
    val matches = remember(items, query, language) {
        val term = query.trim()
        items.filter { it.contains(term, language?.code) }
    }
    Section(null) {
        Inset {
            Note(stringResource(R.string.vocabulary_note))
            if (items.isNotEmpty()) {
                ShelfSearch(query, R.string.vocabulary_search) { query = it }
                ShelfFilter(language) { language = it }
                if (matches.isEmpty()) Note(stringResource(R.string.catalog_no_results))
            }
        }
    }
    if (matches.isNotEmpty()) Group(null) {
        matches.take(limit).forEachIndexed { index, item ->
            if (index > 0) RowDivider()
            Inset {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.study_reopen)) { opened = item }) {
                        Text(item.lemma, style = MaterialTheme.typography.titleLarge)
                        val languageLabel = Lang.of(item.language)?.let { stringResource(it.catalogLabel) }
                        Note(listOfNotNull(languageLabel, item.reading.takeIf { it.isNotBlank() && it != item.lemma },
                            item.pos.takeIf(String::isNotBlank)).joinToString(" · "))
                    }
                    val whole = item.senseTarget.isBlank()
                    SettingsAction(if (whole) R.drawable.study_star_filled else R.drawable.ic_dict_bookmark,
                        if (whole) R.string.jp_dict_bookmark_remove else R.string.study_remove_sense) {
                        store.remove(item.lemma, item.reading.ifBlank { item.lemma }, item.language, item.senseTarget, item.senseGloss)
                    }
                }
                listOf(item.senseGloss, item.zhSummary, item.enSummary, item.jaSummary).filter(String::isNotBlank).distinct().forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                if (prefs.study.examples && item.example.isNotBlank()) {
                    Note(item.example)
                    if (item.translation.isNotBlank()) Note(item.translation)
                }
                if (item.source.isNotBlank()) Note(item.source)
            }
        }
        if (matches.size > limit) TextButton(onClick = { limit += BOOKMARK_BATCH }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.vocabulary_more))
        }
    }
    opened?.let { item ->
        val lang = Lang.of(item.language) ?: return@let
        val context = LocalContext.current.applicationContext
        val speaker = remember { JapaneseSpeaker(context) }
        DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
        val voice by speaker.state.collectAsState()
        var script by remember { mutableStateOf<KanjiScript?>(null) }
        LaunchedEffect(context) {
            script = withContext(Dispatchers.IO) { KanjiScript.load(File(RimeFiles(context).shared, "opencc")) }
        }
        Dialog(onDismissRequest = { opened = null }) {
            Surface(Modifier.fillMaxWidth().height(dimensionResource(R.dimen.study_dialog_height)),
                shape = RoundedCornerShape(dimensionResource(R.dimen.settings_preview_radius))) {
                StudyPanel(lang, item.lemma, item.reading.takeUnless { it == item.lemma }.orEmpty(),
                    CandidateDetailsState(stringResource(lang.catalogLabel)), false, prefs.study.resolved(), script, items,
                    { store.toggle(it) }, voice, speaker::speak) { opened = null }
            }
        }
    }
}
