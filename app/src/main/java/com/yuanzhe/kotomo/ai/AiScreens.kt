package com.yuanzhe.kotomo.ai

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.settings.KotomoProgress
import com.yuanzhe.kotomo.settings.SettingsAction
import com.yuanzhe.kotomo.settings.settingsClick

/** Keeps the original selection intact and routes only the displayed suggestion to the editor. */
@Composable
internal fun AiScreen(
    request: AiRequest, language: AiLanguage, action: AiAction?, state: AiState,
    onLanguage: (AiLanguage) -> Unit, onAction: (AiAction) -> Unit, onRetry: () -> Unit,
    onDownload: () -> Unit, onStop: () -> Unit, onCopy: (String) -> Unit,
    onReplace: (String) -> Unit, onClose: () -> Unit,
) {
    AiPage(language, action, state, onLanguage, onRetry, onDownload, onStop, onCopy, onReplace, onClose) {
        SourceCard(explanation = false) { fullWidth ->
            val count = remember(request.text) { request.text.codePointCount(0, request.text.length) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.inline), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ai_original), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                    color = colorResource(R.color.ai_accent))
                Text(stringResource(R.string.ai_count, count), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(request.text, Modifier.fillMaxWidth(if (fullWidth) 1f else .72f),
                style = MaterialTheme.typography.titleMedium.copy(localeList = language.locales),
                fontWeight = FontWeight.Medium, lineHeight = 27.sp)
        }
        ActionGrid(action, onAction)
    }
}

/** Shows the dictionary entry and its contextual explanation without an editor action. */
@Composable
internal fun AiExplainScreen(
    request: AiExplainRequest, language: AiLanguage, state: AiState,
    onLanguage: (AiLanguage) -> Unit, onRetry: () -> Unit, onDownload: () -> Unit,
    onStop: () -> Unit, onCopy: (String) -> Unit, onClose: () -> Unit,
) {
    AiPage(language, null, state, onLanguage, onRetry, onDownload, onStop, onCopy, null, onClose) {
        SourceCard(explanation = true) { fullWidth -> DictionaryEntry(request, fullWidth) }
    }
}

/** Shares artboard measurements between controls with a minimum 48 dp hit area. */
private object Space {
    val card = RoundedCornerShape(22.dp)
    val tile = RoundedCornerShape(15.dp)
    val tag = RoundedCornerShape(7.dp)
    val lift = 1.dp
    val touch = 48.dp
    val button = 50.dp
    val buttonMin = 154.dp
    val stamp = 46.dp
    val icon = 19.dp
    val smallIcon = 17.dp
    val tinyIcon = 15.dp
    val tiny = 2.dp
    val small = 6.dp
    val inline = 8.dp
    val label = 10.dp
    val inset = 12.dp
    val pad = 18.dp
    val section = 24.dp
}

/** Resolves the usable window after insets, including compact height and enlarged type. */
private class PageSize(width: Dp, height: Dp, val scale: Float) {
    val wide = width >= 700.dp
    val compact = height < 710.dp
    val sticky = height >= 460.dp && width >= 270.dp && height >= 340.dp * scale
    val gutter = when {
        wide -> 32.dp
        width < 366.dp -> 13.dp
        compact -> 15.dp
        else -> Space.pad
    }
    val pad = if (wide) 22.dp else gutter
    val gap = if (compact || width < 366.dp) Space.inset else 16.dp
    val intro = when {
        compact -> 126.dp
        wide -> 194.dp
        else -> 146.dp
    }
    val sourceWidth = if (wide) (width - gutter * 2 - Space.section) / 2.05f else width - gutter * 2
    val gridGap = if (compact) 7.dp else 9.dp
    val columns = when {
        sourceWidth >= 276.dp * scale -> 3
        sourceWidth >= 180.dp * scale -> 2
        else -> 1
    }
    val verticalIcons = sourceWidth / columns < 116.dp * scale
    val stackButtons = width < 300.dp * scale && !wide
}

/**
 * Shares navigation and model status across both screens. Only the page number and preview
 * switch survive recreation. The session owns all text and replaces it on every new request.
 */
