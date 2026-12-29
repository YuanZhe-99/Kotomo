package com.yuanzhe.kotomo.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.dictionary.DictionaryUpdates
import com.yuanzhe.kotomo.dictionary.JpRefStore

/** Associates each launcher entry with its artwork and searchable localized setting names. */
internal class HomeLink(val page: Page, @DrawableRes val icon: Int, @StringRes vararg val terms: Int)

/** These entries also appear directly in search, bypassing the language hub. */
internal val languageLinks = listOf(
    HomeLink(Page.CHINESE, R.drawable.art_lang, R.string.page_chinese_desc, R.string.double_pinyin, R.string.chinese_nine_key),
    HomeLink(Page.JAPANESE, R.drawable.art_lang, R.string.page_japanese_desc, R.string.japanese_flick),
    HomeLink(Page.ENGLISH, R.drawable.art_lang, R.string.page_english_desc, R.string.english_suggestions_desc),
)

/** Keeps the same navigation order on phones and expanded windows. */
internal val homeGroups = listOf(
    R.string.home_input to listOf(
        HomeLink(Page.MODES, R.drawable.art_mode, R.string.page_modes_desc, R.string.modes_default, R.string.pc_section),
        HomeLink(Page.MIXED, R.drawable.art_mixed, R.string.mixed_cross, R.string.mixed_weights, R.string.cross_pinyin_kanji),
        HomeLink(Page.LANGUAGES, R.drawable.art_lang),
    ),
    R.string.home_assistance to listOf(
        HomeLink(Page.DICTIONARIES, R.drawable.art_book, R.string.page_dictionaries_desc, R.string.packs_auto, R.string.dict_download),
        HomeLink(Page.VOCABULARY, R.drawable.art_bookmark, R.string.vocabulary_note),
        HomeLink(Page.AI, R.drawable.art_spark, R.string.page_ai_desc_off, R.string.tool_translate),
    ),
    R.string.home_keyboard to listOf(
        HomeLink(Page.LAYOUT, R.drawable.art_keyboard, R.string.page_layout_desc, R.string.split_title, R.string.keystyle_number_row, R.string.keystyle_gap),
        HomeLink(Page.KEYS, R.drawable.art_touch, R.string.page_keys_desc, R.string.keystyle_text, R.string.gesture_space_cursor),
        HomeLink(Page.THEMES, R.drawable.art_brush, R.string.page_themes_desc, R.string.theme_expressive),
        HomeLink(Page.EMOJI, R.drawable.art_emoji, R.string.page_emoji_desc),
    ),
    R.string.home_privacy to listOf(
        HomeLink(Page.PRIVACY, R.drawable.art_shield, R.string.incognito_title, R.string.page_privacy_desc, R.string.page_learned),
        HomeLink(Page.CLIPBOARD, R.drawable.art_clip, R.string.page_clipboard, R.string.clip_settings_quick),
        HomeLink(Page.BACKUP, R.drawable.art_cloud, R.string.page_backup_desc),
    ),
    R.string.home_general to listOf(
        HomeLink(Page.LANGUAGE, R.drawable.art_globe, R.string.page_language_desc),
        HomeLink(Page.LEARNING, R.drawable.art_library),
        HomeLink(Page.DIAGNOSTICS, R.drawable.art_heart, R.string.page_diagnostics_desc),
        HomeLink(Page.ABOUT, R.drawable.art_info, R.string.page_about, R.string.page_licenses, R.string.page_sources),
    ),
)

