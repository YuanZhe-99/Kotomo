package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.settings.ChineseScript
import com.yuanzhe.kotomo.settings.OneHanded
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.SplitLayout
import com.yuanzhe.kotomo.settings.label

/** Identifies the most recently operated section when the two panes collapse into one. */
internal enum class QuickPage(val label: Int) { TOOLS(R.string.panel_tools), LAYOUT(R.string.panel_layout), APP(R.string.panel_app) }

/** Keeps the selected section and each pane's position through an input-view reattachment. */
internal class QuickView {
    var page by mutableStateOf(QuickPage.TOOLS)
    var side by mutableStateOf(QuickPage.LAYOUT)
    val grid = LazyGridState()
    val layoutScroll = ScrollState(0)
    val appScroll = ScrollState(0)
}

/** Keeps shortcuts on the left when width permits and applies each setting in its original scope. */
@Composable
internal fun QuickPanel(
    store: SettingsStore, script: ChineseScript?, onScript: (ChineseScript) -> Unit,
    mode: State<Mode>, oneHanded: State<OneHanded>, onOneHanded: (OneHanded) -> Unit,
    pinned: State<Mode?>, onPin: (Boolean) -> Unit, onBack: () -> Unit, onTool: (Tool) -> Unit,
    app: State<AppMemory>, onApp: ((AppMemory) -> AppMemory) -> Unit,
    view: QuickView,
) {
    val settings by store.flow.collectAsState()
    val hit = dimensionResource(R.dimen.panel_touch)
    val scale = LocalDensity.current.fontScale
    val large = scale >= PanelSize.LARGE_FONT
    BoxWithConstraints(Modifier.fillMaxSize().background(kbColor(R.color.kb_background))) {
        val wide = maxWidth >= PanelSize.wide
        val labels = maxWidth >= PanelSize.expanded && !large
        val slots = ((maxWidth - PanelSize.small * 2) / hit).toInt() - 2
        val (bar, overflow) = remember(settings.toolOrder, settings.hiddenTools, slots) {
            toolRows(settings.toolOrder, settings.hiddenTools, slots)
        }
        val active = if (wide) view.side else view.page
        val showTitle = !large && maxWidth >= 370.dp && bar.size <= 4
        val content: @Composable ColumnScope.() -> Unit = {
            Row(Modifier.fillMaxWidth().height(hit)) {
                val pages = if (wide) listOf(QuickPage.LAYOUT, QuickPage.APP) else QuickPage.entries
                pages.forEach { tab ->
                    PanelTab(stringResource(tab.label), tab == active, Modifier.weight(if (tab == QuickPage.TOOLS) .75f else 1f)) {
                        view.page = tab
                        if (tab != QuickPage.TOOLS) view.side = tab
                    }
                }
            }
        }
        val tools: @Composable ColumnScope.() -> Unit = {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = PanelSize.small)) {
                val columns = ((maxWidth + PanelSize.gap) / (hit * scale.coerceAtLeast(1f) + PanelSize.gap)).toInt().coerceIn(1, 5)
                val tile = ((maxHeight - PanelSize.gap) / 2).coerceIn(hit, 76.dp)
                ToolGrid(overflow, columns, tile, view.grid, settings.floating, onTool)
            }
            PanelSwitch(stringResource(R.string.incognito_title), stringResource(R.string.panel_global), settings.incognito, global = true) { on ->
                view.page = QuickPage.TOOLS
                store.set { it.copy(incognito = on) }
            }
        }
        Column {
            PanelBar(labels && bar.size <= 4, onBack) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceAround) {
                    PanelIcon(Tool.MORE.icon, stringResource(R.string.tools_more_title), showLabel = showTitle,
                        tint = kbColor(R.color.kb_accent), onClick = onBack)
                    bar.forEach { tool ->
                        PanelIcon(tool.icon, stringResource(tool.label), Modifier.weight(1f), showLabel = labels && bar.size <= 4) { onTool(tool) }
                    }
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = PanelSize.inset), horizontalArrangement = Arrangement.spacedBy(PanelSize.inset)) {
                if (wide) {
                    Column(Modifier.weight(1f), content = tools)
                    Box(Modifier.fillMaxHeight().width(1.dp).background(kbColor(R.color.kb_ink_secondary).copy(alpha = .18f)))
                }
                Column(Modifier.weight(1f)) {
                    content()
                    when (active) {
                        QuickPage.TOOLS -> tools()
                        QuickPage.LAYOUT -> QuickSettings(view.layoutScroll) {
                            Choice(R.string.panel_one_hand, listOf(R.string.one_handed_off, R.string.one_handed_left, R.string.one_handed_right),
                                oneHanded.value.ordinal, large) { view.page = active; onOneHanded(OneHanded.entries[it]) }
                            Choice(R.string.panel_split, listOf(R.string.panel_auto, R.string.split_always, R.string.split_never),
                                settings.split.ordinal, large) { index ->
                                view.page = active
                                store.set { it.copy(split = SplitLayout.entries[index]) }
                            }
                            Choice(R.string.chinese_script, ChineseScript.entries.map { it.label }, (script ?: settings.chineseScript).ordinal,
                                large) { view.page = active; onScript(ChineseScript.entries[it]) }
                        }
                        QuickPage.APP -> QuickSettings(view.appScroll) {
                            PanelSwitch(stringResource(R.string.pin_title), stringResource(R.string.pin_desc, stringResource((pinned.value ?: mode.value).label)),
                                pinned.value != null) { view.page = active; onPin(it) }
                            PanelSwitch(stringResource(R.string.app_incognito_title), stringResource(R.string.app_incognito_desc),
                                app.value.incognito) { on -> view.page = active; onApp { it.copy(incognito = on) } }
                            PanelSwitch(stringResource(R.string.app_code_title), stringResource(R.string.app_code_desc),
                                app.value.code) { on -> view.page = active; onApp { it.copy(code = on) } }
                        }
                    }
                }
            }
        }
    }
}

/** Keeps each settings page scrollable even on a short landscape keyboard. */
@Composable
private fun QuickSettings(scroll: ScrollState, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = PanelSize.small),
        verticalArrangement = Arrangement.spacedBy(PanelSize.gap), content = body)
}

/** Moves the group label above the options at large font sizes, preserving touch targets. */
@Composable
private fun Choice(title: Int, options: List<Int>, selected: Int, large: Boolean, pick: (Int) -> Unit) {
    val hit = dimensionResource(R.dimen.panel_touch)
    val label: @Composable (Modifier) -> Unit = { modifier ->
        Text(stringResource(title), modifier, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = kbColor(R.color.kb_ink))
    }
    Column {
        if (large) label(Modifier)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!large) label(Modifier.width(78.dp))
            Row(Modifier.weight(1f).padding(vertical = 2.dp).clip(PanelSize.radius).background(kbColor(R.color.kb_key_function))
                .height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                options.forEachIndexed { index, option ->
                    val active = index == selected
                    Box(Modifier.weight(1f).heightIn(min = hit).fillMaxHeight().selectable(active, role = Role.RadioButton) { pick(index) }
                        .padding(PanelSize.small).clip(PanelSize.radius)
                        .background(kbColor(if (active) R.color.kb_key else R.color.kb_key_function)).padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center) {
                        Text(stringResource(option), fontSize = 13.sp, textAlign = TextAlign.Center,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = kbColor(if (active) R.color.kb_on_accent_container else R.color.kb_ink))
                    }
                }
            }
        }
    }
}
