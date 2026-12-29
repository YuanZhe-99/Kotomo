package com.yuanzhe.kotomo.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.Lang

/** Design measurements shared by the shelf, book details and personal entries. */
internal object Shelf {
    val gutter = 17.dp
    val pad = 15.dp
    val gap = 12.dp
    val small = 6.dp
    val tiny = 3.dp
    val heading = 21.sp
    val title = 16.sp
    val body = 15.sp
    val label = 13.sp
    val caption = 12.sp
    val touch = 48.dp
    val row = 80.dp
    val icon = 21.dp
    val smallIcon = 17.dp
    val card = RoundedCornerShape(20.dp)
    val field = RoundedCornerShape(16.dp)
    val cover = 43.dp
    val coverInset = pad + cover + gap
    val elevation = 1.dp
    val banner = 144.dp
    val bannerPad = 21.dp
    val action = 37.dp
    val mini = 32.dp
    val actionPad = 16.dp
    val narrow = 320.dp
    val textLight = Color(0xff1a2e69)
    val textDark = Color(0xfff0f3ff)
    val subLight = Color(0xff4b6198)
    val subDark = Color(0xffc3d0f4)
    val heroLight = Color(0xffe5ecff)
    val heroDark = Color(0xff253763)
    val heroEnd = Color(0xffd6e0fc)
    val heroEndDark = Color(0xff304471)
}

/** Uses compact tab names when a full label would wrap, keeping the full name for accessibility. */
@Composable
internal fun CatalogHeader(@StringRes title: Int, back: (() -> Unit)?, tab: Int?, searching: Boolean,
    search: () -> Unit, options: () -> Unit, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = Shelf.row - Shelf.pad).padding(horizontal = Shelf.small),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(onClick = back) {
            Icon(painterResource(R.drawable.art_back), stringResource(R.string.nav_back), tint = colors.onSurface)
        }
        Text(stringResource(title), Modifier.weight(1f).padding(start = if (back == null) Shelf.gap else 0.dp).semantics { heading() },
            color = colors.onSurface, fontSize = Shelf.heading, fontWeight = FontWeight.Bold)
        if (tab == 0) IconButton(onClick = search) {
            Icon(painterResource(if (searching) R.drawable.art_x else R.drawable.art_search),
                stringResource(if (searching) R.string.dict_cancel else R.string.dict_search), tint = colors.onSurface)
        }
        if (tab != null) IconButton(onClick = options) {
            Icon(painterResource(R.drawable.art_gear), stringResource(R.string.packs_settings), tint = colors.onSurface)
        }
    }
    if (tab == null) return
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Shelf.gutter)) {
        val measure = rememberTextMeasurer()
        val labels = listOf(R.string.packs_installed, R.string.dict_online, R.string.dict_custom)
        val compact = listOf(R.string.catalog_tab_installed, R.string.catalog_tab_get, R.string.catalog_tab_mine)
        val available = with(LocalDensity.current) { (maxWidth / labels.size - Shelf.tiny * 2).roundToPx() }
        val style = LocalTextStyle.current.copy(fontSize = Shelf.body, fontWeight = FontWeight.Bold)
        HorizontalDivider(Modifier.align(Alignment.BottomCenter), color = colors.outlineVariant)
        Row(Modifier.selectableGroup().height(IntrinsicSize.Min)) {
            labels.forEachIndexed { index, res ->
                val active = index == tab
                val full = stringResource(res)
                val shorten = measure.measure(full, style, softWrap = false).size.width > available
                Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = Shelf.touch)
                    .semantics { if (shorten) contentDescription = full }
                    .selectable(active, role = Role.Tab) { select(index) }, contentAlignment = Alignment.Center) {
                    Column(Modifier.width(IntrinsicSize.Max).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.weight(1f).padding(horizontal = Shelf.tiny, vertical = Shelf.small), contentAlignment = Alignment.Center) {
                            Text(if (shorten) stringResource(compact[index]) else full, textAlign = TextAlign.Center, fontSize = Shelf.body,
                                color = if (active) colors.primary else colors.onSurfaceVariant,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                        }
                        Spacer(Modifier.fillMaxWidth().height(Shelf.tiny).background(if (active) colors.primary else Color.Transparent, CircleShape))
                    }
                }
            }
        }
    }
}

