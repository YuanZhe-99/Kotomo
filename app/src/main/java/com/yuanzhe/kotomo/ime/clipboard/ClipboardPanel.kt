package com.yuanzhe.kotomo.ime.clipboard

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.PanelBar
import com.yuanzhe.kotomo.ime.PanelGlyph
import com.yuanzhe.kotomo.ime.PanelIcon
import com.yuanzhe.kotomo.ime.PanelOption
import com.yuanzhe.kotomo.ime.PanelSheet
import com.yuanzhe.kotomo.ime.PanelSize
import com.yuanzhe.kotomo.ime.PanelSwitch
import com.yuanzhe.kotomo.ime.PanelTab
import com.yuanzhe.kotomo.ime.kbColor

/** One tab of the clipboard panel and which items it lists. */
internal enum class Tab(@StringRes val label: Int, @StringRes val empty: Int, val shows: (Clip) -> Boolean) {
    ALL(R.string.clip_tab_all, R.string.clip_empty_all, { true }),
    PINNED(R.string.clip_tab_pinned, R.string.clip_empty_pinned, { it.kept }),
    CODES(R.string.clip_tab_codes, R.string.clip_empty_codes, { it.kind == ClipKind.CODE }),
    IMAGES(R.string.clip_tab_images, R.string.clip_empty_images, { it.isImage }),
}

/** Retains category, menu identity and scroll anchors without retaining any clipboard content. */
internal class ClipboardView {
    val category = mutableStateOf(Tab.ALL)
    val menu = mutableStateOf<Long?>(null)
    val privacyOpen = mutableStateOf(false)
    val categoriesOpen = mutableStateOf(false)
    val positions = Tab.entries.associateWith { LazyGridState() }
    val now = System.currentTimeMillis()
}

/** How long ago an item was copied, as the panel words it. */
internal sealed interface Ago {
    data object JustNow : Ago
    data class Minutes(val n: Int) : Ago
    data class Hours(val n: Int) : Ago
    data object Yesterday : Ago
    data class Days(val n: Int) : Ago

    companion object {
        /** Buckets elapsed UTC time, treating future timestamps as just now after a clock change. */
        fun of(nowUtcMs: Long, thenUtcMs: Long): Ago {
            val minutes = (nowUtcMs - thenUtcMs) / 60_000
            return when {
                minutes < 1 -> JustNow
                minutes < 60 -> Minutes(minutes.toInt())
                minutes < 24 * 60 -> Hours((minutes / 60).toInt())
                minutes < 48 * 60 -> Yesterday
                else -> Days((minutes / (24 * 60)).toInt())
            }
        }
    }
}

/** Converts a dimension token to a text size, keeping sp tokens' font scaling. */
@Composable
internal fun Dp.asText(): TextUnit = with(LocalDensity.current) { toSp() }

/** Chooses a readable column count for the actual keyboard width, including floating keyboards. */
internal fun clipColumns(width: Dp, scale: Float): Int {
    val normal = when {
        width >= PanelSize.expanded -> 4
        width >= PanelSize.wide -> 3
        width >= 300.dp -> 2
        else -> 1
    }
    return if (scale < PanelSize.LARGE_FONT) normal else (normal / 2).coerceAtLeast(1)
}