@Composable
private fun AiPage(
    language: AiLanguage, action: AiAction?, state: AiState, onLanguage: (AiLanguage) -> Unit,
    onRetry: () -> Unit, onDownload: () -> Unit, onStop: () -> Unit, onCopy: (String) -> Unit,
    onReplace: ((String) -> Unit)?, onClose: () -> Unit, source: @Composable PageSize.() -> Unit,
) {
    val explanation = onReplace == null
    val suggestions = (state as? AiState.Done)?.suggestions.orEmpty()
    var page by rememberSaveable(language, action, state) { mutableIntStateOf(0) }
    val output = suggestions.getOrNull(page)?.takeIf { it.safe && it.plain.isNotBlank() }
    val target = remember { BringIntoViewRequester() }
    val scroll = rememberScrollState()
    val scale = LocalDensity.current.fontScale
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = dimensionResource(R.dimen.home_bound)).fillMaxSize()) {
            val size = PageSize(maxWidth, maxHeight, scale)
            val header: @Composable () -> Unit = { size.Navigation(explanation, language, onLanguage, onClose) }
            val footer: @Composable () -> Unit = {
                if (output != null) size.TransferBar(output.plain, onRetry, onCopy, onReplace)
            }
            val result: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier.bringIntoViewRequester(target).semantics { liveRegion = LiveRegionMode.Polite }) {
                    when {
                        output == null -> size.Status(state, explanation, onRetry, onDownload, onStop, onClose)
                        explanation -> Surface(Modifier.fillMaxWidth(), shape = Space.card, shadowElevation = Space.lift) {
                            Column(Modifier.padding(size.pad)) { AiFormatted(output, explanation = true) }
                        }
                        else -> size.Suggestion(output, action, page, suggestions.size, { page = it }, onRetry)
                    }
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (size.sticky) header()
                BoxWithConstraints(Modifier.weight(1f)) {
                    Column(Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min = maxHeight)) {
                        if (!size.sticky) header()
                        val body = Modifier.fillMaxWidth().padding(horizontal = size.gutter)
                            .padding(top = if (size.wide) size.gap else Space.tiny, bottom = size.gap)
                        val spacing = Arrangement.spacedBy(size.gap)
                        if (size.wide) {
                            Row(body, horizontalArrangement = Arrangement.spacedBy(Space.section)) {
                                Column(Modifier.weight(1f), verticalArrangement = spacing) { source(size) }
                                result(Modifier.weight(1.05f))
                            }
                        } else {
                            Column(body, verticalArrangement = spacing) {
                                source(size)
                                result(Modifier.fillMaxWidth())
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.fillMaxWidth().padding(horizontal = size.gutter).padding(bottom = size.gap),
                            horizontalArrangement = Arrangement.spacedBy(Space.small, if (size.wide) Alignment.End else Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically) {
                            val muted = MaterialTheme.colorScheme.onSurfaceVariant
                            Glyph(R.drawable.art_lock, Space.tinyIcon, muted)
                            Text(stringResource(if (explanation) R.string.ai_explain_footer else R.string.ai_footer),
                                color = muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!size.sticky) footer()
                    }
                }
                if (size.sticky) footer()
            }
            // Reveal off-screen results after a request, without chasing individual progress updates.
            LaunchedEffect(state::class, page, language, action) {
                if (state != AiState.Idle && state != AiState.Checking) target.bringIntoView()
            }
        }
    }
}

/** Maps the picker choice to a language-specific typeface for shared Han characters. */
private val AiLanguage.locales get() = LocaleList(when (this) {
    AiLanguage.ZH_CN -> "zh-CN"
    AiLanguage.ZH_TW -> "zh-TW"
    AiLanguage.JAPANESE -> "ja-JP"
    AiLanguage.ENGLISH -> "en"
})

