package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ai.TranslateException
import com.yuanzhe.kotomo.ai.TranslateFailure
import com.yuanzhe.kotomo.ai.TranslateLang
import com.yuanzhe.kotomo.ai.Translations
import com.yuanzhe.kotomo.settings.KotomoProgress
import com.yuanzhe.kotomo.settings.label
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps the two languages distinct without ever editing the supplied source text. */
internal data class TranslationPair(val source: TranslateLang, val target: TranslateLang = TranslateLang.defaultTarget(source)) {
    /** Swaps the current direction, including when a picker selects the other side. */
    fun swap() = TranslationPair(target, source)

    /** Applies one explicit correction to the inferred direction. */
    fun pick(from: Boolean, language: TranslateLang): TranslationPair = when {
        from && target == language || !from && source == language -> swap()
        from -> copy(source = language)
        else -> copy(target = language)
    }
}

/** Represents just one request. No downloaded model or old result is assumed to be usable. */
internal sealed interface TranslationPreview {
    data object Working : TranslationPreview
    data object Downloading : TranslationPreview
    data class Missing(val languages: Set<TranslateLang>) : TranslationPreview
    data class Done(val value: String) : TranslationPreview
    data class Failed(val reason: TranslateFailure) : TranslationPreview
}

/** Owns one in-memory translation between opening the panel and leaving its eligible field. */
internal class TranslationView(val text: String, private val scope: CoroutineScope) : AutoCloseable {
    private val client = Translations()
    private var request: Job? = null
    val reading = TranslationReading()
    var pair by mutableStateOf(TranslationPair(TranslateLang.guess(text)))
        private set
    var preview by mutableStateOf<TranslationPreview>(TranslationPreview.Working)
        private set

    init { run(emptySet()) }

    /** Resets only the translation scroll when starting a different direction. */
    fun change(next: TranslationPair) {
        if (pair == next) return
        pair = next
        reading.result = ScrollState(0)
        run(emptySet())
    }

    /** Cancels a late result and limits consent to the models listed by this particular preview. */
    fun run(consent: Set<TranslateLang>) {
        request?.cancel()
        preview = TranslationPreview.Working
        val (source, target) = pair
        request = scope.launch {
            preview = try {
                val missing = Translations.needs(source, target) - client.downloaded()
                if (missing.isNotEmpty() && !consent.containsAll(missing)) TranslationPreview.Missing(missing)
                else {
                    if (missing.isNotEmpty()) {
                        preview = TranslationPreview.Downloading
                        client.download(source, target)
                    }
                    preview = TranslationPreview.Working
                    val value = client.translate(text, source, target)
                    if (value.isBlank()) TranslationPreview.Failed(TranslateFailure.FAILED) else TranslationPreview.Done(value)
                }
            } catch (e: TranslateException) {
                TranslationPreview.Failed(e.failure)
            }
        }
    }

    /** Releases all ML Kit resources when the tools close. */
    override fun close() {
        request?.cancel()
        client.close()
    }
}

/** Names the in-window sheet above the reading panes. */
internal enum class TranslationSheet { SOURCE, TARGET, INFO }

/** Keeps reading state across input-view rebuilds, without saving text to an Android state bundle. */
internal class TranslationReading {
    val sheet = mutableStateOf<TranslationSheet?>(null)
    val original = ScrollState(0)
    var result = ScrollState(0)
}

/** Connects the preview to the current request, rejecting stale taps from a previous result. */
@Composable
internal fun TranslatePanel(view: TranslationView, onReplace: (String) -> Unit, onCopy: (String) -> Unit, onBack: () -> Unit) {
    val preview = view.preview
    TranslationContent(view.text, view.pair, preview, view::change,
        { if (view.preview === preview) view.run(it) }, { if (view.preview === preview) onReplace(it) },
        { if (view.preview === preview) onCopy(it) }, onBack, view.reading)
}

