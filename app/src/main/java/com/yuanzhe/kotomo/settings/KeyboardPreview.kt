package com.yuanzhe.kotomo.settings

import android.content.Context
import android.content.res.Configuration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.CandidateBar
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

/** Shares the current drag and an unsaved conversation between the preview and its page controls. */
internal class PreviewAdjustments(editingNight: MutableState<Boolean?> = mutableStateOf(null)) {
    /** Selects the editor's preview without changing the device or the Settings appearance. */
    var editingNight by editingNight
    var drag by mutableStateOf<Pair<PreviewValue, Int>?>(null)
    private var trial: PreviewSession? = null
    var resetToken = 0
        set(value) {
            if (field != value) trial?.reset()
            field = value
        }

    /** Resolves an override for the named control only. */
    fun value(key: PreviewValue, saved: Int) = drag?.takeIf { it.first == key }?.second ?: saved

    /** Loads the packaged examples once per open page, without retaining the Activity. */
    fun session(context: Context, settings: Settings): PreviewSession = trial ?: PreviewSession(
        context.resources.getStringArray(R.array.preview_scenes), context.resources.getStringArray(R.array.preview_words),
        settings.usable(null).takeUnless { it == Mode.PC } ?: Mode.MIXED,
    ).also { trial = it }
}

internal val LocalPreviewAdjustments = staticCompositionLocalOf<PreviewAdjustments?> { null }

/** Returns the side being edited, initially following Android. Null edits the original single theme. */
@Composable
internal fun ThemeLibraryData.editingNight(): Boolean? =
    if (automatic) LocalPreviewAdjustments.current?.editingNight ?: LocalSystemDark.current else null

/** Resolves a preview against its selected night mode without changing the real IME or Settings. */
@Composable
internal fun previewPalette(theme: Theme, night: Boolean? = null): Map<Int, Int> {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    return remember(context, theme, config, night) {
        KeyboardColors.palette(context.createConfigurationContext(config), theme, night)
    }
}

/** Shows the shared draft and the IME's actual key, popup and candidate views in an isolated context. */
@Composable
internal fun KeyboardPreview(page: Page, settings: Settings, store: SettingsStore, drag: PreviewAdjustments, limit: Dp) {
    val context = LocalContext.current
    val session = drag.session(context, settings)
    if (!session.open) {
        TextButton(onClick = { session.open = true }) { Text(stringResource(R.string.preview_show)) }
        return
    }
    val library = remember { ThemeLibrary.get(context) }
    val themes by library.state.collectAsState()
    val stored by store.themeFlow.collectAsState()
    val current = stored ?: Theme(settings.theme, settings.keyRadiusDp)
    val night = themes.editingNight()
    val mode = session.mode.takeUnless { page == Page.THEMES || page == Page.SETUP }
    val theme = themes.forMode(mode, current, night ?: LocalSystemDark.current)
    val palette = previewPalette(theme, night)
    val width = LocalWindowInfo.current.containerSize.width
    val image by produceState<android.graphics.Bitmap?>(null, theme.image, library, width) {
        value = null
        value = withContext(Dispatchers.IO) { library.image(theme.image)?.let { KeyboardColors.decode(it, width.coerceAtLeast(1)) } }
    }
    val shape = RoundedCornerShape(dimensionResource(R.dimen.preview_radius))
    val words = remember(session.mode, session.draft.raw, settings) { session.proposals(settings) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant, shape), shape = shape,
        color = colors.surface, shadowElevation = dimensionResource(R.dimen.preview_elevation)) {
        Column {
            if (page == Page.SETUP) Conversation(session.incoming, session.sent)
            else if (session.sent.isNotEmpty()) Outgoing(session.sent, Modifier.align(Alignment.End).padding(top = 8.dp, end = 12.dp))
            DraftBar(session, words, settings)
            HorizontalDivider(color = colors.outlineVariant)
            Box(Modifier.fillMaxWidth().background(Color(palette.getValue(R.color.kb_background)))) {
                image?.let { Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                    alpha = drag.value(PreviewValue.OPACITY, theme.imageOpacity) / 100f) }
                if (session.panel == PreviewPanel.KEYS || session.panel == PreviewPanel.TOOLBAR) {
                    PreviewKeys(session, settings, theme, palette, drag, limit, words)
                } else {
                    val preview = remember(context, palette) { KeyboardColors.PreviewContext(context, palette) }
                    CompositionLocalProvider(LocalContext provides preview) {
                        PreviewPanels(session, settings, words, limit)
                    }
                }
            }
        }
    }
    session.inspection?.let { PreviewInspection(session, it) }
}