/** Uses the whole keyboard under one category row. Only explicit taps paste or change history. */
@Composable
internal fun ClipboardPanel(
    history: State<List<Clip>>, retentionDays: Int, recording: Boolean,
    onPaste: (String) -> Unit, onPin: (Clip, Boolean) -> Unit, onDelete: (Clip) -> Unit,
    onBack: () -> Unit, onManage: () -> Unit, appExcluded: Boolean?, onExclude: (Boolean) -> Unit,
    onPasteImage: (Clip) -> Unit, loadThumb: suspend (Clip, Int) -> Bitmap?,
    view: ClipboardView, @StringRes privateReason: Int = R.string.panel_private,
) {
    var tab by view.category
    var actions by view.menu
    var privacy by view.privacyOpen
    var categories by view.categoriesOpen
    val clips = history.value
    val items = remember(tab, clips) { clips.filter(tab.shows) }
    val active = items.firstOrNull { it.id == actions }
    val paused = when {
        !recording -> R.string.clip_footer_off
        appExcluded == null -> privateReason
        appExcluded -> R.string.clip_footer_app_off
        else -> null
    }
    val scale = LocalDensity.current.fontScale
    val ink = kbColor(R.color.kb_ink)
    BoxWithConstraints(Modifier.fillMaxSize().background(kbColor(R.color.kb_background))) {
        val wide = maxWidth >= PanelSize.wide
        val labels = maxWidth >= PanelSize.expanded && scale < PanelSize.LARGE_FONT
        val columns = clipColumns(maxWidth, scale)
        val manageLabel = paused != null || (maxWidth >= 380.dp && scale < PanelSize.LARGE_FONT)
        val modal = privacy || categories || active != null
        Column(Modifier.fillMaxSize().then(if (modal) Modifier.clearAndSetSemantics {} else Modifier)) {
            PanelBar(labels, onBack) {
                if (labels) {
                    PanelGlyph(R.drawable.art_clip)
                    Text(stringResource(R.string.tool_clipboard), Modifier.padding(horizontal = PanelSize.inset),
                        color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Categories(tab, Modifier.weight(1f), { tab = it }, { categories = true })
                val name = stringResource(R.string.panel_privacy)
                PanelIcon(if (paused != null) R.drawable.ic_panel_private else R.drawable.art_shield,
                    stringResource(if (paused != null) R.string.panel_paused else R.string.clip_manage),
                    Modifier.semantics { contentDescription = name }, showLabel = manageLabel,
                    tint = kbColor(R.color.kb_on_accent_container)) { privacy = true }
            }
            if (items.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(PanelSize.inset), contentAlignment = Alignment.Center) {
                    Text(stringResource(paused ?: tab.empty), color = kbColor(R.color.kb_ink_secondary), fontSize = 15.sp)
                }
            } else {
                val spacing = Arrangement.spacedBy(PanelSize.gap)
                val height = if (scale >= PanelSize.LARGE_FONT) 136.dp else if (wide) 66.dp else 74.dp
                LazyVerticalGrid(GridCells.Fixed(columns), state = view.positions.getValue(tab),
                    contentPadding = PaddingValues(horizontal = PanelSize.inset, vertical = PanelSize.small),
                    horizontalArrangement = spacing, verticalArrangement = spacing) {
                    items(items, key = { it.id }) { clip ->
                        Card(clip, view.now, height, loadThumb,
                            onClick = { if (clip.isImage) onPasteImage(clip) else onPaste(clip.code?.value ?: clip.text) },
                            onLongClick = { actions = clip.id })
                    }
                }
            }
        }
        when {
            privacy -> PanelSheet(stringResource(R.string.panel_privacy), { privacy = false }) {
                if (paused != null) Text(stringResource(paused), color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.panel_retention, pluralStringResource(R.plurals.clip_kept_days, retentionDays, retentionDays)),
                    Modifier.padding(vertical = PanelSize.gap), color = kbColor(R.color.kb_ink_secondary), fontSize = 14.sp)
                if (recording && appExcluded != null) PanelSwitch(stringResource(R.string.clip_app_exclude),
                    stringResource(R.string.panel_excluded), appExcluded, change = onExclude)
                PanelOption(stringResource(R.string.clip_manage), onClick = onManage)
            }
            categories -> PanelSheet(stringResource(R.string.tool_clipboard), { categories = false }) {
                Tab.entries.forEach { choice ->
                    PanelOption(stringResource(choice.label), choice == tab) { tab = choice; categories = false }
                }
            }
            active != null -> {
                val summary = active.image?.let { img -> "${stringResource(R.string.clip_tag_image)} · ${img.width}×${img.height}" }
                    ?: active.text.lineSequence().first().trim()
                PanelSheet(summary, { actions = null }) {
                    PanelOption(stringResource(if (active.pinned) R.string.clip_unpin else R.string.clip_pin)) {
                        actions = null
                        onPin(active, !active.pinned)
                    }
                    if (active.code != null && active.code.value != active.text.trim()) {
                        PanelOption(stringResource(R.string.clip_paste_all)) { actions = null; onPaste(active.text) }
                    }
                    PanelOption(stringResource(R.string.clip_delete)) { actions = null; onDelete(active) }
                }
            }
        }
    }
}