/** Maps each supported language to the same label in the picker and its menu. */
private val AiLanguage.label: Int
    @StringRes get() = when (this) {
        AiLanguage.ZH_CN -> R.string.ai_explain_lang_zh_cn
        AiLanguage.ZH_TW -> R.string.ai_explain_lang_zh_tw
        AiLanguage.ENGLISH -> R.string.ai_explain_lang_en
        AiLanguage.JAPANESE -> R.string.ai_explain_lang_ja
    }

/** Wraps the language menu below the title when the chosen type scale needs more room. */
@Composable
private fun PageSize.Navigation(explanation: Boolean, language: AiLanguage, onLanguage: (AiLanguage) -> Unit, onClose: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val label = stringResource(if (explanation) R.string.ai_explain_language else R.string.ai_language)
    val current = stringResource(language.label)
    FlowRow(Modifier.fillMaxWidth().padding(start = gutter - Space.label, end = gutter,
        top = if (compact) Space.tiny else Space.small, bottom = if (compact) Space.small else Space.inset),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
            SettingsAction(R.drawable.art_back, if (explanation) R.string.ai_explain_close else R.string.ai_back, onClose)
            Text(stringResource(if (explanation) R.string.ai_explain_title else R.string.ai_title),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        }
        Box {
            Box(Modifier.heightIn(min = Space.touch).clip(CircleShape).settingsClick { open = true }
                .semantics { contentDescription = label; stateDescription = current }, contentAlignment = Alignment.Center) {
                Surface(shape = CircleShape, shadowElevation = Space.lift) {
                    Row(Modifier.padding(horizontal = Space.inset, vertical = Space.inline),
                        horizontalArrangement = Arrangement.spacedBy(Space.small), verticalAlignment = Alignment.CenterVertically) {
                        Glyph(R.drawable.art_globe, Space.smallIcon, colors.onSurfaceVariant)
                        Text(current, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Glyph(R.drawable.art_down, Space.tinyIcon)
                    }
                }
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.surface) {
                for (option in AiLanguage.entries) {
                    val active = option == language
                    DropdownMenuItem(
                        text = { Text(stringResource(option.label), color = if (active) colors.primary else colors.onSurface) },
                        modifier = Modifier.heightIn(min = Space.touch).semantics { selected = active },
                        trailingIcon = { if (active) Glyph(R.drawable.art_check, tint = colors.primary) },
                        onClick = { open = false; if (!active) onLanguage(option) },
                    )
                }
            }
        }
    }
}

/** Sizes the illustration to the text, leaving its right edge clear at ordinary type sizes. */
@Composable
private fun PageSize.SourceCard(explanation: Boolean, content: @Composable (Boolean) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = Space.card, shadowElevation = Space.lift) {
        Box(Modifier.heightIn(min = intro), contentAlignment = Alignment.CenterStart) {
            AiArtwork(explanation, Modifier.matchParentSize())
            Column(Modifier.fillMaxWidth().padding(if (wide) Space.pad else gutter),
                verticalArrangement = Arrangement.spacedBy(if (compact) Space.small else Space.label)) {
                content(scale >= 1.3f || sourceWidth < 280.dp)
            }
        }
    }
}