/** Reflows the same request and independent scroll positions when the keyboard width changes. */
@Composable
internal fun TranslationContent(
    text: String, pair: TranslationPair, preview: TranslationPreview, change: (TranslationPair) -> Unit,
    retry: (Set<TranslateLang>) -> Unit, replace: (String) -> Unit, copy: (String) -> Unit, back: () -> Unit,
    reading: TranslationReading = remember { TranslationReading() },
) {
    var sheet by reading.sheet
    val scale = LocalDensity.current.fontScale
    val large = scale >= PanelSize.LARGE_FONT
    val ink = kbColor(R.color.kb_ink)
    val accent = kbColor(R.color.kb_accent)
    val muted = kbColor(R.color.kb_ink_secondary)
    val local = stringResource(R.string.panel_local)
    val missing = (preview as? TranslationPreview.Missing)?.languages
    val notice = missing?.let { models ->
        val names = models.map { stringResource(it.label) }.joinToString(" / ")
        stringResource(R.string.panel_models, names)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(kbColor(R.color.kb_background))) {
        val wide = maxWidth >= PanelSize.wide
        val tall = maxHeight >= 240.dp
        val withLabels = maxWidth >= PanelSize.expanded && !large
        val compact = !wide && (large || maxWidth < 375.dp)
        val localLabel = !large && maxWidth >= 370.dp
        Column(Modifier.fillMaxSize().then(if (sheet != null) Modifier.clearAndSetSemantics {} else Modifier)) {
            PanelBar(withLabels, back) {
                if (withLabels) Row(Modifier.width(128.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PanelSize.gap)) {
                    PanelGlyph(R.drawable.art_lang)
                    Text(stringResource(R.string.tool_translate), color = ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                LanguageChoice(pair.source, true, Modifier.weight(1f)) { sheet = TranslationSheet.SOURCE }
                PanelIcon(R.drawable.ic_panel_swap, stringResource(R.string.panel_swap), tint = accent,
                    modifier = Modifier.clip(PanelSize.action).background(kbColor(R.color.kb_key))) { change(pair.swap()) }
                LanguageChoice(pair.target, false, Modifier.weight(1f)) { sheet = TranslationSheet.TARGET }
            }
            if (missing != null && notice != null && (!tall || large || !wide)) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(PanelSize.inset),
                    verticalArrangement = Arrangement.spacedBy(PanelSize.inset)) {
                    Text(notice, color = ink, fontSize = 15.sp)
                    TransferButton(R.string.ai_download, R.drawable.art_download, true, Modifier.fillMaxWidth()) { retry(missing) }
                    Text(text, color = muted, fontSize = 15.sp)
                }
            } else {
                val sourcePane: @Composable (Modifier) -> Unit = { modifier ->
                    ReadingPane(modifier, false, wide && tall, reading.original) { Text(text, fontSize = 16.sp, color = ink) }
                }
                val targetPane: @Composable (Modifier) -> Unit = { modifier ->
                    ReadingPane(modifier, true, wide && tall, reading.result) {
                        when (preview) {
                            is TranslationPreview.Done -> Text(preview.value, color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            is TranslationPreview.Missing -> Text(notice.orEmpty(), fontSize = 14.sp, color = ink)
                            is TranslationPreview.Failed -> Text(stringResource(if (preview.reason == TranslateFailure.DOWNLOAD)
                                R.string.translate_fail_download else R.string.translate_fail), fontSize = 14.sp, color = ink)
                            else -> {
                                Text(stringResource(if (preview == TranslationPreview.Downloading) R.string.translate_downloading
                                    else R.string.panel_working), fontSize = 14.sp, color = muted)
                                KotomoProgress(color = accent, track = kbColor(R.color.kb_key_function))
                            }
                        }
                    }
                }
                val reading = Modifier.weight(1f).fillMaxWidth().padding(horizontal = PanelSize.inset, vertical = PanelSize.small)
                if (wide) Row(reading, horizontalArrangement = Arrangement.spacedBy(PanelSize.inset)) {
                    sourcePane(Modifier.weight(1f).fillMaxHeight())
                    targetPane(Modifier.weight(1f).fillMaxHeight())
                } else Column(reading, verticalArrangement = Arrangement.spacedBy(PanelSize.gap)) {
                    sourcePane(Modifier.weight(if (large) 1f else .8f).fillMaxWidth())
                    targetPane(Modifier.weight(1f).fillMaxWidth())
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = PanelSize.inset, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(PanelSize.gap), verticalAlignment = Alignment.CenterVertically) {
                    PanelIcon(R.drawable.art_shield, local, showLabel = localLabel, tint = muted) { sheet = TranslationSheet.INFO }
                    Spacer(Modifier.weight(1f))
                    when (preview) {
                        is TranslationPreview.Done -> {
                            TransferButton(R.string.ai_copy, R.drawable.ai_copy, false, Modifier, compact) { copy(preview.value) }
                            TransferButton(R.string.ai_replace, R.drawable.ai_replace, true, Modifier, compact,
                                enabled = preview.value != text && preview.value.isNotBlank()) { replace(preview.value) }
                        }
                        is TranslationPreview.Missing -> TransferButton(R.string.ai_download, R.drawable.art_download, true, Modifier) { retry(preview.languages) }
                        is TranslationPreview.Failed -> TransferButton(R.string.ai_retry, R.drawable.art_refresh, true, Modifier) { retry(emptySet()) }
                        else -> TransferButton(R.string.ai_cancel, R.drawable.art_x, false, Modifier, compact, onClick = back)
                    }
                }
            }
        }
        sheet?.let { current ->
            val from = current == TranslationSheet.SOURCE
            val title = if (current == TranslationSheet.INFO) local else stringResource(if (from) R.string.translate_from else R.string.translate_to)
            PanelSheet(title, { sheet = null }) {
                if (current == TranslationSheet.INFO) {
                    Text(stringResource(R.string.ai_note_translate), color = ink, fontSize = 15.sp, modifier = Modifier.padding(PanelSize.inset))
                } else TranslateLang.entries.forEach { language ->
                    PanelOption(stringResource(language.label), language == if (from) pair.source else pair.target) {
                        sheet = null
                        change(pair.pick(from, language))
                    }
                }
            }
        }
    }
}

/** Combines the endpoint and language in one accessibility label, even on a narrow keyboard. */
@Composable
private fun LanguageChoice(language: TranslateLang, from: Boolean, modifier: Modifier, open: () -> Unit) {
    val label = stringResource(language.label)
    val direction = stringResource(if (from) R.string.translate_from else R.string.translate_to)
    val color = kbColor(if (from) R.color.kb_ink else R.color.kb_accent)
    Box(modifier.fillMaxHeight().clip(PanelSize.radius).clickable(role = Role.Button, onClick = open)
        .semantics { contentDescription = "$direction $label" }, contentAlignment = Alignment.Center) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
            PanelGlyph(R.drawable.art_down, color, 16.dp)
        }
    }
}

