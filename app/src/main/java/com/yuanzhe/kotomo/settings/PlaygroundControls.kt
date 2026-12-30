package com.yuanzhe.kotomo.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Inflection
import com.yuanzhe.kotomo.ime.KeyAction
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Tool
import com.yuanzhe.kotomo.ime.kbColor

private val previewModes = listOf(Mode.MIXED, Mode.CHINESE, Mode.JAPANESE, Mode.ENGLISH)
private val previewStates = listOf(PreviewPanel.KEYS, PreviewPanel.TOOLBAR, PreviewPanel.CANDIDATES, PreviewPanel.EMOJI)

/** Provides the example selectors and real appearance settings beneath the trial conversation. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaygroundControls(settings: Settings, store: SettingsStore, open: (Page) -> Unit) {
    val context = LocalContext.current
    val session = checkNotNull(LocalPreviewAdjustments.current).session(context, settings)
    FilledTonalButton(onClick = { open(Page.PRACTICE) }, modifier = Modifier.fillMaxWidth()) {
        Icon(painterResource(R.drawable.art_forms), null)
        Text(stringResource(R.string.word_practice), Modifier.padding(start = dimensionResource(R.dimen.home_status_gap)))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.preview_hint), Modifier.weight(1f).padding(start = 3.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp)
        TextButton(onClick = { open(Page.DICTIONARIES) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Icon(painterResource(R.drawable.art_book), null, Modifier.size(18.dp))
            Text(stringResource(R.string.page_dictionaries), Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
    Section(null) {
        Inset {
            Label(stringResource(R.string.page_modes))
            ModeSelector(session)
        }
        when (session.mode) {
            Mode.CHINESE -> SwitchRow(R.string.chinese_nine_key, R.string.chinese_nine_key_desc, settings.chineseNineKey) { enabled ->
                store.set { it.copy(chineseNineKey = enabled) }
            }
            Mode.JAPANESE -> SwitchRow(R.string.japanese_flick, R.string.japanese_flick_desc, settings.japaneseFlick) { enabled ->
                store.set { it.copy(japaneseFlick = enabled) }
            }
            else -> Unit
        }
        RowDivider()
        Inset {
            Label(stringResource(R.string.preview_state))
            val labels = listOf(R.string.preview_typing, R.string.toolbar_section, R.string.preview_candidates, R.string.theme_preview_emoji)
            val active = when {
                session.panel == PreviewPanel.KEYS && session.draft.raw.isEmpty() -> PreviewPanel.TOOLBAR
                session.panel in previewStates -> session.panel
                else -> PreviewPanel.TOOLBAR
            }
            Choice(labels.map { stringResource(it) }, previewStates.indexOf(active)) { session.select(previewStates[it]) }
        }
        RowDivider()
        val gap = dimensionResource(R.dimen.settings_group_gap)
        val pad = dimensionResource(R.dimen.settings_card_pad)
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = gap / 2),
            horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.preview_hold), Modifier.padding(end = gap), style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for ((icon, label, pair) in listOf(
                    Triple(R.drawable.art_book, R.string.preview_noun, R.string.preview_tokyo),
                    Triple(R.drawable.art_forms, R.string.preview_verb, R.string.preview_iku),
                )) {
                    val sample = stringResource(pair)
                    FilledTonalButton(onClick = {
                        val (word, reading) = sample.split('|')
                        session.open = true
                        session.inspection = PreviewWord(word, reading)
                    }, modifier = Modifier.heightIn(min = dimensionResource(R.dimen.preview_inspect_height)),
                        contentPadding = PaddingValues(horizontal = dimensionResource(R.dimen.settings_row_pad), vertical = gap),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface)) {
                        Icon(painterResource(icon), null, Modifier.size(dimensionResource(R.dimen.preview_inspect_icon)))
                        Text(stringResource(label), Modifier.padding(start = dimensionResource(R.dimen.preview_inspect_gap)),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    AppearanceControls(settings, store) { open(Page.THEMES) }
    Section(null) {
        PreviewLink(Page.LAYOUT, R.drawable.art_keyboard, open)
        RowDivider()
        PreviewLink(Page.KEYS, R.drawable.art_touch, open)
        RowDivider()
        PreviewLink(Page.EMOJI, R.drawable.art_emoji, open)
    }
    Note(stringResource(R.string.theme_preview_note))
}

/** Navigates from the trial or emoji settings to another keyboard page. */
@Composable
internal fun PreviewLink(page: Page, icon: Int, open: (Page) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { open(page) }.padding(horizontal = dimensionResource(R.dimen.settings_card_pad),
        vertical = dimensionResource(R.dimen.settings_row_pad)), verticalAlignment = Alignment.CenterVertically) {
        Badge(icon)
        Text(stringResource(page.title), Modifier.weight(1f).padding(horizontal = dimensionResource(R.dimen.settings_row_gap)),
            style = MaterialTheme.typography.titleMedium)
        Icon(painterResource(R.drawable.art_next), null, Modifier.size(dimensionResource(R.dimen.settings_chevron)), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Selects a language example without changing the user's default mode. */
@Composable
private fun ModeSelector(session: PreviewSession) {
    Choice(previewModes.map { stringResource(it.label) }, previewModes.indexOf(session.mode)) { session.sample(previewModes[it]) }
}

/** Displays the expanded candidates, local tools, sample clipboard, language selector or emoji grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewPanels(session: PreviewSession, settings: Settings, words: List<PreviewWord>, limit: Dp) {
    val back = { session.panel = PreviewPanel.KEYS }
    BackHandler(onBack = back)
    val title = when (session.panel) {
        PreviewPanel.CLIPS -> R.string.preview_clips
        PreviewPanel.EMOJI -> R.string.page_emoji
        PreviewPanel.CANDIDATES -> R.string.preview_candidates
        PreviewPanel.EDIT -> R.string.tool_edit
        PreviewPanel.MODES -> R.string.page_modes
        else -> R.string.toolbar_section
    }
    val gap = dimensionResource(R.dimen.settings_group_gap)
    val ink = kbColor(R.color.kb_ink)
    Column(Modifier.fillMaxWidth().height(limit)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = gap), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(painterResource(R.drawable.art_back), stringResource(R.string.emoji_back), tint = ink) }
            Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = ink)
            if (session.panel == PreviewPanel.EMOJI || session.panel == PreviewPanel.EDIT) {
                IconButton(onClick = { session.key(KeyAction.Backspace, settings) }) {
                    Icon(painterResource(R.drawable.ic_key_backspace), stringResource(R.string.key_backspace), tint = ink)
                }
            }
        }
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            when (session.panel) {
                PreviewPanel.CANDIDATES -> FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                    words.forEachIndexed { index, word ->
                        val selected = index == (session.draft.chosen ?: 0)
                        val color = kbColor(if (selected) R.color.kb_on_accent_container else R.color.kb_ink)
                        Column(Modifier.clip(RoundedCornerShape(dimensionResource(R.dimen.settings_preview_radius)))
                            .background(kbColor(if (selected) R.color.kb_accent_container else R.color.kb_key))
                            .combinedClickable(onClick = { session.accept(word.text) }, onLongClick = { session.inspection = word })
                            .padding(horizontal = 14.dp, vertical = 5.dp).heightIn(min = 38.dp),
                            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(word.text, color = color, fontSize = 16.sp, lineHeight = 20.sp)
                            if (word.reading.isNotEmpty()) Text(word.reading, color = color, fontSize = 11.sp, lineHeight = 14.sp)
                        }
                    }
                }
                PreviewPanel.EMOJI -> PreviewEmojiGrid(settings, session)
                PreviewPanel.MODES -> ModeSelector(session)
                PreviewPanel.EDIT -> FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for ((label, step) in listOf(R.string.edit_home to -512, R.string.edit_left to -1, R.string.edit_right to 1, R.string.edit_end to 512)) {
                        FilledTonalButton(onClick = { session.key(KeyAction.MoveCursor(step), settings) }) { Text(stringResource(label)) }
                    }
                    FilledTonalButton(onClick = session::clear) { Text(stringResource(R.string.preview_clear)) }
                }
                PreviewPanel.CLIPS -> {
                    for (text in listOf(session.sent, session.incoming, stringResource(R.string.emoji_style_sample)).filter { it.isNotEmpty() }) {
                        Text(text, Modifier.fillMaxWidth().clip(RoundedCornerShape(dimensionResource(R.dimen.settings_preview_radius)))
                            .background(kbColor(R.color.kb_key)).clickable { session.insert(text, settings); back() }.padding(12.dp), color = ink)
                    }
                }
                else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (tool in listOf(Tool.LANGUAGE, Tool.EMOJI, Tool.EDIT, Tool.CLIPBOARD)) {
                        FilledTonalButton(onClick = { session.tool(tool) }) {
                            Icon(painterResource(tool.icon), null, Modifier.size(18.dp))
                            Text(stringResource(tool.label), Modifier.padding(start = 6.dp))
                        }
                    }
                    FilledTonalButton(onClick = { session.landscape = !session.landscape; back() }) {
                        Icon(painterResource(if (session.landscape) R.drawable.art_phone else R.drawable.art_tablet), null, Modifier.size(18.dp))
                        Text(stringResource(if (session.landscape) R.string.preview_portrait else R.string.theme_preview_landscape), Modifier.padding(start = 6.dp))
                    }
                    TextButton(onClick = { session.open = false; back() }) { Text(stringResource(R.string.preview_hide)) }
                }
            }
        }
    }
}

/** Inspects an example without accepting it and offers generated Japanese forms for insertion. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewInspection(session: PreviewSession, word: PreviewWord) {
    val close = { session.inspection = null }
    val verb = stringResource(R.string.preview_iku).substringBefore('|')
    val tokyo = stringResource(R.string.preview_tokyo_aliases).split('|')
    val fuji = stringResource(R.string.preview_fuji_aliases).split('|')
    val cherry = stringResource(R.string.preview_cherry_aliases).split('|')
    val forms = remember(word) { if (word.text == verb) Inflection.resolve(word.text, word.reading)?.let(Inflection::forms).orEmpty() else emptyList() }
    val gap = dimensionResource(R.dimen.settings_group_gap)
    AlertDialog(onDismissRequest = close, title = { Text(word.text) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap)) {
            if (word.reading.isNotEmpty()) Text(word.reading, color = MaterialTheme.colorScheme.primary)
            when (word.text) {
                in tokyo -> Text(stringResource(R.string.preview_tokyo_definition))
                in fuji -> Text(stringResource(R.string.preview_fuji_definition))
                in cherry -> Text(stringResource(R.string.preview_cherry_definition))
                verb -> Text(stringResource(R.string.preview_iku_definition))
                else -> Text(stringResource(R.string.preview_local_word))
            }
            if (forms.isNotEmpty()) {
                Label(stringResource(R.string.jp_tab_conjugation))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    forms.distinctBy { it.text }.forEach { form ->
                        FilledTonalButton(onClick = { session.accept(form.text) }) { Text(form.text) }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { session.accept(word.text) }) { Text(stringResource(R.string.preview_insert)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.ai_cancel)) } })
}
