package com.yuanzhe.kotomo.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuanzhe.kotomo.R

/** Hosts settings and the interactive keyboard playground in a single adaptive activity. */
class MainActivity : ComponentActivity() {
    /** Restores scheduled work and opens the requested settings destination, if present. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = SettingsStore.get(this)
        com.yuanzhe.kotomo.backup.AutoBackup.schedule(this)
        com.yuanzhe.kotomo.backup.Sync.schedule(this)
        val start = intent.getStringExtra(EXTRA_PAGE)?.let(::settingsDestination)
        setContent {
            val settings by store.flow.collectAsStateWithLifecycle()
            // Keep the stack, scroll positions and the isolated draft across style changes.
            val pages = remember { movableContentOf<Settings> { SettingsApp(store, start, it) } }
            KotomoTheme(settings.expressive, settings.appearance, { choice -> store.set { it.copy(appearance = choice) } }) {
                val dark = LocalSettingsDark.current
                DisposableEffect(dark) {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                    onDispose {}
                }
                pages(settings)
            }
        }
    }

    companion object {
        /** The intent extra naming a top-level [Page]. */
        const val EXTRA_PAGE = "page"
        /** Opens dictionaries from the keyboard. */
        const val PAGE_DICTIONARIES = "DICTIONARIES"
        /** Opens themes from the keyboard. */
        const val PAGE_THEMES = "THEMES"
        /** Opens clipboard management from the keyboard privacy sheet. */
        const val PAGE_CLIPBOARD = "CLIPBOARD"
    }
}

/** Names settings destinations. The language hub and interface language are separate pages. */
internal enum class Page(@StringRes val title: Int) {
    SETUP(R.string.home_preview),
    PRACTICE(R.string.word_practice),
    MODES(R.string.page_modes),
    MIXED(R.string.page_mixed),
    LANGUAGES(R.string.home_languages),
    CHINESE(R.string.page_chinese),
    JAPANESE(R.string.page_japanese),
    ENGLISH(R.string.page_english),
    LAYOUT(R.string.page_layout),
    KEYS(R.string.page_keys),
    EMOJI(R.string.page_emoji),
    THEMES(R.string.page_themes),
    LANGUAGE(R.string.page_language),
    DICTIONARIES(R.string.page_dictionaries),
    LEARNING(R.string.home_learning),
    VOCABULARY(R.string.page_vocabulary),
    BACKUP(R.string.page_backup),
    AI(R.string.page_ai),
    PRIVACY(R.string.page_privacy),
    CLIPBOARD(R.string.clip_settings_section),
    LEARNED(R.string.page_learned),
    DIAGNOSTICS(R.string.diag_title),
    ABOUT(R.string.home_about),
    LICENSES(R.string.page_licenses),
    SOURCES(R.string.page_sources),
    DESIGN(R.string.page_design),
}

/** Resolves public shortcuts, including the three direct language destinations of earlier builds. */
internal fun settingsDestination(name: String): Page? = Page.entries.firstOrNull {
    it.name == name && (it.root == it || it.root == Page.LANGUAGES)
}

/** Maps nested destinations to the page selected on the navigation rail. */
internal val Page.root get() = when (this) {
    Page.PRACTICE -> Page.SETUP
    Page.CHINESE, Page.JAPANESE, Page.ENGLISH -> Page.LANGUAGES
    Page.LICENSES, Page.SOURCES, Page.DESIGN -> Page.ABOUT
    Page.LEARNED -> Page.PRIVACY
    else -> this
}

/** Shares the back stack and chooses scroll containers before the IME reduces their visible height. */
@Composable
private fun SettingsApp(store: SettingsStore, start: Page?, settings: Settings) {
    val stack = rememberSaveable(saver = listSaver(save = { it.map(Page::name) }, restore = { it.map(Page::valueOf).toMutableStateList() })) {
        mutableStateListOf<Page>().apply { if (start != null) add(start) }
    }
    val back: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.isNotEmpty(), onBack = back)
    val open: (Page) -> Unit = { stack.add(it) }
    val scroll = rememberScrollState()
    // Keep the query while visiting a result, but never save it in the activity state.
    var query by remember { mutableStateOf("") }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
        val wide = maxWidth >= dimensionResource(R.dimen.settings_two_pane_min)
        // Moving the scroll state to a different parent during IME animation loses the focused field.
        val canPin = maxHeight >= dimensionResource(R.dimen.settings_preview_min_window) && LocalDensity.current.fontScale < 1.6f
        val page = stack.lastOrNull() ?: if (wide) Page.SETUP else null
        // A detour to themes or dictionaries keeps the sample until the playground is closed.
        val trial = remember(wide || Page.SETUP in stack || page == Page.PRACTICE) { PreviewAdjustments() }
        val railWidth = (maxWidth / 4).coerceIn(dimensionResource(R.dimen.home_rail_min), dimensionResource(R.dimen.settings_nav_width))
        Row(Modifier.fillMaxSize().imePadding()) {
            if (wide || page == null) {
                HomePage(settings, store, page, query, { query = it }, scroll, wide && canPin,
                    if (wide) Modifier.width(railWidth) else Modifier.fillMaxWidth()) { target ->
                    if (wide) stack.clear()
                    if (!wide || target != Page.SETUP) open(target)
                }
            }
            if (wide) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (page != null) {
                val nested = stack.size > 1 || page != page.root
                val onBack = if (wide && !nested) null else back
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    if (page == Page.DICTIONARIES) DictionariesPage(onBack)
                    else DetailPane(page, settings, store, open, onBack, wide, canPin, trial)
                }
            }
        }
    }
}