/** Draws the phone launcher or the persistent navigation rail. Search terms stay in memory. */
@Composable
internal fun HomePage(settings: Settings, store: SettingsStore, current: Page?, query: String, change: (String) -> Unit,
    scroll: ScrollState, modifier: Modifier, open: (Page) -> Unit) {
    val rail = current != null
    val focus = LocalFocusManager.current
    val select: (Page) -> Unit = { focus.clearFocus(); open(it) }
    val gutter = dimensionResource(R.dimen.home_gutter)
    val top = dimensionResource(R.dimen.home_top)
    val background = if (rail) colorResource(R.color.home_rail) else MaterialTheme.colorScheme.background
    BoxWithConstraints(modifier.fillMaxHeight().background(background)) {
        val fixed = rail && maxHeight >= dimensionResource(R.dimen.settings_preview_min_window) && LocalDensity.current.fontScale < 1.6f
        Column(Modifier.fillMaxSize().then(if (fixed) Modifier else Modifier.verticalScroll(scroll))
            .padding(horizontal = gutter).padding(top = top)) {
            Brand(rail) { select(Page.SETUP) }
            SettingsSearch(query, rail, change)
            Column(Modifier.fillMaxWidth().then(if (fixed) Modifier.weight(1f).verticalScroll(scroll) else Modifier)
                .padding(top = dimensionResource(R.dimen.settings_row_gap), bottom = dimensionResource(R.dimen.settings_nav_pad))) {
                val term = query.trim()
                val trial = term.isEmpty() || listOf(R.string.home_try, R.string.home_preview, R.string.setup_title, R.string.home_editor).any {
                    stringResource(it).contains(term, ignoreCase = true)
                }
                if (trial) SetupStrip(rail, current == Page.SETUP) { select(Page.SETUP) }
                NavigationGroups(settings, store, current, term, trial, select)
            }
        }
    }
}

/** Renders the original gradient keycap and its two rows of keys above a space bar. */
@Composable
private fun Brand(rail: Boolean, fresh: () -> Unit) {
    val shape = RoundedCornerShape(dimensionResource(R.dimen.home_icon_radius))
    val gradient = Brush.linearGradient(listOf(colorResource(R.color.home_logo_top), colorResource(R.color.home_logo_bottom)))
    Row(Modifier.fillMaxWidth().heightIn(min = dimensionResource(if (rail) R.dimen.home_header_wide else R.dimen.home_brand_height))
        .padding(start = dimensionResource(R.dimen.settings_segment_inset)), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(dimensionResource(R.dimen.home_mark)).shadow(dimensionResource(R.dimen.home_mark_elevation), shape)
            .background(gradient, shape)) {
            val unit = size.width / 40f
            for (y in listOf(12f, 19f)) for (x in 9..30 step 7) {
                drawLine(Color.White, Offset(x * unit, y * unit), Offset((x + 1.2f) * unit, y * unit), 3.5f * unit, StrokeCap.Round)
            }
            drawLine(Color.White, Offset(14 * unit, 26 * unit), Offset(26 * unit, 26 * unit), 3.5f * unit, StrokeCap.Round)
        }
        val largeText = LocalDensity.current.fontScale >= 1.6f
        Text(stringResource(R.string.app_name), Modifier.weight(1f).padding(start = dimensionResource(R.dimen.home_mark_gap)).semantics { heading() },
            style = if (largeText) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
        SettingsThemeButton()
        if (!rail) SettingsAction(R.drawable.art_reset, R.string.home_fresh_preview, fresh)
    }
}

/** Keeps the filled search field slim at normal text sizes and allows it to grow with the font. */
@Composable
private fun SettingsSearch(query: String, rail: Boolean, change: (String) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val focus = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val hint = stringResource(R.string.settings_search)
    val style = MaterialTheme.typography.bodyMedium
    BasicTextField(query, change, Modifier.fillMaxWidth().padding(top = dimensionResource(R.dimen.home_top))
        .heightIn(min = dimensionResource(R.dimen.home_search_height)).clip(shape)
        .background(if (rail) scheme.surfaceVariant else scheme.surface)
        .then(if (focused) Modifier.border(dimensionResource(R.dimen.home_search_border), scheme.primary, shape) else Modifier)
        .semantics { contentDescription = hint }, singleLine = true, interactionSource = source,
        textStyle = style.copy(color = scheme.onSurface), cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    ) { field ->
        Row(Modifier.fillMaxWidth().padding(start = dimensionResource(R.dimen.settings_card_pad)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.home_row_vertical))) {
            Icon(painterResource(R.drawable.art_search), null, Modifier.size(dimensionResource(R.dimen.settings_chevron)), tint = scheme.onSurfaceVariant)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(hint, style = style, color = colorResource(R.color.home_hint))
                field()
            }
            if (query.isNotEmpty()) SettingsAction(R.drawable.art_x, R.string.diag_clear) { change("") }
        }
    }
}

