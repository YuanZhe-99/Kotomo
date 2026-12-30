package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R

/** Shared geometry for the keyboard-height tool surfaces, measured inside the IME window. */
internal object PanelSize {
    val wide = 600.dp
    val expanded = 760.dp
    val inset = 10.dp
    val gap = 6.dp
    val small = 4.dp
    val icon = 22.dp
    val radius = RoundedCornerShape(14.dp)
    val action = RoundedCornerShape(18.dp)
    const val LARGE_FONT = 1.35f
}

/** Fits the panel controls and a persistent return target into the existing candidate row. */
@Composable
internal fun PanelBar(showLabel: Boolean, onBack: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().height(dimensionResource(R.dimen.bar_height))) {
        Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = PanelSize.small), verticalAlignment = Alignment.CenterVertically) {
            content()
            PanelIcon(R.drawable.art_keyboard, stringResource(R.string.clip_back), showLabel = showLabel, onClick = onBack)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(kbColor(R.color.kb_ink_secondary).copy(alpha = .18f)))
    }
}

/** Draws a keyboard palette icon. Its parent supplies the description for a labelled control. */
@Composable
internal fun PanelGlyph(icon: Int, color: Color = kbColor(R.color.kb_ink), size: Dp = PanelSize.icon, label: String? = null) {
    Image(painterResource(icon), label, Modifier.size(size), colorFilter = ColorFilter.tint(color))
}

/** Keeps the icon's full accessible name when its label would crowd the other actions. */
@Composable
internal fun PanelIcon(icon: Int, label: String, modifier: Modifier = Modifier, showLabel: Boolean = false,
    tint: Color = kbColor(R.color.kb_ink), onClick: () -> Unit) {
    val hit = dimensionResource(R.dimen.panel_touch)
    Row(modifier.sizeIn(minWidth = hit, minHeight = hit).clip(PanelSize.radius)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = PanelSize.small),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        PanelGlyph(icon, tint, label = label.takeUnless { showLabel })
        if (showLabel) Text(label, Modifier.padding(start = PanelSize.small), fontSize = 14.sp,
            fontWeight = FontWeight.Medium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Marks the active page with an underline, weight and accessibility selection. */
@Composable
internal fun PanelTab(title: String, active: Boolean, modifier: Modifier, select: () -> Unit) {
    val accent = kbColor(R.color.kb_accent)
    Box(modifier.sizeIn(minHeight = dimensionResource(R.dimen.panel_touch), minWidth = dimensionResource(R.dimen.panel_touch))
        .selectable(active, role = Role.Tab, onClick = select), contentAlignment = Alignment.Center) {
        Text(title, fontSize = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) accent else kbColor(R.color.kb_ink_secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (active) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(.75f).height(3.dp).background(accent, PanelSize.radius))
    }
}

/** Presents a switch and its scope as one accessible control, allowing the explanation to wrap. */
@Composable
internal fun PanelSwitch(title: String, detail: String, checked: Boolean, global: Boolean = false, change: (Boolean) -> Unit) {
    val accent = kbColor(R.color.kb_accent)
    val muted = kbColor(R.color.kb_ink_secondary)
    Row(Modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.panel_touch)).clip(PanelSize.radius)
        .background(if (global) Color.Transparent else kbColor(R.color.kb_key))
        .toggleable(checked, role = Role.Switch, onValueChange = change).padding(horizontal = PanelSize.inset, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PanelSize.gap)) {
        if (global) PanelGlyph(R.drawable.ic_panel_private, accent)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = kbColor(R.color.kb_ink), fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 12.sp, color = muted)
        }
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = accent,
            checkedThumbColor = kbColor(R.color.kb_on_accent), uncheckedTrackColor = kbColor(R.color.kb_key_function),
            uncheckedThumbColor = muted, uncheckedBorderColor = Color.Transparent))
    }
}

/** Keeps choices in the IME window, with a fixed close button even at twice the text size. */
@Composable
internal fun PanelSheet(title: String, close: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .32f)).clickable(onClick = close))
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(PanelSize.action).background(kbColor(R.color.kb_key))
            .semantics { paneTitle = title }.clickable(enabled = false) {}.padding(horizontal = PanelSize.inset)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = kbColor(R.color.kb_ink), fontWeight = FontWeight.Bold,
                    fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PanelIcon(R.drawable.art_x, stringResource(R.string.panel_close), onClick = close)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = PanelSize.gap), content = body)
        }
    }
}

/** Shows a full-width menu item with a check mark on the current choice. */
@Composable
internal fun PanelOption(label: String, active: Boolean = false, onClick: () -> Unit) {
    val ink = kbColor(if (active) R.color.kb_on_accent_container else R.color.kb_ink)
    Row(Modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.panel_touch)).clip(PanelSize.radius)
        .background(if (active) kbColor(R.color.kb_accent_container) else Color.Transparent)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = PanelSize.inset), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = ink, fontSize = 16.sp, textAlign = TextAlign.Start)
        if (active) PanelGlyph(R.drawable.art_check, ink)
    }
}