/** Highlights an exact occurrence in the supplied context while preserving the literal sentence. */
@Composable
private fun DictionaryEntry(request: AiExplainRequest, fullWidth: Boolean) {
    val green = colorResource(R.color.ai_green)
    val japanese = MaterialTheme.typography.bodyLarge.copy(localeList = AiLanguage.JAPANESE.locales)
    val titleWidth = if (fullWidth) 1f else .55f
    Text(request.word, Modifier.fillMaxWidth(titleWidth).semantics { heading() }, style = japanese,
        fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold)
    if (request.reading.isNotBlank() || request.pos.isNotBlank()) {
        FlowRow(Modifier.fillMaxWidth(titleWidth), horizontalArrangement = Arrangement.spacedBy(Space.label),
            itemVerticalAlignment = Alignment.CenterVertically) {
            if (request.reading.isNotBlank()) Text(request.reading, style = japanese, color = green)
            if (request.pos.isNotBlank()) Text(request.pos, Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = .72f), Space.tag)
                .padding(horizontal = Space.inline, vertical = Space.tiny), color = green,
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
    if (request.context.isNotBlank()) {
        val sentence = buildAnnotatedString {
            append(request.context)
            val start = request.context.indexOf(request.word)
            if (start >= 0) addStyle(SpanStyle(color = green, fontWeight = FontWeight.Bold), start, start + request.word.length)
        }
        Box(Modifier.fillMaxWidth(if (fullWidth) 1f else .88f)) {
            Text(sentence, Modifier.background(colorResource(R.color.ai_art_grove).copy(alpha = .8f), Space.tag),
                style = japanese, lineHeight = 25.sp)
        }
    }
}

/** Associates a writing action with its original line icon and translated name. */
private data class Tool(val action: AiAction, @StringRes val label: Int, @DrawableRes val icon: Int)

/** Keeps the same reading order as the keyboard tools, including when the grid wraps. */
private val tools = listOf(
    Tool(AiAction.PROOFREAD, R.string.ai_action_proofread, R.drawable.ai_proofread),
    Tool(AiAction.REPHRASE, R.string.ai_action_rephrase, R.drawable.art_edit),
    Tool(AiAction.PROFESSIONAL, R.string.ai_action_professional, R.drawable.ai_formal),
    Tool(AiAction.FRIENDLY, R.string.ai_action_friendly, R.drawable.art_emoji),
    Tool(AiAction.ELABORATE, R.string.ai_action_elaborate, R.drawable.ai_elaborate),
    Tool(AiAction.SHORTEN, R.string.ai_action_shorten, R.drawable.ai_shorten),
)

/** Adapts the six actions to the available column width without shrinking their labels. */
@Composable
private fun PageSize.ActionGrid(action: AiAction?, onAction: (AiAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(gridGap)) {
        Text(stringResource(R.string.ai_action), Modifier.semantics { heading() }, color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        tools.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                row.forEach { tool ->
                    val active = tool.action == action
                    val ink = if (active) colors.onPrimary else colors.onSurface
                    Surface(Modifier.weight(1f).fillMaxHeight(), shape = Space.tile, shadowElevation = Space.lift,
                        color = if (active) colors.primary else colors.surface, contentColor = ink) {
                        val hit = Modifier.selectable(active, role = Role.RadioButton) { onAction(tool.action) }
                            .heightIn(min = Space.touch).padding(horizontal = Space.tiny, vertical = Space.small)
                        val contents: @Composable () -> Unit = {
                            Glyph(tool.icon, Space.smallIcon, if (active) ink else colors.onSurfaceVariant)
                            Text(stringResource(tool.label), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                        }
                        if (verticalIcons) {
                            Column(hit, verticalArrangement = Arrangement.spacedBy(Space.tiny, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally) { contents() }
                        } else {
                            Row(hit, horizontalArrangement = Arrangement.spacedBy(Space.small, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically) { contents() }
                        }
                    }
                }
            }
        }
    }
}

/** Displays the same selected body as either native formatted text or its exact transfer string. */
@Composable
private fun PageSize.Suggestion(
    output: AiOutput, action: AiAction?, page: Int, count: Int, onPage: (Int) -> Unit, onRetry: () -> Unit,
) {
    var exact by rememberSaveable(action) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = colorResource(R.color.ai_accent)
    val title = when {
        exact -> R.string.ai_body
        action == AiAction.PROOFREAD -> R.string.ai_proof_suggestion
        else -> R.string.ai_suggestions
    }
    Surface(Modifier.fillMaxWidth(), shape = Space.card, shadowElevation = Space.lift) {
        Column(Modifier.padding(horizontal = pad, vertical = Space.inline)) {
            FlowRow(Modifier.fillMaxWidth().heightIn(min = Space.touch), horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.heightIn(min = Space.touch), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.inline)) {
                    Glyph(R.drawable.art_spark, tint = accent)
                    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyLarge,
                        color = accent, fontWeight = FontWeight.SemiBold)
                }
                if (count > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ onPage((page + count - 1) % count) }, Modifier.size(Space.touch)) {
                            Icon(painterResource(R.drawable.art_left), stringResource(R.string.ai_previous), Modifier.size(Space.smallIcon), tint = muted)
                        }
                        Text(stringResource(R.string.ai_page, page + 1, count), style = MaterialTheme.typography.bodySmall, color = muted)
                        IconButton({ onPage((page + 1) % count) }, Modifier.size(Space.touch)) {
                            Icon(painterResource(R.drawable.art_next), stringResource(R.string.ai_next), Modifier.size(Space.smallIcon), tint = muted)
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = Space.small, bottom = Space.inset)) {
                if (exact) Text(output.plain, style = MaterialTheme.typography.bodyLarge,
                    fontSize = 17.sp, lineHeight = 29.sp, fontWeight = FontWeight.Normal)
                else AiFormatted(output, explanation = false)
            }
            HorizontalDivider()
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PreviewAction(R.drawable.ai_regenerate, R.string.ai_regenerate, accent, onRetry)
                PreviewAction(if (exact) R.drawable.art_spark else R.drawable.ai_plain,
                    if (exact) R.string.ai_preview else R.string.ai_show_text, muted) { exact = !exact }
            }
        }
    }
}