/** Reads installed families and update results locally, without initiating checks or downloads. */
@Composable
private fun NavigationGroups(settings: Settings, store: SettingsStore, current: Page?, term: String, trial: Boolean, open: (Page) -> Unit) {
    val context = LocalContext.current
    val status by DictionaryUpdates.state.collectAsStateWithLifecycle()
    val dictionaries by remember { DictionaryStore.get(context) }.state.collectAsStateWithLifecycle()
    val references by remember { JpRefStore.get(context) }.state.collectAsStateWithLifecycle()
    val installed = remember(dictionaries.packs, references.packs) {
        dictionaries.packs.map { it.meta.id } + references.packs.map { it.id }
    }
    val updates = remember(status.available) { catalogCount(status.available) }
    val count = remember(installed) { catalogCount(installed) }
    val theme by store.themeFlow.collectAsStateWithLifecycle()
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val rail = current != null
    val locale = LocalConfiguration.current.locales[0]
    val values = mapOf(
        Page.MODES to stringResource(settings.usable(null).label),
        Page.MIXED to stringResource(settings.mixed.level.label),
        Page.LANGUAGES to stringResource(R.string.home_language_list),
        Page.DICTIONARIES to stringResource(R.string.home_installed, count),
        Page.AI to stringResource(if (settings.ai.enabled) R.string.home_on else R.string.home_off),
        Page.LAYOUT to stringResource(R.string.value_percent, settings.heightPercent),
        Page.THEMES to themeSummary(theme ?: Theme(base = settings.theme)),
        Page.PRIVACY to if (settings.incognito) stringResource(R.string.incognito_title) else "",
        Page.CLIPBOARD to if (settings.clipboard.history) settings.clipboard.retentionDays.let { pluralStringResource(R.plurals.clip_kept_days, it, it) }
            else stringResource(R.string.home_off),
        Page.LANGUAGE to stringResource(when (locale.language) {
            "zh" -> if (locale.country == "TW" || locale.script == "Hant") R.string.language_zh_tw else R.string.language_zh_cn
            "ja" -> R.string.language_ja
            else -> R.string.language_en
        }),
        Page.ABOUT to version,
    )
    var found = trial
    for ((title, entries) in homeGroups) {
        val group = stringResource(title)
        val links = if (term.isNotEmpty() && title == R.string.home_input) entries + languageLinks else entries
        val results = links.filter { link ->
            term.isEmpty() || group.contains(term, true) || stringResource(link.page.title).contains(term, true) ||
                values[link.page].orEmpty().contains(term, true) || link.terms.any { stringResource(it).contains(term, true) }
        }
        if (results.isEmpty()) continue
        found = true
        val active = if (results.any { it.page == current }) current else current?.root
        Spacer(Modifier.height(dimensionResource(R.dimen.home_group_top)))
        val rows: @Composable ColumnScope.() -> Unit = {
            results.forEachIndexed { index, link ->
                val showValue = !rail || link.page in listOf(Page.MODES, Page.MIXED, Page.THEMES, Page.AI)
                NavigationRow(link, if (showValue) values[link.page].orEmpty() else "", active, if (link.page == Page.DICTIONARIES) updates else 0, open)
                if (!rail && index < results.lastIndex) HomeDivider()
            }
        }
        if (rail) {
            Text(group, Modifier.padding(start = dimensionResource(R.dimen.settings_row_gap), bottom = dimensionResource(R.dimen.settings_group_gap))
                .semantics { heading() }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(content = rows)
        } else Group(group, rows)
    }
    if (!found) Inset { Note(stringResource(R.string.home_empty)) }
}

/** Names a matching preset, or describes a customized palette without exposing an internal ID. */
@Composable
private fun themeSummary(theme: Theme): String {
    val preset = ThemePresets.all.firstOrNull { it.theme.base == theme.base && it.theme.colors == theme.colors }
    return when {
        preset != null -> presetName(preset)
        theme.colors.isNotEmpty() -> stringResource(R.string.home_custom)
        else -> stringResource(R.string.language_system)
    }
}

/** Shows the effective script or layout and links to all three single-language pages. */
@Composable
internal fun LanguageHub(settings: Settings, open: (Page) -> Unit) {
    Group(null) {
        languageLinks.forEachIndexed { index, link ->
            val value = when (link.page) {
                Page.CHINESE -> stringResource(when {
                    settings.chineseNineKey -> R.string.chinese_nine_key
                    settings.doublePinyin != null -> R.string.double_pinyin
                    else -> R.string.double_full
                })
                Page.JAPANESE -> stringResource(if (settings.japaneseFlick) R.string.japanese_flick else R.string.home_romaji)
                else -> stringResource(if (settings.englishSuggestions) R.string.english_suggestions else R.string.home_off)
            }
            NavigationRow(link, value, null, 0, open)
            if (index < languageLinks.lastIndex) HomeDivider()
        }
    }
}

/** Aligns dividers to the first letter after the leading icon. */
@Composable
private fun HomeDivider() {
    HorizontalDivider(Modifier.padding(start = dimensionResource(R.dimen.home_row_inset) + dimensionResource(R.dimen.home_row_icon) +
        dimensionResource(R.dimen.settings_row_gap)), color = MaterialTheme.colorScheme.outlineVariant)
}

/** Draws a compact rail destination or an icon tile, current value and chevron on phones. */
@Composable
private fun NavigationRow(link: HomeLink, value: String, current: Page?, updates: Int, open: (Page) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val rail = current != null
    val active = link.page == current
    val gap = dimensionResource(R.dimen.settings_row_gap)
    val shape = if (LocalSettingsExpressive.current) CircleShape else MaterialTheme.shapes.medium
    val row = if (rail) Modifier.clip(shape).background(if (active) scheme.primaryContainer else Color.Transparent)
        .semantics { selected = active } else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = dimensionResource(if (rail) R.dimen.settings_touch else R.dimen.home_row_height))
        .then(row).settingsClick { open(link.page) }
        .padding(horizontal = if (rail) gap else dimensionResource(R.dimen.home_row_inset), vertical = dimensionResource(R.dimen.home_row_vertical)),
        verticalAlignment = Alignment.CenterVertically) {
        if (rail) Icon(painterResource(link.icon), null, Modifier.size(dimensionResource(R.dimen.home_badge)),
            tint = if (active) scheme.primary else scheme.onSurfaceVariant)
        else Badge(link.icon)
        Spacer(Modifier.width(gap))
        val title = stringResource(link.page.title)
        val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
        val valueStyle = MaterialTheme.typography.bodySmall
        val ink = if (active) scheme.primary else scheme.onSurface
        val measure = rememberTextMeasurer()
        BoxWithConstraints(Modifier.weight(1f)) {
            val room = with(LocalDensity.current) { (maxWidth - gap).roundToPx() }
            val detail = if (updates > 0) "" else value
            if (detail.isEmpty()) Text(title, style = style, color = ink)
            else if (measure.measure(title, style).size.width + measure.measure(detail, valueStyle).size.width <= room) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = style, color = ink)
                    Text(detail, style = valueStyle, color = scheme.onSurfaceVariant)
                }
            } else Column {
                Text(title, style = style, color = ink)
                Text(detail, style = valueStyle, color = scheme.onSurfaceVariant)
            }
        }
        if (updates > 0) {
            val desc = stringResource(R.string.packs_available, updates)
            val size = dimensionResource(R.dimen.home_badge)
            Box(Modifier.sizeIn(minWidth = size, minHeight = size).background(scheme.primary, CircleShape)
                .padding(horizontal = dimensionResource(R.dimen.home_badge_pad)).clearAndSetSemantics { contentDescription = desc },
                contentAlignment = Alignment.Center) {
                Text(updates.toString(), style = MaterialTheme.typography.labelSmall, color = scheme.onPrimary, fontWeight = FontWeight.SemiBold)
            }
        }
        if (!rail) {
            Spacer(Modifier.width(if (updates == 0) dimensionResource(R.dimen.home_status_gap) else gap))
            Icon(painterResource(R.drawable.art_next), null, Modifier.size(dimensionResource(R.dimen.home_chevron)), tint = colorResource(R.color.home_hint))
        }
    }
}
