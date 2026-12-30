package com.yuanzhe.kotomo.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.ime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Restores only choices in the fixed lesson. No keyboard session or editor text enters saved state. */
private fun practiceSaver(word: JapaneseResolver.ResolvedPanel) = listSaver<FormsView, Any>(
    save = { listOf(it.tab.name, it.register.name, it.form.name, it.formVariant, it.base?.name.orEmpty(),
        it.level.name, it.patternId.orEmpty(), it.patternVariant, it.fromPatterns, it.currentQuery, it.usage, it.kana.orEmpty()) },
    restore = { values -> FormsView(word).apply {
        tab = PanelTab.valueOf(values[0] as String)
        register = Inflection.Register.valueOf(values[1] as String)
        form = Inflection.ConjugationForm.valueOf(values[2] as String)
        formVariant = values[3] as Int
        base = (values[4] as String).takeIf { it.isNotEmpty() }?.let(Inflection.ConjugationForm::valueOf)
        level = GrammarPatterns.JlptLevel.valueOf(values[5] as String)
        patternId = (values[6] as String).ifEmpty { null }
        patternVariant = values[7] as Int
        fromPatterns = values[8] as Boolean
        currentQuery = values[9] as Boolean
        usage = values[10] as Boolean
        kana = (values[11] as String).ifEmpty { null }
    } },
)

/** Lets people practice a long press, a replacement and its undo using the actual word panel offline. */
@Composable
internal fun WordPractice(settings: Settings, store: SettingsStore, exit: () -> Unit) {
    val context = LocalContext.current
    val prefix = stringResource(R.string.word_practice_prefix)
    val surface = stringResource(R.string.word_practice_surface)
    val reading = stringResource(R.string.word_practice_kana)
    val builtin = stringResource(R.string.jp_dict_source_builtin)
    val dictionary by produceState<JapaneseDict.JapaneseDictStack?>(null, context, builtin) {
        value = withContext(Dispatchers.IO) { JapaneseDict.JapaneseDictStack.single(JapaneseDict.openAsset(context), builtin) }
    }
    val patterns by produceState(emptyList<GrammarPatterns.Pattern>(), context) { value = GrammarPatterns.load(context) }
    val stack = dictionary ?: return LinearProgressIndicator(Modifier.fillMaxWidth())
    val resolved = remember(stack, prefix, surface, reading) {
        JapaneseResolver.resolve(JapaneseResolver.CandidateInfo(prefix + surface, reading,
            listOf(prefix to "", surface to reading)), { _, _ -> null }, stack)
    } ?: return Text(stringResource(R.string.study_empty))
    val view = rememberSaveable(saver = practiceSaver(resolved)) { FormsView(resolved) }
    var open by rememberSaveable { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    val bookmarks = remember { mutableStateListOf<VocabItem>() }
    val speaker = remember(context) { JapaneseSpeaker(context.applicationContext) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
    val voice by speaker.state.collectAsState()
    val theme by store.themeFlow.collectAsState()
    val palette = previewPalette(theme ?: Theme(settings.theme, settings.keyRadiusDp), LocalSettingsDark.current)
    val preview = remember(context, palette) { KeyboardColors.PreviewContext(context, palette) }
    val locale = LocalConfiguration.current.locales[0]
    val study = settings.study.copy(nativeLanguage = settings.study.nativeLanguage ?: Lang.of(locale.language))
    val gap = dimensionResource(R.dimen.settings_card_pad)
    val close = { speaker.stop(); open = false }
    BackHandler(open, close)
    Text(stringResource(when {
        result != null -> R.string.word_practice_done
        open -> R.string.word_practice_pick
        else -> R.string.word_practice_open
    }), style = MaterialTheme.typography.bodyMedium)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            Conversation(stringResource(R.string.word_practice_message), "")
            val highlight = MaterialTheme.colorScheme.primary
            val raw = stringResource(R.string.word_practice_raw)
            Text(buildAnnotatedString {
                if (result == null) {
                    append(prefix)
                    withStyle(SpanStyle(color = highlight, textDecoration = TextDecoration.Underline)) { append(raw) }
                } else append(result.orEmpty())
            }, Modifier.padding(gap), style = MaterialTheme.typography.titleMedium)
            HorizontalDivider()
            if (open) {
                Box(Modifier.fillMaxWidth().height(dimensionResource(R.dimen.jp_preview_height))) {
                    CompositionLocalProvider(LocalContext provides preview) {
                        FormsPanel(view, patterns, bookmarks, voice, stack::lookup,
                            study = study.resolved(), practice = true,
                            onPick = { text, _ -> result = text; close() },
                            onToggleBookmark = { item ->
                                val removed = bookmarks.removeAll { it.matches(item.lemma, item.reading, item.language, item.senseTarget, item.senseGloss) }
                                if (!removed) bookmarks.add(item)
                            }, onSpeak = { speaker.speak(it) }, onClearSpeakerNotice = speaker::clearNotice, onBack = close)
                    }
                }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = gap), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                if (result == null) {
                    Text(surface, Modifier.combinedClickable(onLongClick = { open = true }, onClick = { open = true })
                        .padding(gap), color = highlight, style = MaterialTheme.typography.titleMedium)
                    FilledTonalButton(onClick = { open = true }) { Text(stringResource(R.string.word_practice_show)) }
                } else TextButton(onClick = { result = null; open = true }) { Text(stringResource(R.string.tool_undo)) }
            }
        }
    }
    TextButton(onClick = exit) { Text(stringResource(R.string.word_practice_exit)) }
}