/** Measures translated labels before choosing between a complete tab row and one category picker. */
@Composable
private fun Categories(tab: Tab, modifier: Modifier, select: (Tab) -> Unit, open: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val hit = dimensionResource(R.dimen.panel_touch)
    val density = LocalDensity.current
    val labels = Tab.entries.map { stringResource(it.label) }
    val widths = remember(density, labels, measurer) {
        labels.map { title ->
            val size = measurer.measure(title, TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold)).size
            with(density) { (size.width.toDp() + PanelSize.gap).coerceAtLeast(hit) }
        }
    }
    BoxWithConstraints(modifier) {
        val needed = widths.reduce(Dp::plus)
        val extra = (maxWidth - needed) / widths.size
        if (needed <= maxWidth) {
            Row {
                Tab.entries.forEachIndexed { i, item ->
                    PanelTab(labels[i], item == tab, Modifier.width(widths[i] + extra)) { select(item) }
                }
            }
        } else PanelIcon(R.drawable.art_down, stringResource(tab.label), showLabel = true, tint = kbColor(R.color.kb_accent), onClick = open)
    }
}

/** Formats elapsed time relative to opening this panel, without a periodic timer. */
@Composable
private fun timeOf(clip: Clip, now: Long): String = when (val ago = Ago.of(now, clip.timeUtcMs)) {
    Ago.JustNow -> stringResource(R.string.clip_time_now)
    is Ago.Minutes -> pluralStringResource(R.plurals.clip_time_minutes, ago.n, ago.n)
    is Ago.Hours -> pluralStringResource(R.plurals.clip_time_hours, ago.n, ago.n)
    Ago.Yesterday -> stringResource(R.string.clip_time_yesterday)
    is Ago.Days -> pluralStringResource(R.plurals.clip_time_days, ago.n, ago.n)
}

/** Gives the primary paste value priority over metadata and loads only visible image thumbnails. */
@Composable
private fun Card(clip: Clip, now: Long, height: Dp, loadThumb: suspend (Clip, Int) -> Bitmap?, onClick: () -> Unit, onLongClick: () -> Unit) {
    val secondary = kbColor(R.color.kb_ink_secondary)
    val accent = kbColor(R.color.kb_on_accent_container)
    val kindColor = when {
        clip.phrase -> kbColor(R.color.clip_on_tag_phrase)
        clip.kind == ClipKind.TEXT -> secondary
        else -> accent
    }
    val tag = if (clip.phrase) R.string.clip_tag_phrase else when (clip.kind) {
        ClipKind.LINK -> R.string.clip_tag_link
        ClipKind.ADDRESS -> R.string.clip_tag_address
        ClipKind.PHONE -> R.string.clip_tag_phone
        ClipKind.CODE -> R.string.clip_tag_code
        ClipKind.IMAGE -> R.string.clip_tag_image
        ClipKind.TEXT -> R.string.clip_filter_text
    }
    Column(Modifier.fillMaxWidth().height(height).clip(PanelSize.radius).background(kbColor(R.color.kb_key))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = stringResource(R.string.clip_actions))
        .padding(horizontal = PanelSize.inset, vertical = PanelSize.small), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PanelSize.gap)) {
            val glyph = when {
                clip.phrase -> R.drawable.art_bookmark
                clip.kind == ClipKind.PHONE -> R.drawable.art_phone
                clip.kind == ClipKind.LINK -> R.drawable.art_globe
                clip.kind == ClipKind.IMAGE -> R.drawable.ic_clip_image
                clip.kind == ClipKind.CODE -> R.drawable.art_lock
                clip.kind == ClipKind.ADDRESS -> R.drawable.ic_clip_location
                else -> R.drawable.art_list
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                PanelGlyph(glyph, kindColor, 13.dp)
                Text(stringResource(tag), color = kindColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(timeOf(clip, now), Modifier.weight(1f), fontSize = 11.sp, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (clip.pinned) PanelGlyph(R.drawable.ic_clip_pin, accent, 14.dp, stringResource(R.string.clip_pinned))
        }
        val code = clip.code
        when {
            clip.isImage -> {
                val px = with(LocalDensity.current) { 160.dp.roundToPx() }
                val bitmap by produceState<Bitmap?>(null, clip.image?.file, px) { value = loadThumb(clip, px) }
                Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(dimensionResource(R.dimen.clip_thumb_radius)))
                    .background(kbColor(R.color.kb_background))) {
                    bitmap?.let { Image(it.asImageBitmap(), stringResource(R.string.clip_tag_image), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
            }
            code != null -> {
                Text(code.value, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = accent, maxLines = 1)
                if (code.context.isNotEmpty()) Text(code.context, fontSize = 11.sp, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            else -> Text(clip.text, fontSize = 15.sp, lineHeight = 18.sp, color = kbColor(R.color.kb_ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