/** Fits the two local messages over the day or night illustration, allowing larger type to grow the scene. */
@Composable
internal fun Conversation(incoming: String, sent: String) {
    val inset = dimensionResource(R.dimen.settings_card_pad)
    Box(Modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.preview_scene_height)), contentAlignment = Alignment.BottomStart) {
        Image(painterResource(if (LocalSettingsDark.current) R.drawable.art_fuji_night else R.drawable.art_fuji),
            null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Column(Modifier.fillMaxWidth().padding(inset), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Image(painterResource(R.drawable.art_avatar), null, Modifier.size(dimensionResource(R.dimen.preview_avatar))
                    .clip(CircleShape).background(Color.White).padding(2.dp))
                Text(incoming, Modifier.clip(RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
                    .background(MaterialTheme.colorScheme.surface).padding(horizontal = 15.dp, vertical = 10.dp),
                    fontSize = 13.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            }
            if (sent.isNotEmpty()) Outgoing(sent, Modifier.align(Alignment.End))
        }
    }
}

/** Displays the last locally sent message without using the system clipboard or an external app. */
@Composable
private fun Outgoing(sent: String, modifier: Modifier) {
    Text(sent, modifier.widthIn(max = dimensionResource(R.dimen.preview_bubble_max)).clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
        .background(MaterialTheme.colorScheme.primary).padding(horizontal = 15.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.onPrimary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Provides a read-only rendered editor with an underlined composition, tap placement and a visible cursor. */
@Composable
private fun DraftBar(session: PreviewSession, words: List<PreviewWord>, settings: Settings) {
    val draft = session.draft
    val colors = MaterialTheme.colorScheme
    val size = dimensionResource(R.dimen.preview_action)
    val composition = draft.chosen?.let { words.getOrNull(it)?.text } ?: if (draft.example && session.mode == Mode.MIXED) {
        stringResource(R.string.preview_mixed_reading)
    } else draft.raw
    val text = buildAnnotatedString {
        append(draft.before)
        withStyle(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)) { append(composition) }
        append(draft.after)
    }
    val offset = draft.before.length + composition.length
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val caret = layout?.takeIf { it.layoutInput.text == text }?.getCursorRect(offset)
    LaunchedEffect(caret, scroll.viewportSize) {
        if (caret != null && scroll.viewportSize > 0) {
            val x = caret.left.toInt()
            scroll.scrollTo(scroll.value.coerceIn((x - scroll.viewportSize + 8).coerceAtLeast(0), x.coerceAtLeast(8)))
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).heightIn(min = size).clip(CircleShape).background(colors.background)
            .border(1.dp, colors.outlineVariant, CircleShape).padding(start = 16.dp, end = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            if (draft.empty) {
                Text(stringResource(R.string.preview_placeholder), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant, fontSize = 14.sp)
            } else {
                Text(text, Modifier.weight(1f).horizontalScroll(scroll).padding(end = 4.dp, start = 1.dp, top = 4.dp, bottom = 4.dp)
                    .pointerInput(session, composition) {
                        detectTapGestures { point -> layout?.let { session.place(it.getOffsetForPosition(point), composition) } }
                    }.drawWithContent {
                        drawContent()
                        caret?.let { drawLine(colors.primary, Offset(it.left, it.top), Offset(it.left, it.bottom), 2.dp.toPx()) }
                    }, onTextLayout = { layout = it }, maxLines = 1, softWrap = false, fontSize = 14.sp, lineHeight = 20.sp,
                    color = colors.onSurface, fontWeight = FontWeight.Medium)
                IconButton(onClick = session::clear, modifier = Modifier.size(size)) {
                    Icon(painterResource(R.drawable.art_x), stringResource(R.string.preview_clear), Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
        FilledIconButton(onClick = { session.send(settings) }, modifier = Modifier.size(size), enabled = !draft.empty) {
            Icon(painterResource(R.drawable.art_send), stringResource(R.string.preview_send), Modifier.size(21.dp))
        }
    }
}

/** Keeps local key geometry in sync with screen posture, one-handed memory, and slider edits. */
@Composable
private fun PreviewKeys(session: PreviewSession, settings: Settings, theme: Theme, palette: Map<Int, Int>, drag: PreviewAdjustments,
                        limit: Dp, words: List<PreviewWord>) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val memory by remember { KeyboardMemory.get(context) }.flow.collectAsState()
    val hand = memory.oneHandedOn(Posture.screenKey(config.smallestScreenWidthDp, config.orientation == Configuration.ORIENTATION_LANDSCAPE), settings.oneHanded)
    LaunchedEffect(hand) { session.side = null; session.widthPercent = null }
    val mode = session.mode
    val keys = settings.keyStyle
    val style = keys.copy(gapDp = drag.value(PreviewValue.GAP, keys.gapDp), textPercent = drag.value(PreviewValue.TEXT, keys.textPercent),
        spacePercent = drag.value(PreviewValue.SPACE, keys.spacePercent))
    val grid = mode == Mode.CHINESE && settings.chineseNineKey || mode == Mode.JAPANESE && settings.japaneseFlick
    val maxHeight = with(LocalDensity.current) { limit.roundToPx() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val split = !grid && !settings.floating && when (settings.split) {
            SplitLayout.ALWAYS -> true
            SplitLayout.NEVER -> false
            SplitLayout.AUTO -> session.landscape || maxWidth.value >= androidx.window.core.layout.WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND
        }
        val separator = settings.shiftSeparator && session.draft.raw.isNotEmpty() && (mode == Mode.MIXED || mode == Mode.CHINESE)
        val symbols = session.symbols
        val layout = remember(mode, grid, split, style, separator, symbols, session.shift) {
            when {
                symbols != null -> Layout.symbols(mode, split, symbols, style = style)
                grid && mode == Mode.CHINESE -> Layout.nineKey(style)
                grid -> Layout.flick(style)
                else -> Layout.letters(mode, session.shift != Shift.OFF, split, style = style, separator = separator)
            }
        }
        key(palette, session) {
            AndroidView(factory = { PreviewBoard(KeyboardColors.PreviewContext(it, palette), session) }, modifier = Modifier.fillMaxWidth(),
                update = { it.configure(settings, style, theme, hand, drag, split, maxHeight, layout, words) })
        }
    }
}

/** Hosts the same views as the IME, forwarding taps only to the page's in-memory session. */
@android.annotation.SuppressLint("ViewConstructor")
private class PreviewBoard(context: Context, private val session: PreviewSession) : FrameLayout(context) {
    private val popups = PopupLayer(context)
    private lateinit var settings: Settings
    private var words = emptyList<PreviewWord>()
    private val keyboard = KeyboardView(context, popups) { action, long, time -> session.key(action, settings, long, time) }
    private val bar = CandidateBar(context,
        onPick = { index -> words.getOrNull(index)?.let { session.accept(it.text) } },
        onExpand = { session.select(PreviewPanel.CANDIDATES) }, onTool = session::tool,
        onLongPick = { index -> session.inspection = words.getOrNull(index) })

    init {
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, MATCH_PARENT, WRAP_CONTENT)
            addView(keyboard, MATCH_PARENT, WRAP_CONTENT)
        }
        addView(rows, MATCH_PARENT, WRAP_CONTENT)
        addView(popups, MATCH_PARENT, MATCH_PARENT)
        keyboard.canLongPressEnter = {
            session.draft.raw.isNotEmpty() && (settings.keys(session.mode)?.enterLong ?: EnterLongPress.OFF) != EnterLongPress.OFF
        }
    }

    /** Measures the popup overlay only after the keys have their natural size. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        getChildAt(0).measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = getChildAt(0).measuredHeight
        popups.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    /** Applies the current geometry and input preferences without mutating the active keyboard. */
    fun configure(s: Settings, keys: KeyStyle, theme: Theme, hand: OneHandedMemory, drag: PreviewAdjustments,
                  split: Boolean, maxHeight: Int, layout: Layout, list: List<PreviewWord>) {
        val density = resources.displayMetrics.density
        settings = s
        words = if (session.panel == PreviewPanel.TOOLBAR) emptyList() else list
        bar.expressive = s.expressive
        bar.candidateHaptics = s.candidateHaptics
        bar.tools = s.tools
        bar.show(words.map { it.text }, 0, words.map { it.reading })
        bar.chosen = session.draft.chosen?.takeIf { it in words.indices }
        keyboard.apply {
            mode = session.mode
            modes = Mode.entries.filter { it != Mode.PC }
            this.split = split
            thumbHalf = drag.value(PreviewValue.THUMB, s.thumbZoneDp) * density
            oneHanded = session.side ?: hand.side
            oneHandedShare = drag.value(PreviewValue.HAND, session.widthPercent ?: hand.widthPercent) / 100f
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
            shift = session.shift
            this.layout = layout
        }
    }
}