/** Separates the label from the scrollable, literal text of one side of the translation. */
@Composable
private fun ReadingPane(modifier: Modifier, result: Boolean, stacked: Boolean, scroll: ScrollState, content: @Composable ColumnScope.() -> Unit) {
    val paper = kbColor(R.color.kb_key)
    val label: @Composable () -> Unit = {
        Text(stringResource(if (result) R.string.panel_result else R.string.ai_original),
            color = kbColor(if (result) R.color.kb_accent else R.color.kb_ink_secondary), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
    val surface = modifier.clip(PanelSize.radius).background(if (result) paper else paper.copy(alpha = .62f))
        .padding(horizontal = PanelSize.inset, vertical = PanelSize.gap)
    if (stacked) Column(surface, verticalArrangement = Arrangement.spacedBy(PanelSize.small)) {
        label()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), content = content)
    } else Row(surface, horizontalArrangement = Arrangement.spacedBy(PanelSize.gap)) {
        if (LocalDensity.current.fontScale < PanelSize.LARGE_FONT) label()
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(scroll), content = content)
    }
}

/** Keeps the paired transfer buttons reachable even when only their icons fit. */
@Composable
private fun TransferButton(title: Int, icon: Int, primary: Boolean, modifier: Modifier, compact: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit) {
    val color = kbColor(if (primary) R.color.kb_on_accent else R.color.kb_on_accent_container)
    val label = stringResource(title)
    val iconsOnly = compact && LocalDensity.current.fontScale >= PanelSize.LARGE_FONT
    Row(modifier.height(dimensionResource(R.dimen.panel_touch)).widthIn(min = if (compact) 64.dp else 92.dp)
        .clip(PanelSize.action).background(kbColor(if (primary) R.color.kb_accent else R.color.kb_key).copy(alpha = if (enabled) 1f else .46f))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = PanelSize.inset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PanelSize.gap, Alignment.CenterHorizontally)) {
        if (!compact || iconsOnly) PanelGlyph(icon, color, label = label.takeIf { iconsOnly })
        if (!iconsOnly) Text(label, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
    }
}
