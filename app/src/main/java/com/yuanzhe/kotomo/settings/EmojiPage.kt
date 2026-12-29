package com.yuanzhe.kotomo.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.EmojiExtras
import com.yuanzhe.kotomo.ime.EmojiFont
import com.yuanzhe.kotomo.ime.EmojiStyle
import com.yuanzhe.kotomo.ime.EmojiStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shows emoji suggestions, style, favorite and sample insertion, combinations and shortcuts.
 * Side effects: writes `emoji.favorites`, `emoji.combos` and `emoji.mappings`; a text field is
 * stored cleaned (as it is read back) when it loses focus.
 */
@Composable
internal fun EmojiPage(settings: Settings, store: SettingsStore, open: (Page) -> Unit) {
    val context = LocalContext.current
    val session = checkNotNull(LocalPreviewAdjustments.current).session(context, settings)
    val config by remember { EmojiStyles.get(context) }.config.collectAsState()
    val favorites = EmojiExtras.parseFavorites(settings.emojiFavorites)
    Section(null) {
        SwitchRow(R.string.cross_emoji, R.string.preview_suggest_desc, settings.mixed.cross.emoji) { enabled ->
            store.set { it.copy(mixed = it.mixed.copy(cross = it.mixed.cross.copy(emoji = enabled))) }
        }
        RowDivider()
        SwitchRow(R.string.preview_large, R.string.preview_large_desc, settings.largeEmoji) { enabled ->
            store.set { it.copy(largeEmoji = enabled) }
            session.select(PreviewPanel.EMOJI)
        }
    }
    Section(null) {
        Inset {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.emoji_style_title), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(when (config.style) {
                    EmojiStyle.SYSTEM -> R.string.emoji_style_system
                    EmojiStyle.NOTO -> R.string.emoji_style_noto
                    EmojiStyle.CUSTOM -> R.string.emoji_style_custom
                }))
            }
        }
        RowDivider()
        PreviewLink(Page.THEMES, R.drawable.art_color, open)
    }
    Note(stringResource(R.string.preview_emoji_help))
    Section(stringResource(R.string.emoji_favorites)) {
        Inset {
            PreviewEmojiGrid(settings, session)
            Text(stringResource(R.string.emoji_favorites_count, favorites.size))
            OutlinedButton(onClick = { store.set { it.copy(emojiFavorites = "") } }, enabled = favorites.isNotEmpty()) {
                Text(stringResource(R.string.emoji_favorites_clear))
            }
            Note(stringResource(R.string.emoji_favorites_empty))
        }
    }
    Section(stringResource(R.string.emoji_combos)) {
        Inset {
            TextSetting(settings.emojiCombos, R.string.emoji_combos_field, R.string.emoji_combos_example, R.string.emoji_combos_note) { text ->
                store.set { it.copy(emojiCombos = EmojiExtras.parseCombos(text).joinToString("\n")) }
            }
        }
    }
    Section(stringResource(R.string.emoji_mappings_field)) {
        Inset {
            TextSetting(settings.emojiMappings, R.string.emoji_mappings_field, R.string.emoji_mappings_example, R.string.emoji_mappings_note) { text ->
                store.set { it.copy(emojiMappings = EmojiExtras.formatMappings(EmojiExtras.parseMappings(text))) }
            }
        }
    }
}

/** Inserts favorites and examples with the selected font without reading or recording emoji history. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewEmojiGrid(settings: Settings, session: PreviewSession) {
    val context = LocalContext.current
    val styles = remember { EmojiStyles.get(context) }
    val config by styles.config.collectAsState()
    val face by produceState<android.graphics.Typeface?>(null, config) { value = withContext(Dispatchers.IO) { styles.typeface() } }
    val sampleText = stringResource(R.string.preview_emoji_samples)
    val samples = remember(sampleText) { sampleText.split(' ') }
    val favorites = remember(settings.emojiFavorites) { EmojiExtras.parseFavorites(settings.emojiFavorites) }
    val cell = dimensionResource(if (settings.largeEmoji) R.dimen.preview_emoji_large_cell else R.dimen.emoji_cell)
    val size = with(LocalDensity.current) { dimensionResource(if (settings.largeEmoji) R.dimen.preview_emoji_large else R.dimen.settings_preview_emoji).toSp() }
    val shape = RoundedCornerShape(dimensionResource(R.dimen.emoji_radius))
    EmojiFont(face) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (symbol in (favorites + samples).distinct()) {
                Box(Modifier.size(cell).clip(shape).clickable { session.insert(symbol, settings) }, contentAlignment = Alignment.Center) {
                    Text(symbol, fontSize = size, lineHeight = size, maxLines = 1)
                }
            }
        }
    }
}

/** A multi-line text setting stored by [save] when the field loses focus, with a note below. */
@Composable
private fun TextSetting(value: String, label: Int, example: Int, note: Int, save: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        text, { text = it },
        Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && text != value) save(text) },
        label = { Text(stringResource(label)) },
        placeholder = { Text(stringResource(example)) },
        minLines = 2, maxLines = 8,
    )
    Note(stringResource(note))
}
