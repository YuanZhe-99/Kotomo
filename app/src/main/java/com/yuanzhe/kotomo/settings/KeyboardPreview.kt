package com.yuanzhe.kotomo.settings

import android.content.Context
import android.content.res.Configuration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.CandidateBar
import com.yuanzhe.kotomo.ime.EmojiFont
import com.yuanzhe.kotomo.ime.EmojiStyles
import com.yuanzhe.kotomo.ime.Kana
import com.yuanzhe.kotomo.ime.KeyAction
import com.yuanzhe.kotomo.ime.KeyboardColors
import com.yuanzhe.kotomo.ime.KeyboardMemory
import com.yuanzhe.kotomo.ime.KeyboardView
import com.yuanzhe.kotomo.ime.Layout
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.OneHandedMemory
import com.yuanzhe.kotomo.ime.PopupLayer
import com.yuanzhe.kotomo.ime.Posture
import com.yuanzhe.kotomo.ime.Shift
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Identifies a slider that can repaint the keyboard before the final durable write. */
internal enum class PreviewValue { HEIGHT, HAND, THUMB, GAP, TEXT, SPACE, RADIUS, OPACITY }

/** Holds only the active drag. Releasing the thumb returns control to the persisted value. */
internal class PreviewAdjustments {
    var drag by mutableStateOf<Pair<PreviewValue, Int>?>(null)

    /** Resolves an override for the named control only. */
    fun value(key: PreviewValue, saved: Int) = drag?.takeIf { it.first == key }?.second ?: saved
}

internal val LocalPreviewAdjustments = staticCompositionLocalOf<PreviewAdjustments?> { null }