/** Presents a low-emphasis action with a full-height touch target beneath the suggestion. */
@Composable
private fun PreviewAction(@DrawableRes icon: Int, @StringRes label: Int, tint: Color, onClick: () -> Unit) {
    Row(Modifier.clip(Space.tile).settingsClick(onClick).heightIn(min = Space.touch).padding(horizontal = Space.tiny),
        horizontalArrangement = Arrangement.spacedBy(Space.small), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, Space.smallIcon, tint)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = tint, fontWeight = FontWeight.SemiBold)
    }
}

/** Maps model errors to actionable messages without including any submitted text. */
private val AiFailure.message: Int
    @StringRes get() = when (this) {
        AiFailure.UNAVAILABLE -> R.string.ai_fail_unavailable
        AiFailure.BACKGROUND -> R.string.ai_fail_background
        AiFailure.BUSY -> R.string.ai_fail_busy
        AiFailure.QUOTA -> R.string.ai_fail_quota
        AiFailure.TOO_LONG -> R.string.ai_fail_too_long
        AiFailure.FILTERED -> R.string.ai_fail_filtered
        AiFailure.UNVERIFIED -> R.string.ai_fail_unverified
        AiFailure.CANCELLED -> R.string.ai_stopped
        AiFailure.FAILED -> R.string.ai_fail_failed
    }