/** Places the original hills and book below the text and lets a large title expand vertically. */
@Composable
internal fun CatalogBanner(title: String, detail: String, @DrawableRes icon: Int, @StringRes action: Int,
    enabled: Boolean = true, onClick: () -> Unit) {
    val dark = LocalSettingsDark.current
    val colors = MaterialTheme.colorScheme
    val gradient = Brush.linearGradient(if (dark) listOf(Shelf.heroDark, Shelf.heroEndDark) else listOf(Shelf.heroLight, Shelf.heroEnd))
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = Shelf.banner).clip(Shelf.card).background(gradient),
        contentAlignment = Alignment.CenterStart) {
        val large = LocalDensity.current.fontScale > 1.35f || maxWidth < Shelf.narrow
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomEnd) {
            Image(painterResource(R.drawable.art_hills), null, Modifier.fillMaxWidth(.68f).fillMaxHeight(),
                contentScale = ContentScale.FillBounds, alpha = if (dark) .30f else 1f)
            Image(painterResource(R.drawable.art_books), null, Modifier.fillMaxWidth(if (large) .28f else .49f)
                .heightIn(max = Shelf.banner).padding(bottom = Shelf.small), contentScale = ContentScale.Fit,
                alignment = Alignment.BottomEnd, alpha = if (dark) .92f else 1f)
        }
        Column(Modifier.fillMaxWidth(if (large) .75f else .59f).padding(start = Shelf.bannerPad, top = Shelf.bannerPad, bottom = Shelf.bannerPad)) {
            Text(title, fontSize = Shelf.heading, fontWeight = FontWeight.Bold, color = if (dark) Shelf.textDark else Shelf.textLight)
            Text(detail, Modifier.padding(top = Shelf.small, bottom = Shelf.pad), fontSize = Shelf.label,
                fontWeight = FontWeight.Medium, color = if (dark) Shelf.subDark else Shelf.subLight)
            Row(Modifier.clip(CircleShape).background(colors.primary.copy(alpha = if (enabled) 1f else .55f))
                .clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = Shelf.action)
                .padding(horizontal = Shelf.actionPad, vertical = Shelf.small), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Shelf.small)) {
                Icon(painterResource(icon), null, Modifier.size(Shelf.smallIcon), tint = colors.onPrimary)
                Text(stringResource(action), color = colors.onPrimary, fontSize = Shelf.label, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Draws a rounded, elevated group without inserting gaps between its rows. */
@Composable
internal fun ShelfCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().shadow(Shelf.elevation, Shelf.card).background(MaterialTheme.colorScheme.surface), content = content)
}

/** Names a group, with an optional count and adjacent action. */
@Composable
internal fun ShelfHeading(@StringRes title: Int, count: Int? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = Shelf.small, end = Shelf.small, top = Shelf.gap).heightIn(min = Shelf.touch),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.small)) {
            Text(stringResource(title), Modifier.weight(1f, false).semantics { heading() }, color = MaterialTheme.colorScheme.onSurface,
                fontSize = Shelf.title, fontWeight = FontWeight.Bold)
            if (count != null) Text(count.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = Shelf.label)
        }
        trailing()
    }
}