/** Shows an isolated keyboard with the IME's actual key, popup and candidate views. */
@Composable
internal fun KeyboardPreview(page: Page, settings: Settings, store: SettingsStore, drag: PreviewAdjustments, limit: Dp) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val library = remember { ThemeLibrary.get(context) }
    val themes by library.state.collectAsState()
    val stored by store.themeFlow.collectAsState()
    val memory by remember { KeyboardMemory.get(context) }.flow.collectAsState()
    val hand = memory.oneHandedOn(Posture.screenKey(config.smallestScreenWidthDp, config.orientation == Configuration.ORIENTATION_LANDSCAPE), settings.oneHanded)
    var mode by rememberSaveable { mutableStateOf(settings.usable(null).takeUnless { it == Mode.PC } ?: Mode.MIXED) }
    var open by rememberSaveable { mutableStateOf(true) }
    var landscape by rememberSaveable { mutableStateOf(false) }
    var emoji by rememberSaveable { mutableStateOf(page == Page.EMOJI) }
    val current = stored ?: Theme(settings.theme, settings.keyRadiusDp)
    val theme = if (page == Page.THEMES) current else themes.forMode(mode, current)
    val palette = remember(context, theme, config.uiMode) { KeyboardColors.palette(context, theme) }
    val keys = settings.keyStyle
    val style = keys.copy(gapDp = drag.value(PreviewValue.GAP, keys.gapDp), textPercent = drag.value(PreviewValue.TEXT, keys.textPercent),
        spacePercent = drag.value(PreviewValue.SPACE, keys.spacePercent))
    val gap = dimensionResource(R.dimen.settings_group_gap)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (open) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(gap)) {
                if (page == Page.EMOJI) FilterChip(emoji, { emoji = true }, { Text(stringResource(R.string.theme_preview_emoji)) })
                for (m in Mode.entries.filter { it != Mode.PC }) {
                    val label = when (m) {
                        Mode.CHINESE -> R.string.theme_preview_chinese
                        Mode.JAPANESE -> R.string.theme_preview_japanese
                        Mode.ENGLISH -> R.string.theme_preview_english
                        else -> m.label
                    }
                    FilterChip(selected = !emoji && mode == m, onClick = { mode = m; emoji = false }, label = { Text(stringResource(label)) })
                }
                if (page != Page.EMOJI) FilterChip(emoji, { emoji = true }, { Text(stringResource(R.string.theme_preview_emoji)) })
                FilterChip(landscape, { landscape = !landscape; emoji = false }, { Text(stringResource(R.string.theme_preview_landscape)) })
            }
            IconButton(onClick = { open = false }) { Icon(painterResource(R.drawable.ic_bar_collapse), stringResource(R.string.preview_hide)) }
        } else TextButton(onClick = { open = true }) { Text(stringResource(R.string.preview_show)) }
    }
    if (!open) return
    val width = LocalWindowInfo.current.containerSize.width
    val image by produceState<android.graphics.Bitmap?>(null, theme.image, library, width) {
        value = withContext(Dispatchers.IO) { library.image(theme.image)?.let { KeyboardColors.decode(it, width.coerceAtLeast(1)) } }
    }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(dimensionResource(R.dimen.settings_card_radius)))
        .background(Color(palette.getValue(R.color.kb_background)))) {
        image?.let { Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = drag.value(PreviewValue.OPACITY, theme.imageOpacity) / 100f) }
        if (emoji) {
            val styles = remember { EmojiStyles.get(context) }
            val selection by styles.config.collectAsState()
            val face by produceState<android.graphics.Typeface?>(null, selection) { value = withContext(Dispatchers.IO) { styles.typeface() } }
            val size = with(LocalDensity.current) { dimensionResource(R.dimen.settings_preview_emoji).toSp() }
            val favorites = com.yuanzhe.kotomo.ime.EmojiExtras.parseFavorites(settings.emojiFavorites)
            EmojiFont(face) {
                Column(Modifier.padding(gap)) {
                    for (row in (favorites + EMOJI_ROWS.flatten()).distinct().take(21).chunked(7)) {
                        Row(Modifier.fillMaxWidth()) {
                            for (symbol in row) Box(Modifier.weight(1f).height(dimensionResource(R.dimen.settings_preview_cell)), contentAlignment = Alignment.Center) {
                                Text(symbol, fontSize = size, maxLines = 1)
                            }
                        }
                    }
                }
            }
        } else key(palette, mode, landscape) {
            val split = !settings.floating && when (settings.split) {
                SplitLayout.ALWAYS -> true
                SplitLayout.NEVER -> false
                SplitLayout.AUTO -> landscape || with(LocalDensity.current) { width.toDp().value >= androidx.window.core.layout.WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND }
            }
            val maxHeight = with(LocalDensity.current) { limit.roundToPx() }
            AndroidView(
                factory = { PreviewBoard(KeyboardColors.PreviewContext(it, palette), mode, { next -> mode = next }, { emoji = true }) },
                modifier = Modifier.fillMaxWidth(),
                update = { board -> board.configure(settings, style, theme, hand, drag, split, maxHeight) },
            )
        }
    }
}

/** Routes simulated taps exclusively to an in-memory draft, without an editor or a learning session. */
@android.annotation.SuppressLint("ViewConstructor")
private class PreviewBoard(context: Context, private val mode: Mode, private val changeMode: (Mode) -> Unit, private val emoji: () -> Unit) : FrameLayout(context) {
    private val popups = PopupLayer(context)
    private val keyboard = KeyboardView(context, popups) { action, _, _ -> tap(action) }
    private val sample = context.getString(when (mode) {
        Mode.CHINESE -> R.string.theme_sample_chinese
        Mode.JAPANESE -> R.string.theme_sample_japanese
        Mode.MIXED -> R.string.theme_sample_mixed
        else -> R.string.theme_sample_english
    }).split(' ')
    private val bar = CandidateBar(context, { index -> draft = if (draft.isEmpty()) sample.getOrNull(index).orEmpty() else ""; show() }, { draft = ""; show() }, { show() })
    private var draft = ""
    private var symbols: Int? = null
    private var shifted = false
    private var style = KeyStyle()
    private var grid = false