/** Shows exactly one recovery action. Downloads always require a separate affirmative click. */
@Composable
private fun PageSize.Status(
    state: AiState, explanation: Boolean, onRetry: () -> Unit, onDownload: () -> Unit,
    onStop: () -> Unit, onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val close = if (explanation) R.string.ai_explain_close else R.string.ai_back
    val recovery = if (explanation) R.string.ai_explain_recovery else R.string.ai_unchanged
    val busy = state is AiState.Downloading || state == AiState.Working || state == AiState.Checking
    val title = when (state) {
        AiState.Idle -> if (explanation) R.string.ai_explain_working else R.string.ai_pick
        AiState.Checking -> R.string.ai_checking
        AiState.NeedsDownload -> R.string.ai_download_title
        is AiState.Downloading -> R.string.ai_downloading
        AiState.Working -> if (explanation) R.string.ai_explain_working else R.string.ai_working
        is AiState.Failed -> state.failure.message
        is AiState.Done -> when {
            state.suggestions.isNotEmpty() -> R.string.ai_fail_failed
            explanation -> R.string.ai_explain_empty
            else -> R.string.ai_no_change
        }
    }
    val detail = when (state) {
        AiState.Idle -> if (explanation) R.string.ai_keep_open else R.string.ai_pick_desc
        AiState.Checking -> null
        AiState.NeedsDownload -> R.string.ai_download_desc
        is AiState.Downloading -> R.string.ai_resume
        AiState.Working -> R.string.ai_keep_open
        is AiState.Failed -> if (state.failure == AiFailure.UNAVAILABLE) R.string.ai_offline_available else recovery
        is AiState.Done -> if (!explanation && state.suggestions.isEmpty()) R.string.ai_no_change_desc else recovery
    }
    val icon = when (state) {
        AiState.NeedsDownload, is AiState.Downloading -> R.drawable.art_download
        is AiState.Failed -> R.drawable.art_info
        is AiState.Done -> if (explanation || state.suggestions.isNotEmpty()) R.drawable.art_info else R.drawable.art_check
        else -> if (explanation) R.drawable.art_book else R.drawable.art_spark
    }
    Surface(Modifier.fillMaxWidth(), shape = Space.card, shadowElevation = Space.lift) {
        Column(Modifier.padding(horizontal = pad, vertical = Space.section), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.label)) {
            Box(Modifier.size(Space.stamp).background(colors.primaryContainer, Space.tile), contentAlignment = Alignment.Center) {
                Glyph(icon, Space.section, colorResource(R.color.ai_accent))
            }
            Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center)
            if (detail != null) Text(stringResource(detail), color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Normal, lineHeight = 24.sp)
            if (busy) KotomoProgress(fraction = (state as? AiState.Downloading)?.fraction)
            val (label, perform) = when {
                busy -> R.string.ai_cancel to onStop
                state == AiState.NeedsDownload -> R.string.ai_download to onDownload
                state is AiState.Failed && state.failure == AiFailure.UNAVAILABLE -> close to onClose
                state is AiState.Failed || state is AiState.Done -> R.string.ai_retry to onRetry
                else -> return@Column
            }
            PageButton(Modifier.widthIn(min = Space.buttonMin), label, null, false, perform)
        }
    }
}

/** Keeps transfer controls accessible above the system gestures and stacks them for large fonts. */
@Composable
private fun PageSize.TransferBar(text: String, onRetry: () -> Unit, onCopy: (String) -> Unit, onReplace: ((String) -> Unit)?) {
    val explanation = onReplace == null
    val buttons: @Composable (Modifier, Modifier) -> Unit = { secondary, primary ->
        if (onReplace == null) {
            PageButton(secondary, R.string.ai_explain_again, R.drawable.ai_regenerate, false, onRetry)
            PageButton(primary, R.string.ai_explain_copy, R.drawable.ai_copy, true) { onCopy(text) }
        } else {
            PageButton(secondary, R.string.ai_copy, R.drawable.ai_copy, false) { onCopy(text) }
            PageButton(primary, R.string.ai_replace_original, R.drawable.ai_replace, true) { onReplace(text) }
        }
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider()
        val area = Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = if (compact) Space.inline else Space.inset)
        when {
            stackButtons -> Column(area, verticalArrangement = Arrangement.spacedBy(Space.inline)) {
                buttons(Modifier.fillMaxWidth(), Modifier.fillMaxWidth())
            }
            wide -> Row(area, horizontalArrangement = Arrangement.spacedBy(Space.inset, Alignment.End)) {
                val button = Modifier.widthIn(min = Space.buttonMin)
                buttons(button, button)
            }
            else -> Row(area.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.inset)) {
                buttons(Modifier.weight(if (explanation) .78f else .63f).fillMaxHeight(), Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** Uses the same rounded primary and secondary actions for the footer and status cards. */
@Composable
private fun PageButton(modifier: Modifier, @StringRes label: Int, @DrawableRes icon: Int?, primary: Boolean, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = CircleShape, color = if (primary) colors.primary else colors.primaryContainer,
        contentColor = if (primary) colors.onPrimary else colorResource(R.color.ai_accent)) {
        Row(Modifier.settingsClick(action).heightIn(min = Space.button).padding(horizontal = Space.inset, vertical = Space.inline),
            horizontalArrangement = Arrangement.spacedBy(Space.inline, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Glyph(icon)
            Text(stringResource(label), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Draws a decorative line icon whose adjacent label already describes the action. */
@Composable
private fun Glyph(@DrawableRes icon: Int, size: Dp = Space.icon, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), null, Modifier.size(size), tint = tint)
}