/** Provides a compact icon and text action for group headings and personal shortcuts. */
@Composable
internal fun ShelfAction(@DrawableRes icon: Int, @StringRes label: Int, modifier: Modifier = Modifier,
    shortcut: Boolean = false, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.then(if (shortcut) Modifier.shadow(Shelf.elevation, Shelf.field).background(colors.surface) else Modifier)
        .clickable(role = Role.Button, onClick = action).heightIn(min = Shelf.touch).padding(horizontal = Shelf.small),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.small, Alignment.CenterHorizontally)) {
        Icon(painterResource(icon), null, Modifier.size(Shelf.smallIcon), tint = if (shortcut) colors.primary else colors.onSurfaceVariant)
        Text(stringResource(label), color = if (shortcut) colors.onSurface else colors.onSurfaceVariant, fontSize = Shelf.label,
            fontWeight = if (shortcut) FontWeight.Medium else FontWeight.Normal)
    }
}

/** Draws a slim single-line search box and keeps the clear action in its trailing edge. */
@Composable
internal fun ShelfSearch(value: String, @StringRes hint: Int, focus: Boolean = false, change: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val requester = remember { FocusRequester() }
    val label = stringResource(hint)
    Row(Modifier.fillMaxWidth().background(colors.surface, Shelf.field).heightIn(min = Shelf.touch).padding(start = Shelf.pad, end = Shelf.small),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Shelf.small)) {
        Icon(painterResource(R.drawable.art_search), null, Modifier.size(Shelf.icon), tint = colors.onSurfaceVariant)
        BasicTextField(value, change, Modifier.weight(1f).focusRequester(requester).semantics { contentDescription = label },
            singleLine = true, textStyle = TextStyle(color = colors.onSurface, fontSize = Shelf.body), cursorBrush = SolidColor(colors.primary)) { field ->
            Box(Modifier.fillMaxWidth().padding(vertical = Shelf.small), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(label, fontSize = Shelf.body, color = colors.onSurfaceVariant)
                field()
            }
        }
        if (value.isNotEmpty()) IconButton(onClick = { change("") }) {
            Icon(painterResource(R.drawable.art_x), stringResource(R.string.catalog_clear), tint = colors.onSurfaceVariant)
        }
    }
    if (focus) LaunchedEffect(requester) { requester.requestFocus() }
}

/** Offers all source languages, including every language represented in a multilingual family. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShelfFilter(filter: Lang?, change: (Lang?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth().padding(top = Shelf.small).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Shelf.small)) {
        (listOf(null) + Lang.entries).forEach { lang ->
            val selected = filter == lang
            Box(Modifier.heightIn(min = Shelf.touch).selectable(selected, role = Role.RadioButton) { change(lang) },
                contentAlignment = Alignment.Center) {
                Box(Modifier.heightIn(min = Shelf.mini).background(if (selected) colors.primaryContainer else Color.Transparent, Shelf.field)
                    .border(Shelf.elevation, if (selected) colors.primaryContainer else colors.outlineVariant, Shelf.field)
                    .padding(horizontal = Shelf.gap, vertical = Shelf.tiny), contentAlignment = Alignment.Center) {
                    Text(stringResource(lang?.catalogLabel ?: R.string.packs_all), fontSize = Shelf.label,
                        color = if (selected) colors.primary else colors.onSurface, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

/** Draws a compact pill in a full-height touch area. */
@Composable
internal fun ShelfButton(@StringRes title: Int, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.heightIn(min = Shelf.touch).clickable(role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        Box(Modifier.background(colors.primaryContainer, CircleShape).heightIn(min = Shelf.mini)
            .padding(horizontal = Shelf.gap, vertical = Shelf.small), contentAlignment = Alignment.Center) {
            Text(stringResource(title), color = colors.primary, fontSize = Shelf.caption, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
    }
}

/** Gives the compact shelf toggle an accessible name and full-size switch target. */
@Composable
internal fun ShelfToggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    if (!LocalSettingsExpressive.current) {
        Switch(checked, change, Modifier.semantics { contentDescription = title })
        return
    }
    Box(Modifier.size(Shelf.touch).semantics { contentDescription = title }.toggleable(checked, role = Role.Switch, onValueChange = change),
        contentAlignment = Alignment.CenterEnd) {
        SwitchIndicator(checked)
    }
}