    init {
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, MATCH_PARENT, WRAP_CONTENT)
            addView(keyboard, MATCH_PARENT, WRAP_CONTENT)
        }
        addView(rows, MATCH_PARENT, WRAP_CONTENT)
        addView(popups, MATCH_PARENT, MATCH_PARENT)
        show()
    }

    /** Measures the popup overlay only after the keys have their natural size. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        getChildAt(0).measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = getChildAt(0).measuredHeight
        popups.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    /** Applies dimensions and input switches without touching the user's active IME. */
    fun configure(s: Settings, keys: KeyStyle, theme: Theme, hand: OneHandedMemory, drag: PreviewAdjustments, split: Boolean, maxHeight: Int) {
        val density = resources.displayMetrics.density
        style = keys
        grid = mode == Mode.CHINESE && s.chineseNineKey || mode == Mode.JAPANESE && s.japaneseFlick
        bar.expressive = s.expressive
        bar.candidateHaptics = s.candidateHaptics
        keyboard.apply {
            mode = this@PreviewBoard.mode
            modes = Mode.entries.filter { it != Mode.PC }
            this.split = split && !grid
            thumbHalf = drag.value(PreviewValue.THUMB, s.thumbZoneDp) * density
            oneHanded = hand.side
            oneHandedShare = drag.value(PreviewValue.HAND, hand.widthPercent) / 100f
            heightLimit = (maxHeight - resources.getDimensionPixelSize(R.dimen.bar_height)).coerceAtLeast(1)
            heightScale = drag.value(PreviewValue.HEIGHT, s.heightPercent) / 100f
            textScale = keys.textPercent / 100f
            gap = keys.gapDp * density
            radius = drag.value(PreviewValue.RADIUS, theme.keyRadiusDp) * density
            keyPreview = s.keyPreview
            hints = s.keyHints
            expressive = s.expressive
            haptics = s.haptics
            sound = s.keySound
            longPressSymbols = s.longPressSymbols
            spaceCursor = s.gestures.spaceCursor
            spaceLanguage = s.gestures.spaceLanguage
            deleteSwipe = s.gestures.deleteSwipe
        }
        show()
    }

    /** Updates a bounded, unsaved example and handles layout-changing keys. */
    private fun tap(action: KeyAction) {
        when (action) {
            is KeyAction.Text -> { draft = (draft + action.text).takeLast(40); shifted = false }
            is KeyAction.Symbols -> symbols = action.page
            KeyAction.Letters -> symbols = null
            KeyAction.Space -> draft = (draft + " ").takeLast(40)
            KeyAction.Shift -> shifted = !shifted
            KeyAction.Backspace -> draft = draft.dropLast(1)
            KeyAction.KanaModify -> if (draft.isNotEmpty()) draft = draft.dropLast(1) + Kana.modify(draft.last())
            KeyAction.Enter, is KeyAction.DeleteWords -> draft = ""
            is KeyAction.SetMode -> changeMode(action.mode)
            KeyAction.Emoji -> emoji()
            is KeyAction.SetOneHanded -> keyboard.oneHanded = action.side
            is KeyAction.SetOneHandedWidth -> keyboard.oneHandedShare = action.percent / 100f
            is KeyAction.MoveCursor, is KeyAction.Pc -> Unit
        }
        show()
    }

    /** Renders the same layouts and candidate geometry as the live keyboard. */
    private fun show() {
        keyboard.shift = if (shifted) Shift.ONCE else Shift.OFF
        keyboard.layout = when {
            symbols != null -> Layout.symbols(mode, keyboard.split, symbols!!, style = style)
            grid && mode == Mode.CHINESE -> Layout.nineKey(style)
            grid -> Layout.flick(style)
            else -> Layout.letters(mode, shifted, keyboard.split, style = style)
        }
        val notes = if (mode == Mode.MIXED && draft.isEmpty()) listOf("", context.getString(R.string.theme_sample_reading)) else emptyList()
        bar.show(if (draft.isEmpty()) sample else listOf(draft), 0, notes)
    }
}