/** Hides a pinned preview when the IME needs its space. Short windows and the playground scroll together. */
@Composable
private fun DetailPane(page: Page, settings: Settings, store: SettingsStore, open: (Page) -> Unit, back: (() -> Unit)?,
    wide: Boolean, canPin: Boolean, trial: PreviewAdjustments) {
    val preview = page == Page.SETUP || page == Page.LAYOUT || page == Page.KEYS || page == Page.THEMES || page == Page.EMOJI
    val gutter = dimensionResource(if (wide) R.dimen.settings_detail_pad else R.dimen.home_detail_pad)
    val gap = dimensionResource(R.dimen.settings_card_pad)
    key(page) {
        val editingNight = rememberSaveable { mutableStateOf<Boolean?>(null) }
        val adjustments = if (page == Page.SETUP) trial else remember { PreviewAdjustments(editingNight) }
        CompositionLocalProvider(LocalPreviewAdjustments provides adjustments) {
            BoxWithConstraints(Modifier.widthIn(max = dimensionResource(R.dimen.home_bound)).fillMaxSize()) {
                val pin = preview && page != Page.SETUP && canPin
                val showPreview = preview && (!pin || maxHeight >= dimensionResource(R.dimen.settings_preview_min_window))
                val scroll = rememberScrollState()
                val normal = dimensionResource(R.dimen.preview_panel_height)
                val cap = if (pin) minOf(normal, maxHeight * .42f) else normal
                // Scale the key area with the live height control. The candidate bar stays fixed.
                val bar = dimensionResource(R.dimen.bar_height)
                val scale = adjustments.value(PreviewValue.HEIGHT, settings.heightPercent) / 100f
                val limit = bar + (cap - bar) * scale
                Column(Modifier.fillMaxSize().then(if (pin) Modifier else Modifier.verticalScroll(scroll))) {
                    PageHeader(page.title, back, wide, if (showPreview) ({ adjustments.resetToken++ }) else null)
                    if (showPreview) Box(Modifier.fillMaxWidth().padding(horizontal = gutter)) {
                        KeyboardPreview(page, settings, store, adjustments, limit)
                    }
                    Column(
                        Modifier.fillMaxWidth().then(if (pin) Modifier.weight(1f).verticalScroll(scroll) else Modifier)
                            .padding(horizontal = gutter).padding(top = when {
                                page == Page.SETUP -> gap / 4
                                preview -> gap
                                else -> gap / 2
                            }, bottom = dimensionResource(R.dimen.settings_nav_pad)),
                        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_card_gap)),
                    ) { PageContent(page, settings, store, open, back) }
                }
            }
        }
    }
}

/** Draws a wrapping title with separate sample reset and appearance actions. */
@Composable
private fun PageHeader(@StringRes title: Int, onBack: (() -> Unit)?, wide: Boolean, reset: (() -> Unit)?) {
    val inset = dimensionResource(if (wide) R.dimen.settings_detail_pad else R.dimen.settings_gutter)
    Row(Modifier.fillMaxWidth().heightIn(min = dimensionResource(if (wide) R.dimen.home_header_wide else R.dimen.home_header))
        .padding(start = if (onBack == null || wide) inset else dimensionResource(R.dimen.home_header_start), end = inset / 2), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) SettingsAction(R.drawable.art_back, R.string.nav_back, onBack)
        Text(stringResource(title), Modifier.weight(1f).semantics { heading() },
            style = if (wide) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall)
        if (reset != null) SettingsAction(R.drawable.art_reset, R.string.home_reset_preview, reset)
        SettingsThemeButton()
    }
}

/** Draws the body of a detail destination. Dictionaries own their app bar and scrolling area. */
@Composable
private fun PageContent(page: Page, settings: Settings, store: SettingsStore, open: (Page) -> Unit, back: (() -> Unit)?) {
    when (page) {
        Page.PRACTICE -> WordPractice(settings, store, checkNotNull(back))
        Page.SETUP -> {
            PlaygroundControls(settings, store, open)
            EditorTest()
        }
        Page.MODES -> ModesPage(settings, store)
        Page.MIXED -> MixedPage(settings, store)
        Page.LANGUAGES -> LanguageHub(settings, open)
        Page.CHINESE -> ChinesePage(settings, store)
        Page.JAPANESE -> JapanesePage(settings, store)
        Page.ENGLISH -> EnglishPage(settings, store)
        Page.LAYOUT -> LayoutPage(settings, store)
        Page.KEYS -> KeysPage(settings, store)
        Page.EMOJI -> EmojiPage(settings, store, open)
        Page.THEMES -> ThemesPage(settings, store)
        Page.LANGUAGE -> LanguagePage()
        Page.DICTIONARIES -> Unit
        Page.LEARNING -> LearningPage(settings, store)
        Page.VOCABULARY -> VocabularyPage()
        Page.BACKUP -> BackupPage()
        Page.AI -> AiPage(settings, store)
        Page.PRIVACY -> PrivacyPage(settings, store, open)
        Page.CLIPBOARD -> ClipboardPage(settings, store)
        Page.LEARNED -> LearnedPage()
        Page.DIAGNOSTICS -> DiagnosticsPage()
        Page.ABOUT -> AboutPage(open)
        Page.LICENSES -> LicensesPage()
        Page.SOURCES -> SourcesPage()
        Page.DESIGN -> DesignPage()
    }
}
