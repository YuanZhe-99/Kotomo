package com.yuanzhe.kotomo.ime

import android.app.LocaleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.LocaleList
import android.os.IBinder
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.TextAttribute
import android.content.ClipData
import com.yuanzhe.kotomo.ai.AiActivity
import com.yuanzhe.kotomo.ai.AiExplainRequest
import com.yuanzhe.kotomo.ai.AiHandoff
import com.yuanzhe.kotomo.ai.AiLanguage
import com.yuanzhe.kotomo.ai.AiRequest
import com.yuanzhe.kotomo.ai.ExplainLanguage
import java.util.Locale
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.yuanzhe.kotomo.settings.MainActivity
import android.content.ClipboardManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.yuanzhe.kotomo.ime.clipboard.Clip
import com.yuanzhe.kotomo.ime.clipboard.ClipboardHistory
import com.yuanzhe.kotomo.ime.clipboard.ClipboardPanel
import com.yuanzhe.kotomo.ime.clipboard.CopiedImage
import com.yuanzhe.kotomo.ime.clipboard.QuickPaste
import com.yuanzhe.kotomo.ime.clipboard.QuickPasteStrip
import com.yuanzhe.kotomo.settings.ChineseScript
import com.yuanzhe.kotomo.settings.EnterKey
import com.yuanzhe.kotomo.settings.EnterLongPress
import com.yuanzhe.kotomo.settings.SpaceKey
import com.yuanzhe.kotomo.settings.PcWide
import com.yuanzhe.kotomo.settings.Settings
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.SplitLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.annotation.RequiresApi
import androidx.compose.ui.platform.ComposeView
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.updatePadding
import androidx.core.view.WindowInsetsCompat.Type
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.dictionary.InputWords
import com.yuanzhe.kotomo.dictionary.JpRefStore
import com.yuanzhe.kotomo.dictionary.Lang as StudyLang
import com.yuanzhe.kotomo.dictionary.StudyLexicon
import com.yuanzhe.kotomo.settings.resolved
import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.PrecedingText
import com.yuanzhe.kotomo.engine.Piece
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator
import java.io.File
import com.yuanzhe.kotomo.engine.Rime
import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import java.io.IOException

/**
 * Runs the Kotomo keyboard: spike S1's input method skeleton with the S2 Chinese and S4 English
 * engines.
 *
 * Notes: UI work runs on the main thread; the native engines run only on the single engine
 * thread ([engine]). Letters build a composition shown as composing text. In English mode the
 * candidates are the typed word first (space commits it; nothing is replaced automatically), then
 * the engine's corrections and completions, and after a committed word its next-word predictions.
 * In Japanese mode Mozc converts the romaji: the composition shows kana, the first candidate is the
 * whole sentence, Enter keeps the kana.
 * In Chinese mode librime owns the composition: every key goes to the engine thread in order,
 * librime decides whether it belongs to the composition, and the main thread applies the result;
 * librime opens on the data already deployed; when the bundled data changed, [RimeDeployService]
 * deploys it in its own process and the new build replaces the old one when it is done, so typing
 * goes on meanwhile. Only before the very first deploy has finished do letters type directly. Mixed mode uses librime too until
 * the mixed coordinator (S6) exists. Each update carries a
 * generation number and a stale engine result never replaces a newer one. Password, e-mail, URL
 * and raw-key fields get direct typing with no composition and no candidates; sensitive fields
 * ([Fields.sensitive]: passwords and fields asking for no personalized learning) learn and record
 * nothing, while a field that only asks for no learning still converts Chinese and Japanese. The service is its own LifecycleOwner and SavedStateRegistryOwner
 * so Compose panels can run in its window.
 */
class KotomoService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val session = EngineSession()
    private val engine = session.engine
    private val main = session.main
    /** Engine thread only. */
    private var english: English? = null
    /** Engine thread only: Mozc, opened on first use of Japanese mode (null until then or without data). */
    private var mozc: Mozc? = null
    private var mozcTried = false
    /** Engine thread only: librime deployed and its session open. */
    private var rimeReady = false
    /** Main thread: librime was opened after the first unlock, so its build can be checked ([syncRimeBuild]). */
    private val rimeChecked = MutableStateFlow(false)
    /** Serializes [syncRimeBuild]: the settings watch and a finished deploy both call it. */
    private val rimeBuildLock = Mutex()

    private lateinit var keyboard: KeyboardView
    private lateinit var barContainer: FrameLayout
    private lateinit var candidateBar: CandidateBar
    private lateinit var detailsBar: CandidateDetailsBar
    private lateinit var panelHost: FrameLayout
    private lateinit var content: LinearLayout
    private var emojiPanel: ComposeView? = null
    private var candidatesPanel: ComposeView? = null
    /** Main thread: the active word inspection panel, including Japanese forms and patterns. */
    private var formsPanel: ComposeView? = null
    private val formsView = androidx.compose.runtime.mutableStateOf<FormsView?>(null)
    /** Reopening the same inspected word before editing resumes its tabs and scroll positions. */
    private var recentForms: FormsView? = null
    private var currentFormsTarget: Inflection.Target? = null
    private var focusedFormsTarget: Inflection.Target? = null
    private var formsReturnToSegments = false
    private var formsPickAction: ((text: String, reading: String) -> Unit)? = null
    private var formsSwitchChineseAction: (() -> Unit)? = null
    /** Engine thread only: built-in Japanese dictionary opened lazily from `jp_dict.kdic`. */
    private var japaneseDict: JapaneseDict? = null
    private var japaneseDictTried = false
    /** Layered Japanese reference dictionary stack (user-installed layers + built-in seed). */
    @Volatile private var japaneseDictStack: JapaneseDict.JapaneseDictStack? = null
    private var japaneseDictGen: Long = -2L
    private val grammarPatternsState = androidx.compose.runtime.mutableStateOf<List<GrammarPatterns.Pattern>>(emptyList())
    private var grammarPatternsLoaded = false
    private var vocabStore: VocabStore? = null
    private val savedVocabState = androidx.compose.runtime.mutableStateOf<List<VocabItem>>(emptyList())
    private var vocabWatchJob: Job? = null
    private var japaneseSpeaker: JapaneseSpeaker? = null
    private val speakerState = androidx.compose.runtime.mutableStateOf(JapaneseSpeaker.State())
    private var speakerWatchJob: Job? = null
    /** Main thread: whether Japanese dictionary AI explanation pill may be shown (follows `ai.enabled` + sensitivity gates). */
    private val canExplainWithAiState = androidx.compose.runtime.mutableStateOf(false)
    private var kanjiScript: KanjiScript? = null
    private var detailsToken = 0
    private var popupOverlayActive = false
    private var quickStripWanted = false
    private var segmentPanel: ComposeView? = null
    private var quickPanel: ComposeView? = null
    private var clipboardPanel: ComposeView? = null
    /** Main thread: the app the clipboard panel was opened in (its package), for the per-app toggle. */
    private val clipboardApp = androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Owns the single tool surface until the user exits or its field becomes invalid. */
    private var toolPanel: ComposeView? = null
    private var translationTarget: AiText? = null
    private var translationView: TranslationView? = null
    /** Main thread: whether the current field accepts image input via `commitContent`. */
    private var quickAcceptsImages by androidx.compose.runtime.mutableStateOf(false)
    /** Main thread: whether the current field is a number field for [QuickPasteStrip]. */
    private var quickNumberField by androidx.compose.runtime.mutableStateOf(false)
    /** The quick-paste strip above the keys (shown in the candidate bar's place). */
    private lateinit var quickStrip: ComposeView
    private lateinit var clipboard: ClipboardManager
    private lateinit var history: ClipboardHistory
    private val quickPaste = QuickPaste()
    private var clipGeneration = 0L
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClip() }
    /** Hides the strip when the offer runs out; one pending at a time. */
    private val quickStripTimeout = Runnable { updateQuickStrip() }
    /** Main thread: librime has a session (mirrors the engine thread's rimeReady). */
    private var rimeOpen = false
    /** Main thread: a toolbar notice shown for a moment, or null. */
    private var notice: String? = null
    /** Main thread: the last AI replacement, offered as Undo until the next key, or null. */
    private var aiUndo: AiUndo? = null
    /** One explicitly inserted whole-word preview, valid only in this editor until the next key. */
    private var wordUndo: WordUndo? = null
    /** The live dictionary can resume once, on the same editor and unchanged composing span. */
    private var explainReturn: EditorRange? = null
        set(value) {
            main.removeCallbacks(explanationTimeout)
            field = value
        }
    /** Discards the suspended panel if the host never regains focus after closing AI. */
    private val explanationTimeout = Runnable { discardExplanation() }

    private val composing = StringBuilder()
    /** Engine thread: Mixed mode's coordinator and the composition it holds. */
    private val mixed = MixedEngine()
    /** Engine thread: where the compiled cross-language lexicon lies in the APK, looked up once. */
    private var lexicon: MixedEngine.Lexicon? = null
    private var lexiconTried = false
    /** Main thread: whether [candidates] currently shows idle next-word predictions (T10-N01). */
    private var showingNextWords = false
    /** Static collocation index (`collocations.kcol`, opened once on the engine thread). */
    @Volatile private var collocations: Collocations? = null
    private var collocationsLoc: MixedEngine.Lexicon? = null
    @Volatile private var collocationsTried = false
    /** Main thread: the snapshot whose candidates Mixed mode shows, or null before it arrived. */
    private var mixedSnapshot: Snapshot? = null
    /** Main thread: for each shown Mixed candidate, its index in the snapshot, or a negative marker. */
    private var mixedIndexes = emptyList<Int>()
    /** Main thread: the engine may still hold a Mixed composition that the keyboard dropped. */
    /** Main thread: the piece of the best Mixed candidate chosen in the segment panel, or null. */
    private var mixedFocus: Int? = null
    /** Main thread: that piece's readings as the engine listed them, once they arrived. */
    private var mixedSpan: Snapshot? = null
    /** Main thread: fallback hiragana for [mixedFocus] when neither the piece nor [mixedSpan] carries kana. */
    private var mixedFocusHira = ""
    /** Main thread: the field serial and text of the last Mixed commit, until another key or field switch (T12-C03). */
    private var mixedUndo: Pair<Int, String>? = null
    /** Main thread: last observed [mayPersonalize] value, to flush session state when personalization turns off. */
    private var lastMayPersonalize = true

    /** The generation of the newest Mixed conversion asked for; the engine thread reads it to drop a stale later stage. */
    @Volatile private var mixedLatest = 0

    /** What the last Mixed commit taught (field serial, store epoch, delta), for [undoMixed] (T09-L02). */
    private var mixedLearned: Triple<Int, Long, Learned.CommitDelta>? = null
    private var mixedHeld = false
    /** Last UTC ms when decayed learned entries were synced to the native engine (T15-L01). */
    private var lastLearnedSyncMs = 0L
    /** In-memory confirmed text window and ephemeral in-field pairs (T09-C01, T10-C04). */
    private val contextTracker = ContextTracker()
    /** The candidate the space key chose ([SpaceKey.NEXT]): the field shows it and Enter commits it. */
    private var spaceFocus: Int? = null
    /** Pending space ([SpaceKey.NEXT]) presses queued before the engine answered (T09-P05). */
    private var spacePendingSteps = 0
    /** Whether Enter was pressed while [spacePendingSteps] were waiting for the engine answer. */
    private var spacePendingCommit = false
    /** Main thread: the engine thread is deciding what a Mixed commit commits; keys wait in line. */
    private var mixedAwaiting = false
    private val queuedKeys = ArrayDeque<Triple<KeyAction, Boolean, Long>>()
    /** Main thread: counts the fields and cursor moves a late commit must not cross. */
    private var fieldSerial = 0
    /** Main thread: the generation and stage of the candidates on screen ([takes]). */
    private var shownGeneration = 0L
    private var shownStage = 0
    /** Main thread: librime calls asked and answered; candidates are drawn for the last one only. */
    private var rimeAsked = 0
    private var rimeAnswered = 0
    private var candidates = emptyList<String>()
    private var inputWords: InputWords? = null
    private var extraSuggestions: Job? = null
    private var matchedWords = emptyMap<String, InputWords.Hit>()
    private var matchedInput = ""
    private var generation = 0
    /** Main thread: the emoji index (loaded off the main thread at start), for emoji suggestions. */
    private var emojiIndex: EmojiIndex? = null
    /** Main thread: the emoji among the shown candidates (picked as emoji, not as words). */
    private var emojiShown = emptySet<String>()
    /** Main thread: for each shown Chinese candidate, librime's index, or -1 for an emoji. */
    private var rimeIndexes = emptyList<Int>()
    /** Main thread: the kana reading Mozc gave for the current Japanese composition. */
    private var japaneseReading = ""
    /** Main thread: the current Japanese conversion's segments (bunsetsu), as Mozc gave them. */
    private var japaneseSegments = emptyList<Mozc.Segment>()
    /** Main thread: the Japanese candidates shown, each with its own reading (candidate details). */
    private var japaneseCandidates = emptyList<Candidates.Japanese>()
    /** Main thread: the segment being edited in the segment panel, or null for the whole sentence. */
    private var segmentFocus: Int? = null
    /** Main thread: Mozc could not open (no data in this build); Japanese mode says so once typing. */
    private var japaneseUnavailable = false
    /** librime's latest preedit and candidates, as last applied on the main thread. */
    private var chinesePreedit = ""
    /**
     * Main thread: whether the letter keys on screen hold the separator in Shift's place (B1,
     * A10), or null when another layout (9-key, symbols, keypad, flick) is shown.
     */
    private var separatorShown: Boolean? = null
    /** Main thread: librime's raw input (the letters typed) as last applied, for switching modes. */
    private var chineseInput = ""
    /** Main thread: the mode fixed for the current app, or null (Compose state for the quick panel). */
    private val pinnedHere = androidx.compose.runtime.mutableStateOf<Mode?>(null)
    /** Main thread: the idiom completions from the downloaded Idioms dictionary (PLAN §10.8). */
    private var idioms = Idioms.NONE

    /** Main thread: the input view's root and the floating keyboard's grip, once the views exist. */
    private var inputRoot: InputRoot? = null
    private var floatGrip: FloatGrip? = null

    /**
     * Applies the floating keyboard setting (PLAN §10.9): the root takes the window's height with
     * a transparent background and places the keys, at most `kb_float_width` wide, where they were
     * dragged; the grip shows above the candidate bar. The PC layout never floats.
     */
    private fun applyFloating() {
        val root = inputRoot ?: return
        val on = settings.floating && mode != Mode.PC
        val color = KeyboardColors.color(this, R.color.kb_background)
        root.floatWidth = minOf((resources.displayMetrics.widthPixels * FLOAT_SHARE).toInt(), resources.getDimensionPixelSize(R.dimen.kb_float_width))
        root.floating = on
        root.setBackgroundColor(if (on) android.graphics.Color.TRANSPARENT else color)
        // The theme's picture lies behind the bar and the keys (PLAN §11.4).
        val picture = KeyboardColors.background
        if (picture != null) content.background = ThemeBackground(color, picture.first, picture.second) else content.setBackgroundColor(if (on) color else android.graphics.Color.TRANSPARENT)
        floatGrip?.visibility = if (on) View.VISIBLE else View.GONE
    }

    /**
     * Reports the keyboard's insets: while floating, the app keeps its whole window (nothing is
     * pushed up) and only the keyboard's own box takes touches (PLAN §10.9).
     */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val root = inputRoot ?: return
        if (!root.floating || !root.isShown) return
        val at = IntArray(2).also(root::getLocationInWindow)
        val bottom = at[1] + root.height
        outInsets.contentTopInsets = bottom
        outInsets.visibleTopInsets = bottom
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(Rect(root.contentRect).apply { offset(at[0], at[1]) })
    }

    /** Main thread: the autofill suggestion strip over the toolbar (Android 11 and later). */
    private var inlineAutofill: InlineAutofill? = null

    /**
     * Asks the autofill service for inline suggestions to show in the bar (PLAN §10.10).
     * Returns: null (no request) when the switch is off, before the first unlock, or when the
     * system's inline UI does not take Kotomo's style.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!settings.inlineAutofill || locked) return null
        val strip = inlineAutofill ?: InlineAutofill(this).also { inlineAutofill = it }
        return strip.request(uiExtras)
    }

    /** Shows the autofill service's inline suggestions over the idle toolbar. */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val strip = inlineAutofill ?: return false
        strip.show(if (settings.inlineAutofill) response.inlineSuggestions else emptyList())
        return true
    }

    /** Main thread: what is kept for the current app (empty in sensitive and direct fields); Compose state for the More panel. */
    private val appSettings = androidx.compose.runtime.mutableStateOf(AppMemory())
    private var chineseCandidates = emptyList<String>()
    /** The last word committed in English mode, for predictions and bigram context. */
    private var previousWord: String? = null
    /**
     * Main thread: where each letter of [composing] was tapped, in the English engine's layout
     * space ([English.touchPoint]); null for a letter typed without a position.
     */
    private val taps = ArrayList<Pair<Int, Int>?>()
    private var mode = Mode.MIXED
    private var symbols = false
    private var symbolPage = 0
    private val shiftState = ShiftState()
    private val shift get() = shiftState.state
    /** Main thread: the field gets direct typing ([Fields.direct]). */
    private var direct = false
    /** Main thread: the field is sensitive ([Fields.sensitive]): nothing is learned or recorded. */
    private var sensitive = false
    /** Main thread: what the current field is for (e-mail, web address, phone, code, …). */
    private var field = Field.TEXT
    /** Main thread: smart quotes and bracket pairing for the current field (PLAN §10.8). */
    private val punctuation = SmartPunctuation()
    /** Main thread: the PC layout's page and modifiers (PLAN §10.11). */
    private val pc = PcInput { requestHideSelf(0) }
    /** Main thread: the Chinese script remembered for the current app, or null to follow the settings (Compose state, so the quick panel follows it). */
    private var appScript by androidx.compose.runtime.mutableStateOf<ChineseScript?>(null)
    /** Main thread: when the last plain space was typed (uptime), for the double-space full stop; 0 after other keys. */
    private var lastSpaceAt = 0L
    /** Main thread: a space was typed after a picked English word, which smart space may move. */
    private var autoSpaced = false
    /** Main thread: librime's latest candidates with their spelling and type. */
    private var rimeCandidates = emptyList<Rime.Candidate>()
    /** Main thread: the window's fold (hinge position and state), or null on devices without one. */
    private var fold: FoldingFeature? = null
    private var createdAt = 0L
    private lateinit var store: SettingsStore
    /** The job applying the store's changes; replaced when the store changes at the first unlock. */
    private var settingsWatch: Job? = null
    /**
     * Before the first unlock (Direct Boot, PLAN §8.1): only read-only built-in data, no personal
     * data read or written. Set on the main thread, read on the engine thread too.
     */
    @Volatile private var locked = false
    /** The theme the current views were built with (PLAN §11.4). */
    private var appliedLook: com.yuanzhe.kotomo.settings.Theme? = null
    /** Tracks night mode separately because a System or Material You theme may keep its identity. */
    private var appliedNight = false
    /** Set only during Android's synchronous configuration restart of the same visible editor. */
    private var repaintingEditor: Pair<EditorInfo, InputConnection>? = null
    private var displayConfig = Configuration()
    private var lastResize = 0L
    private var composingEnd = -1
    private var boundEditor: EditorRange? = null
    private var resizing: EditorRange? = null
    private val expireResize = Runnable { discardResize() }
    private var backgroundLoad: Job? = null
    private val systemNight get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    /** The saved themes and the theme each mode uses (PLAN §11.4). */
    private val themeLibrary by lazy { com.yuanzhe.kotomo.settings.ThemeLibrary.get(this) }

    /**
     * Resolves the mode override, automatic light/dark copy and original theme in priority order.
     */
    private fun lookFor(m: Mode): com.yuanzhe.kotomo.settings.Theme {
        val current = store.themeFlow.value ?: com.yuanzhe.kotomo.settings.Theme(settings.theme, settings.keyRadiusDp)
        return if (locked) current else themeLibrary.state.value.forMode(m, current, systemNight)
    }

    /**
     * Rebuilds the views when the theme for the mode in use is not the one they were built with
     * (a theme edit, or a mode with its own theme).
     * Side effects: replaces the input view and reattaches the active editing panel.
     */
    private fun checkLook() {
        if (appliedLook == null || (appliedNight == systemNight && appliedLook == lookFor(mode))) return
        rebuildViews(keepCandidates = true)
    }

    /** Replaces the input view, optionally carrying over the visible composition without another query. */
    private fun rebuildViews(keepCandidates: Boolean = false) {
        val previous = candidateBar
        val overlay = editingPanel()
        val visibility = keyboard.visibility
        setInputView(onCreateInputView())
        if (keepCandidates) restoreKeyboard(previous, visibility, overlay) else refresh(0)
    }

    /** Retains only surfaces that support reattachment to the same editor. */
    private fun editingPanel(): ComposeView? = (panelHost.getChildAt(0) as? ComposeView)?.takeIf {
        it === formsPanel || it === segmentPanel || it === candidatesPanel || it === toolPanel
    }

    /** Identifies panels using both the bar and key area, including during a width change. */
    private fun fullPanelVisible(): Boolean {
        if (!::panelHost.isInitialized) return false
        val panel = panelHost.getChildAt(0) ?: return false
        return panel === formsPanel || panel === toolPanel
    }

    /** Attaches the tool with its own in-memory state for the lifetime of this field. */
    private fun showToolPanel(panel: ComposeView) {
        toolPanel = panel
        attachFullPanel(panel)
    }

    /** Cancels preview work before releasing the tool surface. */
    private fun closeToolPanel() {
        if (toolPanel == null) return
        toolPanel = null
        translationTarget = null
        translationView?.close()
        translationView = null
    }

    /** Restores the previous key visibility, candidate selection and open panel in the new views. */
    private fun restoreKeyboard(previous: CandidateBar, visibility: Int, overlay: ComposeView?) {
        keyboard.visibility = visibility
        layoutKeyboard(settings)
        candidateBar.restoreFrom(previous)
        if (overlay != null) {
            (overlay.parent as? ViewGroup)?.removeView(overlay)
            panelHost.removeAllViews()
            panelHost.addView(overlay)
            resizePanel()
        }
        updateQuickStrip()
    }

    /** Sizes a detached-key overlay using the current layout rather than its previous measured height. */
    private fun resizePanel() {
        val panel = editingPanel() ?: return
        val bar = if (fullPanelVisible()) resources.getDimensionPixelSize(R.dimen.bar_height) else 0
        val height = keyboard.keyAreaHeight() + bar
        if (panel.layoutParams.height != height) panel.layoutParams = panel.layoutParams.apply { this.height = height }
        if (panel === toolPanel) avoidHinge(panel)
        updateHeaderVisibility()
    }

    /** Keeps controls on the larger usable side of an opaque hinge. A continuous display uses its full width. */
    private fun avoidHinge(panel: ComposeView) {
        val hinge = fold?.takeIf { it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL &&
            it.occlusionType == FoldingFeature.OcclusionType.FULL }?.bounds
        val width = panelHost.width
        if (hinge == null || width <= 0 || settings.floating) {
            panel.setPadding(0, 0, 0, 0)
            return
        }
        val x = IntArray(2).also(panelHost::getLocationInWindow)[0]
        val left = (hinge.left - x).coerceIn(0, width)
        val right = (hinge.right - x).coerceIn(0, width)
        if (left >= width - right) panel.setPadding(0, 0, width - left, 0) else panel.setPadding(right, 0, 0, 0)
    }

    /** Reflows the current keyboard without dismissing the Space selection or issuing another conversion. */
    private fun reflow() {
        if (!::keyboard.isInitialized) return
        layoutKeyboard(settings)
        resizePanel()
        keyboard.requestLayout()
    }
    /** Main thread: the settings in force (the store's latest value; no I/O to read). */
    private val settings: Settings get() = store.current

    /** The interface language chosen on Kotomo's Interface language page (B8), or null to follow the system. */
    private var appLocales: LocaleList? = null
    /** The resources in [appLocales] for the window's current configuration; made when first needed. */
    private var localized: Resources? = null

    /**
     * Returns the service's resources in the interface language chosen in Kotomo (B8, device
     * feedback 2026-11-13). Android gives a per-app language to activities, but an input method's
     * window takes the display's configuration, so the keyboard looks its strings up here.
     * Notes: main thread; cached until the configuration or the chosen language changes, so the
     * key path pays nothing for it.
     */
    override fun getResources(): Resources {
        val base = super.getResources()
        val locales = appLocales ?: return base
        return localized ?: createConfigurationContext(Configuration(base.configuration).apply { setLocales(locales) })
            .resources.also { localized = it }
    }

    /** Handles resizing, including older Android releases that rebuild the input view inside super. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        localized = null
        val changes = displayConfig.updateFrom(newConfig)
        val resized = changes and (android.content.pm.ActivityInfo.CONFIG_ORIENTATION or
            android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE or android.content.pm.ActivityInfo.CONFIG_SCREEN_LAYOUT or
            android.content.pm.ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or android.content.pm.ActivityInfo.CONFIG_DENSITY) != 0
        if (resized) lastResize = SystemClock.uptimeMillis()
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val changing = appliedLook != null && (appliedNight != night || resized)
        val previous = if (changing && currentInputStarted && (isInputViewShown || resizing != null)) candidateBar else null
        val visibility = if (previous != null) keyboard.visibility else View.GONE
        val overlay = if (previous != null) editingPanel() else null
        val info = currentInputEditorInfo
        val connection = currentInputConnection
        // Some Android builds restart the input view inside super even with uiMode declared.
        if (previous != null && info != null && connection != null) repaintingEditor = info to connection
        try {
            super.onConfigurationChanged(newConfig)
        } finally {
            repaintingEditor = null
        }
        if (!changing) return
        if (previous != null && previous !== candidateBar && info === currentInputEditorInfo &&
            connection != null && connection === currentInputConnection && currentInputStarted) {
            restoreKeyboard(previous, visibility, overlay)
        } else if (changes and android.content.pm.ActivityInfo.CONFIG_DENSITY != 0) {
            rebuildViews(keepCandidates = true)
        } else {
            checkLook()
            if (resized) reflow()
        }
    }

    /**
     * Reads the interface language chosen in Kotomo (B8) and, when it changed since the views were
     * built, builds them again in it.
     * Side effects: may set a new input view. Notes: main thread, when the keyboard opens (one
     * binder call, not on the key path); per-app languages exist from Android 13.
     */
    private fun checkLanguage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val chosen = getSystemService(LocaleManager::class.java).applicationLocales.takeUnless { it.isEmpty }
        if (chosen == appLocales) return
        appLocales = chosen
        localized = null
        if (appliedLook != null) rebuildViews()
    }

    override fun onCreate() {
        super.onCreate()
        displayConfig.setTo(resources.configuration)
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        locked = !getSystemService(UserManager::class.java).isUserUnlocked
        store = if (locked) SettingsStore.forDirectBoot(this) else SettingsStore.get(this)
        lifecycleScope.launch { emojiIndex = runCatching { EmojiIndex.load(this@KotomoService) }.getOrNull() }
        clipboard = getSystemService(ClipboardManager::class.java)
        if (locked) {
            ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        } else {
            watchClipboard()
            LearningData.attach(::clearLearning)
        }
        // Folding, unfolding and half-folding relayout at once; the composition stays as it is.
        lifecycleScope.launch {
            runCatching {
                WindowInfoTracker.getOrCreate(this@KotomoService).windowLayoutInfo(this@KotomoService).collect { info ->
                    fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                    reflow()
                }
            }
        }
        settingsWatch = watchSettings()
        mode = settings.usable(memory()?.current?.lastMode)
        checkLanguage()
        ContextCompat.registerReceiver(
            this, deployDone, IntentFilter(RimeDeployService.ACTION_DONE), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        engine.post {
            english = openEnglish()
            openRime()
        }
    }

    /**
     * Returns the keyboard's own memory (the last mode, the mode and script per app, the emoji
     * history), or null before the first unlock, when credential-protected storage cannot be read
     * (Direct Boot).
     */
    private fun memory() = if (locked) null else KeyboardMemory.get(this)

    /** Receives the first unlock and leaves Direct Boot. */
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = leaveDirectBoot()
    }

    /**
     * Switches from Direct Boot to the person's data after the first unlock: their settings, the
     * clipboard history and their mode, and librime reopened on their user directory.
     * Notes: main thread; the cached panels are rebuilt, since they were made without personal data.
     */
    private fun leaveDirectBoot() {
        if (!locked) return
        locked = false
        unregisterReceiver(unlocked)
        settingsWatch?.cancel()
        store = SettingsStore.get(this)
        settingsWatch = watchSettings()
        watchClipboard()
        LearningData.attach(::clearLearning)
        mode = settings.usable(memory()?.current?.lastMode ?: mode)
        emojiPanel = null
        formsPanel = null
        quickPanel = null
        clipboardPanel = null
        if (toolPanel != null) showKeyboard()
        ensureVocabStore()
        engine.post {
            mixed.detach()
            Rime.shutdown()
            rimeReady = false
            openRime()
        }
    }

    /**
     * Clears the learning data while the keyboard runs (Privacy → Clear learning data,
     * [LearningData]): on the engine thread librime and Mozc close, their files go, and librime
     * opens again on its deployed data (Mozc opens on the next Japanese key).
     * Side effects: keeps the composition as typed. The erasure and [done] survive a display change.
     */
    private fun clearLearning(done: () -> Unit) {
        commitComposition()
        EngineSession.worker.post {
            mixed.detach()
            Rime.shutdown()
            rimeReady = false
            mozc?.close()
            mozc = null
            mozcTried = false
            LearningData.deleteFiles(this)
            openRime()
            done()
        }
    }

    /**
     * Opens librime on the engine thread and reports the result to the main thread.
     * Notes: the app ships compiled data; it only needs unpacking (once per version). Without it
     * (a build made without the Linux prebuild) the phone compiles in RimeDeployService. Every
     * step is recorded for the diagnostics page: what was unpacked, whether librime opened, and
     * what it does with a fixed probe. Before the first unlock librime opens on the
     * device-protected shared data with a throwaway user directory, records nothing and starts
     * no deploy.
     */
    private fun openRime() {
        val files = RimeFiles(this)
        val beforeUnlock = locked
        val check = StringBuilder()
        var unpacked = false
        try {
            val unpackMs = files.unpack(this)
            unpacked = true
            check.append("unpack=").append(if (unpackMs > 0) "${unpackMs}ms" else "kept")
            val user = if (beforeUnlock) files.lockedUser.apply { deleteRecursively() } else files.user
            user.mkdirs()
            check.append(" prebuilt=").append(files.prebuilt).append(" userBuild=").append(files.hasBuild)
            if (files.prebuilt) {
                rimeReady = Rime.initialize(files.shared.path, user.path)
                if (unpackMs > 0 && !beforeUnlock) {
                    files.writeReport(unpackMs, 0, rimeReady)
                    files.writeStatus(if (rimeReady) RimeFiles.Status.Prebuilt else RimeFiles.Status.Failed("prebuilt data did not open"))
                }
            } else if (files.hasBuild && !beforeUnlock) {
                rimeReady = Rime.initialize(files.shared.path, user.path)
            }
            check.append(" open=").append(rimeReady)
            if (rimeReady) check.append(" | ").append(Rime.selfCheck())
        } catch (e: Throwable) {
            rimeReady = false
            check.append(" error=").append(e.javaClass.simpleName).append(": ").append(e.message.orEmpty())
        }
        if (!beforeUnlock) runCatching { files.writeCheck(check.toString()) }
        val open = rimeReady
        val sharedOpencc = File(files.shared, "opencc")
        main.post {
            rimeOpen = open
            applyEngineSettings()
            // The settings watch then deploys if this version's data or the fuzzy rules need it.
            if (!beforeUnlock) rimeChecked.value = unpacked
            lifecycleScope.launch(Dispatchers.IO) {
                val loaded = KanjiScript.load(sharedOpencc)
                withContext(Dispatchers.Main) {
                    if (loaded != null) {
                        kanjiScript = loaded
                        if (composing.isNotEmpty() && mode == Mode.MIXED && !direct) refresh(0)
                    }
                }
            }
            refresh(0)
        }
    }

    /**
     * Applies changes made in the settings app at once: relayout and the engines' options.
     * Returns: the collecting job (cancelled when the store changes after the first unlock).
     */
    private fun watchSettings() = lifecycleScope.launch {
        // The fuzzy-pinyin rules and the double-pinyin scheme decide which librime build the keyboard needs; act only on the
        // stored values (not the defaults before the first read) and never before the first unlock.
        launch {
            combine(rimeChecked, store.loaded.filterNotNull().map { Triple(it.chineseFuzzy, it.doublePinyin, it.chineseKeyCorrection) }.distinctUntilChanged(), ::Pair)
                .collect { (checked, rules) -> if (checked && !locked) syncRimeBuild(rules.first, rules.second, rules.third) }
        }
        // The person's dictionaries rewrote librime's tables: re-selecting the schema reloads them
        // (doc/en-us/dictionaries.md). Their files are personal data, never read before the first unlock.
        if (!locked) {
            // Mixed mode's learned readings (a commit, the settings page, Clear learning data):
            // the engine is told what they add to each reading's cost, off the key path.
            launch {
                MixedLearning.get(this@KotomoService).flow.collect { learned ->
                    val now = System.currentTimeMillis()
                    lastLearnedSyncMs = now
                    val entries = learned.learnEntries(now)
                    syncMixedLearning(entries)
                }
            }
            // `privacy.learned_encrypted`: the stored value (not the default before the first
            // read) decides the form of the learned readings' file.
            launch {
                store.loaded.filterNotNull().map { it.learnedEncrypted }.distinctUntilChanged()
                    .collect { MixedLearning.get(this@KotomoService).setEncrypted(it) }
            }
            launch {
                DictionaryStore.get(this@KotomoService).state.map { it.generation }.distinctUntilChanged()
                    .collect {
                        if (it > 0) {
                            extraSuggestions?.cancel()
                            inputWords = null
                            matchedWords = emptyMap()
                            applyEngineSettings()
                            store.loaded.value?.let { s -> syncRimeBuild(s.chineseFuzzy, s.doublePinyin, s.chineseKeyCorrection) }
                            val dictionaries = DictionaryStore.get(this@KotomoService)
                            val updated = dictionaries.inputWords()
                            if (dictionaries.state.value.generation == it) inputWords = updated.takeUnless { index -> index.empty }
                        }
                    }
            }
            // Invalidate completions on either switch and on equal-size replacements with a new revision.
            launch {
                val dictionaries = DictionaryStore.get(this@KotomoService)
                dictionaries.state.map { s -> s.packs.firstOrNull { it.meta.id == Idioms.PACK && s.enabled(it) } }
                    .distinctUntilChanged()
                    .collectLatest { pack ->
                        idioms = if (pack == null) Idioms.NONE else withContext(Dispatchers.IO) { Idioms.from(dictionaries.packTable(Idioms.PACK)) }
                    }
            }
            launch {
                JpRefStore.get(this@KotomoService).state.map { it.generation }.distinctUntilChanged()
                    .collect { gen ->
                        engine.post {
                            if (gen != japaneseDictGen) japaneseDictStack = null
                        }
                    }
            }
        }
        if (!locked) launch {
            // A theme edit or a new theme for a mode repaints everything (PLAN §11.4); not before
            // the first unlock, when the library's files cannot be read.
            kotlinx.coroutines.flow.combine(store.themeFlow, themeLibrary.state) { _, _ -> Unit }.collect { checkLook() }
        }
        store.flow.collect {
            if (!it.ai.enabled || it.incognito) {
                if (translationTarget != null) showKeyboard()
                AiHandoff.clear()
                aiUndo = null
                discardExplanation()
            }
            if (mode !in it.modes) discardExplanation()
            // A new theme repaints the keys and the active inspection surface.
            checkLook()
            // The mode in use was just hidden: move to one the language choice still offers.
            if (::keyboard.isInitialized && mode !in it.modes) switchMode(it.usable(mode), 0)
            if (::candidateBar.isInitialized) candidateBar.tools = it.tools
            if (!it.clipboard.quickPaste) quickPaste.done()
            syncPrivacyState()
            refresh(0)
            if (toolPanel != null) resizePanel()
            applyEngineSettings()
        }
    }

    private val deployConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {}
        override fun onServiceDisconnected(name: ComponentName) {}
    }
    private var deployBound = false

    /** Binds to [RimeDeployService], which deploys on bind (main thread). */
    private fun startDeploy() {
        if (deployBound) return
        deployBound = bindService(Intent(this, RimeDeployService::class.java), deployConnection, BIND_AUTO_CREATE)
    }

    /** Receives the deploy process's result and swaps the new build in on the engine thread. */
    private val deployDone = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (deployBound) {
                unbindService(deployConnection)
                deployBound = false
            }
            if (!intent.getBooleanExtra(RimeDeployService.EXTRA_OK, false)) {
                refresh(0)
                return
            }
            // The rules may have changed while it deployed: a build staged for other rules is not
            // swapped in ([RimeFiles.promote]), and the files are compared with the rules again
            // only after the swap, so a deploy that just finished is never started twice.
            reopenRime({ it.promote() || it.hasBuild || it.prebuilt }) {
                lifecycleScope.launch { store.loaded.value?.let { syncRimeBuild(it.chineseFuzzy, it.doublePinyin, it.chineseKeyCorrection) } }
            }
        }
    }

    /**
     * Restarts librime on the engine thread after its build changed, then applies the settings
     * and drops the composition on the main thread.
     * Inputs: prepare runs with librime shut down and returns whether a build is there to open;
     * [then] runs on the main thread once librime is open again and the files are settled.
     */
    private fun reopenRime(prepare: (RimeFiles) -> Boolean, then: () -> Unit = {}) {
        engine.post {
            val files = RimeFiles(this@KotomoService)
            mixed.detach()
            Rime.shutdown()
            rimeReady = false
            if (prepare(files)) rimeReady = Rime.initialize(files.shared.path, files.user.path)
            val open = rimeReady
            main.post {
                rimeOpen = open
                applyEngineSettings()
                clearChinese()
                refresh(0)
                then()
            }
        }
    }

    /**
     * Brings librime's build in line with this version's data, the fuzzy-pinyin [rules] (PLAN
     * §9.6), the [double] pinyin scheme (PLAN §10.4; it applies wherever pinyin is typed,
     * Mixed mode included) and Chinese mode's key [correction] (feedback B2): writes or removes the rule file, then deploys in the deploy process
     * when the build is not current, or, with prebuilt data and the default state (no rule on, full pinyin, the correction on), drops the deployed build so
     * librime reads the prebuilt data again (nothing compiles on the phone then).
     * Notes: main thread, files on the IO dispatcher; the keyboard keeps typing on the previous
     * build until the new one is swapped in. Never before the first unlock.
     */
    private suspend fun syncRimeBuild(rules: Set<FuzzyRule>, double: DoublePinyin?, correction: Boolean) = rimeBuildLock.withLock {
        // DictionaryStore can publish before openRime finishes. The first checked emission above
        // reconciles the latest rules and pack files, including changes during extraction.
        if (locked || !rimeChecked.value) return@withLock
        val files = RimeFiles(this)
        val (drop, deploy) = withContext(Dispatchers.IO) {
            val text = Fuzzy.yaml(rules, double, correction)
            files.writeFuzzy(text)
            if (files.prebuilt && text == null && !files.packs.isFile) files.hasBuild to false else false to !files.current
        }
        if (drop) reopenRime({ it.dropBuild(); true })
        if (deploy) startDeploy()
    }

    /**
     * Opens the English dictionary in place from the APK (engine thread).
     * Returns: the engine, or null when the asset is missing or unreadable; English mode then
     * falls back to the typed word alone.
     */
    private fun openEnglish(): English? = try {
        assets.openFd(ENGLISH_DICT).use { English.open(applicationInfo.sourceDir, it.startOffset, it.length) }
    } catch (_: IOException) {
        null
    }

    /** Builds the keyboard, keeping a current editing surface available for reattachment during a resize. */
    override fun onCreateInputView(): View {
        emojiPanel = null
        if (!::panelHost.isInitialized || editingPanel() == null) {
            candidatesPanel = null
            formsPanel = null
            segmentPanel = null
        }
        quickPanel = null
        clipboardPanel = null
        val look = lookFor(mode)
        val cached = KeyboardColors.background?.first?.takeIf { look.image != null && appliedLook?.image == look.image }
        KeyboardColors.apply(this, look, cached)
        appliedNight = systemNight
        appliedLook = look
        backgroundLoad?.cancel()
        if (!locked && look.image != null && cached == null) {
            val width = resources.displayMetrics.widthPixels
            backgroundLoad = lifecycleScope.launch {
                val image = withContext(Dispatchers.IO) {
                    themeLibrary.image(look.image)?.let { KeyboardColors.decode(it, width) }
                } ?: return@launch
                if (appliedLook == look) {
                    KeyboardColors.apply(this@KotomoService, look, image)
                    applyFloating()
                }
            }
        }
        createdAt = SystemClock.uptimeMillis()
        window.window?.decorView?.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
        }
        val popups = PopupLayer(this)
        popupOverlayActive = false
        keyboard = KeyboardView(this, popups, ::onKey)
        keyboard.canLongPressEnter = ::hasEnterLongPress
        detailsBar = CandidateDetailsBar(this) { clearDetails() }
        candidateBar = CandidateBar(this, ::pick, ::toggleCandidates, ::onTool, ::showDetails) { leaveSearch(toPanel = true) }
        candidateBar.onListChanged = ::clearDetails
        candidateBar.tools = settings.tools
        candidateBar.candidateHaptics = settings.candidateHaptics
        panelHost = FrameLayout(this).apply { addView(keyboard) }
        keyboard.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (Probe.coldStartMs == null) Probe.coldStartMs = SystemClock.uptimeMillis() - createdAt
                keyboard.post { keyboard.viewTreeObserver.removeOnDrawListener(this) }
            }
        })
        if (!lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        quickStrip = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                quickPaste.offer.collectAsState().value?.let { copied ->
                    QuickPasteStrip(
                        copied,
                        numberField = quickNumberField,
                        acceptsImages = quickAcceptsImages,
                        onPaste = { text ->
                            if (clipboardAllowedHere() && settings.clipboard.quickPaste) {
                                currentInputConnection?.commitText(text, 1)
                            }
                            quickPaste.done()
                            updateQuickStrip()
                        },
                        onPasteImage = { img ->
                            if (clipboardAllowedHere() && settings.clipboard.quickPaste) {
                                pasteImageBytes(img.bytes, img.mime)
                            }
                            quickPaste.done()
                            updateQuickStrip()
                        },
                        onMore = ::toggleQuickPanel,
                        onClose = {
                            quickPaste.done()
                            updateQuickStrip()
                        },
                    )
                }
            }
        }
        val barHeight = resources.getDimensionPixelSize(R.dimen.bar_height)
        // Autofill suggestions and quick paste share the candidate bar's fixed-height slot so
        // offering, dismissing, or switching between them never changes the keyboard's height.
        barContainer = FrameLayout(this).apply {
            addView(candidateBar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Built once: the system asks for the request before the first input view exists.
            val strip = inlineAutofill ?: InlineAutofill(this).also { inlineAutofill = it }
            (strip.view.parent as? ViewGroup)?.removeView(strip.view)
            strip.obscured = false
            strip.paint()
            barContainer.addView(strip.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            candidateBar.onIdle = { strip.barIdle = it }
            // Suggestions put aside wait behind a key at the toolbar's start (A5).
            strip.onWaiting = { candidateBar.autofillWaiting = it }
            candidateBar.autofillWaiting = strip.waiting
            candidateBar.onAutofill = { strip.dismissed = false }
            popups.onOverlayActive = {
                popupOverlayActive = it
                syncAutofillObscured()
            }
        }
        barContainer.addView(quickStrip, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(barContainer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight))
            addView(detailsBar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(panelHost)
        }
        val root = InputRoot(this, content, popups)
        inputRoot = root
        floatGrip = FloatGrip(this) { dx, dy -> root.moveBy(dx, dy) }.also { content.addView(it, 0) }
        applyFloating()
        // The window reaches under the navigation bar, where the system draws its own keyboard
        // buttons; the keys stay above it on every device and posture. The insets are read on the
        // window's decor view, since the input view's parents do not pass them on.
        window.window?.decorView?.let { decor ->
            ViewCompat.setOnApplyWindowInsetsListener(decor) { v, insets ->
                val bottom = bottomInset(insets)
                if (content.paddingBottom != bottom) {
                    content.updatePadding(bottom = bottom)
                    reflow()
                }
                ViewCompat.onApplyWindowInsets(v, insets)
            }
            ViewCompat.getRootWindowInsets(decor)?.let { content.updatePadding(bottom = bottomInset(it)) }
            ViewCompat.requestApplyInsets(decor)
        }
        return root
    }

    /** The bottom space the system keeps for itself: the navigation bar or its tappable buttons. */
    private fun bottomInset(insets: WindowInsetsCompat) = maxOf(
        insets.getInsets(Type.navigationBars()).bottom,
        insets.getInsets(Type.tappableElement()).bottom,
    )

    /**
     * Reads the window's size and the fold's position for the layout (PLAN §8.10).
     * Notes: main thread; the fold comes from the WindowManager flow collected in onCreate, in
     * the same window coordinates as the window metrics [bounds] (read once per refresh).
     */
    private fun posture(bounds: android.graphics.Rect): Posture {
        val density = resources.displayMetrics.density
        val f = fold
        val hinge = f?.bounds
        return Posture(
            bounds.width() / density, bounds.height() / density,
            hingeX = if (hinge != null && f.orientation == FoldingFeature.Orientation.VERTICAL && f.isSeparating) {
                hinge.left.toFloat()..hinge.right.toFloat()
            } else null,
            tabletopBottom = if (hinge != null && f.orientation == FoldingFeature.Orientation.HORIZONTAL && f.state == FoldingFeature.State.HALF_OPENED) {
                hinge.bottom.toFloat()
            } else null,
        )
    }

    /**
     * Passes the settings the engines hold to the engine thread: the Chinese script (the app's
     * remembered one first) and no learning in incognito mode, in sensitive fields and before the
     * first unlock (librime's private schema; T12).
     * Notes: setLearning re-selects the schema, which resets its options, so the script options
     * are set after it; exactly one of them is on, or none for OpenCC standard Traditional.
     */
    private fun applyEngineSettings() {
        val script = appScript ?: settings.chineseScript
        val learning = mayPersonalize
        val nine = nineKey
        engine.post {
            if (rimeReady) {
                Rime.setNineKey(nine)
                Rime.setLearning(learning)
                Rime.setOption("zh_hans", script == ChineseScript.SIMPLIFIED)
                Rime.setOption("zh_hant_tw", script == ChineseScript.TAIWAN)
                Rime.setOption("zh_hant_hk", script == ChineseScript.HONG_KONG)
            }
            // Load the bounded ranking indexes off the key path when the output region changes.
            if (script != regionalScript) {
                regionalScript = script
                val words = Regional.table(script)?.let { Regional.words(java.io.File(RimeFiles(this).shared, "opencc/$it")) }.orEmpty()
                val names = if (script == ChineseScript.HONG_KONG) {
                    assets.open(Regional.HK_NAMES).bufferedReader().useLines { it.toSet() }
                } else emptySet()
                main.post { regionalWords = words; regionalNames = names }
            }
        }
    }

    /** Main thread: whether the Chinese 9-key layout is up, so librime runs its 9-key schema. */
    private var nineKey = false

    /** Engine thread: the script whose regional words were read last. */
    private var regionalScript: ChineseScript? = null
    /** Main thread: the regional words of the Taiwan or Hong Kong script, empty otherwise (PLAN §10.3). */
    private var regionalWords: Set<String> = emptySet()
    /** Supplemental names for the current region, published with its OpenCC phrase set. */
    private var regionalNames: Set<String> = emptySet()

    /**
     * Changes the Chinese script from the quick panel: for every app, and remembered for the
     * current one (not in incognito mode, sensitive or direct fields).
     */
    private fun setScript(script: ChineseScript) {
        val app = currentInputEditorInfo?.packageName
        if (app != null && appConfigurable) {
            appScript = script
            memory()?.update { m -> m.withApp(app) { it.copy(script = script) } }
        }
        store.set { it.copy(chineseScript = script) }
        applyEngineSettings()
    }

    /** Opens or closes the page of every candidate in the keyboard's place. */
    private fun toggleCandidates() {
        if (panelHost.getChildAt(0) === candidatesPanel || panelHost.getChildAt(0) === segmentPanel) {
            showKeyboard()
            return
        }
        if (mode == Mode.JAPANESE && !direct && japaneseSegments.isNotEmpty()) return showSegments()
        if (mode == Mode.MIXED && !direct && mixedPieces().isNotEmpty()) return showSegments()
        val height = keyboard.keyAreaHeight()
        val panel = candidatesPanel ?: ComposeView(this).also { view ->
            candidatesPanel = view
            view.setContent {
                CandidatesPanel(
                    candidates = shownCandidates,
                    onPick = { index ->
                        buzzCandidate(panelHost)
                        clearDetails()
                        val at = if (mode == Mode.MIXED && !direct) mixedIndexes.getOrNull(index) else null
                        val prefix = at != null && at >= 0 &&
                            mixedSnapshot?.candidates?.getOrNull(at)?.let { !it.sentence && it.pieces.isNotEmpty() } == true
                        if (!prefix) showKeyboard()
                        pick(index)
                    },
                    onBack = ::showKeyboard,
                    onLongPick = ::showDetails,
                    tags = shownTags,
                    revision = mixedRevision.longValue,
                )
            }
        }
        shownCandidates.value = candidates
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /** Registers once after unlock. Only the IME handles refresh requests from the history page. */
    private fun watchClipboard() {
        history = ClipboardHistory.get(this)
        clipboard.addPrimaryClipChangedListener(clipListener)
        lifecycleScope.launch {
            for (request in history.refreshRequests) onClip(refresh = true)
        }
    }

    /**
     * Checks the current system clip on a notification, input view opening or explicit history visit.
     * Notes: waits for stored privacy choices and the last refusal without blocking the main thread.
     * A finished editor can linger in Android's EditorInfo. Only an active connection supplies policy.
     */
    private fun onClip(refresh: Boolean = false) {
        if (!::history.isInitialized) return
        val info = currentInputEditorInfo.takeIf { currentInputStarted }
        val allowedAtCopy = clipboardAllowedHere()
        lifecycleScope.launch {
            history.awaitLoaded()
            val prefs = store.loaded.filterNotNull().first()
            if (refresh && !prefs.clipboard.history) return@launch
            val allowed = allowedAtCopy && ClipboardHistory.allowedIn(info, prefs) && clipboardAllowedHere()
            readPrimaryClip(allowed, refresh)
        }
    }

    /** Records permitted clips. An explicit history refresh never replaces or revives a quick-paste offer. */
    private fun readPrimaryClip(allowed: Boolean, refresh: Boolean) {
        val clip = try { clipboard.primaryClip } catch (_: SecurityException) { return }
        if (clip == null || ClipboardHistory.sensitive(clip)) {
            // An earlier async image cannot revive quick paste after a sensitive copy or a clear.
            clipGeneration++
            quickPaste.done()
            updateQuickStrip()
            return
        }
        val generationAtCopy = if (refresh) clipGeneration else ++clipGeneration
        val copied = history.onPrimaryClip(
            clip,
            allowed,
            contentResolver,
            onImage = { offered ->
                main.post {
                    if (!refresh && generationAtCopy == clipGeneration && settings.clipboard.quickPaste && clipboardAllowedHere()) {
                        quickPaste.offer(offered)
                        updateQuickStrip()
                    }
                }
            },
        ) ?: return
        if (!refresh && settings.clipboard.quickPaste && clipboardAllowedHere()) {
            quickPaste.offer(copied)
            updateQuickStrip()
        }
    }

    /** Returns whether [info] advertises support for any image MIME type via `EditorInfoCompat`. */
    private fun acceptsImages(info: EditorInfo?): Boolean {
        val target = info ?: return false
        return EditorInfoCompat.getContentMimeTypes(target).any { pattern ->
            ClipboardHistory.SUPPORTED_IMAGE_MIMES.any { ClipboardHistory.mimeMatches(it, pattern) }
        }
    }

    /** Identifies the current focused field for per-field quick-paste typing suppression. */
    private fun currentFieldKey(): String = currentInputEditorInfo?.let { "${it.packageName.orEmpty()}#${it.fieldId}" }.orEmpty()

    /**
     * Suppresses the current quick-paste offer in the current field once typing or text insertion
     * starts there, so word commits never make an already-seen clip bounce back.
     */
    private fun suppressQuickPasteInField(onlyWhenShown: Boolean) {
        if (onlyWhenShown && !quickStripWanted) return
        if (quickPaste.offer.value == null) return
        quickPaste.suppressIn(currentFieldKey())
        if (quickStripWanted) updateQuickStrip()
    }

    /** Checks the active editor even before its keyboard view opens, including per-app privacy. */
    private fun clipboardAllowedHere(): Boolean {
        if (locked) return false
        val info = currentInputEditorInfo.takeIf { currentInputStarted }
        return ClipboardHistory.allowedIn(info, store.loaded.value ?: settings) &&
            info?.packageName?.let { memory()?.current?.app(it)?.incognito } != true
    }

    /** Shows a fresh offer only in an eligible field with room in the candidate bar. */
    private fun updateQuickStrip() {
        if (!::quickStrip.isInitialized) return
        val info = currentInputEditorInfo
        val numberField = ((info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
        val imageField = acceptsImages(info)
        quickNumberField = numberField
        quickAcceptsImages = imageField
        val now = System.currentTimeMillis()
        val offer = quickPaste.current(now, currentFieldKey())
        val composingNow = composing.isNotEmpty() || chinesePreedit.isNotEmpty()
        val hasChips = offer != null && QuickPaste.chips(offer, numberField, imageField).isNotEmpty()
        quickStripWanted = settings.clipboard.quickPaste &&
            clipboardAllowedHere() &&
            hasChips &&
            aiUndo == null && wordUndo == null &&
            notice == null &&
            !composingNow &&
            emojiSearch == null &&
            ::panelHost.isInitialized &&
            panelHost.getChildAt(0) === keyboard
        updateHeaderVisibility()
        main.removeCallbacks(quickStripTimeout)
        val remaining = quickPaste.remainingMs(now)
        if (remaining > 0) main.postDelayed(quickStripTimeout, remaining)
    }

    /** Keeps popup overlay, detail-bar, and quick-paste obscuring state synchronized with [inlineAutofill]. */
    private fun syncAutofillObscured() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val showingFusedPanel = fullPanelVisible()
            inlineAutofill?.obscured = popupOverlayActive ||
                showingFusedPanel ||
                (::detailsBar.isInitialized && detailsBar.current != null) ||
                quickStripWanted
        }
    }

    /** Clears any open candidate details sheet and restores the regular candidate bar. */
    private fun clearDetails() {
        detailsToken++
        if (::detailsBar.isInitialized && detailsBar.current != null) detailsBar.show(null)
        updateHeaderVisibility()
    }

    /**
     * Coordinates visibility across `barContainer` (`candidateBar` + `quickStrip` + autofill)
     * and `detailsBar`, and updates the expand/collapse arrow on [candidateBar].
     */
    private fun updateHeaderVisibility() {
        if (!::detailsBar.isInitialized) return
        val showingFusedPanel = fullPanelVisible()
        val showingDetails = !showingFusedPanel && detailsBar.current != null
        val detailsVis = if (showingDetails) View.VISIBLE else View.GONE
        if (detailsBar.visibility != detailsVis) detailsBar.visibility = detailsVis
        val barContainerVis = if (showingFusedPanel || showingDetails) View.GONE else View.VISIBLE
        if (barContainer.visibility != barContainerVis) barContainer.visibility = barContainerVis
        val quickVis = if (!showingFusedPanel && !showingDetails && quickStripWanted) View.VISIBLE else View.GONE
        if (quickStrip.visibility != quickVis) quickStrip.visibility = quickVis
        val candidateVis = if (quickStripWanted) View.GONE else View.VISIBLE
        if (candidateBar.visibility != candidateVis) candidateBar.visibility = candidateVis
        candidateBar.expanded = ::panelHost.isInitialized && (panelHost.getChildAt(0) === candidatesPanel || panelHost.getChildAt(0) === segmentPanel)
        syncAutofillObscured()
    }

    /** Opens the clipboard history in the keyboard's place (the toolbar's clipboard button). */
    private fun showClipboard() {
        if (locked) return showNotice(getString(R.string.locked_notice))
        commitComposition()
        onClip(refresh = true)
        history.expire()
        // The app being typed in, for "Not in this app"; none in fields that keep nothing anyway.
        clipboardApp.value = currentInputEditorInfo?.packageName?.takeIf { ClipboardHistory.allowedIn(currentInputEditorInfo, settings.copy(incognito = incognito, clipboard = settings.clipboard.copy(excludedApps = emptySet()))) }
        val height = keyboard.height
        val panel = clipboardPanel ?: ComposeView(this).also { view ->
            clipboardPanel = view
            view.setContent {
                val c = store.flow.collectAsState().value.clipboard
                val app = clipboardApp.value
                ClipboardPanel(
                    history.items.collectAsState(), c.retentionDays, c.history,
                    onPaste = {
                        currentInputConnection?.commitText(it, 1)
                        quickPaste.done()
                        showKeyboard()
                    },
                    onPin = { clip, on -> history.pin(clip.id, on) },
                    onDelete = { history.delete(it.id) },
                    onBack = ::showKeyboard,
                    onManage = { onTool(Tool.SETTINGS) },
                    appExcluded = app?.let { it in c.excludedApps },
                    onExclude = { off ->
                        if (app != null) store.set { it.copy(clipboard = it.clipboard.copy(excludedApps = if (off) it.clipboard.excludedApps + app else it.clipboard.excludedApps - app)) }
                    },
                    onPasteImage = ::pasteImageClip,
                    loadThumb = history::loadThumbnail,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /**
     * Decrypts [clip]'s stored image on `Dispatchers.IO` and commits it to the focused field via
     * `InputConnectionCompat.commitContent`; shows a brief notice if the field rejects images.
     */
    private fun pasteImageClip(clip: Clip) {
        val image = clip.image ?: return
        val targetInfo = currentInputEditorInfo
        val accepted = targetInfo?.let { EditorInfoCompat.getContentMimeTypes(it).toList() }.orEmpty()
        if (targetInfo == null || ClipboardHistory.chooseCommitMime(image.mime, accepted) == null) {
            showKeyboard()
            showNotice(getString(R.string.clip_image_unsupported))
            return
        }
        quickPaste.done()
        showKeyboard()
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = history.readImageBytes(clip) ?: return@launch
            commitPreparedImage(bytes, image.mime, targetInfo, accepted)
        }
    }

    /**
     * Prepares an in-memory copied image on `Dispatchers.IO` and commits it to the focused field
     * via `InputConnectionCompat.commitContent`.
     */
    private fun pasteImageBytes(bytes: ByteArray, mime: String) {
        val targetInfo = currentInputEditorInfo
        val accepted = targetInfo?.let { EditorInfoCompat.getContentMimeTypes(it).toList() }.orEmpty()
        if (targetInfo == null || ClipboardHistory.chooseCommitMime(mime, accepted) == null) {
            showNotice(getString(R.string.clip_image_unsupported))
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            commitPreparedImage(bytes, mime, targetInfo, accepted)
        }
    }

    /** Writes a temporary share file via `FileProvider` and calls `commitContent` back on `main`. */
    private suspend fun commitPreparedImage(
        bytes: ByteArray,
        sourceMime: String,
        targetInfo: EditorInfo,
        accepted: List<String>,
    ) {
        val prepared = history.prepareShareFile(cacheDir, bytes, sourceMime, accepted) ?: run {
            main.post {
                if (currentInputEditorInfo === targetInfo) showNotice(getString(R.string.clip_image_unsupported))
            }
            return
        }
        val (shareFile, commitMime) = prepared
        val uri = FileProvider.getUriForFile(this, "$packageName.clipboard.fileprovider", shareFile)
        val desc = android.content.ClipDescription(getString(R.string.clip_tag_image), arrayOf(commitMime))
        withContext(Dispatchers.Main) {
            val ic = currentInputConnection
            if (currentInputEditorInfo !== targetInfo || ic == null) return@withContext
            val ok = InputConnectionCompat.commitContent(
                ic,
                targetInfo,
                InputContentInfoCompat(uri, desc, null),
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null,
            )
            if (!ok) showNotice(getString(R.string.clip_image_unsupported))
        }
    }

    /** Main thread: one-handed mode before the first unlock, when nothing may be written (null: none chosen). */
    private var lockedOneHanded: OneHandedMemory? = null
    /** Main thread: the one-handed side in force, for the quick panel. */
    private val quickOneHanded = androidx.compose.runtime.mutableStateOf(com.yuanzhe.kotomo.settings.OneHanded.OFF)

    /** Names the current screen and orientation (PLAN §8.10: one-handed mode is kept per device and orientation). */
    private fun screenKey(): String = resources.configuration.let {
        Posture.screenKey(it.smallestScreenWidthDp, it.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
    }

    /**
     * Returns one-handed mode on this screen in this orientation: as last chosen there, or, on a
     * screen never set, the side the settings chose before it was kept per screen.
     */
    private fun oneHandedHere(): OneHandedMemory =
        lockedOneHanded ?: memory()?.current?.oneHandedOn(screenKey(), settings.oneHanded) ?: OneHandedMemory(settings.oneHanded)

    /**
     * Changes one-handed mode on this screen in this orientation (the side buttons, the grip, the
     * quick panel); before the first unlock only until the keyboard closes.
     */
    private fun setOneHanded(change: (OneHandedMemory) -> OneHandedMemory) {
        val m = memory()
        if (m == null) lockedOneHanded = change(oneHandedHere()) else m.update { it.withOneHanded(screenKey(), settings.oneHanded, change) }
        refresh(0)
    }

    /** Main thread: the mode the quick panel shows (set each time it opens). */
    private val quickMode = androidx.compose.runtime.mutableStateOf(Mode.MIXED)
    /** The tools the bar does not show (hidden or without room), for the More panel's grid. */
    private val moreTools = androidx.compose.runtime.mutableStateOf(emptyList<Tool>())

    /** Opens or closes the quick settings (the toolbar's first button) in the keyboard's place. */
    private fun toggleQuickPanel() {
        if (panelHost.getChildAt(0) === quickPanel) {
            showKeyboard()
            return
        }
        quickMode.value = mode
        moreTools.value = Tool.configurable.sortedBy { settings.toolOrder.indexOf(it) } - candidateBar.shownTools.toSet()
        val height = keyboard.height
        val panel = quickPanel ?: ComposeView(this).also { view ->
            quickPanel = view
            view.setContent {
                QuickPanel(
                    store = store,
                    script = appScript,
                    onScript = ::setScript,
                    mode = quickMode,
                    oneHanded = quickOneHanded,
                    onOneHanded = { side -> setOneHanded { it.copy(side = side) } },
                    pinned = pinnedHere,
                    onPin = ::pinHere,
                    onOpenSettings = { onTool(Tool.SETTINGS) },
                    onBack = ::showKeyboard,
                    moreTools = moreTools,
                    onTool = ::onTool,
                    app = appSettings,
                    onApp = ::setForApp,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    private val shownCandidates = androidx.compose.runtime.mutableStateOf(emptyList<String>())
    /** Invalidates pending taps in both candidate grids when a different native snapshot arrives. */
    private val mixedRevision = androidx.compose.runtime.mutableLongStateOf(0L)
    private var prefixLabels = emptyMap<Int, String>()
    private val shownTags = androidx.compose.runtime.mutableStateOf(emptyList<String>())

    /**
     * Routes a long press on candidate [index] to offline word inspection or the compact details bar.
     * Retains the source-specific script and Forget actions alongside the candidate's reading.
     * Notes: main thread, from what the last engine update carried; Mozc POS/forms arrive later.
     */
    private fun showDetails(index: Int, overrideText: String? = null) {
        if (wordUndo != null) return
        val text = overrideText ?: candidates.getOrNull(index) ?: return
        val rimeIndex = rimeIndexes.getOrElse(index) { index }
        val chinese = usesRime && !direct
        val rime = if (chinese && rimeIndex >= 0) rimeCandidates.getOrNull(rimeIndex) else null
        val emoji = overrideText == null && (text in emojiShown || (chinese && rimeIndex == Candidates.EMOJI))
        if (mode == Mode.MIXED && !direct) {
            val mixedCandidate = mixedIndexes.getOrNull(index)?.takeIf { it >= 0 }
                ?.let { mixedSnapshot?.candidates?.getOrNull(it) }
            showMixedDetails(index, text, mixedCandidate, emoji = emoji)
            return
        }
        val token = ++detailsToken
        val reading = when {
            emoji -> ""
            rime != null -> rime.comment.trim()
            mode == Mode.JAPANESE -> japaneseCandidates.firstOrNull { it.text == text }?.reading ?: japaneseReading
            else -> ""
        }
        val source = getString(
            when {
                emoji -> R.string.source_emoji
                rime != null -> when (rime.type) {
                    "user_phrase" -> R.string.source_learned
                    "user_table" -> R.string.source_your_dictionaries
                    "sentence" -> R.string.source_sentence
                    "completion" -> R.string.source_prediction
                    "punct" -> R.string.source_symbol
                    else -> R.string.source_chinese
                }
                mode == Mode.JAPANESE -> if (japaneseCandidates.any { it.cross && it.text == text }) R.string.source_cross_language else R.string.source_japanese
                mode == Mode.ENGLISH && index == 0 && text == composing.toString() -> R.string.source_typed
                mode == Mode.ENGLISH -> R.string.source_english
                else -> R.string.source_typed
            },
        )
        val info = if (reading.isEmpty()) source else getString(R.string.candidate_details, reading, source)
        val actions = ArrayList<CandidateAction>(2)
        if (!emoji && chinese) {
            kanjiScript?.toJapanese(text)?.let { ja ->
                val syllableCount = chinesePreedit.trim().split(' ').count { it.isNotEmpty() }
                if (text.length >= syllableCount) {
                    actions += CandidateAction(getString(R.string.candidate_to_japanese, ja)) {
                        applyChineseScriptSwitch(ja)
                    }
                }
            }
        }
        if (rime?.type == "user_phrase") {
            actions += CandidateAction(getString(R.string.candidate_forget)) { forget(index) }
        }
        if (!emoji && mode == Mode.JAPANESE && !direct) {
            kanjiScript?.toChinese(text, activeChineseScript())?.let { zh ->
                actions += CandidateAction(getString(R.string.candidate_to_chinese, zh)) {
                    commitJapaneseLiteral(zh)
                }
            }
        }
        val fallbackState = CandidateDetailsState(info, actions)
        if (mode == Mode.JAPANESE && !direct && !emoji && (reading.isNotEmpty() || text.isNotEmpty())) {
            val topSentence = japaneseCandidates.firstOrNull()?.text
            val segmentsForForms = if (japaneseSegments.size > 1 && text == topSentence) {
                japaneseSegments.map { seg -> (seg.candidates.firstOrNull()?.value ?: seg.reading) to seg.reading }
            } else {
                listOf(text to reading)
            }
            val zhSwitch = kanjiScript?.toChinese(text, activeChineseScript())?.takeIf { it != text }
            resolveAndOpenJapanese(
                token = token,
                info = JapaneseResolver.CandidateInfo(
                    text = text,
                    reading = reading,
                    segments = segmentsForForms,
                    isEmoji = false,
                    isMixed = false,
                    chineseSwitch = zhSwitch,
                ),
                fallback = fallbackState,
                returnToSegments = ::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel,
                onPick = { chosenText, _ -> commitJapaneseLiteral(chosenText) },
                onSwitchChinese = zhSwitch?.let { zh -> { commitJapaneseLiteral(zh) } },
            )
            return
        }
        if (!emoji && !direct && (chinese || mode == Mode.ENGLISH) && text.any(Char::isLetter)) {
            val lang = if (chinese && text.any { it.code > 0x2fff }) StudyLang.ZH else StudyLang.EN
            openStudy(lang, text, reading, fallbackState.copy(info = source), index)
            return
        }
        detailsBar.show(fallbackState)
        updateHeaderVisibility()
    }

    /**
     * Shows Mixed-mode details for [text] (reading, source/shared label, and optional `→ 日` / `→ 中`
     * script switch), opening the fused Japanese conjugation/dictionary panel directly for Category A/B
     * Japanese candidates and the offline study panel for single Chinese and English words.
     */
    private fun showMixedDetails(
        index: Int,
        text: String,
        candidate: SnapshotCandidate?,
        emoji: Boolean = false,
        focusPiece: Piece? = null,
    ) {
        val token = ++detailsToken
        val extra = matchedWords[text]?.takeIf { matchedInput == composing.toString() && candidate == null && !emoji }
        val reading = if (extra != null) extra.reading else if (candidate != null && !emoji && candidate.target == Lang.JAPANESE) {
            candidate.pieces.joinToString("") { it.reading }
        } else {
            ""
        }
        val shared = candidate != null && !emoji && isSharedZhJa(candidate)
        val source = getString(
            when {
                emoji -> R.string.source_emoji
                extra != null -> if (extra.reading.isEmpty()) R.string.source_english else R.string.source_japanese
                candidate == null -> R.string.source_typed
                shared -> R.string.source_shared_zh_ja
                candidate.crossLanguage -> R.string.source_cross_language
                candidate.target == Lang.JAPANESE -> R.string.source_japanese
                candidate.target == Lang.ENGLISH -> R.string.source_english
                else -> R.string.source_chinese
            },
        )
        val info = if (reading.isEmpty()) source else getString(R.string.candidate_details, reading, source)
        val actions = ArrayList<CandidateAction>(2)
        var zhSwitchSurface: String? = null
        if (!emoji && candidate != null) {
            when (candidate.target) {
                Lang.CHINESE -> kanjiScript?.toJapanese(text)?.let { ja ->
                    actions += CandidateAction(getString(R.string.candidate_to_japanese, ja)) {
                        applyMixedScriptSwitch(ja, Lang.JAPANESE, candidate, focusPiece)
                    }
                }
                Lang.JAPANESE -> kanjiScript?.toChinese(text, activeChineseScript())?.let { zh ->
                    zhSwitchSurface = zh.takeIf { it != text }
                    actions += CandidateAction(getString(R.string.candidate_to_chinese, zh)) {
                        applyMixedScriptSwitch(zh, Lang.CHINESE, candidate, focusPiece)
                    }
                }
                Lang.ENGLISH -> Unit
            }
        }
        val fallbackState = CandidateDetailsState(info, actions)
        val prelimInfo = JapaneseResolver.CandidateInfo(
            text = text,
            reading = reading,
            segments = candidate?.pieces?.map { it.text to it.reading }?.ifEmpty { listOf(text to reading) }
                ?: listOf(text to reading),
            isEmoji = emoji,
            isMixed = true,
            mixedTarget = candidate?.target ?: extra?.let { if (it.reading.isEmpty()) Lang.ENGLISH else Lang.JAPANESE },
            mixedLastTyped = candidate?.pieces?.lastOrNull()?.typed,
            chineseSwitch = zhSwitchSurface,
        )
        val hasJapaneseCandidate = (candidate != null || extra?.reading?.isNotEmpty() == true) &&
            JapaneseResolver.isJapaneseCandidate(prelimInfo) &&
            (reading.isNotEmpty() || (candidate?.pieces?.size ?: 0) > 1 || focusPiece != null || candidate?.target == Lang.JAPANESE)
        if (!hasJapaneseCandidate) {
            if (!emoji && text.any(Char::isLetter) && candidate?.pieces.orEmpty().size <= 1) {
                val lang = when (candidate?.target) {
                    Lang.CHINESE -> StudyLang.ZH
                    Lang.JAPANESE -> StudyLang.JA
                    Lang.ENGLISH -> StudyLang.EN
                    null -> if (KanjiScript.isPureHan(text)) StudyLang.ZH else StudyLang.EN
                }
                openStudy(lang, text, reading, fallbackState.copy(info = source), index, shared)
                return
            }
            detailsBar.show(fallbackState)
            updateHeaderVisibility()
            return
        }
        val raw = composing.toString()
        val returnToSegments = ::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel
        val onPick: (String, String) -> Unit = if (focusPiece != null) {
            { chosenText, chosenReading -> lockMixedPieceFromForms(focusPiece, chosenText, chosenReading) }
        } else {
            { chosenText, _ -> commitMixedLiteral(chosenText) }
        }
        val onSwitchChinese: (() -> Unit)? = if (candidate == null) null else zhSwitchSurface?.let { zh ->
            { applyMixedScriptSwitch(zh, Lang.CHINESE, candidate, focusPiece) }
        }
        resolveAndOpenJapanese(
            token = token,
            info = prelimInfo,
            fallback = fallbackState,
            returnToSegments = returnToSegments,
            mixedRaw = raw,
            mixedPiecesForReading = candidate?.pieces.orEmpty(),
            onPick = onPick,
            onSwitchChinese = onSwitchChinese,
        )
    }

    /**
     * Shows details or opens the fused Japanese panel when long-pressing item [index] inside [SegmentPanel].
     */
    private fun showSegmentDetails(index: Int) {
        if (mode == Mode.MIXED && !direct) {
            val focus = mixedFocus
            if (focus == null) {
                val (text, at) = mixedSentences().getOrNull(index) ?: return
                val c = if (at >= 0) mixedSnapshot?.candidates?.getOrNull(at) else null
                showMixedDetails(index, text, c)
                return
            }
            val piece = mixedPieces().getOrNull(focus) ?: return
            val (candidate, _) = mixedChoices(piece, composing.toString()).getOrNull(index) ?: return
            showMixedDetails(index, candidate.text, candidate, focusPiece = piece)
            return
        }
        val focus = segmentFocus ?: return run {
            val jp = japaneseCandidates.getOrNull(index) ?: return
            // T09-P03: index Japanese panel items directly so spliced emoji in `candidates` cannot shift them.
            showDetails(index, overrideText = jp.text)
        }
        val seg = japaneseSegments.getOrNull(focus) ?: return
        val cand = Candidates.segment(seg).getOrNull(index) ?: return
        val token = ++detailsToken
        val reading = cand.reading.ifEmpty { seg.reading }
        val source = getString(R.string.source_japanese)
        val info = if (reading.isEmpty()) source else getString(R.string.candidate_details, reading, source)
        val actions = ArrayList<CandidateAction>(2)
        val zhSwitch = kanjiScript?.toChinese(cand.text, activeChineseScript())?.takeIf { it != cand.text }
        kanjiScript?.toChinese(cand.text, activeChineseScript())?.let { zh ->
            actions += CandidateAction(getString(R.string.candidate_to_chinese, zh)) {
                if (focus == japaneseSegments.lastIndex) showKeyboard()
                reconvert(Candidates.pick(japaneseSegments, focus, zh) ?: return@CandidateAction, focus + 1)
            }
        }
        val fallbackState = CandidateDetailsState(info, actions)
        if (reading.isNotEmpty() || cand.text.isNotEmpty()) {
            resolveAndOpenJapanese(
                token = token,
                info = JapaneseResolver.CandidateInfo(
                    text = cand.text,
                    reading = reading,
                    segments = listOf(cand.text to reading),
                    chineseSwitch = zhSwitch,
                ),
                fallback = fallbackState,
                returnToSegments = true,
                onPick = { chosenText, _ -> lockJapaneseSegmentFromForms(focus, chosenText) },
                onSwitchChinese = zhSwitch?.let { zh ->
                    {
                        if (focus == japaneseSegments.lastIndex) showKeyboard()
                        val spans = Candidates.pick(japaneseSegments, focus, zh)
                        if (spans != null) reconvert(spans, focus + 1)
                    }
                },
            )
            return
        }
        detailsBar.show(fallbackState)
        updateHeaderVisibility()
    }

    /** Lazily builds the layered Japanese dictionary stack (user packs + built-in `jp_dict.kdic`) on the engine thread. */
    private fun ensureJapaneseDictStackOnEngine(): JapaneseDict.JapaneseDictStack {
        if (!japaneseDictTried) {
            japaneseDictTried = true
            japaneseDict = JapaneseDict.openAsset(this)
        }
        val gen = if (locked) -1L else JpRefStore.get(this).state.value.generation
        val existing = japaneseDictStack
        if (existing != null && gen == japaneseDictGen) return existing
        val userLayers = if (locked) emptyList() else JpRefStore.get(this).openLayers()
        val allLayers = ArrayList<JapaneseDict.DictLayer>(userLayers.size + 1)
        allLayers.addAll(userLayers)
        japaneseDict?.let {
            allLayers.add(
                JapaneseDict.DictLayer(
                    id = JapaneseDict.JapaneseDictStack.BUILTIN_ID,
                    title = getString(R.string.jp_dict_source_builtin),
                    dict = it,
                    builtIn = true,
                ),
            )
        }
        return JapaneseDict.JapaneseDictStack(allLayers).also {
            japaneseDictStack = it
            japaneseDictGen = gen
        }
    }

    /** Opens word details in the existing panel slot. Index actions require the original word and field. */
    private fun openStudy(lang: StudyLang, text: String, reading: String, details: CandidateDetailsState, index: Int,
        shared: Boolean = false, japanesePick: (() -> Unit)? = null) {
        val segments = segmentPanel != null && panelHost.getChildAt(0) === segmentPanel
        val expanded = candidatesPanel != null && panelHost.getChildAt(0) === candidatesPanel
        val serial = fieldSerial
        val raw = composing.toString()
        val askedMode = mode
        val chineseInputAtOpen = chineseInput
        val actions = listOf(CandidateAction(getString(R.string.preview_insert)) {
            if (japanesePick != null) {
                japanesePick()
            } else if (segments) {
                val current = mixedFocus?.let { mixedPieces().getOrNull(it) }
                val surface = if (current == null) mixedSentences().getOrNull(index)?.first
                    else mixedChoices(current, raw).getOrNull(index)?.first?.text
                if (surface == text) pickSegment(index)
            } else if (candidates.getOrNull(index) == text) {
                if (expanded) showKeyboard()
                pick(index)
            }
        }) + details.actions
        val guarded = actions.map { action ->
            CandidateAction(action.label) {
                if (serial == fieldSerial && mode == askedMode && raw == composing.toString() && chineseInputAtOpen == chineseInput &&
                    (segments || japanesePick != null || candidates.getOrNull(index) == text)) action.onClick()
            }
        }
        clearDetails()
        formsView.value = null
        val vocab = ensureVocabStore()
        val speaker = ensureSpeaker()
        speaker.clearNotice()
        val canSwitch = shared || (lang != StudyLang.EN && kanjiScript?.isSharedJapaneseKanji(text, activeChineseScript()) == true)
        val inspection = StudySelection(lang)
        val panel = ComposeView(this).also { formsPanel = it }
        panel.setContent {
            val prefs by store.flow.collectAsState()
            val canSave = mayPersonalize && vocab?.ready?.collectAsState()?.value == true
            StudyPanel(lang, text, reading, details.copy(actions = guarded), canSwitch, prefs.study.resolved(), kanjiScript,
                if (canSave) savedVocabState.value else emptyList(),
                if (canSave) ({ item -> if (serial == fieldSerial && mayPersonalize) vocab.toggle(item) }) else null,
                speakerState.value, speaker::speak, inspection) {
                speaker.stop()
                when {
                    segments -> restoreSegmentHost()
                    expanded -> { showKeyboard(); toggleCandidates() }
                    else -> showKeyboard()
                }
            }
        }
        attachFullPanel(panel)
    }

    /** Replaces the keyboard and bar with one study or tool panel without resizing the input window. */
    private fun attachFullPanel(panel: ComposeView) {
        val barH = barContainer.height.takeIf { it > 0 } ?: resources.getDimensionPixelSize(R.dimen.bar_height)
        panelHost.removeAllViews()
        if (panel === toolPanel) avoidHinge(panel)
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyboard.keyAreaHeight() + barH))
        updateQuickStrip()
    }

    /** Lazily opens the credential-encrypted local vocabulary bookmark store when unlocked. */
    private fun ensureVocabStore(): VocabStore? {
        if (locked) return null
        val existing = vocabStore
        if (existing != null) return existing
        val created = VocabStore.get(this)
        vocabStore = created
        savedVocabState.value = created.items.value
        vocabWatchJob?.cancel()
        vocabWatchJob = lifecycleScope.launch {
            created.items.collect { savedVocabState.value = it }
        }
        return created
    }

    /** Shares one offline pronunciation speaker across languages and observes its state on the main thread. */
    private fun ensureSpeaker(): JapaneseSpeaker {
        val existing = japaneseSpeaker
        if (existing != null) return existing
        val created = JapaneseSpeaker(this)
        japaneseSpeaker = created
        speakerState.value = created.state.value
        speakerWatchJob?.cancel()
        speakerWatchJob = lifecycleScope.launch {
            created.state.collect { speakerState.value = it }
        }
        return created
    }

    /**
     * Resolves a long-pressed Japanese or Mixed candidate on the engine thread. Words with Mozc or
     * Japanese reference matches use [FormsPanel]. A bilingual-only match opens [StudyPanel].
     * Unknown fragments keep the keys available under [fallback].
     */
    private fun resolveAndOpenJapanese(
        token: Int,
        info: JapaneseResolver.CandidateInfo,
        fallback: CandidateDetailsState,
        returnToSegments: Boolean,
        mixedRaw: String = "",
        mixedPiecesForReading: List<Piece> = emptyList(),
        onPick: (text: String, reading: String) -> Unit,
        onSwitchChinese: (() -> Unit)? = null,
    ) {
        val incog = incognito || sensitive
        engine.post {
            val dictStack = ensureJapaneseDictStackOnEngine()
            val loadedPatterns = if (!grammarPatternsLoaded) {
                runCatching {
                    assets.open("jp_grammar_patterns.json").bufferedReader(Charsets.UTF_8).use {
                        GrammarPatterns.parse(it.readText())
                    }
                }.getOrNull()
            } else {
                null
            }
            val resolvedPairs = if (mixedPiecesForReading.isNotEmpty()) {
                mixedPiecePairsOnEngine(mixedPiecesForReading, mixedRaw, incog)
            } else {
                info.segments
            }
            val normalizedReading = info.reading.ifEmpty { resolvedPairs.joinToString("") { it.second } }
            val normalizedInfo = info.copy(reading = normalizedReading, segments = resolvedPairs)
            val resolved = JapaneseResolver.resolve(normalizedInfo, ::describeWord, dictStack)
            main.post {
                if (loadedPatterns != null && !grammarPatternsLoaded) {
                    grammarPatternsLoaded = true
                    grammarPatternsState.value = loadedPatterns
                }
                if (token != detailsToken) return@post
                if (resolved != null) {
                    openFusedPanel(resolved, returnToSegments, onPick, onSwitchChinese)
                } else {
                    detailsBar.show(fallback)
                    updateHeaderVisibility()
                    if (info.segments.size == 1 && info.text.any(Char::isLetter) && !info.isEmoji) {
                        // Mozc can return an entire phrase as one segment. Only replace the keys for a real entry.
                        val targets = settings.study.languages(StudyLang.JA).map { it.code }
                        if (targets.isEmpty()) return@post
                        lifecycleScope.launch {
                            val found = withContext(Dispatchers.IO) {
                                runCatching {
                                    StudyLexicon.lookup(applicationContext, StudyLang.JA.code, info.text, normalizedReading)
                                        .any { it.target in targets }
                                }.getOrDefault(false)
                            }
                            if (!found || token != detailsToken) return@launch
                            openStudy(StudyLang.JA, info.text, normalizedReading,
                                fallback.copy(info = getString(R.string.source_japanese)), index = -1) {
                                onPick(info.text, normalizedReading)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Applies a Mixed-mode `→ 日` or `→ 中` script conversion [switched] for [candidate]: locks
     * the focused piece (or prefix) via `kLockText` so remaining letters stay composing, or commits
     * [switched] when it covers the whole composition.
     */
    private fun applyMixedScriptSwitch(
        switched: String,
        targetLang: Lang,
        candidate: SnapshotCandidate,
        focusPiece: Piece?,
    ) {
        if (focusPiece != null) {
            val reading = if (targetLang == Lang.JAPANESE && hasHiragana(focusPiece.reading)) focusPiece.reading else ""
            mixedFocus = null
            askMixed({ raw, touches, options ->
                mixed.lockText(raw, touches, options, focusPiece.begin, focusPiece.end, switched, reading, targetLang)
            }) { snapshot, raw ->
                val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= focusPiece.end }
                if (next >= 0) mixedFocus = next else showKeyboard()
                raw
            }
            return
        }
        if (!candidate.sentence && candidate.pieces.isNotEmpty()) {
            val begin = candidate.pieces.first().begin
            val end = candidate.pieces.last().end
            val reading = if (targetLang == Lang.JAPANESE) {
                candidate.pieces.joinToString("") { it.reading }.takeIf(::hasHiragana).orEmpty()
            } else ""
            askMixed({ raw, touches, options ->
                mixed.lockText(raw, touches, options, begin, end, switched, reading, targetLang)
            }) { _, raw ->
                showKeyboard()
                raw
            }
            return
        }
        commitMixedLiteral(switched, targetLang)
    }

    /** Commits [text] directly in place of the current Mixed composition, preserving Mixed mode. */
    private fun commitMixedLiteral(text: String, language: Lang = Lang.JAPANESE) {
        val undo = captureWordUndo(text)
        japaneseSpeaker?.stop()
        showKeyboard()
        mixedLatest = ++generation
        composing.clear()
        taps.clear()
        mixedSnapshot = null
        mixedIndexes = emptyList()
        mixedFocus = null
        mixedSpan = null
        mixedFocusHira = ""
        currentFormsTarget = null
        focusedFormsTarget = null
        if (currentInputConnection?.commitText(text, 1) == true && mayPersonalize) {
            wordUndo = undo
            contextTracker.onCommit(text, language = language)
        }
        previousWord = null
        mixedUndo = null
        mixedLearned = null
        refresh(0)
    }

    /** Clears librime and commits [text] directly in Chinese mode after a `→ 日` switch. */
    private fun applyChineseScriptSwitch(text: String) {
        val serial = fieldSerial
        val askedMode = mode
        showKeyboard()
        quick = null
        engine.post {
            if (rimeReady) Rime.clear()
            main.post {
                if (serial != fieldSerial || mode != askedMode) return@post
                if (currentInputConnection?.commitText(text, 1) == true && mayPersonalize) contextTracker.onCommit(text, language = Lang.JAPANESE)
                chinesePreedit = ""
                chineseInput = ""
                chineseCandidates = emptyList()
                rimeIndexes = emptyList()
                refresh(0)
            }
        }
    }

    /** Commits [text] directly in place of the current Japanese composition. */
    private fun commitJapaneseLiteral(text: String) {
        val undo = captureWordUndo(text)
        japaneseSpeaker?.stop()
        showKeyboard()
        val committed = currentInputConnection?.commitText(text, 1) == true
        if (committed && mayPersonalize) {
            wordUndo = undo
            contextTracker.onCommit(text, language = Lang.JAPANESE)
        }
        composing.clear()
        taps.clear()
        clearJapanese()
        refresh(0)
        if (committed) showNextWords(text)
    }

    /** Saves an in-memory return point only for a whole composition, never a segment lock or restricted editor. */
    private fun captureWordUndo(text: String): WordUndo? {
        val view = formsView.value ?: return null
        if (!mayPersonalize || composing.isEmpty() || text.isEmpty() || text.length > AI_MAX_CHARS) return null
        val range = captureEditorRange(currentInputEditorInfo ?: return null) ?: return null
        return WordUndo(range, text, mode, composing.toString(), taps.toList(), japaneseSegments,
            mixedPieces().filter { it.locked }, view, formsReturnToSegments, formsSwitchChineseAction)
    }

    /** Reopens the inspected word only if the replacement and caret are still exactly where Insert left them. */
    private fun undoWord(undo: WordUndo) {
        wordUndo = null
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo ?: return
        val range = undo.range
        val start = range.end - range.shown.length
        val end = start + undo.inserted.length
        if (!mayPersonalize || range.serial != fieldSerial || mode != undo.mode || !range.sameEditor(info, currentInputBinding?.pid) ||
            composing.isNotEmpty() || matchesEditorSpan(start, end, undo.inserted, requireCaret = true) != true
        ) return refresh(0)
        ic.beginBatchEdit()
        try {
            if (!ic.setComposingRegion(start, end) || !ic.setComposingText(range.shown, 1)) {
                ic.finishComposingText()
                return refresh(0)
            }
        } finally {
            ic.endBatchEdit()
        }
        contextTracker.reset()
        composing.append(undo.raw)
        taps.addAll(undo.taps)
        japaneseSegments = undo.segments
        if (undo.mode == Mode.MIXED && undo.locks.isNotEmpty()) {
            val options = mixedOptions()
            engine.post {
                attachMixed()
                for (piece in undo.locks) mixed.lockText(undo.raw, undo.taps, options, piece.begin, piece.end,
                    piece.text, piece.reading, piece.typed)
            }
        }
        refresh(0)
        openFusedPanel(undo.view.resolved, undo.returnToSegments, { text, _ ->
            if (undo.mode == Mode.MIXED) commitMixedLiteral(text) else commitJapaneseLiteral(text)
        }, undo.switchChinese, undo.view)
    }

    /** Queries Mozc for the dictionary entry and part of speech of [surface]/[reading] (engine thread). */
    private fun describeWord(surface: String, reading: String): Inflection.DescribedWord? =
        mozc?.describe(surface, reading)?.let { Inflection.DescribedWord(it.entry, it.reading, it.pos) }

    /** Extracts a conjugable or keigo [Inflection.Target] from Japanese segments on the engine thread. */
    private fun japaneseTargetOnEngine(segments: List<Mozc.Segment>): Inflection.Target? {
        if (segments.isEmpty()) return null
        val pairs = segments.map { seg -> (seg.candidates.firstOrNull()?.value ?: seg.reading) to seg.reading }
        return Inflection.extractTarget(pairs, ::describeWord)
    }

    /**
     * Resolves `(surface, reading)` pairs for Mixed [pieces], filling missing Japanese readings via
     * Mozc near the tail so whole-sentence conjugation and per-piece details work for romaji/kana.
     */
    private fun mixedPiecePairsOnEngine(pieces: List<Piece>, raw: String, incog: Boolean): List<Pair<String, String>> =
        pieces.mapIndexed { i, p ->
            val r = when {
                hasHiragana(p.reading) -> p.reading
                p.text.isNotEmpty() && p.text.all { it in '\u3040'..'\u309F' || it == 'ー' } -> p.text
                p.typed == Lang.JAPANESE || i >= pieces.size - 3 -> {
                    val slice = raw.substring(p.begin.coerceAtMost(raw.length), p.end.coerceAtMost(raw.length))
                    if (slice.isNotEmpty() && slice.all { it.isLetter() && it.code < LATIN_END }) {
                        mozc?.sessionConvert(slice, incog)?.joinToString("") { it.reading }.orEmpty()
                    } else {
                        p.reading
                    }
                }
                else -> p.reading
            }
            p.text to r
        }

    /** Extracts a conjugable or keigo [Inflection.Target] from the best Mixed candidate on the engine thread. */
    private fun mixedTargetOnEngine(snapshot: Snapshot?, raw: String, incog: Boolean): Inflection.Target? {
        val best = snapshot?.candidates?.firstOrNull() ?: return null
        val pieces = best.pieces
        if (pieces.isEmpty()) return null
        val last = pieces.last()
        val prev = pieces.getOrNull(pieces.size - 2)
        val hasJapaneseTail = best.target == Lang.JAPANESE ||
            last.typed == Lang.JAPANESE ||
            hasKana(last.text) ||
            (prev != null && last.text.all { !it.isLetterOrDigit() } && (prev.typed == Lang.JAPANESE || hasKana(prev.text)))
        if (!hasJapaneseTail) return null
        return Inflection.extractTarget(mixedPiecePairsOnEngine(pieces, raw, incog), ::describeWord)
    }

    /** Opens the fused Japanese panel covering the candidate bar and key area (`0px` height jump). */
    private fun openFusedPanel(
        resolved: JapaneseResolver.ResolvedPanel,
        returnToSegments: Boolean,
        onPick: (text: String, reading: String) -> Unit,
        onSwitchChinese: (() -> Unit)? = null,
        editing: FormsView? = null,
    ) {
        clearDetails()
        updateAiExplainVisibility()
        val vocab = ensureVocabStore()
        ensureSpeaker().clearNotice()
        val panel = (formsPanel ?: ComposeView(this)).also { view ->
            formsPanel = view
            view.setContent {
                val prefs by store.flow.collectAsState()
                val current = formsView.value ?: return@setContent
                FormsPanel(
                    study = prefs.study.resolved(),
                    script = kanjiScript,
                    canSave = mayPersonalize && vocab?.ready?.collectAsState()?.value == true,
                    speakChinese = { text -> ensureSpeaker().speak(text, if (prefs.study.traditional) java.util.Locale.TAIWAN else java.util.Locale.CHINA) },
                    current = current,
                    patterns = grammarPatternsState.value,
                    savedVocab = savedVocabState.value,
                    speakerState = speakerState.value,
                    dictLookup = { querySurface, queryReading ->
                        japaneseDictStack?.lookup(querySurface, queryReading).orEmpty()
                    },
                    canExplainWithAi = canExplainWithAiState.value,
                    onExplainWithAi = { word, reading, pos, ctx ->
                        startAiExplain(word, reading, pos, ctx)
                    },
                    onPick = { chosenText, chosenReading ->
                        if (formsView.value === current && panelHost.getChildAt(0) === view && resizing == null) {
                            buzzCandidate(panelHost)
                            formsPickAction?.invoke(chosenText, chosenReading)
                        }
                    },
                    onSwitchChinese = {
                        formsSwitchChineseAction?.invoke()
                    },
                    onToggleBookmark = { item ->
                        if (mayPersonalize) vocab?.toggle(item)
                    },
                    onSpeak = { kana ->
                        ensureSpeaker().speak(kana)
                    },
                    onClearSpeakerNotice = {
                        japaneseSpeaker?.clearNotice()
                    },
                    onBack = {
                        japaneseSpeaker?.stop()
                        if (mayPersonalize && composing.isNotEmpty()) recentForms = current
                        if (formsReturnToSegments) {
                            showSegments(if (mode == Mode.MIXED) mixedFocus else segmentFocus)
                        } else {
                            showKeyboard()
                        }
                    },
                )
            }
        }
        formsReturnToSegments = returnToSegments
        formsPickAction = onPick
        formsSwitchChineseAction = onSwitchChinese
        formsView.value = editing ?: recentForms?.takeIf { it.resolved == resolved } ?: FormsView(resolved)
        recentForms = null
        attachFullPanel(panel)
    }

    /** Enriches a segment [target] with dictionary & pitch metadata on the engine thread and opens [FormsPanel]. */
    private fun openForms(
        target: Inflection.Target,
        returnToSegments: Boolean,
        onSwitchChinese: (() -> Unit)? = null,
        onPick: (text: String, reading: String) -> Unit,
    ) {
        val token = ++detailsToken
        engine.post {
            val dictStack = ensureJapaneseDictStackOnEngine()
            val loadedPatterns = if (!grammarPatternsLoaded) {
                runCatching {
                    assets.open("jp_grammar_patterns.json").bufferedReader(Charsets.UTF_8).use {
                        GrammarPatterns.parse(it.readText())
                    }
                }.getOrNull()
            } else {
                null
            }
            val baseLemma = target.word.baseLemma
            val baseReading = target.word.baseReading
            val dictHits = dictStack.lookup(baseLemma, baseReading).ifEmpty {
                if (baseLemma != target.word.text) {
                    dictStack.lookup(target.word.text, target.word.reading)
                } else {
                    emptyList()
                }
            }
            val dictEntry = dictHits.firstOrNull()?.entry
            val forms = Inflection.availableForms(target.word)
            val detected = Inflection.detectForm(target.word, target.currentSurface)
            val initialForm = if (detected in forms) detected else (forms.firstOrNull() ?: Inflection.ConjugationForm.DICTIONARY)
            val initialRegister = JapaneseResolver.detectRegister(target.word, initialForm, target.currentSurface, target.forms)
            val pref = JapaneseDict.JapaneseDictStack.preferredReading(dictHits, baseReading)
            val headerReading = pref?.kana ?: baseReading
            val zhSwitch = kanjiScript?.toChinese(baseLemma, activeChineseScript())
                ?.takeIf { it != baseLemma && onSwitchChinese != null }
            val resolved = JapaneseResolver.ResolvedPanel.Conjugation(
                target = target,
                baseLemma = baseLemma,
                baseReading = baseReading,
                dictEntry = dictEntry,
                dictEntries = dictHits,
                headerReading = headerReading,
                pitches = pref?.pitches.orEmpty(),
                summaryZh = JapaneseDict.JapaneseDictStack.bestSummary(dictHits, headerReading),
                posBadge = JapaneseResolver.posBadge(target.word),
                transitivity = dictHits.firstNotNullOfOrNull { Transitivity.parse(it.entry.transitivity) },
                initialForm = initialForm,
                initialRegister = initialRegister,
                chineseSwitch = zhSwitch,
                hasPatterns = GrammarPatterns.availableBaseForms(target.word).isNotEmpty(),
            )
            main.post {
                if (loadedPatterns != null && !grammarPatternsLoaded) {
                    grammarPatternsLoaded = true
                    grammarPatternsState.value = loadedPatterns
                }
                if (token != detailsToken) return@post
                openFusedPanel(resolved, returnToSegments, onPick, onSwitchChinese)
            }
        }
    }

    /** Opens [FormsPanel] from [SegmentPanel]'s bottom button for the focused segment or whole sentence. */
    private fun openSegmentForms() {
        if (mode == Mode.MIXED) {
            val focus = mixedFocus
            if (focus == null) {
                val target = currentFormsTarget ?: return
                val zhSwitch = kanjiScript?.toChinese(target.word.baseLemma, activeChineseScript())
                    ?.takeIf { it != target.word.baseLemma }
                openForms(
                    target = target,
                    returnToSegments = true,
                    onSwitchChinese = zhSwitch?.let { zh -> { commitMixedLiteral(zh, Lang.CHINESE) } },
                ) { chosenText, _ -> commitMixedLiteral(chosenText) }
                return
            }
            val piece = mixedPieces().getOrNull(focus) ?: return
            val target = focusedFormsTarget ?: return
            openForms(target, returnToSegments = true) { chosenText, chosenReading ->
                lockMixedPieceFromForms(piece, chosenText, chosenReading)
            }
            return
        }
        val focus = segmentFocus
        if (focus == null) {
            val target = currentFormsTarget ?: return
            val zhSwitch = kanjiScript?.toChinese(target.word.baseLemma, activeChineseScript())
                ?.takeIf { it != target.word.baseLemma }
            openForms(
                target = target,
                returnToSegments = true,
                onSwitchChinese = zhSwitch?.let { zh -> { commitJapaneseLiteral(zh) } },
            ) { chosenText, _ -> commitJapaneseLiteral(chosenText) }
            return
        }
        val target = focusedFormsTarget ?: return
        openForms(target, returnToSegments = true) { chosenText, _ ->
            lockJapaneseSegmentFromForms(focus, chosenText)
        }
    }

    /** Puts [SegmentPanel] back into [panelHost] when returning from [FormsPanel] to advance segments. */
    private fun restoreSegmentHost() {
        japaneseSpeaker?.stop()
        formsView.value = null
        formsPanel = null
        val panel = segmentPanel ?: return showKeyboard()
        if (panelHost.getChildAt(0) !== panel) {
            panelHost.removeAllViews()
            panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyboard.keyAreaHeight()))
            updateQuickStrip()
        }
    }

    /** Locks Mixed [piece] to [chosenText]/[chosenReading] via `kLockText` and advances focus or closes. */
    private fun lockMixedPieceFromForms(piece: Piece, chosenText: String, chosenReading: String) {
        val reading = chosenReading.ifEmpty {
            piece.reading.takeIf(::hasHiragana) ?: mixedFocusHira
        }
        mixedFocus = null
        askMixed({ raw, touches, options ->
            mixed.lockText(raw, touches, options, piece.begin, piece.end, chosenText, reading, Lang.JAPANESE)
        }) { snapshot, raw ->
            val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
            if (next >= 0) {
                restoreSegmentHost()
                mixedFocus = next
            } else {
                showKeyboard()
            }
            raw
        }
    }

    /** Pins Japanese segment [focus] to [chosenText] via `Candidates.pick` and reconverts or closes. */
    private fun lockJapaneseSegmentFromForms(focus: Int, chosenText: String) {
        val spans = Candidates.pick(japaneseSegments, focus, chosenText) ?: return showKeyboard()
        if (focus == japaneseSegments.lastIndex) showKeyboard() else restoreSegmentHost()
        reconvert(spans, focus + 1)
    }

    /**
     * Forgets what librime learned about Chinese candidate [index] (Forget in its details); other
     * modes learn nothing to forget. A short notice confirms it.
     */
    private fun forget(index: Int) {
        if (!usesRime || direct) return
        val rimeIndex = rimeIndexes.getOrElse(index) { index }
        if (rimeIndex < 0) return
        val serial = fieldSerial
        val askedMode = mode
        rimeAsked++
        engine.post {
            val removed = rimeReady && Rime.deleteCandidate(rimeIndex)
            val state = rimeState(true)
            main.post {
                if (serial != fieldSerial || mode != askedMode) {
                    rimeAnswered++
                    return@post
                }
                applyChinese(state, 0)
                if (removed) showNotice(getString(R.string.bar_forgotten))
            }
        }
    }

    /** Shows [text] in the candidate bar for a moment. */
    private fun showNotice(text: String) {
        notice = text
        refresh(0)
        main.postDelayed({
            notice = null
            refresh(0)
        }, NOTICE_MS)
    }

    /**
     * Decides whether the letters put the syllable separator in Shift's place (B1, device
     * feedback 2026-11-13): Chinese or Mixed mode composing pinyin, with `keys.shift_separator` on
     * and Caps Lock off (so Caps Lock stays visible and toggleable while composing capitals).
     * Notes: main thread; the layout is rebuilt on each refresh, and Chinese mode, whose
     * composition is librime's answer, refreshes when that answer changes this (A10).
     */
    private fun separatorOnShift(s: Settings): Boolean = s.shiftSeparator && !direct && shift != Shift.LOCKED && when (mode) {
        Mode.CHINESE -> chinesePreedit.isNotEmpty()
        Mode.MIXED -> composing.isNotEmpty()
        else -> false
    }

    /**
     * Runs a toolbar tool, from the bar or from the More panel's grid (PLAN §10.10).
     * Notes: Settings, Dictionaries and Themes open the settings app (at that page).
     */
    private fun onTool(tool: Tool) {
        when (tool) {
            Tool.SETTINGS -> openSettings(null)
            Tool.DICTIONARIES -> openSettings(com.yuanzhe.kotomo.settings.MainActivity.PAGE_DICTIONARIES)
            Tool.THEMES -> openSettings(com.yuanzhe.kotomo.settings.MainActivity.PAGE_THEMES)
            Tool.MORE -> toggleQuickPanel()
            Tool.CLIPBOARD -> showClipboard()
            Tool.AI -> startAi()
            Tool.TRANSLATE -> showTranslate()
            Tool.EDIT -> showEditPanel()
            Tool.EMOJI -> showEmoji()
            Tool.HANDWRITING -> showHandwriting()
            Tool.VOICE -> showVoice()
            Tool.FLOATING -> store.set { it.copy(floating = !it.floating) }
            // The field's own undo history (PLAN §10.8); the composition is finished first.
            Tool.UNDO, Tool.REDO -> {
                commitComposition()
                currentInputConnection?.let { TextEditing.action(it, if (tool == Tool.UNDO) android.R.id.undo else android.R.id.redo) }
            }
            Tool.LANGUAGE -> settings.modes.let { modes ->
                showKeyboard()
                switchMode(modes[(modes.indexOf(mode) + 1) % modes.size], 0)
            }
        }
    }

    /** Opens the settings app, at [page] (a [MainActivity] page name) or at its home. */
    private fun openSettings(page: String?) {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            // A settings app already open elsewhere starts over at the page.
            if (page != null) putExtra(com.yuanzhe.kotomo.settings.MainActivity.EXTRA_PAGE, page).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        })
    }

    /**
     * Shows the edit panel (cursor and text-editing keys) in the keyboard's place.
     * Side effects: commits the composition first, so the keys move a cursor in finished text.
     */
    private fun showEditPanel() {
        commitComposition()
        refresh(0)
        val height = keyboard.height
        val panel = ComposeView(this).apply {
            setContent {
                EditPanel(
                    onKey = { code, select -> currentInputConnection?.let { TextEditing.key(it, code, select) } },
                    onAction = { id ->
                        if (id == android.R.id.paste) {
                            quickPaste.done()
                            updateQuickStrip()
                        }
                        currentInputConnection?.let { TextEditing.action(it, id) }
                    },
                    onBack = ::showKeyboard,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /** Rechecks both the live editor flags and the user's current application and global policy. */
    private fun aiAllowed(info: EditorInfo): Boolean = currentInputStarted && !locked && settings.ai.enabled &&
        !settings.incognito && !info.packageName.isNullOrBlank() &&
        !Fields.direct(info.inputType, settings.urlEnglish) && !Fields.sensitive(info.inputType, info.imeOptions) &&
        memory()?.current?.app(info.packageName)?.incognito != true

    /**
     * Reads the text writing help and translation work on: the selection, or the whole field when
     * nothing is selected and it is short enough.
     * Returns: the field, the text and its absolute range, or null after showing why not.
     * Side effects: commits the composition.
     * Notes: refuses (with a notice) while AI is off, in sensitive and direct fields and in
     * incognito mode (PLAN §14).
     */
    private fun aiText(): AiText? {
        val info = currentInputEditorInfo
        when {
            locked -> return null.also { showNotice(getString(R.string.locked_notice)) }
            !settings.ai.enabled -> return null.also { showNotice(getString(R.string.ai_off_notice)) }
            info == null || !mayPersonalize || !aiAllowed(info) -> return null.also { showNotice(getString(R.string.ai_not_here)) }
        }
        commitComposition()
        val ic = currentInputConnection ?: return null
        val extracted = ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = AI_MAX_CHARS + 1 }, 0)
            ?: return null.also { showNotice(getString(R.string.ai_not_here)) }
        val all = extracted.text?.toString().orEmpty()
        val selStart = minOf(extracted.selectionStart, extracted.selectionEnd)
        val selEnd = maxOf(extracted.selectionStart, extracted.selectionEnd)
        if (selStart < 0 || selEnd > all.length || extracted.startOffset !in 0..Int.MAX_VALUE - all.length) {
            showNotice(getString(R.string.ai_not_here))
            return null
        }
        val (from, to) = when {
            selEnd > selStart -> selStart to selEnd
            extracted.startOffset == 0 && all.length <= AI_MAX_CHARS -> 0 to all.length
            else -> return null.also { showNotice(getString(R.string.ai_select_shorter)) }
        }
        val text = all.substring(from, to)
        when {
            text.isBlank() -> return null.also { showNotice(getString(R.string.ai_empty)) }
            text.length > AI_MAX_CHARS -> return null.also { showNotice(getString(R.string.ai_select_shorter)) }
        }
        return AiText(info, text, extracted.startOffset + from, extracted.startOffset + to,
            extracted.startOffset + selStart, extracted.startOffset + selEnd)
    }

    /**
     * Hands the selected text, or the whole field when nothing is selected, to the AI screen.
     * Side effects: commits the composition; starts [AiActivity] in its own task.
     * Notes: the selected script and keyboard mode resolve ambiguous Han text. The person can
     * correct this initial language before requesting any model action.
     */
    private fun startAi() {
        val (info, text, start, end) = aiText() ?: return
        val language = AiLanguage.guess(text, mode == Mode.JAPANESE, activeChineseScript() != ChineseScript.SIMPLIFIED)
        val request = AiRequest(info.packageName.orEmpty(), info.fieldId, text, start, end, language)
        AiHandoff.begin(request)
        launchAi(request)
    }

    /** Opens only the in-process AI UI and releases the request if Android rejects the launch. */
    private fun launchAi(owner: Any) {
        try {
            startActivity(Intent(this, AiActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
            AiHandoff.dropUnconfirmed(owner)
            explainReturn = null
            showNotice(getString(R.string.ai_not_here))
        }
    }

    /** Updates whether Japanese dictionary AI explanation may be shown for the current field and settings. */
    private fun updateAiExplainVisibility() {
        canExplainWithAiState.value = mayPersonalize && currentInputEditorInfo?.let(::aiAllowed) == true
    }

    /**
     * Hands a Japanese word from [FormsPanel]'s dictionary view to [AiActivity] for on-device
     * Gemini Nano explanation.
     * Side effects: stops TTS playback and opens [AiActivity] in its own foreground task.
     * Notes: strictly gated by master `settings.ai.enabled` and disabled in direct, sensitive,
     * locked, and incognito fields.
     */
    private fun startAiExplain(word: String, reading: String, pos: String, context: String) {
        val info = currentInputEditorInfo ?: return
        if (explainReturn != null || !mayPersonalize || !aiAllowed(info) || word.isBlank() ||
            formsPanel == null || panelHost.getChildAt(0) !== formsPanel
        ) return
        japaneseSpeaker?.stop()
        val loc = resources.configuration.locales.get(0) ?: Locale.getDefault()
        val outputLang = when {
            loc.language == "ja" -> ExplainLanguage.JAPANESE
            loc.language == "zh" && (loc.script == "Hant" || loc.country in setOf("TW", "HK", "MO")) -> ExplainLanguage.ZH_TW
            loc.language == "zh" -> ExplainLanguage.ZH_CN
            else -> ExplainLanguage.ENGLISH
        }
        val request = AiExplainRequest(word, reading, pos, context, outputLang, info.packageName)
        val pending = captureEditorRange(info)
        explainReturn = pending
        // The activity can outlive this service, including when Android moves the IME to another display.
        val service = java.lang.ref.WeakReference(this)
        AiHandoff.beginExplain(request) {
            if (pending != null) service.get()?.expireExplanation(pending)
        }
        launchAi(request)
    }

    /** Identifies the text actually visible in the editor, including pinned segments and Space previews. */
    private fun visiblePreedit(): String = spaceFocus?.let { candidates.getOrNull(it) } ?: when {
        usesRime -> chinesePreedit
        mode == Mode.JAPANESE && japaneseReading.isNotEmpty() ->
            if (japaneseSegments.any { it.pinned }) japaneseCandidates.firstOrNull()?.text ?: japaneseReading else japaneseReading
        else -> composing.toString()
    }

    /** Records only the visible preedit and its absolute position, without retaining the surrounding field. */
    private fun captureEditorRange(info: EditorInfo): EditorRange? {
        val shown = visiblePreedit()
        if (shown.isEmpty() || (composing.isEmpty() && chinesePreedit.isEmpty()) || mixedAwaiting) return null
        val extracted = currentInputConnection?.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = AI_MAX_CHARS + 1 }, 0)
            ?: return null
        val text = extracted.text ?: return null
        val end = extracted.selectionEnd
        if (end != extracted.selectionStart || end !in shown.length..text.length ||
            extracted.startOffset !in 0..Int.MAX_VALUE - end || !text.regionMatches(end - shown.length, shown, 0, shown.length)
        ) return null
        return EditorRange(info.packageName, info.fieldId, info.inputType, info.imeOptions, currentInputBinding?.pid,
            fieldSerial, shown, extracted.startOffset + end)
    }

    /** Reattaches only composing spans Android removed during focus loss. Never writes or replays text. */
    private fun resumeExplanation(info: EditorInfo, pending: EditorRange): Boolean {
        explainReturn = null
        if (!pending.sameEditor(info, currentInputBinding?.pid) || !mayPersonalize || !aiAllowed(info) ||
            formsPanel == null || panelHost.getChildAt(0) !== formsPanel || captureEditorRange(info) != pending
        ) return false
        if (currentInputConnection?.setComposingRegion(pending.end - pending.shown.length, pending.end) != true) return false
        updateAiExplainVisibility()
        updateQuickStrip()
        return true
    }

    /** Gives Android time to resume the host after Back, then releases an abandoned composition. */
    private fun expireExplanation(pending: EditorRange) {
        if (explainReturn === pending) main.postDelayed(explanationTimeout, AI_RETURN_TIMEOUT_MS)
    }

    /** Releases suspended keyboard state without sending commands to the next editor. */
    private fun discardExplanation() {
        if (explainReturn == null) return
        explainReturn = null
        showKeyboard()
        composing.clear()
        taps.clear()
        clearJapanese()
        leaveChosen(false)
        fieldSerial++
        resetFieldState()
        refresh(0)
    }

    /**
     * Shows the translate panel (PLAN §11.1) in the keyboard's place for the selected text or the
     * whole field.
     * Side effects: commits the composition; on Replace puts the translation in place of the
     * original if it is unchanged (Undo then offered), otherwise copies it and says so.
     * Notes: refuses where [aiText] does. ML Kit's translation runs in the keyboard (no foreground
     * rule), off the engine thread; nothing is stored.
     */
    private fun showTranslate() {
        val target = aiText() ?: return
        val (info, text, start, end) = target
        val serial = fieldSerial
        refresh(0)
        translationTarget = target
        val translation = TranslationView(text, lifecycleScope).also { translationView = it }
        val panel = ComposeView(this).apply {
            setContent {
                TranslatePanel(
                    view = translation,
                    onReplace = { result ->
                        if (serial != fieldSerial || translationTarget !== target || resizing != null) return@TranslatePanel
                        showKeyboard()
                        val now = currentInputEditorInfo ?: return@TranslatePanel
                        replaceAi(now, AiRequest(info.packageName.orEmpty(), info.fieldId, text, start, end, AiLanguage.ENGLISH), result)
                    },
                    onCopy = { result ->
                        if (serial != fieldSerial || translationTarget !== target || resizing != null ||
                            !mayPersonalize || currentInputEditorInfo?.let(::aiAllowed) != true) return@TranslatePanel
                        clipboard.setPrimaryClip(ClipData.newPlainText(null, result))
                        showKeyboard()
                        showNotice(getString(R.string.ai_copied))
                    },
                    onBack = ::showKeyboard,
                )
            }
        }
        showToolPanel(panel)
    }

    /**
     * Replaces [request]'s range in the field with [result] when AI is still enabled, the field is
     * unrestricted and unchanged, and both `setSelection` and `commitText` succeed (T18-C01).
     * Side effects: the replacement, Undo offered until the next key; copies to the clipboard only
     * when the target field is unrestricted and its text or identity changed meanwhile.
     */
    private fun replaceAi(info: EditorInfo, request: AiRequest, result: String) {
        if (info !== currentInputEditorInfo || !aiAllowed(info) || !mayPersonalize ||
            memory()?.current?.app(request.app)?.incognito == true || result.isBlank() || result == request.text ||
            request.start !in 0..Int.MAX_VALUE - result.length || composing.isNotEmpty() || chinesePreedit.isNotEmpty()
        ) return
        val ic = currentInputConnection ?: return
        if (info.packageName != request.app || info.fieldId != request.fieldId ||
            !(matchesEditorSpan(request.start, request.end, request.text) ?: return)
        ) {
            clipboard.setPrimaryClip(ClipData.newPlainText(null, result))
            return showNotice(getString(R.string.ai_changed_copied))
        }
        if (!ic.replaceAiSpan(request.start, request.end, result)) return refresh(0)
        previousWord = null
        contextTracker.reset()
        aiUndo = AiUndo(fieldSerial, request.start, request.start + result.length, request.text, result)
        showNotice(getString(R.string.ai_replaced))
    }

    /** Restores the text an AI replacement took away, if the field, permissions, and replacement still match (T18-C01). */
    private fun undoAi(undo: AiUndo) {
        aiUndo = null
        if (undo.fieldSerial != fieldSerial || !mayPersonalize || currentInputEditorInfo?.let(::aiAllowed) != true) return refresh(0)
        val ic = currentInputConnection ?: return
        if (matchesEditorSpan(undo.start, undo.end, undo.replacement) == true && ic.replaceAiSpan(undo.start, undo.end, undo.original)) {
            contextTracker.reset()
            showNotice(getString(R.string.ai_undone))
        } else {
            refresh(0)
        }
    }

    /** Keeps selection and commit together and balances the batch even on a rejected edit. */
    private fun InputConnection.replaceAiSpan(start: Int, end: Int, text: String): Boolean {
        beginBatchEdit()
        return try {
            setSelection(start, end) && commitText(text, 1)
        } finally {
            endBatchEdit()
        }
    }

    /** Compares the original range and, for a word undo, the expected collapsed selection. */
    private fun matchesEditorSpan(start: Int, end: Int, expected: String, requireCaret: Boolean = false): Boolean? {
        if (start < 0 || end <= start || end == Int.MAX_VALUE || end - start != expected.length) return null
        val extracted = currentInputConnection?.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = end + 1 }, 0) ?: return null
        val text = extracted.text ?: return null
        if (extracted.startOffset !in 0..start) return null
        if (requireCaret && (extracted.selectionStart != extracted.selectionEnd || extracted.selectionEnd != end - extracted.startOffset)) return false
        if (extracted.startOffset != 0 && end - extracted.startOffset > text.length) return null
        return text.regionMatches(start - extracted.startOffset, expected, 0, expected.length)
    }

    /** Limits input reconnection to the short interval surrounding a display configuration change. */
    private fun recentlyResized() = lastResize != 0L && SystemClock.uptimeMillis() - lastResize <= RESIZE_TIMEOUT_MS

    /** Allows an editor recreation to straddle the resize callback in either order, in memory only. */
    private fun suspendForResize(): Boolean {
        if (resizing != null) return true
        val editor = boundEditor ?: return false
        if (toolPanel != null && mayPersonalize && editor.pid != null && editor.fieldId > 0 &&
            composing.isEmpty() && chinesePreedit.isEmpty()) {
            resizing = editor.copy(serial = fieldSerial)
            main.postDelayed(expireResize, RESIZE_TIMEOUT_MS)
            return true
        }
        if (!mayPersonalize || mixedAwaiting || editor.pid == null ||
            editor.fieldId <= 0 || (composing.isEmpty() && chinesePreedit.isEmpty()) || rimeAsked != rimeAnswered
        ) return false
        val shown = visiblePreedit()
        if (shown.isEmpty() || composingEnd < shown.length) return false
        resizing = editor.copy(serial = fieldSerial, shown = shown, end = composingEnd)
        extraSuggestions?.cancel()
        takes(++generation, 1)
        mixedLatest = generation
        main.postDelayed(expireResize, RESIZE_TIMEOUT_MS)
        return true
    }

    /** Discards a detached composition without writing to a replacement connection. */
    private fun discardResize() {
        if (resizing == null) return
        resizing = null
        main.removeCallbacks(expireResize)
        showKeyboard()
        composing.clear()
        taps.clear()
        clearChinese()
        clearJapanese()
        leaveChosen(false)
        fieldSerial++
        resetFieldState()
    }

    /** Confirms a translated selection or whole field before reconnecting to a recreated editor. */
    private fun translationMatches(info: EditorInfo, target: AiText): Boolean {
        if (!aiAllowed(info)) return false
        val extracted = currentInputConnection?.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = AI_MAX_CHARS + 1 }, 0) ?: return false
        val text = extracted.text ?: return false
        val offset = extracted.startOffset
        val start = minOf(extracted.selectionStart, extracted.selectionEnd)
        val end = maxOf(extracted.selectionStart, extracted.selectionEnd)
        if (offset !in 0..Int.MAX_VALUE - text.length || start < 0 || end > text.length ||
            offset + start != target.selectionStart || offset + end != target.selectionEnd) return false
        return if (start == end) offset == 0 && target.text.contentEquals(text)
        else target.text.contentEquals(text.subSequence(start, end))
    }

    /** Reconnects a tool or a composing span after a display change. Never replays editor text. */
    private fun resumeResize(info: EditorInfo): Boolean {
        val pending = resizing ?: return false
        val eligible = recentlyResized() && mayPersonalize && memory()?.current?.app(pending.app)?.incognito != true &&
            pending.sameEditor(info, currentInputBinding?.pid) && !Fields.sensitive(info.inputType, info.imeOptions) && pending.serial == fieldSerial
        val resumed = when {
            !eligible -> false
            pending.shown.isEmpty() -> toolPanel != null && translationTarget?.let { translationMatches(info, it) } != false
            else -> captureEditorRange(info) == pending && currentInputConnection?.setComposingRegion(pending.end - pending.shown.length, pending.end) == true
        }
        if (!resumed) {
            discardResize()
            return false
        }
        main.removeCallbacks(expireResize)
        resizing = null
        reflow()
        updateQuickStrip()
        return true
    }

    /** Rejects intervening editors even if a physical keyboard prevents their input views from opening. */
    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        super.onStartInput(info, restarting)
        if (repaintingEditor == null) wordUndo = null
        aiUndo = null
        // The foreground AI activity has no editor. Android may still start a dummy input for it.
        if (isAiPlaceholder(info)) return
        if (resizing?.sameEditor(info, currentInputBinding?.pid) == false) discardResize()
        explainReturn?.let {
            if (!it.sameEditor(info, currentInputBinding?.pid) || !aiAllowed(info)) discardExplanation()
        }
        if ((AiHandoff.request != null || AiHandoff.explainRequest != null) && !aiAllowed(info)) AiHandoff.clear()
    }

    /** Android can open an editorless input view for AiActivity before hiding the keyboard. */
    private fun isAiPlaceholder(info: EditorInfo): Boolean = info.inputType == InputType.TYPE_NULL &&
        info.packageName == packageName && (explainReturn != null || AiHandoff.explainRequest != null || AiHandoff.request != null)

    /** Initializes a field unless repainting the editor or resuming its verified dictionary session. */
    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (isAiPlaceholder(info)) return
        repaintingEditor?.let { (editor, connection) ->
            if (editor === info && connection === currentInputConnection) return
        }
        explainReturn?.let { if (resumeExplanation(info, it)) return }
        if (restarting && recentlyResized()) suspendForResize()
        if (resumeResize(info)) return
        if (toolPanel != null) showKeyboard()
        direct = Fields.direct(info.inputType, settings.urlEnglish)
        sensitive = Fields.sensitive(info.inputType, info.imeOptions)
        field = Fields.of(info.inputType, info.hintText ?: info.label)
        punctuation.reset()
        pc.reset()
        symbolPage = 0
        symbols = false
        // The emoji panel is built per field, since whether it may record recents depends on it.
        emojiPanel = null
        emojiSearch = null
        if (::candidateBar.isInitialized) candidateBar.search = null
        if (!restarting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) inlineAutofill?.newField()
        lastSpaceAt = 0L
        autoSpaced = false
        popupOverlayActive = false
        clearDetails()
        shiftState.reset()
        composing.clear()
        taps.clear()
        clearChinese()
        fieldSerial++
        composingEnd = -1
        boundEditor = EditorRange(info.packageName, info.fieldId, info.inputType, info.imeOptions, currentInputBinding?.pid,
            fieldSerial, "", -1)
        previousWord = null
        // An app fixed to a mode always starts in it; otherwise each app comes back in the mode
        // last used in it, and code-like fields start in English (only the package name is stored).
        val app = info.packageName?.takeIf { !direct && !sensitive }
        val remembered = app?.let { memory()?.current?.app(it) }
        appSettings.value = remembered ?: AppMemory()
        updateAiExplainVisibility()
        field = appField(field)
        mode = when {
            remembered?.pinned != null -> settings.usable(remembered.pinned)
            field == Field.CODE -> settings.usable(Mode.ENGLISH)
            else -> settings.usable(remembered?.mode)
        }
        pinnedHere.value = remembered?.pinned
        appScript = remembered?.script
        applyEngineSettings()
        lastMayPersonalize = mayPersonalize
        resetFieldState()
        if (mayPersonalize) {
            // Seed once from EditorInfo initial snapshot with zero blocking IPC on the key path (T09-C01).
            val initial = androidx.core.view.inputmethod.EditorInfoCompat.getInitialTextBeforeCursor(info, ContextTracker.MAX_WINDOW, 0)
            if (info.initialSelStart >= 0 && info.initialSelStart == info.initialSelEnd) contextTracker.seed(initial, info.initialSelStart)
            if (!collocationsTried) engine.post { openCollocations() }
        }
        // The mode this field starts in may have its own theme (PLAN §11.4); the interface
        // language may have changed since the keyboard was last open (B8).
        checkLanguage()
        checkLook()
        showKeyboard()
        showKeys(super.onEvaluateInputViewShown())
        updateAutoCaps()
        aiUndo = null
        refresh(0)
        updateQuickStrip()
        // Clips copied while the keyboard was away; the clip's timestamp makes a seen one a no-op.
        onClip()
        // Back from the AI screen with a confirmed suggestion; after the field's connection settles.
        val serial = fieldSerial
        AiHandoff.take()?.let { (request, result) ->
            main.post { if (serial == fieldSerial) replaceAi(info, request, result) }
        }
        // Back from allowing the microphone: voice typing opens again.
        if (VoicePermissionActivity.reopen.getAndSet(false)) main.post { if (serial == fieldSerial) showVoice() }
        // T15-L01: lazily refresh decayed learning weights every 6 hours off the key path.
        val nowMs = System.currentTimeMillis()
        if (!locked && mayPersonalize && lastLearnedSyncMs > 0L && nowMs - lastLearnedSyncMs >= LEARNED_REFRESH_MS) {
            lastLearnedSyncMs = nowMs
            val entries = MixedLearning.get(this).current.learnEntries(nowMs)
            syncMixedLearning(entries)
        }
    }

    /** Refreshes a visible remainder when an asynchronous history update invalidates its generation. */
    private fun syncMixedLearning(entries: Map<Pair<String, String>, Core.LearnEntry>) {
        val serial = fieldSerial
        val requested = generation
        engine.post {
            val current = mixed.learnedEntries(entries) ?: return@post
            if (current.input.isEmpty()) return@post
            main.post {
                if (serial == fieldSerial && requested == generation && mode == Mode.MIXED && !direct &&
                    !mixedAwaiting && composing.toString() == current.input) {
                    suggestMixed(current.input, ++generation, 0)
                }
            }
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        Thread {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            Probe.pssKb = info.totalPss.toLong()
        }.start()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        japaneseSpeaker?.stop()
        // The microphone is never on while the keyboard is away.
        if (voicePanel != null && ::panelHost.isInitialized && panelHost.getChildAt(0) === voicePanel) showKeyboard()
        voicePanel = null
        voiceFieldSerial = -1
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        if (!locked) Probe.save(this)
    }

    /** Pauses the current view during a verified resize or an explanation, invalidating stale replies. */
    override fun onFinishInputView(finishingInput: Boolean) {
        popupOverlayActive = false
        japaneseSpeaker?.stop()
        if (repaintingEditor != null) return
        if (explainReturn != null) {
            extraSuggestions?.cancel()
            // The retained list is already usable. Space must not wait for another engine reply.
            takes(++generation, 1)
            mixedLatest = generation
            return
        }
        // super(false) calls finishComposingText. Its delayed empty-span update would cancel the
        // restored composition when a second view restart follows a display change.
        if ((finishingInput || recentlyResized()) && suspendForResize()) return
        if (fullPanelVisible()) {
            showKeyboard()
        } else {
            clearDetails()
        }
        currentInputConnection?.finishComposingText()
        composing.clear()
        taps.clear()
        clearChinese()
        fieldSerial++
        resetFieldState()
        super.onFinishInputView(finishingInput)
    }

    /** Avoids ending a composing span that the same editor is about to resume. */
    override fun onFinishInput() {
        if (explainReturn == null && repaintingEditor == null && (resizing == null || !recentlyResized())) super.onFinishInput()
    }

    /** True while a physical key acts through [onKey]. */
    private var fromHardKey = false

    /** Key codes whose key-down Kotomo took from a physical keyboard; their key-ups are taken too. */
    private val hardDown = HashSet<Int>()

    /**
     * Takes keys of a physical keyboard (PLAN §12): letters compose as on screen, number keys pick
     * candidates, Esc drops the composition, Shift+Space switches the mode ([HardKeys]).
     * Notes: main thread; keys Kotomo does not take go to the app unchanged.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (explainReturn != null || resizing != null) return super.onKeyDown(keyCode, event)
        val open = composing.isNotEmpty() || chinesePreedit.isNotEmpty()
        val info = currentInputEditorInfo
        if (currentInputConnection == null || info == null) return super.onKeyDown(keyCode, event)
        // Read from the field itself: a field without the bar (a password field) never starts the
        // input view, so [direct] may still describe the previous one.
        val decision = HardKeys.map(keyCode, event.unicodeChar, event.metaState, mode, Fields.direct(info.inputType, settings.urlEnglish), open, candidates.size)
        if (decision == HardKey.Pass) return super.onKeyDown(keyCode, event)
        hardDown += keyCode
        // The candidates need the bar: bring it back if the person hid the keyboard.
        if (!isInputViewShown && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) requestShowSelf(0)
        if (event.repeatCount > 0 && decision !is HardKey.Act) return true
        when (decision) {
            is HardKey.Act -> {
                // A physical key has no touch point for the English engine's key model.
                fromHardKey = true
                try { onKey(decision.action, false, event.downTime) } finally { fromHardKey = false }
            }
            is HardKey.Pick -> pick(decision.index)
            HardKey.Next -> nextCandidate()
            HardKey.Cancel -> cancelComposition()
            HardKey.NextMode -> {
                val modes = settings.modes
                onKey(KeyAction.SetMode(modes[(modes.indexOf(mode) + 1) % modes.size]), false, event.downTime)
            }
            HardKey.Pass -> Unit
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (hardDown.remove(keyCode)) true else super.onKeyUp(keyCode, event)

    /** Drops the open composition, committing nothing (Esc on a physical keyboard). */
    private fun cancelComposition() {
        currentInputConnection?.commitText("", 1)
        composing.clear()
        taps.clear()
        clearChinese()
        fieldSerial++
        refresh(0)
    }

    /**
     * Shows the bar alone above a physical keyboard (unless the person asked for the on-screen
     * keys with it), the whole keyboard otherwise (PLAN §12).
     * Returns: whether the input view shows; with a physical keyboard, in every field that composes.
     */
    override fun onEvaluateInputViewShown(): Boolean {
        val shown = super.onEvaluateInputViewShown()
        showKeys(shown)
        return currentInputEditorInfo?.let { !Fields.direct(it.inputType, settings.urlEnglish) || shown } ?: shown
    }

    /**
     * Shows the on-screen keys, or hides them ([shown] false) while a physical keyboard is in use alone.
     * Side effects: a change redraws the layout, so the 9-key schema follows the keys on screen.
     */
    private fun showKeys(shown: Boolean) {
        if (!::keyboard.isInitialized) return
        val visibility = if (shown) View.VISIBLE else View.GONE
        if (keyboard.visibility == visibility) return
        keyboard.visibility = visibility
        refresh(0)
    }

    /** Matches the editor's confirmed boundary, excluding the variable-length composing preview. */
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (explainReturn != null || resizing != null || repaintingEditor != null) return
        translationTarget?.let { target ->
            if ((minOf(newSelStart, newSelEnd) != target.selectionStart || maxOf(newSelStart, newSelEnd) != target.selectionEnd) &&
                currentInputEditorInfo?.let { translationMatches(it, target) } != true) showKeyboard()
        }
        composingEnd = if (newSelStart == newSelEnd && newSelEnd == candidatesEnd && candidatesStart >= 0) candidatesEnd else -1
        wordUndo?.let { undo ->
            val end = undo.range.end - undo.range.shown.length + undo.inserted.length
            if (newSelStart != end || newSelEnd != end) {
                wordUndo = null
                clearNextWords()
                updateQuickStrip()
            }
        }
        // The cursor left the composition (a tap elsewhere in the field): keep the text as typed.
        if ((composing.isNotEmpty() || chinesePreedit.isNotEmpty()) && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            recentForms = null
            if (::panelHost.isInitialized && editingPanel() != null) showKeyboard()
            currentInputConnection?.finishComposingText()
            composing.clear()
            taps.clear()
            clearChinese()
            fieldSerial++
            mixedUndo = null
            mixedLearned = null
            previousWord = null
            contextTracker.reset()
            refresh(0)
        } else if (mayPersonalize && !contextTracker.align(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) {
            previousWord = null
            mixedUndo = null
            mixedLearned = null
            if (showingNextWords && composing.isEmpty() && chinesePreedit.isEmpty()) clearNextWords()
        }
    }

    /** Invalidates pending UI work and releases native handles in order on the shared engine thread. */
    override fun onDestroy() {
        main.removeCallbacks(expireResize)
        closeToolPanel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        LearningData.attach(null)
        vocabWatchJob?.cancel()
        speakerWatchJob?.cancel()
        japaneseSpeaker?.shutdown()
        vocabStore = null
        unregisterReceiver(deployDone)
        if (locked) unregisterReceiver(unlocked)
        clipboard.removePrimaryClipChangedListener(clipListener)
        if (deployBound) unbindService(deployConnection)
        session.retire {
            mixed.detach()
            english?.close()
            mozc?.close()
            // A failed create_session can still leave the process-wide API initialized.
            Rime.shutdown()
        }
        super.onDestroy()
    }

    private fun onKey(action: KeyAction, longPress: Boolean, downTime: Long) {
        if (resizing != null) return
        if (toolPanel != null) showKeyboard()
        recentForms = null
        if (wordUndo != null) {
            wordUndo = null
            clearNextWords()
        }
        if (mixedAwaiting) {
            // A Mixed commit is on its way from the engine thread: this key acts after it.
            queuedKeys += Triple(action, longPress, downTime)
            return
        }
        val ic = currentInputConnection ?: return
        aiUndo = null
        if (showingNextWords && composing.isEmpty() && chinesePreedit.isEmpty()) clearNextWords()
        // Any key closes a candidate's details (C4); a new list closes them too (CandidateBar.show).
        clearDetails()
        // With `keys.backspace_restores_commit` on, Backspace right after a Mixed commit takes it
        // back (PLAN §5.6); off (the default, B9) it deletes as usual. Any other key ends that.
        val undo = mixedUndo
        mixedUndo = null
        if (undo != null && undo.first == fieldSerial && settings.backspaceRestores && action == KeyAction.Backspace && composing.isEmpty() && mode == Mode.MIXED && !direct &&
            ic.getTextBeforeCursor(undo.second.length, 0)?.toString() == undo.second
        ) {
            return undoMixed(undo.second)
        }
        if (action != KeyAction.Shift) shiftState.cancelDoubleTap()
        emojiSearch?.let { if (searchKey(action, it)) return }
        if (onChosenKey(action, longPress, downTime)) return
        if (suppressesQuickPaste(action)) suppressQuickPasteInField(onlyWhenShown = true)
        if (mode == Mode.PC && pc.onKey(action, ic, downTime)) {
            refresh(downTime)
            return
        }
        if (action != KeyAction.Space) lastSpaceAt = 0L
        if (action == KeyAction.Enter || action is KeyAction.MoveCursor || action is KeyAction.SetMode) punctuation.reset()
        val spaced = autoSpaced
        autoSpaced = false
        if (action is KeyAction.SetMode) {
            // The PC layout sends keys, not a composition: what was typed is committed first.
            if (action.mode == Mode.PC) commitComposition()
            pc.reset()
            switchMode(action.mode, downTime)
            val app = currentInputEditorInfo?.packageName
            memory()?.update { m ->
                val last = m.copy(lastMode = mode)
                if (app != null && remembers) last.withApp(app) { it.copy(mode = mode) } else last
            }
            return
        }
        if (usesRime && !direct && action == KeyAction.Space && settings.chineseKeys.space == SpaceKey.NEXT &&
            (chinesePreedit.isNotEmpty() || rimeAsked != rimeAnswered)
        ) {
            // `chinese.space` = next: space chooses a candidate instead of committing the first.
            return nextCandidate()
        }
        if (usesRime && !direct && onChineseKey(action, longPress, downTime)) {
            refresh(0)
            return
        }
        when (action) {
            is KeyAction.Text -> {
                val letter = action.text.length == 1 && action.text[0].let { it in 'a'..'z' || it in 'A'..'Z' }
                // The flick layout's kana (and ー) compose for Mozc like romaji (PLAN §10.9).
                val kana = mode == Mode.JAPANESE && action.text.length == 1 && Kana.composes(action.text[0])
                val mixedOpen = mode == Mode.MIXED && !direct && composing.isNotEmpty()
                if (mixedOpen && !longPress && (action.text == "'" || letter) && composing.length >= Core.MAX_COMPOSITION) {
                    // The coordinator converts no longer composition; the key is dropped.
                } else if (mixedOpen && action.text == "'" && !longPress) {
                    // An apostrophe marks a boundary inside a Mixed composition (xi'an), as a space does.
                    composing.append('\'')
                    taps += null
                    ic.setComposingText(composing, 1)
                } else if (mixedOpen && !(letter && !longPress)) {
                    // Punctuation, digits and long-press symbols commit the best candidate first.
                    shiftState.consumeOnce()
                    val top = defaultMixedCandidate()
                    commitMixed(top.index, top.expected, then = action.text, stage = top.stage, shownGen = top.generation, active = false)
                    return
                } else if ((letter || kana) && !direct && !longPress) {
                    composing.append(action.text)
                    taps += if (fromHardKey) null else keyboard.lastTap?.let { (dx, dy) -> English.touchPoint(action.text[0], dx, dy) }
                    ic.setComposingText(composing, 1)
                } else if (spaced && composing.isEmpty() && settings.gestures.smartSpace && Fields.attaches(action.text) &&
                    ic.getTextBeforeCursor(1, 0)?.toString() == " "
                ) {
                    // Smart space: "word ." becomes "word. ", ready for the next word.
                    ic.deleteSurroundingText(1, 0)
                    ic.commitText(action.text + " ", 1)
                    autoSpaced = true
                    previousWord = null
                } else {
                    commitComposition()
                    typePunctuation(ic, action.text)
                    previousWord = null
                }
                shiftState.consumeOnce()
            }
            KeyAction.Space -> if (composing.isNotEmpty() && mode == Mode.MIXED && !direct) {
                // Mixed mode (ADR-010, `mixed.space`): space marks a boundary and commits nothing,
                // unless the person chose that it commits the first candidate.
                when (settings.mixed.keys.space) {
                    SpaceKey.COMMIT_FIRST -> return defaultMixedCandidate().let { commitMixed(it.index, it.expected, stage = it.stage, shownGen = it.generation, active = false) }
                    SpaceKey.NEXT -> return nextCandidate()
                    SpaceKey.SEPARATE -> Unit
                }
                if (composing.last() != ' ' && composing.length < Core.MAX_COMPOSITION) {
                    composing.append(' ')
                    taps += null
                    ic.setComposingText(composing, 1)
                }
            } else if (composing.isNotEmpty() && mode == Mode.JAPANESE && settings.japaneseKeys.space == SpaceKey.NEXT) {
                // Japanese mode (`japanese.space`): space converts, and again moves to the next candidate.
                return nextCandidate()
            } else if (composing.isNotEmpty()) {
                pick(0, explicit = false)
                return
            } else {
                typeSpace(downTime)
                previousWord = null
            }
            KeyAction.Backspace -> if (composing.isNotEmpty()) {
                composing.setLength(composing.length - 1)
                if (taps.isNotEmpty()) taps.removeAt(taps.size - 1)
                if (composing.isEmpty()) ic.commitText("", 1) else ic.setComposingText(composing, 1)
            } else {
                if (mayPersonalize) contextTracker.expectBackspace()
                if (!punctuation.backspace(ic)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                previousWord = null
            }
            KeyAction.Enter -> {
                previousWord = null
                if (composing.isNotEmpty() && mode == Mode.JAPANESE && japaneseReading.isNotEmpty() && settings.japaneseKeys.resolveEnter(longPress) == EnterKey.FIRST) {
                    // `japanese.enter` / `japanese.enter_long_press` = first: Enter commits the first candidate.
                    pick(0, explicit = false)
                    return
                } else if (composing.isNotEmpty() && mode == Mode.JAPANESE && japaneseReading.isNotEmpty()) {
                    // Enter keeps the kana as typed, as Japanese keyboards do; after segments were
                    // chosen it commits the conversion as shown.
                    val kept = if (japaneseSegments.any { it.pinned }) japaneseCandidates.firstOrNull()?.text ?: japaneseReading else japaneseReading
                    if (ic.commitText(kept, 1) && mayPersonalize) contextTracker.onCommit(kept, explicit = false, language = Lang.JAPANESE)
                    composing.clear()
                    taps.clear()
                    clearJapanese()
                } else if (composing.isNotEmpty() && mode == Mode.MIXED && !direct && settings.mixed.keys.resolveEnter(longPress) == EnterKey.FIRST) {
                    // Enter commits the best candidate (ADR-010); the letters as typed stay a candidate.
                    defaultMixedCandidate().let { commitMixed(it.index, it.expected, stage = it.stage, shownGen = it.generation, active = false) }
                    return
                } else if (composing.isNotEmpty()) {
                    commitComposition()
                } else {
                    editorEnter()
                }
            }
            KeyAction.Shift -> shiftState.tap(downTime)
            is KeyAction.Symbols -> {
                symbols = true
                symbolPage = action.page
            }
            KeyAction.Letters -> symbols = false
            KeyAction.Emoji -> {
                commitComposition()
                previousWord = null
                showEmoji()
            }
            is KeyAction.SetMode -> Unit
            KeyAction.KanaModify -> if (composing.isNotEmpty()) {
                val last = composing.length - 1
                composing.setCharAt(last, Kana.modify(composing[last]))
                ic.setComposingText(composing, 1)
            }
            is KeyAction.SetOneHanded -> setOneHanded { it.copy(side = action.side) }
            is KeyAction.SetOneHandedWidth -> setOneHanded { it.copy(widthPercent = action.percent) }
            is KeyAction.MoveCursor -> {
                commitComposition()
                val code = if (action.steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                repeat(kotlin.math.abs(action.steps)) { sendDownUpKeyEvents(code) }
            }
            is KeyAction.DeleteWords -> {
                commitComposition()
                deleteWordsBefore(action.count)
                previousWord = null
            }
            // Only the PC layout has these keys, and it handles them before this point.
            is KeyAction.Pc -> Unit
        }
        // Not after Shift itself: that would undo the Shift the person just set.
        if (composing.isEmpty() && action != KeyAction.Shift) updateAutoCaps()
        refresh(downTime)
    }

    /**
     * Shows the PC layout (PLAN §10.11): the phone pages, or on a [wide] screen the whole PC
     * keyboard or its two halves at the sides, as the settings choose.
     */
    private fun applyPcLayout(wide: Boolean) {
        val s = settings
        keyboard.split = wide && s.pcWide == PcWide.SPLIT
        if (wide) keyboard.maxWidth = 0f
        keyboard.layout = if (wide && s.pcWide == PcWide.FULL) PcLayout.full(s.pcHost) else PcLayout.phone(pc.page, s.pcHost, keyboard.split)
        keyboard.modifierState = pc.modifiers::state
    }

    /**
     * Commits a key's text outside a composition through smart punctuation (PLAN §10.8).
     * Notes: both switches are off in code, URL, e-mail and direct-input fields, where an ASCII
     * quote or a lone bracket is meant literally.
     */
    private fun typePunctuation(ic: InputConnection, text: String) {
        val literal = direct || field == Field.CODE || field == Field.URL || field == Field.EMAIL
        val inserted = punctuation.commit(ic, text, quotes = settings.smartQuotes && !literal, pair = settings.autoPair && !literal)
        if (inserted != null && mayPersonalize) contextTracker.onCommit(inserted, recordPair = false)
    }

    /**
     * Sends a Chinese-mode key to librime on the engine thread.
     * Returns: true when the key went to librime (the result arrives later), false for keys the
     * normal path handles (shift, page switches, Emoji).
     */
    private fun onChineseKey(action: KeyAction, longPress: Boolean, downTime: Long): Boolean {
        val ic = currentInputConnection ?: return false
        if (quickKey(action, longPress, ic)) return true
        when (action) {
            is KeyAction.Text -> {
                val c = action.text.singleOrNull()
                if (c == 'u' && !longPress && chinesePreedit.isEmpty() && settings.strokeLookup) {
                    // u starts a lookup by strokes (h 一, s 丨, p 丿, n 丶, z 乙), for rare characters (PLAN §10.4):
                    // luna_pinyin's reverse lookup takes the backquote; no syllable starts with u.
                    rimeKey('`'.code, downTime) { ic.commitText(action.text, 1) }
                } else if (c != null && c in 'a'..'z' && !longPress) {
                    rimeKey(c.code, downTime) { ic.commitText(action.text, 1) }
                } else if (c != null && ((nineKey && c in '2'..'9') || (c == '\'' && chinesePreedit.isNotEmpty()))) {
                    // 9-key layout: digits are pinyin keys; ' separates syllables, from the 9-key
                    // page or from Shift's place on the letters (PLAN §10.9, B1).
                    rimeKey(c.code, downTime) { ic.commitText(action.text, 1) }
                } else if (c == ';' && settings.doublePinyin?.semicolon == true && chinesePreedit.isNotEmpty()) {
                    // Microsoft and Sogou double pinyin type ing with ; (b's long press) (PLAN §10.4).
                    rimeKey(c.code, downTime) { ic.commitText(action.text, 1) }
                } else {
                    // Punctuation, digits and capitals commit the top candidate first.
                    val serial = fieldSerial
                    val askedMode = mode
                    rimeCommitDefault(downTime, onlyIfComposing = true) {}
                    engine.post {
                        main.post {
                            if (serial == fieldSerial && mode == askedMode) {
                                currentInputConnection?.let { conn -> typePunctuation(conn, action.text) }
                            }
                        }
                    }
                }
                shiftState.consumeOnce()
            }
            KeyAction.Space -> rimeCommitDefault(downTime) { typeSpace(downTime) }
            KeyAction.Backspace -> rimeKey(BACKSPACE, downTime) {
                if (mayPersonalize) contextTracker.expectBackspace()
                if (!punctuation.backspace(ic)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            // `chinese.enter` / `chinese.enter_long_press`: the letters as typed (librime's Return),
            // or the first candidate (librime's space) while there is a composition.
            KeyAction.Enter -> if (settings.chineseKeys.resolveEnter(longPress) == EnterKey.FIRST &&
                rimeAsked == rimeAnswered && chinesePreedit.isNotEmpty() && (rimeIndexes.firstOrNull { it >= 0 } ?: 0) > 0
            ) {
                rimeCommitDefault(downTime) { editorEnter() }
            } else {
                rimeKey(RETURN, downTime, whileComposing = SPACE.takeIf { settings.chineseKeys.resolveEnter(longPress) == EnterKey.FIRST }) { editorEnter() }
            }
            else -> return false
        }
        return true
    }

    /**
     * Commits the first displayed Chinese candidate when [rimeIndexes] promoted an entry past index
     * 0 and no earlier Rime key is still in flight; otherwise sends [SPACE] via [rimeKey] (T09-P04).
     */
    private fun rimeCommitDefault(downTime: Long, onlyIfComposing: Boolean = false, fallback: () -> Unit) {
        val top = if (rimeAsked == rimeAnswered && chinesePreedit.isNotEmpty()) rimeIndexes.firstOrNull { it >= 0 } else null
        if (top != null && top > 0) {
            val serial = fieldSerial
            val askedMode = mode
            rimeAsked++
            engine.post {
                val handled = rimeReady && Rime.getComposition().isNotEmpty() && Rime.selectCandidate(top)
                val state = rimeState(handled)
                main.post {
                    if (serial != fieldSerial || mode != askedMode) {
                        rimeAnswered++
                        return@post
                    }
                    applyChinese(state, downTime)
                    if (!state.handled && !onlyIfComposing) fallback()
                }
            }
            return
        }
        rimeKey(SPACE, downTime, onlyIfComposing = onlyIfComposing, fallback = fallback)
    }

    /**
     * Runs [keycode] through librime on the engine thread and applies the result on the main thread;
     * [fallback] runs when librime did not take the key (or is not ready yet).
     * Inputs: [onlyIfComposing] sends the key only while librime has a composition, and then skips
     * the fallback otherwise; [whileComposing] is sent instead of [keycode] while it has one.
     * Notes: results are applied in key order and never dropped, since they can carry commits;
     * only the candidates of a result that a later key already superseded are not drawn.
     */
    private fun rimeKey(keycode: Int, downTime: Long, onlyIfComposing: Boolean = false, whileComposing: Int? = null, fallback: () -> Unit) {
        val serial = fieldSerial
        val askedMode = mode
        rimeAsked++
        engine.post {
            val started = SystemClock.uptimeMillis()
            // Only keys that commit the top candidate first ask whether anything is composed.
            val composed = (onlyIfComposing || whileComposing != null) && rimeReady && Rime.getComposition().isNotEmpty()
            val skip = onlyIfComposing && !composed
            val handled = rimeReady && !skip && Rime.processKey(if (composed && whileComposing != null) whileComposing else keycode, 0)
            val state = rimeState(handled)
            val work = SystemClock.uptimeMillis() - started
            main.post {
                if (serial != fieldSerial || mode != askedMode) {
                    rimeAnswered++
                    return@post
                }
                if (downTime != 0L) Probe.engineWork.add(work)
                applyChinese(state, downTime)
                if (!state.handled && !skip) fallback()
            }
        }
    }

    /** librime's state after one call, read on the engine thread. */
    private class RimeState(val handled: Boolean, val commit: String?, val preedit: String, val input: String, val candidates: List<Rime.Candidate>)

    private fun rimeState(handled: Boolean) = if (rimeReady) {
        RimeState(handled, Rime.getCommit(), Rime.getComposition(), Rime.getInput(), Rime.getCandidates(Candidates.CHINESE_LIMIT))
    } else {
        RimeState(false, null, "", "", emptyList())
    }

    /**
     * Applies a librime result to the field and the candidate bar (main thread).
     * Notes: the commit and the composition always apply; the candidates are drawn only for the
     * newest call asked, so a stale list never replaces a newer one.
     */
    private fun applyChinese(state: RimeState, downTime: Long, explicit: Boolean = false) {
        val newest = ++rimeAnswered == rimeAsked
        val ic = currentInputConnection ?: return
        when {
            state.commit != null -> {
                if (ic.commitText(state.commit, 1) && mayPersonalize) {
                    contextTracker.onCommit(state.commit, explicit = explicit, language = Lang.CHINESE)
                }
            }
            state.preedit.isEmpty() && chinesePreedit.isNotEmpty() -> ic.commitText("", 1)
        }
        // After a commit, the rest of an idiom it starts is offered (PLAN §10.8), plus high-confidence
        // next-word continuations from repeated in-field pairs and static collocations (T10-N01).
        val idiomRest = if (state.commit != null && state.preedit.isEmpty() && mode == Mode.CHINESE && settings.idioms) idioms.complete(state.commit) else emptyList()
        val nextRest = if (state.commit != null && state.preedit.isEmpty() && mode == Mode.CHINESE && mayPersonalize && !direct && notice == null &&
            !ContextTracker.endsSentence(contextTracker.current())
        ) {
            Collocations.suggestNextWords(collocations, contextTracker.topNextWords(4, 2), state.commit, Collocations.LANG_ZH, existing = idiomRest)
        } else {
            emptyList()
        }
        val postCommit = idiomRest + nextRest
        if (state.preedit.isNotEmpty()) {
            // API 37: the field learns the conversion candidates and that the composition shows the
            // reading, not a selected conversion (PLAN §8.2); segments that hold a chosen
            // conversion arrive with segment editing (P2).
            if (Build.VERSION.SDK_INT >= API_TEXT_SUGGESTION_SELECTED) {
                val attribute = TextAttribute.Builder()
                    .setTextConversionSuggestions(state.candidates.take(CONVERSION_HINTS).map { it.text })
                    .setTextSuggestionSelected(false)
                    .build()
                ic.setComposingText(state.preedit, 1, attribute)
            } else {
                ic.setComposingText(state.preedit, 1)
            }
        }
        chinesePreedit = state.preedit
        chineseInput = if (state.preedit.isEmpty()) "" else state.input
        rimeCandidates = state.candidates
        val emoji = emojiFor(state.preedit)
        emojiShown = emoji.toSet()
        val rawEntries = Candidates.drawable(Candidates.chinese(state.candidates.map { it.text }, state.input, emoji, Candidates.emojiPosition(settings.mixed.weightEmoji), emojiWhole(state.preedit)), ::canDraw)
        val rerankedEntries = if (mayPersonalize && state.preedit.isNotEmpty()) {
            Collocations.rerank(
                collocations = collocations,
                items = rawEntries,
                context = contextTracker.current(),
                langFilter = Collocations.LANG_ZH,
                textOf = { it.first },
                inFieldCount = { contextTracker.inFieldCount(it) },
                lookupKeys = contextTracker.currentLookupKeys(),
            )
        } else {
            rawEntries
        }
        val entries = Regional.promote(rerankedEntries, regionalWords, regionalNames) { it >= 0 }
        chineseCandidates = entries.map { it.first } + postCommit
        // Completions and next-word predictions are not librime's: picking one commits it as it is (index −1).
        rimeIndexes = entries.map { it.second } + postCommit.map { -1 }
        if (usesRime && newest && ::candidateBar.isInitialized) {
            showingNextWords = nextRest.isNotEmpty()
            candidates = chineseCandidates
            candidateBar.show(candidates, downTime)
            shownCandidates.value = candidates
            answeredSpace()
            // The keys were built before this answer: the separator takes or gives back Shift's
            // place now, not one key later (A10).
            if (separatorShown != null && separatorOnShift(settings) != separatorShown) refresh(0)
        }
    }

    /** Main thread: whether the system font draws each ideograph asked about so far, by code point (A11). */
    private val glyphs = HashMap<Int, Boolean>()
    private val glyphPaint = android.graphics.Paint()

    /**
     * Whether the font the candidate bar and the expanded panel draw with has a glyph for the
     * ideograph [codePoint] (A11), measured once per code point and cached for the service's life.
     * Notes: main thread; the common characters are measured on their first appearance, so later
     * keys only look them up.
     */
    private fun canDraw(codePoint: Int): Boolean = glyphs.getOrPut(codePoint) { glyphPaint.hasGlyph(String(Character.toChars(codePoint))) }

    /** Main thread: the quick-input query after `v` in Chinese mode (PLAN §10.4), or null when not in one. */
    private var quick: StringBuilder? = null

    /**
     * Handles a key of the quick input (PLAN §10.4, §10.8): `v` at the start of a Chinese
     * composition opens it; letters, digits and `+ - * / ^ ( ) .` extend the query (digits and
     * operators also from a long press or a symbol page: the page keys keep it), Space types the
     * first candidate, Enter the query as typed, backspace deletes (past the `v` it closes).
     * Returns: whether the key was the quick input's; another key first commits the query as typed.
     * Notes: the candidates come from [QuickInput] with the local time and the person's own
     * replacements; nothing reaches librime, nothing is learned.
     */
    private fun quickKey(action: KeyAction, longPress: Boolean, ic: InputConnection): Boolean {
        val q = quick
        if (q == null) {
            if (action != KeyAction.Text(QuickInput.PREFIX.toString()) || longPress || chinesePreedit.isNotEmpty() || !settings.quickInput) return false
            quick = StringBuilder()
            showQuick(ic)
            return true
        }
        when {
            // Digits and operators also come from a long press on a letter or from the symbol pages (C1).
            action is KeyAction.Text && action.text.length == 1 && ((action.text[0] in 'a'..'z' && !longPress) || action.text[0] in "0123456789+-*/^()." ) -> {
                q.append(action.text)
                showQuick(ic)
            }
            // Changing the page (to reach the digits) or Shift keeps the query.
            action == KeyAction.Shift || action is KeyAction.Symbols || action == KeyAction.Letters -> return false
            action == KeyAction.Backspace -> if (q.isEmpty()) endQuick(ic, "") else {
                q.setLength(q.length - 1)
                showQuick(ic)
            }
            action == KeyAction.Space -> endQuick(ic, chineseCandidates.firstOrNull() ?: "${QuickInput.PREFIX}$q")
            action == KeyAction.Enter -> endQuick(ic, "${QuickInput.PREFIX}$q")
            else -> {
                endQuick(ic, "${QuickInput.PREFIX}$q")
                return false
            }
        }
        return true
    }

    /** Shows the quick-input query as the composition and its conversions as candidates. */
    private fun showQuick(ic: InputConnection) {
        val q = quick ?: return
        chinesePreedit = "${QuickInput.PREFIX}$q"
        ic.setComposingText(chinesePreedit, 1)
        val custom = QuickInput.parseCustom(settings.quickCustom)
        chineseCandidates = QuickInput.candidates(q.toString(), java.time.LocalDateTime.now(), custom)
        rimeIndexes = chineseCandidates.map { -1 }
        candidates = chineseCandidates
        if (::candidateBar.isInitialized) candidateBar.show(candidates, 0)
        shownCandidates.value = candidates
    }

    /** Ends the quick input, committing [text] (empty: nothing). */
    private fun endQuick(ic: InputConnection, text: String) {
        quick = null
        ic.commitText(text, 1)
        chinesePreedit = ""
        chineseCandidates = emptyList()
        rimeIndexes = emptyList()
    }

    /** Drops librime's composition without committing (the field keeps what it shows). */
    private fun clearChinese() {
        quick = null
        if (chinesePreedit.isEmpty() && chineseCandidates.isEmpty() && rimeAsked == rimeAnswered) return
        chinesePreedit = ""
        chineseInput = ""
        chineseCandidates = emptyList()
        engine.post { if (rimeReady) Rime.clear() }
    }

    /**
     * Deletes [count] words before the cursor (dragging left from backspace).
     * Notes: ICU's word iterator also finds words in Chinese and Japanese text without spaces;
     * whitespace before a word goes with it. Reads at most 256 characters of the field.
     */
    private fun deleteWordsBefore(count: Int) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(256, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        val words = android.icu.text.BreakIterator.getWordInstance().apply { setText(before) }
        var pos = before.length
        repeat(count) {
            while (pos > 0 && before[pos - 1].isWhitespace()) pos--
            if (pos == 0) return@repeat
            pos = words.preceding(pos).coerceAtLeast(0)
        }
        ic.deleteSurroundingText(before.length - pos, 0)
    }

    /** Performs the field's editor action, or types a newline when it has none. */
    private fun editorEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        if (Fields.enter(info.imeOptions) == EnterStyle.NEWLINE) sendKeyChar('\n')
        else ic.performEditorAction(info.imeOptions and EditorInfo.IME_MASK_ACTION)
    }

    /**
     * Types a space, or turns a second quick space after a word into a full stop (". " or "。")
     * when that gesture is on.
     * Inputs: downTime is the touch's uptime.
     */
    private fun typeSpace(downTime: Long) {
        val ic = currentInputConnection ?: return
        if (settings.gestures.doubleSpacePeriod && lastSpaceAt != 0L && downTime - lastSpaceAt < DOUBLE_SPACE_MS) {
            Fields.period(ic.getTextBeforeCursor(2, 0), mode)?.let {
                ic.deleteSurroundingText(1, 0)
                if (ic.commitText(it, 1) && mayPersonalize) {
                    contextTracker.onBackspaceCommitted()
                    contextTracker.onCommit(it, recordPair = false)
                }
                lastSpaceAt = 0L
                return
            }
        }
        if (ic.commitText(" ", 1) && mayPersonalize) contextTracker.onCommit(" ", recordPair = false)
        lastSpaceAt = downTime
    }

    /**
     * The space key under [SpaceKey.NEXT]: the first press shows the first candidate in the field,
     * each further press the next one (after the last, the first again); Enter then commits it.
     * Notes: a press before the engine answered the letters typed waits for that answer
     * ([answeredSpace]), so it never chooses from an older list. Main thread.
     */
    private fun nextCandidate() {
        val answered = if (usesRime) rimeAsked == rimeAnswered else shownGeneration == generation.toLong() && shownStage >= 1
        if (!answered) {
            spacePendingSteps++
            return
        }
        if (candidates.isEmpty()) return
        val at = spaceFocus?.let { (it + 1) % candidates.size } ?: 0
        spaceFocus = at
        candidateBar.chosen = at
        setComposition(candidates[at], candidates, true)
    }

    /** Replays queued space presses and any trailing Enter once the engine answers (T09-P05). */
    private fun answeredSpace() {
        val steps = spacePendingSteps
        val commit = spacePendingCommit
        if (steps <= 0) return
        spacePendingSteps = 0
        spacePendingCommit = false
        repeat(steps) { nextCandidate() }
        if (commit) {
            val at = spaceFocus
            leaveChosen(false)
            if (at != null) pick(at)
        }
    }

    /** Forgets the candidate the space key chose; [restore] shows the composition as typed again. */
    private fun leaveChosen(restore: Boolean) {
        spacePendingSteps = 0
        spacePendingCommit = false
        if (spaceFocus == null) return
        spaceFocus = null
        candidateBar.chosen = null
        if (!restore || (composing.isEmpty() && chinesePreedit.isEmpty())) return
        setComposition(visiblePreedit(), candidates, mode == Mode.JAPANESE && japaneseSegments.any { it.pinned })
    }

    /**
     * Handles a key while the space key has chosen a candidate ([spaceFocus]), as Japanese
     * keyboards do: space moves on, Enter commits the candidate shown, backspace returns to the
     * composition as typed, and a character commits the candidate and is then typed.
     * Returns: true when the key needs nothing more.
     */
    private fun onChosenKey(action: KeyAction, longPress: Boolean, downTime: Long): Boolean {
        val at = spaceFocus
        if (at == null) {
            if (spacePendingSteps > 0) {
                if (action == KeyAction.Space) return false
                if (action == KeyAction.Enter && !(longPress && settings.keys(mode)?.resolveEnter(true) == EnterKey.SHOWN)) {
                    spacePendingCommit = true
                    return true
                }
                if (action == KeyAction.Backspace) {
                    spacePendingSteps = 0
                    spacePendingCommit = false
                    return true
                }
                if (action != KeyAction.Shift && action !is KeyAction.Symbols && action != KeyAction.Letters) {
                    spacePendingSteps = 0
                    spacePendingCommit = false
                }
            }
            return false
        }
        when (action) {
            KeyAction.Space -> if (settings.keys(mode)?.space == SpaceKey.NEXT) nextCandidate() else return false.also { leaveChosen(true) }
            KeyAction.Backspace -> leaveChosen(true)
            KeyAction.Enter -> if (longPress && settings.keys(mode)?.resolveEnter(true) == EnterKey.SHOWN) {
                leaveChosen(true)
                return false
            } else {
                leaveChosen(false)
                pick(at)
            }
            is KeyAction.Text -> {
                leaveChosen(false)
                pick(at)
                onKey(action, longPress, downTime)
            }
            KeyAction.Shift, is KeyAction.Symbols, KeyAction.Letters -> return false
            else -> return false.also { leaveChosen(true) }
        }
        return true
    }

    /**
     * Commits candidate [index] in place of the composition (or a predicted word).
     * Side effects: in English mode also types a space and asks for next-word predictions.
     */
    private fun pick(index: Int, explicit: Boolean = true) {
        if (mixedAwaiting || resizing != null) return
        recentForms = null
        wordUndo?.let { return undoWord(it) }
        if (matchedWords.isNotEmpty() && candidates.getOrNull(index) in matchedWords && matchedInput != composing.toString()) return
        leaveChosen(false)
        aiUndo?.let { return undoAi(it) }
        if (emojiSearch != null) return pickFound(index)
        if (mode == Mode.MIXED && !direct && composing.isNotEmpty()) {
            // A candidate of the snapshot is committed through the engine; an emoji or the letters
            // as typed (negative markers) replace the composition directly, below.
            val at = mixedIndexes.getOrNull(index)
            val text = candidates.getOrNull(index) ?: return
            matchedWords[text]?.let { return commitMixedLiteral(text, if (it.reading.isEmpty()) Lang.ENGLISH else Lang.JAPANESE) }
            if (at != null && at >= 0) {
                // The list on screen may be one key behind while the engine answers; a tap then
                // waits for the list of what is typed now rather than commit an older reading.
                val snap = mixedSnapshot
                if (snap?.input != composing.toString()) return
                return commitMixed(at, text, stage = snap.stage, shownGen = snap.generation, active = explicit)
            }
        }
        if (usesRime && !direct) {
            val rimeIndex = rimeIndexes.getOrElse(index) { index }
            if (rimeIndex < 0) {
                // An emoji or the letters as typed: either replaces the whole composition.
                val text = candidates.getOrNull(index) ?: return
                // Also an idiom's completion or a quick-input conversion (PLAN §10.4, §10.8).
                val serial = fieldSerial
                val askedMode = mode
                quick = null
                engine.post {
                    if (rimeReady) Rime.clear()
                    main.post {
                        if (serial != fieldSerial || mode != askedMode) return@post
                        val ok = currentInputConnection?.commitText(text, 1) == true
                        if (ok && mayPersonalize) {
                            contextTracker.onCommit(text, recordPair = text !in emojiShown, explicit = explicit)
                        }
                        chinesePreedit = ""
                        chineseCandidates = emptyList()
                        rimeIndexes = emptyList()
                        refresh(0)
                    }
                }
                return
            }
            val serial = fieldSerial
            val askedMode = mode
            rimeAsked++
            engine.post {
                val handled = rimeReady && Rime.selectCandidate(rimeIndex)
                val state = rimeState(handled)
                main.post {
                    if (serial != fieldSerial || mode != askedMode) {
                        rimeAnswered++
                        return@post
                    }
                    applyChinese(state, 0, explicit)
                }
            }
            return
        }
        val text = candidates.getOrNull(index) ?: return
        val ic = currentInputConnection ?: return
        val wasComposing = composing.isNotEmpty()
        val isEmoji = text in emojiShown
        val committed = if (isEmoji) {
            ic.commitText(text, 1).also { previousWord = null }
        } else if (mode == Mode.ENGLISH) {
            ic.commitText("$text ", 1).also {
                previousWord = if (it && mayPersonalize) text else null
                autoSpaced = it
            }
        } else {
            ic.commitText(text, 1)
        }
        if (committed && mayPersonalize) {
            val inserted = if (mode == Mode.ENGLISH && !isEmoji) "$text " else text
            val language = when {
                isEmoji -> null
                mode == Mode.ENGLISH -> Lang.ENGLISH
                mode == Mode.JAPANESE -> Lang.JAPANESE
                else -> null
            }
            contextTracker.onCommit(inserted, recordPair = !isEmoji, explicit = explicit, language = language)
        }
        composing.clear()
        taps.clear()
        clearJapanese()
        updateAutoCaps()
        refresh(0)
        if (committed && wasComposing && !isEmoji && mode == Mode.JAPANESE) showNextWords(text)
    }

    /**
     * Sets a one-letter Shift where the field asks for a capital (sentence or word start) in
     * English mode, and clears one the field no longer asks for; a locked Shift stays.
     * Notes: one InputConnection call, made only after commits, not per letter.
     */
    private fun updateAutoCaps() {
        if (mode != Mode.ENGLISH || symbols || shift == Shift.LOCKED || !settings.englishAutoCapitalize) return
        val info = currentInputEditorInfo ?: return
        val caps = (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0
        shiftState.applyAutoCaps(caps)
    }

    private fun commitComposition() {
        if (chinesePreedit.isNotEmpty()) {
            currentInputConnection?.finishComposingText()
            clearChinese()
        }
        if (composing.isEmpty()) return
        currentInputConnection?.finishComposingText()
        composing.clear()
        taps.clear()
        clearJapanese()
    }

    /** Whether [action] starts typing or editing in the field and should silence quick paste there. */
    private fun suppressesQuickPaste(action: KeyAction): Boolean = when (action) {
        is KeyAction.Text,
        KeyAction.Space,
        KeyAction.Backspace,
        KeyAction.Enter,
        KeyAction.KanaModify,
        is KeyAction.DeleteWords,
        -> true
        is KeyAction.Pc -> action.key is PcKey.Code
        else -> false
    }

    /**
     * Redraws the keyboard page and the candidates after a change.
     * Inputs: [downTime] is the touch that caused the change (0 for none), for [Probe].
     * Notes: the first candidates are drawn at once; engine results follow as a second update
     * that is dropped if anything changed in between.
     */
    private fun refresh(downTime: Long) {
        if (!::keyboard.isInitialized || explainReturn != null || resizing != null) return
        extraSuggestions?.cancel()
        if (composing.isEmpty() || mode != Mode.MIXED || direct) matchedWords = emptyMap()
        // Whatever redraws the candidates ends the space key's choice: its list is gone.
        leaveChosen(true)
        val s = settings
        layoutKeyboard(s)
        refreshCandidates(downTime, s)
    }

    /** Configures the keys without retyping the composition or advancing the candidate generation. */
    private fun layoutKeyboard(s: Settings) {
        val pad = field == Field.PHONE || field == Field.NUMBER || field == Field.DATETIME
        val window = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this).bounds
        val posture = posture(window)
        // A floating keyboard is never split (PLAN §10.9).
        val split = posture.split(s.split) && !pad && !s.floating
        applyFloating()
        val density = resources.displayMetrics.density
        keyboard.hinge = posture.hingeX?.takeIf { split }?.let { h ->
            val at = IntArray(2).also(keyboard::getLocationInWindow)[0]
            (h.start - at)..(h.endInclusive - at)
        }
        keyboard.maxWidth = if (posture.wide && !split) resources.getDimension(R.dimen.kb_max_width) else 0f
        keyboard.heightLimit = posture.heightLimit(
            window.height(),
            (candidateBar.height.takeIf { it > 0 } ?: resources.getDimensionPixelSize(R.dimen.bar_height)) + content.paddingBottom,
            density, ResourcesCompat.getFloat(resources, R.dimen.kb_short_window_share), s.tabletopLowerHalf,
        )
        keyboard.split = split
        keyboard.heightScale = s.heightPercent / 100f
        keyboard.thumbHalf = s.thumbZoneDp * resources.displayMetrics.density
        val hand = oneHandedHere()
        keyboard.oneHanded = hand.side
        keyboard.oneHandedShare = hand.widthPercent / 100f
        quickOneHanded.value = hand.side
        keyboard.hints = s.keyHints
        keyboard.keyPreview = s.keyPreview
        keyboard.expressive = s.expressive
        candidateBar.expressive = s.expressive
        keyboard.haptics = s.haptics
        if (::candidateBar.isInitialized) candidateBar.candidateHaptics = s.candidateHaptics
        keyboard.longPressSymbols = s.longPressSymbols
        keyboard.radius = (appliedLook?.keyRadiusDp ?: s.keyRadiusDp) * resources.displayMetrics.density
        keyboard.sound = s.keySound
        keyboard.spaceCursor = s.gestures.spaceCursor
        keyboard.deleteSwipe = s.gestures.deleteSwipe
        keyboard.spaceLanguage = s.gestures.spaceLanguage
        keyboard.enterStyle = Fields.enter(currentInputEditorInfo?.imeOptions ?: 0)
        // E-mail, code fields and (when `modes.url_english` is on) web-address fields take ASCII symbols.
        val symbolMode = if (field == Field.EMAIL || field == Field.CODE || (field == Field.URL && s.urlEnglish)) Mode.ENGLISH else mode
        // The 9-key layout needs librime's 9-key schema; it follows the layout (PLAN §10.9). With
        // the keys hidden for a physical keyboard, its letters need the letter schema (PLAN §12).
        val nine = mode == Mode.CHINESE && s.chineseNineKey && !direct && field == Field.TEXT && keyboard.visibility == View.VISIBLE
        if (nine != nineKey) {
            nineKey = nine
            applyEngineSettings()
        }
        separatorShown = null
        keyboard.layout = when {
            pad -> Layout.pad(field)
            symbols -> Layout.symbols(symbolMode, split, symbolPage, hinge = keyboard.hinge != null, style = s.keyStyle)
            mode == Mode.JAPANESE && s.japaneseFlick && !direct && field == Field.TEXT -> Layout.flick(s.keyStyle)
            nine -> Layout.nineKey(s.keyStyle)
            else -> {
                val separator = separatorOnShift(s)
                separatorShown = separator
                Layout.letters(mode, shift != Shift.OFF, split, field, hinge = keyboard.hinge != null, style = s.keyStyle, separator = separator)
            }
        }
        keyboard.gap = s.keyStyle.gapDp * resources.displayMetrics.density
        keyboard.textScale = s.keyStyle.textPercent / 100f
        if (mode == Mode.PC) applyPcLayout(posture.wide)
        keyboard.shift = shift
        keyboard.mode = mode
        keyboard.modes = s.modes
    }

    /** Renders the initial candidates and requests refinements for a new input generation. */
    private fun refreshCandidates(downTime: Long, s: Settings) {
        emojiSearch?.let { query ->
            // The keys type into the emoji search: its results replace the candidates.
            takes(++generation, 0)
            candidates = Candidates.emojiSearch(emojiIndex, query.toString())
            emojiShown = candidates.toSet()
            candidateBar.search = query.toString()
            candidateBar.show(candidates, downTime)
            clearDetails()
            candidateBar.hint = null
            currentFormsTarget = null
            focusedFormsTarget = null
            updateQuickStrip()
            return
        }
        val raw = composing.toString()
        val gen = ++generation
        takes(gen, 0)
        if (mode != Mode.MIXED || raw.isEmpty()) {
            mixedLatest = gen
            mixedSnapshot = null
            mixedIndexes = emptyList()
            if (raw.isEmpty()) {
                currentFormsTarget = null
                focusedFormsTarget = null
            }
        }
        candidates = when {
            direct -> emptyList()
            aiUndo != null && raw.isEmpty() && chinesePreedit.isEmpty() -> listOf(getString(R.string.ai_undo))
            wordUndo != null && raw.isEmpty() -> listOf(getString(R.string.tool_undo))
            usesRime -> chineseCandidates
            // Until the engine answers this key, Mixed keeps the previous key's list (as Chinese
            // does) rather than flash the bare letters; the first key shows its letter at once.
            mode == Mode.MIXED -> if (raw.isBlank()) emptyList() else if (mixedSnapshot != null) candidates else listOf(raw.trim())
            mode == Mode.ENGLISH -> if (raw.isEmpty()) emptyList() else listOf(raw)
            mode == Mode.JAPANESE -> if (raw.isEmpty()) emptyList() else listOf(raw)
            raw.isEmpty() -> emptyList()
            else -> listOf(raw, raw.replaceFirstChar(Char::uppercase), raw.uppercase()).distinct()
        }
        // Chinese candidates are librime's answer, drawn by applyChinese; what is shown here is the
        // previous key's, so the probe waits for that answer.
        val activeMixed = mode == Mode.MIXED && !direct && mixedSnapshot?.input == raw && raw.isNotBlank()
        val readings = if (activeMixed) mixedReadings() else emptyList()
        val tags = if (activeMixed) mixedTags() else emptyList()
        showingNextWords = false
        candidateBar.show(candidates, if ((usesRime || mode == Mode.MIXED) && !direct) 0 else downTime, readings, tags)
        shownCandidates.value = candidates
        shownTags.value = tags
        if (activeMixed) updateSegmentPanel()
        candidateBar.hint = notice ?: chineseHint() ?: japaneseHint(raw)
        updateQuickStrip()
        if (raw.isEmpty()) {
            clearJapanese()
            if (::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel) showKeyboard()
        }
        if (!direct && mode == Mode.ENGLISH && s.englishSuggestions && (raw.isNotEmpty() || previousWord != null)) suggestEnglish(raw, previousWord, gen)
        if (!direct && mode == Mode.JAPANESE && raw.isNotEmpty()) suggestJapanese(raw, gen)
        if (!direct && mode == Mode.MIXED && raw.isNotEmpty()) suggestMixed(raw, gen, downTime)
        if (mixedHeld && (direct || (mode != Mode.MIXED && mode != Mode.JAPANESE) || raw.isEmpty())) {
            // The keyboard dropped its Mixed composition (deleted, committed, another mode): the
            // engine drops its copy, in order with the keys before and after.
            mixedHeld = false
            val options = mixedOptions()
            engine.post { mixed.type("", emptyList(), options) }
        }
    }

    /**
     * Whether an update for generation [gen] and [stage] may replace the candidates on screen,
     * recording it when it may: the list drawn at once for a key is stage 0, an engine's answer
     * stage 1, and a stale answer never replaces a newer list, in every mode alike
     * ([Snapshot.replaces], doc/en-us/engine-contract.md).
     */
    private fun takes(gen: Int, stage: Int): Boolean {
        if (!Snapshot.replaces(gen.toLong(), stage, shownGeneration, shownStage)) return false
        shownGeneration = gen.toLong()
        shownStage = stage
        return true
    }

    /**
     * Mixed mode's options from the settings in force (PLAN §9.10): the level, each
     * cross-language switch, each language's weight relative to the same midpoint, and
     * incognito wherever the field may leave no trace.
     */
    private fun mixedOptions(): Core.Options {
        val m = settings.mixed
        return Core.Options(
            level = m.level.ordinal,
            pinyinToJapanese = m.cross.pinyinToKanji,
            pinyinToKatakana = m.cross.pinyinToKatakana,
            englishToKanji = m.cross.englishToKanji,
            englishToKatakana = m.cross.englishToKatakana,
            wholeSentence = m.cross.wholeSentence,
            incognito = !mayPersonalize,
            abbreviation = m.abbreviation,
            pinyinCorrection = settings.chineseKeyCorrection,
            japaneseFuzzy = JapaneseFuzzyRule.mask(settings.japaneseFuzzy),
            chineseWeight = Core.Options.preference(m.weightChinese),
            japaneseWeight = Core.Options.preference(m.weightJapanese),
            englishWeight = Core.Options.preference(m.weightEnglish),
        )
    }

    /**
     * Opens Mixed mode's coordinator over the engines that are open, opening Mozc and locating
     * the lexicon asset on first use (engine thread).
     * Notes: a build without Mozc or without the compiled lexicon still converts with what is
     * there; before the first unlock Mozc stays closed, as in Japanese mode.
     */
    private fun attachMixed() {
        if (!mozcTried && !locked) {
            mozcTried = true
            mozc = openMozc()
        }
        if (!lexiconTried) {
            lexiconTried = true
            lexicon = runCatching {
                assets.openFd(LEXICON).use { MixedEngine.Lexicon(applicationInfo.sourceDir, it.startOffset, it.length) }
            }.getOrNull()
        }
        if (!collocationsTried) openCollocations()
        mixed.attach(rimeReady, mozc, english, lexicon, collocationsLoc)
    }

    /** Opens the mapped `collocations.kcol` asset once (safe when the asset is absent). */
    private fun openCollocations(): Collocations? {
        if (!collocationsTried) {
            collocationsTried = true
            collocationsLoc = runCatching {
                assets.openFd(Collocations.ASSET_NAME).use { MixedEngine.Lexicon(applicationInfo.sourceDir, it.startOffset, it.length) }
            }.getOrNull()
            collocations = collocationsLoc?.let { Collocations.open(File(it.path), it.offset, it.length) }
        }
        return collocations
    }

    /**
     * Converts the Mixed composition with the coordinator on the engine thread and shows the
     * snapshot if it is still current (PLAN §8.3, §9.1).
     * Inputs: [downTime] the touch that typed the last key (0 for none), for [Probe].
     * Notes: one request per key in the common case; the key's touch position goes along.
     */
    private fun suggestMixed(raw: String, gen: Int, downTime: Long) {
        val touches = taps.toList()
        val options = mixedOptions()
        mixedLatest = gen
        mixed.cancelRefine()
        // Read from the in-memory rolling window instead of blocking getTextBeforeCursor on the key path (T09-C01).
        val before = if (mayPersonalize) contextTracker.preceding else PrecedingText.EMPTY
        mixedHeld = true
        val queued = SystemClock.uptimeMillis()
        engine.post {
            val started = SystemClock.uptimeMillis()
            attachMixed()
            val snapshot = mixed.type(raw, touches, options, before)
            val formsTarget = mixedTargetOnEngine(snapshot, raw, options.incognito)
            val work = SystemClock.uptimeMillis() - started
            main.post {
                Probe.engineQueue.add(started - queued)
                Probe.engineWork.add(work)
                if (!takes(gen, 1)) {
                    Probe.superseded.add(work)
                    return@post
                }
                showMixed(snapshot, raw, downTime, formsTarget)
                answeredSpace()
            }
            // A long composition's first answer holds the best sentences only (PLAN §5.5). The
            // rest is its own job behind the keys already waiting, and is skipped when one of
            // them made it stale, so typing never waits for it.
            if (snapshot?.more == true) {
                engine.post {
                    if (gen != mixedLatest) return@post
                    val refining = SystemClock.uptimeMillis()
                    val full = mixed.refine()
                    val duration = SystemClock.uptimeMillis() - refining
                    if (full == null || gen != mixedLatest) {
                        main.post { Probe.superseded.add(duration) }
                        return@post
                    }
                    val fullTarget = mixedTargetOnEngine(full, raw, options.incognito)
                    // A candidate the space key chose stays: the fuller list would move it.
                    main.post {
                        if (spaceFocus == null && takes(gen, 2)) {
                            Probe.refinement.add(duration)
                            showMixed(full, raw, 0, fullTarget)
                        } else Probe.superseded.add(duration)
                    }
                }
            }
        }
    }

    /**
     * Shows a Mixed snapshot of the composition [raw]: its candidates with emoji and the letters
     * as typed, the readings of cross-language Japanese candidates, and the segment panel's
     * pieces (main thread).
     */
    private fun showMixed(
        snapshot: Snapshot?,
        raw: String,
        downTime: Long,
        formsTarget: Inflection.Target? = null,
    ) {
        currentFormsTarget = formsTarget
        mixedSnapshot = snapshot
        mixedRevision.longValue++
        candidateBar.selectionRevision = mixedRevision.longValue
        prefixLabels = snapshot?.let(Candidates::prefixLabels).orEmpty()
        val emoji = emojiFor(raw)
        emojiShown = emoji.toSet()
        val rawEntries = Candidates.drawable(
            Candidates.mixed(
                snapshot?.candidates?.map { it.text }.orEmpty(),
                raw,
                emoji,
                Candidates.emojiPosition(settings.mixed.weightEmoji),
                emojiWhole(raw),
                snapshot?.candidates.orEmpty(),
            ),
            ::canDraw,
        )
        val rerankedEntries = if (mayPersonalize && contextTracker.hasPairs && raw.isNotEmpty() && snapshot != null) {
            val keys = contextTracker.currentLookupKeys()
            val normalized = Learned.letters(raw)
            val readings = MixedLearning.get(this).current.readings
            Collocations.rerankMixed(
                items = rawEntries,
                snapshot = snapshot,
                context = contextTracker.current(),
                inFieldCount = { contextTracker.inFieldCount(it, keys) },
                lookupKeys = keys,
                manualRank = { readings[normalized to it]?.rank },
            )
        } else {
            rawEntries
        }
        val entries = Regional.promote(rerankedEntries, regionalWords, regionalNames) { it >= 0 }
        matchedWords = emptyMap()
        mixedIndexes = entries.map { it.second }
        candidates = entries.map { it.first }
        val readings = mixedReadings()
        val tags = mixedTags()
        candidateBar.show(candidates, downTime, readings, tags)
        shownCandidates.value = candidates
        shownTags.value = tags
        mixedSpan = null
        mixedFocusHira = ""
        // A piece stays chosen only while the segment panel is open on it.
        val open = ::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel
        mixedFocus = mixedFocus?.takeIf { open && it in mixedPieces().indices }
        updateSegmentPanel()
        if (mixedFocus != null) focusSegment(mixedFocus)
        if (snapshot != null && mixedFocus == null && snapshot.candidates.firstOrNull()?.pieces?.none { it.locked } == true) {
            val kana = snapshot.candidates.firstOrNull { it.target == Lang.JAPANESE && it.sentence && it.pieces.all { part -> part.origin == com.yuanzhe.kotomo.engine.Origin.MOZC } }
                ?.pieces?.joinToString("") { it.reading }.orEmpty()
            suggestInputWords(raw, kana, readings, tags)
        }
    }

    /** Appends local dictionary hits only to the exact field, composition and native list that requested them. */
    private fun suggestInputWords(raw: String, kana: String, notes: List<String>, tags: List<String> = emptyList()) {
        extraSuggestions?.cancel()
        val dictionary = inputWords ?: return
        if (direct || raw.isBlank() || locked || emojiSearch != null) return
        val original = candidates
        val serial = fieldSerial
        val gen = generation
        val currentMode = mode
        val personal = mayPersonalize
        val cross = if (mode == Mode.JAPANESE) settings.japanese else settings.mixed.cross
        val allowNames = mode != Mode.ENGLISH
        val english = mode != Mode.JAPANESE && settings.englishSuggestions
        extraSuggestions = lifecycleScope.launch {
            val hits = withContext(Dispatchers.IO) {
                dictionary.find(raw, kana, english, allowNames, allowNames && cross.pinyinToKanji, allowNames && cross.englishToKanji, personal)
            }.filter { it.text !in original && it.text.codePoints().allMatch { cp -> !Character.isIdeographic(cp) || canDraw(cp) } }
            if (hits.isEmpty() || dictionary !== inputWords || gen != generation || serial != fieldSerial || mode != currentMode ||
                direct || locked || mayPersonalize != personal || original !== candidates || raw != composing.toString() || spaceFocus != null) return@launch
            matchedInput = raw
            matchedWords = hits.associateBy { it.text }
            candidates = original + hits.map { it.text }
            if (mode == Mode.MIXED) mixedIndexes = mixedIndexes + List(hits.size) { -1 }
            if (mode == Mode.JAPANESE) japaneseCandidates = japaneseCandidates + hits.map { Candidates.Japanese(it.text, it.reading) }
            val readings = if (cross.readings) List(original.size) { notes.getOrNull(it).orEmpty() } + hits.map { it.reading } else notes
            val badges = if (mode == Mode.MIXED && settings.mixed.languageTags) tags + hits.map {
                langBadge(if (it.reading.isEmpty()) Lang.ENGLISH else Lang.JAPANESE, false)
            } else tags
            candidateBar.show(candidates, 0, readings, badges)
            shownCandidates.value = candidates
            shownTags.value = badges
            if (mode == Mode.MIXED || mode == Mode.JAPANESE) updateSegmentPanel()
        }
    }

    /** The pieces of the first displayed Mixed candidate, which the segment strip and panel show as chips. */
    private fun mixedPieces(): List<Piece> {
        val first = mixedIndexes.firstOrNull { it >= 0 } ?: 0
        return mixedSnapshot?.candidates?.getOrNull(first)?.pieces.orEmpty()
    }

    /** Returns the Chinese script currently active for this field (`appScript` first). */
    private fun activeChineseScript(): ChineseScript = appScript ?: settings.chineseScript

    /**
     * Whether [candidate] has the exact same Han surface in Chinese and Japanese Shinjitai and
     * should wear the `中日` badge (`kSharedZhJa` from the engine, or pure identical Han).
     */
    private fun isSharedZhJa(candidate: SnapshotCandidate): Boolean =
        candidate.sharedZhJa ||
            (candidate.target == Lang.JAPANESE && kanjiScript?.isSharedJapaneseKanji(candidate.text, activeChineseScript()) == true)

    /** Maps a Mixed candidate's target language (or shared Han flag) to its badge (`中`/`EN`/`日`/`中日`). */
    private fun langBadge(lang: Lang, sharedZhJa: Boolean = false): String = when {
        sharedZhJa -> getString(R.string.candidate_badge_zh_ja)
        lang == Lang.CHINESE -> getString(R.string.mode_badge_chinese)
        lang == Lang.ENGLISH -> getString(R.string.mode_badge_english)
        else -> getString(R.string.mode_badge_japanese)
    }

    /** Readings matching [mixedIndexes] when `mixed.cross.readings` is enabled. */
    private fun mixedReadings(): List<String> = if (settings.mixed.cross.readings) {
        mixedIndexes.map { i -> mixedSnapshot?.candidates?.getOrNull(i)?.let(Candidates::mixedReading).orEmpty() }
    } else {
        emptyList()
    }

    /** Shows explicit prefix actions before optional language badges. */
    private fun mixedTags(): List<String> = if (settings.mixed.languageTags || prefixLabels.isNotEmpty()) {
        mixedIndexes.map { i ->
            prefixLabels[i] ?: if (i >= 0 && settings.mixed.languageTags) {
                mixedSnapshot?.candidates?.getOrNull(i)?.let { langBadge(it.target, isSharedZhJa(it)) }.orEmpty()
            } else ""
        }
    } else {
        emptyList()
    }

    /**
     * Runs one of the engine's local-change requests for the Mixed composition on the engine
     * thread and shows its answer if nothing was typed meanwhile (PLAN §5.6).
     * Inputs: [ask] gets the composition, its touches and the options, on the engine thread;
     * [then] runs on the main thread before the answer is shown and returns the composition it
     * now stands for (null to drop the answer).
     */
    private fun askMixed(
        ask: (String, List<Pair<Int, Int>?>, Core.Options) -> Snapshot?,
        then: (Snapshot, String) -> String? = { _, raw -> raw },
    ) {
        val raw = composing.toString()
        val touches = taps.toList()
        val options = mixedOptions()
        val gen = ++generation
        val serial = fieldSerial
        engine.post {
            attachMixed()
            val first = runCatching { ask(raw, touches, options) }.getOrNull()
            val snapshot = if (first?.more == true) (runCatching { mixed.refine() }.getOrNull() ?: first) else first
            val targetRaw = if (snapshot?.commit?.isNotEmpty() == true) snapshot.input else raw
            val formsTarget = mixedTargetOnEngine(snapshot, targetRaw, options.incognito)
            main.post {
                if (snapshot == null || serial != fieldSerial || composing.toString() != raw || !takes(gen, 1)) return@post
                val now = then(snapshot, raw) ?: return@post
                showMixed(snapshot, now, 0, formsTarget)
            }
        }
    }

    /**
     * Takes back the Mixed commit that put [text] before the cursor: the engine brings the
     * composition and its locked pieces back, then the text leaves the field and the letters are
     * composed again. Keys pressed meanwhile wait, as during a commit.
     */
    private fun undoMixed(text: String) {
        val serial = fieldSerial
        mixedAwaiting = true
        val incog = incognito || sensitive
        engine.post {
            val first = runCatching { attachMixed(); mixed.undo() }.getOrNull()
            val snapshot = if (first?.more == true) (runCatching { mixed.refine() }.getOrNull() ?: first) else first
            val formsTarget = mixedTargetOnEngine(snapshot, snapshot?.input.orEmpty(), incog)
            main.post {
                mixedAwaiting = false
                val ic = currentInputConnection
                if (snapshot != null && snapshot.input.isNotEmpty() && serial == fieldSerial && ic != null &&
                    ic.getTextBeforeCursor(text.length, 0)?.toString() == text
                ) {
                    // One edit for the field: a cursor report between the two steps would read
                    // as the cursor leaving the composition (onUpdateSelection).
                    ic.beginBatchEdit()
                    ic.deleteSurroundingText(text.length, 0)
                    composing.append(snapshot.input)
                    repeat(snapshot.input.length) { taps += null }
                    ic.setComposingText(composing, 1)
                    ic.endBatchEdit()
                    // An immediate StateFlow collector can enqueue the updated learning batch
                    // inside store.update. Give it the restored generation before publishing it.
                    mixedHeld = true
                    mixedLatest = ++generation
                    takes(mixedLatest, 1)
                    contextTracker.onUndo()
                    // The commit taught nothing after all (only if same field and no clear/restore intervened).
                    mixedLearned?.let { (learnedSerial, savedEpoch, delta) ->
                        val store = MixedLearning.get(this)
                        if (learnedSerial == fieldSerial && store.epoch == savedEpoch) {
                            store.update { it.uncommitted(delta, System.currentTimeMillis()) }
                        }
                    }
                    mixedLearned = null
                    showMixed(snapshot, snapshot.input, 0, formsTarget)
                } else if (serial == fieldSerial) {
                    // Nothing to take back: the key deletes as usual.
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                }
                drainQueuedKeys()
            }
        }
    }

    /** Lets the keys that waited for the engine act, in order. */
    private fun drainQueuedKeys() {
        while (!mixedAwaiting && queuedKeys.isNotEmpty()) {
            val (action, longPress, downTime) = queuedKeys.removeFirst()
            onKey(action, longPress, downTime)
        }
    }

    /** Identity of the first displayed Mixed snapshot candidate for default commits (T09-P04). */
    private data class MixedDefault(val index: Int?, val expected: String?, val stage: Int?, val generation: Long?)

    /**
     * Returns the first displayed Mixed snapshot candidate matching [composing], or all-null when
     * the shown list belongs to an older composition so the engine thread chooses its top entry.
     */
    private fun defaultMixedCandidate(): MixedDefault {
        val snap = mixedSnapshot?.takeIf { it.input == composing.toString() } ?: return MixedDefault(null, null, null, null)
        // Prefer the first displayed whole-input candidate so default commit never drops a tail (T09-P01).
        val pos = mixedIndexes.indexOfFirst { i -> i >= 0 && snap.candidates.getOrNull(i)?.sentence == true }
            .takeIf { it >= 0 }
            ?: mixedIndexes.indexOfFirst { it >= 0 }
        if (pos < 0) return MixedDefault(null, null, null, null)
        val at = mixedIndexes[pos]
        val text = candidates.getOrNull(pos) ?: return MixedDefault(null, null, null, null)
        return MixedDefault(at, text, snap.stage, snap.generation)
    }

    /**
     * Commits a Mixed composition: candidate [index] of the snapshot on screen showing
     * [expected], or the best candidate when both are null; [then] is typed right after it.
     * Inputs: [stage] and [shownGen] identify the snapshot the selection came from (contract v11).
     * Notes: what is committed is decided on the engine thread, in order with the keys before it,
     * so a fast Enter or comma never commits a list older than the letters. Keys pressed
     * meanwhile wait in [queuedKeys]; a commit that arrives after the field changed is dropped
     * (the field kept the letters as typed). If an explicit selection is rejected, the unconsumed
     * composition is restored instead of being cleared (T09-P04, T09-C01).
     */
    private fun commitMixed(
        index: Int?,
        expected: String?,
        then: String = "",
        stage: Int? = null,
        shownGen: Long? = null,
        active: Boolean = true,
    ) {
        val raw = composing.toString()
        val touches = taps.toList()
        val options = mixedOptions()
        val serial = fieldSerial
        mixedLatest = ++generation
        composing.clear()
        taps.clear()
        mixedSnapshot = null
        mixedIndexes = emptyList()
        mixedFocus = null
        mixedSpan = null
        mixedHeld = false
        mixedAwaiting = true
        engine.post {
            // Whatever happens on the way, the keys waiting in line must be let through again.
            val result = runCatching {
                attachMixed()
                mixed.commit(raw, touches, options, index, expected, stage, shownGen)
            }.getOrDefault(
                if (expected != null) MixedEngine.Commit("", null, null, rejected = true)
                else MixedEngine.Commit(raw.trim(), null, null),
            )
            val nextTarget = result.next?.let { nextSnap ->
                if (nextSnap.input.isNotEmpty()) mixedTargetOnEngine(nextSnap, nextSnap.input, options.incognito) else null
            }
            if (!result.rejected && then.isNotEmpty() && result.next?.input?.isNotEmpty() == true) {
                // Punctuation flushed a prefix alongside its unconsumed remainder; clear native state (T09-P01).
                runCatching { mixed.type("", emptyList(), options) }
            }
            main.post {
                mixedAwaiting = false
                val text = result.text
                val candidate = result.candidate
                val next = result.next
                if (result.rejected) {
                    if (serial == fieldSerial) {
                        val keep = next?.input?.takeIf { it.isNotEmpty() } ?: raw
                        val kept = touches.takeLast(keep.length)
                        composing.setLength(0)
                        composing.append(keep)
                        taps.clear()
                        taps += kept
                        repeat(keep.length - kept.size) { taps += null }
                        currentInputConnection?.setComposingText(composing, 1)
                        if (next != null) {
                            val gen = ++generation
                            mixedLatest = gen
                            takes(gen, next.stage + 1)
                            showMixed(next, keep, 0, nextTarget)
                        } else {
                            refresh(0)
                        }
                    } else {
                        queuedKeys.clear()
                    }
                    drainQueuedKeys()
                    return@post
                }
                val remainder = next?.input.orEmpty()
                if (serial == fieldSerial && then.isEmpty() && remainder.isNotEmpty()) {
                    var committedOk = false
                    currentInputConnection?.let { ic ->
                        ic.beginBatchEdit()
                        committedOk = ic.commitText(text, 1)
                        val kept = touches.takeLast(remainder.length)
                        composing.setLength(0)
                        composing.append(remainder)
                        taps.clear()
                        taps += kept
                        repeat(remainder.length - kept.size) { taps += null }
                        ic.setComposingText(composing, 1)
                        ic.endBatchEdit()
                    }
                    previousWord = null
                    mixedFocus = null
                    val gen = ++generation
                    mixedLatest = gen
                    takes(gen, 1)
                    showMixed(next, remainder, SystemClock.uptimeMillis(), nextTarget)
                    mixedUndo = if (committedOk && text.isNotEmpty()) serial to text else null
                    var updatedCtx: PrecedingText? = null
                    if (committedOk && mayPersonalize && !options.incognito) {
                        contextTracker.onCommit(text, explicit = active, language = candidate?.commitLanguage())
                        updatedCtx = contextTracker.preceding
                    }
                    recordMixedCommit(raw, candidate, serial, committedOk, options.incognito, active)
                    if (updatedCtx != null || next?.more == true) {
                        val ctxToSend = updatedCtx
                        engine.post {
                            if (gen != mixedLatest) return@post
                            val afterCtx = if (ctxToSend != null && mixed.open) mixed.context(ctxToSend) else next
                            val full = if (afterCtx?.more == true) mixed.refine() ?: afterCtx else afterCtx
                            if (full == null || full === next || full.input != remainder) return@post
                            val fullTarget = mixedTargetOnEngine(full, remainder, options.incognito)
                            main.post {
                                if (serial == fieldSerial && composing.toString() == remainder && takes(gen, 2)) {
                                    showMixed(full, remainder, 0, fullTarget)
                                }
                            }
                        }
                    }
                    drainQueuedKeys()
                    return@post
                }
                val flushed = if (then.isNotEmpty() && remainder.isNotEmpty()) text + remainder + then else text + then
                val committedOk = if (serial == fieldSerial) currentInputConnection?.commitText(flushed, 1) == true else {
                    queuedKeys.clear()
                    false
                }
                previousWord = null
                // Backspace as the very next key takes this commit back.
                mixedUndo = if (committedOk && serial == fieldSerial && then.isEmpty() && text.isNotEmpty()) serial to text else null
                if (committedOk && serial == fieldSerial && mayPersonalize && !options.incognito) {
                    contextTracker.onCommit(flushed, recordPair = then.isEmpty(), explicit = active, language = candidate?.commitLanguage())
                }
                refresh(0)
                if (committedOk && serial == fieldSerial && then.isEmpty() && text.isNotEmpty() && !options.incognito) {
                    showNextWords(text)
                }
                recordMixedCommit(raw, candidate, serial, committedOk, options.incognito, active)
                drainQueuedKeys()
            }
        }
    }

    /**
     * Records a successful Mixed commit (whole or prefix) when personalization is allowed for the
     * active field, saving its [Learned.CommitDelta] for [undoMixed] (T09-L01, T09-L02).
     */
    private fun recordMixedCommit(
        raw: String,
        candidate: com.yuanzhe.kotomo.engine.SnapshotCandidate?,
        serial: Int,
        committedOk: Boolean,
        optionsIncognito: Boolean,
        active: Boolean = true,
    ) {
        mixedLearned = null
        if (!committedOk || candidate == null || serial != fieldSerial || !mayPersonalize || optionsIncognito) return
        val store = MixedLearning.get(this)
        val savedEpoch = store.epoch
        val delta = store.updateWithResult { it.committedWithDelta(raw, candidate, System.currentTimeMillis(), active = active) }
        if (delta != null) mixedLearned = Triple(serial, savedEpoch, delta)
    }

    /**
     * Opens Mozc with its data set, copied from the APK to private storage once per app version
     * (engine thread).
     * Returns: Mozc, or null when the APK carries no Mozc data (a build without the CI libraries).
     */
    private fun openMozc(): Mozc? = runCatching {
        val dir = File(filesDir, "mozc").apply { mkdirs() }
        val data = File(dir, MOZC_DATA)
        val stamp = File(dir, ".stamp")
        val version = packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString()
        if (!data.isFile || !stamp.isFile || stamp.readText() != version) {
            assets.open(MOZC_DATA).use { input -> data.outputStream().use { input.copyTo(it) } }
            stamp.writeText(version)
        }
        Mozc.open(data.path, File(filesDir, LearningData.MOZC_PROFILE).apply { mkdirs() }.path)
    }.getOrNull()

    /**
     * Converts the romaji composition with Mozc on the engine thread and shows the result if still
     * current: the composition becomes the kana reading; candidates are the whole sentence, the
     * first segment's alternatives with the rest of the sentence, words predicted from the
     * reading, then hiragana and katakana (PLAN §8.2).
     * Notes: segments the person already chose in the segment panel stay pinned while more is
     * typed or deleted beyond them. Nothing is learned (Mozc never commits).
     */
    private fun suggestJapanese(typed: String, gen: Int) {
        val incognito = !mayPersonalize
        val chosen = japaneseSegments
        val cross = japaneseOptions()
        val touches = taps.toList()
        if (cross != null) mixedHeld = true
        engine.post {
            if (!mozcTried && !locked) {
                mozcTried = true
                mozc = openMozc()
            }
            val started = SystemClock.uptimeMillis()
            val m = mozc
            val session = m?.sessionConvert(typed, incognito = incognito).orEmpty()
            val reading = session.joinToString("") { it.reading }
            val segments = Candidates.extend(chosen, reading)?.let { m?.pinnedConvert(it, incognito) } ?: session
            val pinned = segments.any { it.pinned }
            val predicted = if (reading.isEmpty() || pinned) emptyList() else m?.predict(reading, incognito).orEmpty()
            // Pinyin and English read as Japanese, from the coordinator (`japanese.cross.*`).
            val crossed = if (!pinned && cross != null && m != null) {
                attachMixed()
                // Japanese mode shows one list: the full answer at once.
                Candidates.japaneseCross(mixed.type(typed, touches, cross, PrecedingText.EMPTY).let { mixed.refine() ?: it }, fuzzy = cross.japaneseFuzzy != 0)
            } else {
                emptyList()
            }
            val unavailable = m == null
            val formsTarget = if (segments.isNotEmpty()) japaneseTargetOnEngine(segments) else null
            val work = SystemClock.uptimeMillis() - started
            main.post {
                Probe.engineWork.add(work)
                if (!takes(gen, 1)) return@post
                japaneseUnavailable = unavailable
                if (segments.isEmpty()) {
                    if (unavailable) candidateBar.hint = japaneseHint(typed)
                    return@post
                }
                showJapanese(segments, predicted, typed, crossed, formsTarget)
                answeredSpace()
            }
        }
    }

    /**
     * Japanese mode's options for the coordinator (PLAN §9.10): Japanese candidates only, with
     * each `japanese.cross.*` conversion switch and the `japanese.fuzzy.*` rules; null when all
     * four conversions and every rule are off, so the coordinator is not asked at all.
     */
    private fun japaneseOptions(): Core.Options? {
        val c = settings.japanese
        val fuzzy = JapaneseFuzzyRule.mask(settings.japaneseFuzzy)
        if (!c.pinyinToKanji && !c.pinyinToKatakana && !c.englishToKanji && !c.englishToKatakana && fuzzy == 0) return null
        return Core.Options(
            pinyinToJapanese = c.pinyinToKanji,
            pinyinToKatakana = c.pinyinToKatakana,
            englishToKanji = c.englishToKanji,
            englishToKatakana = c.englishToKatakana,
            wholeSentence = c.wholeSentence,
            incognito = !mayPersonalize,
            abbreviation = false,
            japaneseFuzzy = fuzzy,
            chineseWeight = 0,
            chinese = false,
            english = false,
        )
    }

    /**
     * Shows a Japanese conversion: the composition as its reading (as the chosen conversion once
     * a segment was chosen), marked with the conversion
     * candidates (API 37), and the candidate list with emoji.
     * Inputs: [crossed] the coordinator's cross-language candidates for the same letters; they
     * are left out once a segment was chosen (the person is editing Mozc's conversion).
     * Notes: main thread.
     */
    private fun showJapanese(
        segments: List<Mozc.Segment>, predicted: List<Mozc.Candidate>, typed: String,
        crossed: List<Candidates.Japanese> = emptyList(),
        formsTarget: Inflection.Target? = null,
    ) {
        currentFormsTarget = formsTarget
        japaneseSegments = segments
        val reading = segments.joinToString("") { it.reading }
        japaneseReading = reading
        val own = Candidates.japanese(segments, predicted)
        val combined = if (segments.any { it.pinned }) own else Candidates.japaneseWithCross(own, crossed, reading)
        japaneseCandidates = if (mayPersonalize && !segments.any { it.pinned }) {
            Collocations.rerank(
                collocations = collocations,
                items = combined,
                context = contextTracker.current(),
                langFilter = Collocations.LANG_JA,
                textOf = { it.text },
                inFieldCount = { contextTracker.inFieldCount(it) },
                lookupKeys = contextTracker.currentLookupKeys(),
            )
        } else {
            combined
        }
        // Once a segment is chosen the field shows the conversion (design: PhoneSegment), so what
        // Enter commits is what the person sees; until then it shows the reading.
        val chosen = segments.any { it.pinned }
        val shown = if (chosen) japaneseCandidates.firstOrNull()?.text ?: reading else reading
        setComposition(shown, japaneseCandidates.map { it.text }, chosen)
        candidates = withEmoji(japaneseCandidates.map { it.text }, typed)
        // `japanese.cross.readings`: how a cross-language candidate is read.
        val readings = if (settings.japanese.readings && japaneseCandidates.any { it.cross }) {
            candidates.map { text -> japaneseCandidates.firstOrNull { it.cross && it.text == text && it.reading != text }?.reading.orEmpty() }
        } else {
            emptyList()
        }
        candidateBar.show(candidates, 0, readings)
        shownCandidates.value = candidates
        if (!chosen) suggestInputWords(typed, reading, readings)
        updateSegmentPanel()
    }

    /**
     * Sets the composition text with, on API 37, the conversion candidates and whether the shown
     * text holds a chosen conversion (TextAttribute, PLAN §8.2).
     */
    private fun setComposition(text: String, conversions: List<String>, selected: Boolean) {
        val ic = currentInputConnection ?: return
        if (Build.VERSION.SDK_INT >= API_TEXT_SUGGESTION_SELECTED) {
            val attribute = TextAttribute.Builder()
                .setTextConversionSuggestions(conversions.take(CONVERSION_HINTS))
                .setTextSuggestionSelected(selected)
                .build()
            ic.setComposingText(text, 1, attribute)
        } else {
            ic.setComposingText(text, 1)
        }
    }

    /** Forgets the Japanese conversion (main thread). */
    private fun clearJapanese() {
        japaneseReading = ""
        japaneseSegments = emptyList()
        japaneseCandidates = emptyList()
        segmentFocus = null
        currentFormsTarget = null
        focusedFormsTarget = null
    }

    /** Says that this build cannot convert Japanese while Japanese mode has letters, or null. */
    private fun japaneseHint(raw: String): String? =
        if (mode == Mode.JAPANESE && !direct && japaneseUnavailable && raw.isNotEmpty()) getString(R.string.bar_japanese_unavailable) else null

    private val segmentView = androidx.compose.runtime.mutableStateOf<SegmentView?>(null)

    private fun hasHiragana(s: String): Boolean = s.any { it in '\u3040'..'\u309F' }

    private fun hasKana(s: String): Boolean = s.any { it in '\u3040'..'\u30FF' }

    private fun mixedPieceSource(piece: Piece, rawSlice: String): SegmentSource = when (piece.typed) {
        Lang.CHINESE -> SegmentSource.PINYIN
        Lang.ENGLISH -> SegmentSource.ENGLISH
        Lang.JAPANESE -> if (hasKana(rawSlice)) SegmentSource.KANA else SegmentSource.ROMAJI
    }

    private fun mixedChipItems(pieces: List<Piece>, raw: String): List<SegmentChipItem> =
        pieces.map { piece ->
            val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
            SegmentChipItem(
                text = piece.text,
                source = mixedPieceSource(piece, rawSlice),
                locked = piece.locked,
            )
        }

    private fun japaneseChipItems(): List<SegmentChipItem> {
        val source = if (hasKana(composing.toString())) SegmentSource.KANA else SegmentSource.ROMAJI
        return japaneseSegments.map { seg ->
            val surface = seg.candidates.firstOrNull()?.value ?: seg.reading
            SegmentChipItem(text = surface, source = source, locked = seg.pinned)
        }
    }

    private fun cardSubtitle(lang: Lang, sharedZhJa: Boolean, reading: String): String {
        val label = getString(
            when {
                sharedZhJa -> R.string.segment_lang_zh_ja
                lang == Lang.CHINESE -> R.string.segment_lang_zh
                lang == Lang.JAPANESE -> R.string.segment_lang_ja
                else -> R.string.segment_lang_en
            },
        )
        return if (reading.isEmpty() || lang == Lang.ENGLISH) label
        else getString(R.string.segment_card_meta, label, reading)
    }

    private fun groupTitleFor(source: SegmentSource, rawSlice: String): String =
        if (rawSlice.isEmpty()) getString(R.string.segment_group_candidates)
        else getString(
            when (source) {
                SegmentSource.PINYIN -> R.string.segment_group_pinyin
                SegmentSource.ROMAJI -> R.string.segment_group_romaji
                SegmentSource.KANA -> R.string.segment_group_kana
                SegmentSource.ENGLISH -> R.string.segment_group_english
            },
            rawSlice,
        )

    /** Rebuilds what [SegmentPanel] shows from the current Mixed or Japanese conversion. */
    private fun updateSegmentPanel() {
        if (mode == Mode.MIXED) {
            val pieces = mixedPieces()
            if (pieces.isEmpty()) {
                segmentView.value = null
                return
            }
            val raw = composing.toString()
            val chips = mixedChipItems(pieces, raw)
            val focus = mixedFocus?.takeIf { it in pieces.indices }
            val showBadges = settings.mixed.languageTags
            if (focus == null) {
                val sentences = mixedSentences()
                segmentView.value = SegmentView(
                    chips = chips,
                    focus = null,
                    showWholeChip = true,
                    subtitle = "",
                    groupTitle = "",
                    wholeCandidates = sentences.map { it.first },
                    revision = mixedRevision.longValue,
                    wholeTags = sentences.map { (text, i) ->
                        prefixLabels[i] ?: if (!showBadges) "" else mixedSnapshot?.candidates?.getOrNull(i)?.let { langBadge(it.target, isSharedZhJa(it)) }
                            ?: matchedWords[text]?.let { langBadge(if (it.reading.isEmpty()) Lang.ENGLISH else Lang.JAPANESE, false) }.orEmpty()
                    },
                    shorter = false,
                    longer = pieces.any { it.locked },
                    shorterLabel = R.string.segment_commit_here,
                    longerLabel = R.string.segment_restore,
                    hasForms = currentFormsTarget != null,
                )
            } else {
                val piece = pieces[focus]
                val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
                val choices = mixedChoices(piece, raw)
                val cards = choices.map { (c, _) ->
                    val reading = c.pieces.joinToString("") { it.reading }
                    SegmentCandidateCard(
                        text = c.text,
                        subtitle = cardSubtitle(c.target, isSharedZhJa(c), reading),
                        selected = c.text == piece.text,
                    )
                }
                segmentView.value = SegmentView(
                    chips = chips,
                    focus = focus,
                    showWholeChip = chips.size > 1,
                    subtitle = if (chips.size > 1) {
                        getString(R.string.segment_subtitle, focus + 1, chips.size, rawSlice)
                    } else {
                        getString(R.string.segment_word_subtitle, rawSlice)
                    },
                    groupTitle = groupTitleFor(mixedPieceSource(piece, rawSlice), rawSlice),
                    wholeCandidates = emptyList(),
                    cards = cards,
                    kanaRaw = mixedKanaRaw(piece, raw),
                    shorter = focus < pieces.size - 1,
                    longer = pieces.any { it.locked },
                    shorterLabel = R.string.segment_commit_here,
                    longerLabel = R.string.segment_restore,
                    hasForms = focusedFormsTarget != null,
                )
            }
            return
        }
        val segments = japaneseSegments
        if (segments.isEmpty()) {
            segmentView.value = null
            return
        }
        val chips = japaneseChipItems()
        val focus = segmentFocus?.takeIf { it in segments.indices }
        if (focus == null) {
            segmentView.value = SegmentView(
                chips = chips,
                focus = null,
                showWholeChip = true,
                subtitle = "",
                groupTitle = "",
                wholeCandidates = japaneseCandidates.map { it.text },
                shorter = false,
                longer = false,
                hasForms = currentFormsTarget != null,
            )
        } else {
            val seg = segments[focus]
            val currentSurface = seg.candidates.firstOrNull()?.value ?: seg.reading
            val rawSlice = if (segments.size == 1 && composing.isNotEmpty()) composing.toString() else seg.reading
            val source = if (hasKana(rawSlice)) SegmentSource.KANA else SegmentSource.ROMAJI
            val segCands = Candidates.segment(seg)
            segmentView.value = SegmentView(
                chips = chips,
                focus = focus,
                showWholeChip = chips.size > 1,
                subtitle = if (chips.size > 1) {
                    getString(R.string.segment_subtitle, focus + 1, chips.size, rawSlice)
                } else {
                    getString(R.string.segment_word_subtitle, rawSlice)
                },
                groupTitle = groupTitleFor(source, rawSlice),
                wholeCandidates = emptyList(),
                cards = segCands.map { c ->
                    val r = c.reading.ifEmpty { seg.reading }
                    SegmentCandidateCard(
                        text = c.text,
                        subtitle = cardSubtitle(Lang.JAPANESE, false, r),
                        selected = c.text == currentSurface,
                    )
                },
                kanaRaw = japaneseKanaRaw(seg),
                shorter = Candidates.resize(segments, focus, -1) != null,
                longer = Candidates.resize(segments, focus, 1) != null,
                hasForms = focusedFormsTarget != null,
            )
        }
    }

    /** Whether long-pressing Enter currently triggers a composition commit action (Issue #6). */
    private fun hasEnterLongPress(): Boolean {
        if (direct || emojiSearch != null || quick != null) return false
        val choice = settings.keys(mode)?.enterLong ?: return false
        if (choice == EnterLongPress.OFF) return false
        return when (mode) {
            Mode.MIXED -> composing.isNotEmpty()
            Mode.JAPANESE -> composing.isNotEmpty() && japaneseReading.isNotEmpty()
            Mode.CHINESE -> chinesePreedit.isNotEmpty() || rimeAsked != rimeAnswered
            else -> false
        }
    }

    /** Plays short tap haptic feedback on [view] when `keys.candidate_haptics` is enabled (Issue #5). */
    private fun buzzCandidate(view: View) {
        if (settings.candidateHaptics) view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Opens [SegmentPanel] in the keyboard's place, optionally focusing segment/word [initialFocus]. */
    private fun showSegments(initialFocus: Int? = null) {
        val height = keyboard.keyAreaHeight()
        val panel = segmentPanel ?: ComposeView(this).also { view ->
            segmentPanel = view
            view.setContent {
                SegmentPanel(
                    view = segmentView,
                    onFocus = ::focusSegment,
                    onPick = { index ->
                        buzzCandidate(panelHost)
                        pickSegment(index)
                    },
                    onPickKana = { index ->
                        buzzCandidate(panelHost)
                        pickSegmentKana(index)
                    },
                    onResize = ::resizeSegment,
                    onBack = ::showKeyboard,
                    onLongPick = ::showSegmentDetails,
                    onForms = ::openSegmentForms,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        if (mode == Mode.MIXED) {
            segmentFocus = null
            val focus = initialFocus?.takeIf { it in mixedPieces().indices }
            if (focus != null) {
                focusSegment(focus)
            } else {
                mixedFocus = null
                mixedSpan = null
                mixedFocusHira = ""
                focusedFormsTarget = null
                updateSegmentPanel()
            }
        } else {
            focusSegment(initialFocus?.takeIf { it in japaneseSegments.indices })
        }
        updateHeaderVisibility()
    }

    /**
     * Chooses the segment the panel lists candidates for (null for the whole sentence). In Mixed
     * mode it asks the engine for that piece's readings in every language and resolves fallback
     * hiragana via Mozc when needed.
     */
    private fun focusSegment(index: Int?) {
        clearDetails()
        mixedFocusHira = ""
        focusedFormsTarget = null
        if (mode != Mode.MIXED) {
            segmentFocus = index
            updateSegmentPanel()
            val seg = index?.let(japaneseSegments::getOrNull) ?: return
            val segSurface = seg.candidates.firstOrNull()?.value ?: seg.reading
            val segReading = seg.reading
            val typed = composing.toString()
            engine.post {
                val target = if (segReading.isNotEmpty() || Inflection.lexical(segSurface, segReading) != null) {
                    Inflection.extractTarget(listOf(segSurface to segReading), ::describeWord)
                } else null
                main.post {
                    if (composing.toString() != typed || segmentFocus != index || mode != Mode.JAPANESE) return@post
                    focusedFormsTarget = target
                    updateSegmentPanel()
                }
            }
            return
        }
        mixedFocus = index
        mixedSpan = null
        updateSegmentPanel()
        val piece = mixedPieces().getOrNull(index ?: return) ?: return
        val raw = composing.toString()
        val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
        val touches = taps.toList()
        val options = mixedOptions()
        val incog = incognito || sensitive
        engine.post {
            attachMixed()
            val span = mixed.alternatives(raw, touches, options, piece.begin, piece.end)
            val alreadyHasKana = hasHiragana(piece.reading) || span?.candidates.orEmpty().any { c ->
                c.target == Lang.JAPANESE && hasHiragana(c.pieces.joinToString("") { it.reading })
            }
            val fallbackHira = if (!alreadyHasKana && rawSlice.isNotEmpty() && rawSlice.all { it.isLetter() && it.code < LATIN_END }) {
                mozc?.sessionConvert(rawSlice, incog)
                    ?.joinToString("") { it.reading }
                    .orEmpty()
                    .takeIf { s -> s.isNotEmpty() && s.all { c -> c in '\u3040'..'\u309F' || c == 'ー' } }
                    .orEmpty()
            } else ""
            val pieceReading = when {
                hasHiragana(piece.reading) -> piece.reading
                fallbackHira.isNotEmpty() -> fallbackHira
                hasHiragana(piece.text) && piece.text.all { it in '\u3040'..'\u309F' || it == 'ー' } -> piece.text
                else -> span?.candidates.orEmpty()
                    .firstOrNull { it.target == Lang.JAPANESE && hasHiragana(it.pieces.joinToString("") { p -> p.reading }) }
                    ?.pieces?.joinToString("") { it.reading }.orEmpty()
            }
            val segTarget = if (pieceReading.isNotEmpty() || Inflection.lexical(piece.text, piece.reading) != null) {
                Inflection.extractTarget(listOf(piece.text to pieceReading), ::describeWord)
            } else null
            main.post {
                if (composing.toString() != raw || mixedFocus != index || mode != Mode.MIXED) return@post
                mixedSpan = span
                mixedFocusHira = fallbackHira
                focusedFormsTarget = segTarget
                updateSegmentPanel()
            }
        }
    }

    /**
     * Lists the engine candidate cards for [piece] of [raw], drawable by the keyboard font.
     */
    private fun mixedChoices(
        piece: Piece,
        @Suppress("UNUSED_PARAMETER") raw: String,
    ): List<Pair<SnapshotCandidate, Int>> {
        val rawList = mixedSpan?.candidates.orEmpty().mapIndexed { i, c -> c to i }.distinctBy { it.first.text }
        val allowed = Candidates.drawable(rawList.map { it.first.text to it.second }, ::canDraw)
            .mapTo(HashSet()) { it.second }
        val filtered = rawList.filter { it.second in allowed }
        if (filtered.isEmpty()) return filtered
        val selectedAt = filtered.indexOfFirst { it.first.text == piece.text }.coerceAtLeast(0)
        val first = filtered[selectedAt]
        val second = filtered.firstOrNull { it.second != first.second && it.first.target != first.first.target }
        return buildList(filtered.size) {
            add(first)
            if (second != null) add(second)
            for (item in filtered) {
                if (item.second != first.second && item.second != second?.second) add(item)
            }
        }
    }

    /** Lists hiragana, katakana, and original-letters pills for focused Mixed [piece]. */
    private fun mixedKanaRaw(piece: Piece, raw: String): List<SegmentKanaOption> {
        val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
        val spanCands = mixedSpan?.candidates.orEmpty()
        val hira = piece.reading.takeIf(::hasHiragana)
            ?: spanCands.firstOrNull { it.target == Lang.JAPANESE }?.pieces?.joinToString("") { it.reading }?.takeIf(::hasHiragana)
            ?: mixedFocusHira.takeIf(::hasHiragana)
            ?: ""
        val kata = if (hira.isNotEmpty()) Candidates.katakana(hira).takeIf { it != hira } else null
        val out = ArrayList<SegmentKanaOption>(3)
        val seen = HashSet<String>()
        if (hira.isNotEmpty() && hira.codePoints().allMatch(::canDraw) && seen.add(hira)) {
            out += SegmentKanaOption(text = hira, reading = hira, asTyped = false)
        }
        if (!kata.isNullOrEmpty() && kata.codePoints().allMatch(::canDraw) && seen.add(kata)) {
            out += SegmentKanaOption(text = kata, reading = hira, asTyped = false)
        }
        if (rawSlice.isNotEmpty() && rawSlice.codePoints().allMatch(::canDraw) && seen.add(rawSlice)) {
            out += SegmentKanaOption(text = rawSlice, reading = "", asTyped = true)
        }
        return out
    }

    /** Lists hiragana, katakana, and raw romaji pills for focused Japanese [segment]. */
    private fun japaneseKanaRaw(segment: Mozc.Segment): List<SegmentKanaOption> {
        val hira = segment.reading
        val kata = Candidates.katakana(hira).takeIf { it != hira }
        val raw = composing.toString()
        val out = ArrayList<SegmentKanaOption>(3)
        val seen = HashSet<String>()
        if (hira.isNotEmpty() && seen.add(hira)) out += SegmentKanaOption(text = hira, reading = hira, asTyped = false)
        if (!kata.isNullOrEmpty() && seen.add(kata)) out += SegmentKanaOption(text = kata, reading = hira, asTyped = false)
        if (japaneseSegments.size == 1 && raw.isNotEmpty() && raw.all { it.code < LATIN_END } && seen.add(raw)) {
            out += SegmentKanaOption(text = raw, reading = hira, asTyped = true)
        }
        return out
    }

    /**
     * Lists the whole-sentence candidates of the Mixed segment panel: the snapshot's, each with
     * its index there, followed by supplemental hits with no native index (A11).
     */
    private fun mixedSentences(): List<Pair<String, Int>> {
        val native = Candidates.drawable(mixedSnapshot?.candidates.orEmpty().mapIndexed { i, c -> c.text to i }, ::canDraw)
        if (matchedWords.isEmpty() || matchedInput != composing.toString()) return native
        return native + matchedWords.keys.filter { word -> native.none { it.first == word } }.map { it to -1 }
    }

    /**
     * Chooses candidate [index] of the Mixed segment panel: for the whole sentence it commits;
     * for a piece it locks the piece to that candidate, and the engine converts the rest around it.
     */
    private fun pickMixedPiece(index: Int) {
        val focus = mixedFocus
        if (focus == null) {
            val (text, at) = mixedSentences().getOrNull(index) ?: return
            val snap = mixedSnapshot
            if (snap?.input != composing.toString()) return
            if (at < 0) {
                val hit = matchedWords[text] ?: return
                return commitMixedLiteral(text, if (hit.reading.isEmpty()) Lang.ENGLISH else Lang.JAPANESE)
            }
            val prefix = snap.candidates.getOrNull(at)?.let { !it.sentence && it.pieces.isNotEmpty() } == true
            if (!prefix) showKeyboard()
            return commitMixed(at, text, stage = snap.stage, shownGen = snap.generation)
        }
        val span = mixedSpan ?: return
        val piece = mixedPieces().getOrNull(focus) ?: return
        val choice = mixedChoices(piece, composing.toString()).getOrNull(index)?.second ?: return
        mixedFocus = null
        askMixed({ _, _, _ -> mixed.lock(span, choice) }) { snapshot, raw ->
            // The next piece starts where the chosen one ended, in the new answer's pieces.
            val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
            if (next >= 0) mixedFocus = next else showKeyboard()
            raw
        }
    }

    /** Chooses kana or raw-letters pill [index] inside [SegmentPanel]. */
    private fun pickSegmentKana(index: Int) {
        clearDetails()
        if (mode == Mode.MIXED) {
            val focus = mixedFocus ?: return
            val piece = mixedPieces().getOrNull(focus) ?: return
            val rawStr = composing.toString()
            val opt = mixedKanaRaw(piece, rawStr).getOrNull(index) ?: return
            val span = mixedSpan
            mixedFocus = null
            if (opt.asTyped && span != null) {
                askMixed({ _, _, _ -> mixed.lock(span, Core.AS_TYPED) }) { snapshot, raw ->
                    val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
                    if (next >= 0) mixedFocus = next else showKeyboard()
                    raw
                }
            } else {
                askMixed({ raw, touches, options ->
                    mixed.lockText(
                        raw,
                        touches,
                        options,
                        piece.begin,
                        piece.end,
                        opt.text,
                        opt.reading,
                        if (opt.asTyped) Lang.ENGLISH else Lang.JAPANESE,
                    )
                }) { snapshot, raw ->
                    val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
                    if (next >= 0) mixedFocus = next else showKeyboard()
                    raw
                }
            }
            return
        }
        val focus = segmentFocus ?: return
        val seg = japaneseSegments.getOrNull(focus) ?: return
        val opt = japaneseKanaRaw(seg).getOrNull(index) ?: return
        if (focus == japaneseSegments.lastIndex) showKeyboard()
        reconvert(Candidates.pick(japaneseSegments, focus, opt.text) ?: return, focus + 1)
    }

    /**
     * Commits the best Mixed candidate's pieces up to the chosen one; the rest stays composed
     * with its locked pieces, and typing goes on after it (PLAN §5.6). The panel stays open on
     * the rest (checklist 8.8).
     */
    private fun commitMixedPrefix() {
        val first = mixedIndexes.firstOrNull { it >= 0 } ?: 0
        val shown = mixedSnapshot ?: return
        val baseCand = shown.candidates.getOrNull(first)
        val piece = mixedPieces().getOrNull(mixedFocus ?: return) ?: return
        val serial = fieldSerial
        val incog = mixedOptions().incognito
        mixedFocus = null
        askMixed({ raw, touches, options -> mixed.commitPrefix(raw, touches, options, piece.end, first, shown) }) { snapshot, raw ->
            if (snapshot.commit.isNotEmpty()) {
                val ic = currentInputConnection ?: return@askMixed null
                ic.beginBatchEdit() // one edit, as in undoMixed
                val committedOk = ic.commitText(snapshot.commit, 1)
                val rest = snapshot.input
                val kept = taps.takeLast(rest.length)
                composing.setLength(0)
                composing.append(rest)
                taps.clear()
                taps += kept
                repeat(rest.length - kept.size) { taps += null }
                ic.setComposingText(composing, 1)
                ic.endBatchEdit()
                previousWord = null
                mixedUndo = if (committedOk && serial == fieldSerial) serial to snapshot.commit else null
                if (committedOk && serial == fieldSerial && mayPersonalize && !incog) {
                    contextTracker.onCommit(snapshot.commit, language = baseCand?.commitLanguage(piece.end))
                    if (rest.isNotEmpty()) {
                        val ctxToSend = contextTracker.preceding
                        val ctxGen = ++generation
                        mixedLatest = ctxGen
                        engine.post {
                            if (ctxGen != mixedLatest || !mixed.open) return@post
                            val afterCtx = mixed.context(ctxToSend)
                            val full = if (afterCtx?.more == true) mixed.refine() ?: afterCtx else afterCtx
                            if (full == null || full.input != rest) return@post
                            val fullTarget = mixedTargetOnEngine(full, rest, incog)
                            main.post {
                                if (serial == fieldSerial && composing.toString() == rest && takes(ctxGen, 2)) {
                                    showMixed(full, rest, 0, fullTarget)
                                }
                            }
                        }
                    }
                }
                val prefixCand = baseCand?.let { c ->
                    val committedText = snapshot.commit.trimEnd()
                    if (committedText.isEmpty()) null else com.yuanzhe.kotomo.engine.SnapshotCandidate(
                        text = committedText,
                        target = c.target,
                        cost = c.cost,
                        flags = c.flags and com.yuanzhe.kotomo.engine.SnapshotCandidate.FLAG_SENTENCE.inv(),
                        pieces = c.pieces.filter { it.end <= piece.end },
                    )
                }
                recordMixedCommit(raw, prefixCand, serial, committedOk, incog)
            }
            composing.toString()
        }
    }

    /**
     * Chooses candidate [index] in the segment panel: for the whole sentence it commits like the
     * candidate bar; for a segment it pins that segment and converts the rest again around it.
     * Side effects: the whole sentence brings the keys back (A1); a segment keeps the panel open
     * on the next segment, and the last segment brings the keys back (C6).
     */
    private fun pickSegment(index: Int) {
        clearDetails()
        if (mode == Mode.MIXED) return pickMixedPiece(index)
        val focus = segmentFocus ?: return run {
            val jp = japaneseCandidates.getOrNull(index) ?: return
            // T09-P03: commit the panel's own Japanese candidate directly, bypassing emoji-spliced `candidates`.
            leaveChosen(false)
            commitJapaneseLiteral(jp.text)
        }
        val segment = japaneseSegments.getOrNull(focus) ?: return
        val surface = Candidates.segment(segment).getOrNull(index)?.text ?: return
        if (focus == japaneseSegments.lastIndex) showKeyboard()
        reconvert(Candidates.pick(japaneseSegments, focus, surface) ?: return, focus + 1)
    }

    /** Shrinks (−1) or grows (+1) the segment being edited by one character and converts again. */
    private fun resizeSegment(delta: Int) {
        if (mode == Mode.MIXED) return if (delta < 0) commitMixedPrefix() else askMixed({ raw, touches, options -> mixed.restore(raw, touches, options) })
        val focus = segmentFocus ?: return
        reconvert(Candidates.resize(japaneseSegments, focus, delta) ?: return, focus)
    }

    /**
     * Converts [spans] with Mozc on the engine thread and shows the result, with segment [focus]
     * (clamped to the result) chosen in the segment panel.
     */
    private fun reconvert(spans: List<Mozc.Span>, focus: Int) {
        val incognito = !mayPersonalize
        val typed = composing.toString()
        val gen = ++generation
        engine.post {
            val segments = mozc?.pinnedConvert(spans, incognito).orEmpty()
            val formsTarget = if (segments.isNotEmpty()) japaneseTargetOnEngine(segments) else null
            main.post {
                if (segments.isEmpty() || !takes(gen, 1)) return@post
                val newFocus = focus.coerceIn(0, segments.size - 1)
                segmentFocus = newFocus
                showJapanese(segments, emptyList(), typed, formsTarget = formsTarget)
                if (panelHost.getChildAt(0) === segmentPanel) focusSegment(newFocus)
            }
        }
    }

    /**
     * Switches to mode [to], keeping an open composition (PLAN §2.3): its letters move to the new
     * mode's engine uncommitted, so "nihao" typed in Chinese becomes にはお in Japanese and the
     * letters in English. A Mixed composition leaves its spaces and apostrophes behind.
     * Inputs: [downTime] is the touch that chose the mode (0 for none), for [Probe].
     * Side effects: replaces the composing text in the field; segment choices and the English tap
     * positions of the old mode are dropped. When librime is not open, letters moving into Chinese
     * are committed as typed.
     */
    private fun switchMode(to: Mode, downTime: Long) {
        val fromRime = usesRime
        if (mode == Mode.MIXED && to != Mode.MIXED && composing.isNotEmpty()) {
            // The boundary marks of a Mixed composition mean nothing to the other engines.
            val letters = composing.filter { it != ' ' && it != '\'' }
            composing.clear().append(letters)
            taps.clear()
            repeat(letters.length) { taps += null }
        }
        previousWord = null
        mode = to
        main.post(::checkLook)
        val ic = currentInputConnection
        when {
            direct || ic == null -> Unit
            fromRime && !usesRime && chinesePreedit.isNotEmpty() -> {
                // T09-P05: preserve recoverable input for 9-key or non-ASCII Chinese compositions instead of clearing them.
                val letters = chineseInput.filter { it in 'a'..'z' || it in 'A'..'Z' }
                    .ifEmpty { chinesePreedit.filter { it in 'a'..'z' || it in 'A'..'Z' } }
                val fallback = chinesePreedit.ifEmpty { chineseInput }
                clearChinese()
                rimeIndexes = emptyList()
                composing.clear().append(letters)
                taps.clear()
                repeat(letters.length) { taps += null }
                if (letters.isEmpty()) ic.commitText(fallback, 1) else ic.setComposingText(composing, 1)
            }
            !fromRime && usesRime && composing.isNotEmpty() -> {
                val letters = composing.toString().lowercase()
                composing.clear()
                taps.clear()
                clearJapanese()
                val serial = fieldSerial
                val askedMode = mode
                rimeAsked++
                engine.post {
                    val state = if (rimeReady) {
                        Rime.clear()
                        rimeState(Rime.setInput(letters))
                    } else {
                        rimeState(false)
                    }
                    main.post {
                        if (serial != fieldSerial || mode != askedMode) {
                            rimeAnswered++
                            return@post
                        }
                        if (state.preedit.isEmpty()) currentInputConnection?.commitText(letters, 1)
                        applyChinese(state, 0)
                        refresh(0)
                    }
                }
            }
            !usesRime && composing.isNotEmpty() -> {
                // English and Japanese keep the romaji; the field shows the letters again until
                // the new mode's engine answers.
                clearJapanese()
                ic.setComposingText(composing, 1)
            }
        }
        shiftState.cancelDoubleTap()
        updateAutoCaps()
        refresh(downTime)
    }

    /**
     * Fixes the current mode for the current app (the quick panel's switch), or releases it when
     * [on] is false; nothing is kept where the field may not leave a trace.
     */
    private fun pinHere(on: Boolean) {
        val app = currentInputEditorInfo?.packageName ?: return
        if (!appConfigurable) return showNotice(getString(R.string.pin_not_here))
        val pin = if (on) mode else null
        pinnedHere.value = pin
        memory()?.update { m -> m.withApp(app) { it.copy(pinned = pin) } }
    }

    /**
     * Whether the composition lives in librime's session: Chinese mode only. Mixed mode keeps its
     * letters in [composing] and converts them through the coordinator ([MixedEngine]), which
     * borrows the same session between keys.
     */
    private val usesRime get() = mode == Mode.CHINESE

    /**
     * Whether this field may leave a trace: the per-app mode and script, emoji recents. False in
     * incognito mode and in sensitive and direct fields.
     */
    private val remembers get() = !direct && !sensitive && !incognito

    /**
     * Whether nothing may be learned or recorded here: incognito mode, or the person turned off
     * learning for the current app (PLAN §10.10).
     */
    private val incognito get() = settings.incognito || appSettings.value.incognito

    /**
     * Single source of truth for whether this field may read context, apply personal history, or
     * record learned readings (T12-C02, PLAN §9.11, §14).
     */
    private val mayPersonalize get() = !sensitive && !incognito && !direct && !locked

    /**
     * Offers up to 4 high-confidence next-word chips right after a confirmed commit while the
     * composition is empty (T10-N01, PLAN §9.11). Space and Enter never auto-commit these chips.
     */
    private fun showNextWords(committed: String) {
        if (!mayPersonalize || direct || composing.isNotEmpty() || chinesePreedit.isNotEmpty()) return
        if (emojiSearch != null || aiUndo != null || wordUndo != null || notice != null) return
        if (mode == Mode.ENGLISH || mode == Mode.PC) return
        if (ContextTracker.endsSentence(contextTracker.current())) return
        val langFilter = when (mode) {
            Mode.CHINESE -> Collocations.LANG_ZH
            Mode.JAPANESE -> Collocations.LANG_JA
            else -> with(contextTracker.preceding) {
                when {
                    japanese > chinese && japanese > english -> Collocations.LANG_JA
                    chinese > japanese && chinese > english -> Collocations.LANG_ZH
                    else -> -1
                }
            }
        }
        val preds = Collocations.suggestNextWords(
            collocations = collocations,
            inField = contextTracker.topNextWords(limit = 4, minCount = 2),
            lastCommitted = committed,
            langFilter = langFilter,
        )
        if (preds.isEmpty()) return
        candidates = preds
        emojiShown = emptySet()
        mixedSnapshot = null
        mixedIndexes = preds.map { -1 }
        if (::candidateBar.isInitialized) candidateBar.show(candidates, 0)
        shownCandidates.value = candidates
        shownTags.value = emptyList()
        showingNextWords = true
    }

    /** Clears idle next-word prediction chips and restores the toolbar when no composition is open. */
    private fun clearNextWords() {
        showingNextWords = false
        candidates = emptyList()
        chineseCandidates = emptyList()
        rimeIndexes = emptyList()
        mixedIndexes = emptyList()
        if (::candidateBar.isInitialized) candidateBar.show(emptyList(), 0)
        shownCandidates.value = emptyList()
        shownTags.value = emptyList()
        updateQuickStrip()
    }

    /** Clears per-field undo, cached Mixed snapshot, and native context/undo on the engine thread. */
    private fun resetFieldState() {
        extraSuggestions?.cancel()
        wordUndo = null
        recentForms = null
        matchedWords = emptyMap()
        matchedInput = ""
        mixedUndo = null
        mixedLearned = null
        aiUndo = null
        voiceFieldSerial = -1
        stylusSessionSerial++
        previousWord = null
        contextTracker.reset()
        if (showingNextWords) clearNextWords()
        mixedHeld = false
        mixedSnapshot = null
        mixedIndexes = emptyList()
        mixedFocus = null
        mixedSpan = null
        val opts = mixedOptions()
        engine.post { if (mixed.open) mixed.resetField(opts) }
    }

    /** Flushes per-field and native personalization state immediately whenever [mayPersonalize] drops to false. */
    private fun syncPrivacyState() {
        val now = mayPersonalize
        updateAiExplainVisibility()
        if (lastMayPersonalize && !now) {
            fieldSerial++
            resetFieldState()
        }
        lastMayPersonalize = now
        updateQuickStrip()
    }

    /**
     * Whether the current app's own settings (a fixed mode, its script, no learning, code) may be
     * kept: not in sensitive or direct fields and not in incognito mode. An app with learning
     * turned off keeps them, so that switch can be turned back on.
     */
    private val appConfigurable get() = !direct && !sensitive && !settings.incognito && !locked

    /**
     * Changes the person's settings for the current app from the More panel (PLAN §10.10) and
     * applies them at once: no learning re-applies the engines' learning; code makes the current
     * ordinary text field a code field.
     * Side effects: writes `files/keyboard/memory.json`; nothing where [appConfigurable] is false.
     */
    private fun setForApp(change: (AppMemory) -> AppMemory) {
        val app = currentInputEditorInfo?.packageName ?: return
        if (!appConfigurable) return showNotice(getString(R.string.pin_not_here))
        val next = change(appSettings.value)
        appSettings.value = next
        memory()?.update { m -> m.withApp(app) { change(it) } }
        currentInputEditorInfo?.let { field = appField(Fields.of(it.inputType, it.hintText ?: it.label)) }
        applyEngineSettings()
        syncPrivacyState()
        refresh(0)
    }

    /** Returns [field] as the current app's settings make it: an ordinary text field is code there when its code switch is on. */
    private fun appField(field: Field) = if (appSettings.value.code && field == Field.TEXT) Field.CODE else field

    /**
     * Finds emoji for what is being typed (English words, pinyin, romaji; CLDR keywords), when
     * emoji suggestions are on and the field is not sensitive.
     * Returns: up to three emoji, best first.
     */
    private fun emojiFor(typed: String): List<String> {
        // T09-P03: honor Japanese mode's own emoji switch instead of Mixed mode's.
        val enabled = if (mode == Mode.JAPANESE) settings.japanese.emoji else settings.mixed.cross.emoji
        return if (direct || !enabled) emptyList() else Candidates.emoji(emojiIndex, typed, emojiMappings())
    }

    /** Main thread: the person's word → emoji mappings, parsed once per change of the setting. */
    private var mappings: Pair<String, Map<String, List<String>>> = "" to emptyMap()

    /** Returns the parsed `emoji.mappings` (PLAN §10.6), parsing again only when the text changed. */
    private fun emojiMappings(): Map<String, List<String>> {
        val text = settings.emojiMappings
        if (mappings.first != text) mappings = text to EmojiExtras.parseMappings(text)
        return mappings.second
    }

    /**
     * Whether [typed] is a whole emoji word ([Candidates.emojiWhole]) whose best emoji is shown
     * early (`mixed.emoji_eager`); the caller already has its emoji.
     */
    private fun emojiWhole(typed: String) = settings.mixed.emojiEager && Candidates.emojiWhole(emojiIndex, typed, emojiMappings())

    /**
     * Puts the emoji for [typed] into [list] where the emoji weight places them (the best one
     * after the three most likely words when [typed] is a whole emoji word), marking them.
     */
    private fun withEmoji(list: List<String>, typed: String): List<String> {
        val emoji = emojiFor(typed)
        emojiShown = emoji.toSet()
        return Candidates.withEmoji(list, emoji, Candidates.emojiPosition(settings.mixed.weightEmoji), emoji.isNotEmpty() && emojiWhole(typed))
    }

    /** Says why Chinese mode cannot convert yet (dictionary being prepared or failed), or null. */
    private fun chineseHint(): String? {
        if (!(usesRime || mode == Mode.MIXED) || direct || rimeOpen) return null
        return when (RimeFiles(this).readStatus()) {
            is RimeFiles.Status.Failed -> getString(R.string.bar_rime_failed)
            else -> getString(R.string.bar_rime_preparing)
        }
    }

    /**
     * Asks the engine thread for English suggestions and shows them if still current.
     * Notes: the letters' tap positions go along when every letter has one, so the engine weighs
     * a tap near a neighbouring key (key correction, PLAN §9.7); otherwise each letter counts as
     * a tap on its key's centre.
     */
    private fun suggestEnglish(typed: String, previous: String?, gen: Int) {
        val points = taps.takeIf { it.size == typed.length && it.all { p -> p != null } }?.map { it!! }
        val xs = points?.map { it.first }?.toIntArray()
        val ys = points?.map { it.second }?.toIntArray()
        engine.post {
            val started = SystemClock.uptimeMillis()
            val words = english?.suggestions(typed, xs, ys, previous)?.map { it.word }.orEmpty()
            val work = SystemClock.uptimeMillis() - started
            main.post {
                Probe.engineWork.add(work)
                if (!takes(gen, 1)) return@post
                val eng = Candidates.english(typed, words)
                val rerankedEng = if (mayPersonalize && typed.isNotEmpty()) {
                    Collocations.rerank(
                        collocations = null,
                        items = eng,
                        context = contextTracker.current(),
                        langFilter = -1,
                        textOf = { it },
                        inFieldCount = { contextTracker.inFieldCount(it) },
                        protectFirst = true, // keep exact raw-typed spelling first (T10-C04)
                        lookupKeys = contextTracker.currentLookupKeys(),
                    )
                } else {
                    eng
                }
                candidates = withEmoji(rerankedEng, typed)
                candidateBar.show(candidates, 0)
                shownCandidates.value = candidates
                suggestInputWords(typed, "", emptyList())
            }
        }
    }

    /** Main thread: the emoji search's query while the keys type into it (PLAN §8.6), or null. */
    private var emojiSearch: StringBuilder? = null

    /**
     * Starts the emoji search (the emoji panel's Search tab): the letter keys come back and type
     * into the query shown in the candidate bar, never into the field.
     */
    private fun startSearch() {
        emojiSearch = StringBuilder()
        symbols = false
        shiftState.reset()
        showKeyboard()
        refresh(0)
    }

    /**
     * Handles a key while the emoji search is open: letters, digits and space extend [query],
     * backspace shortens it (and leaves the search when it is empty), Enter sends the first
     * result, the Emoji key returns to the panel and choosing a mode leaves the search.
     * Returns: true when the key was the search's; false lets page and Shift keys work as usual.
     */
    private fun searchKey(action: KeyAction, query: StringBuilder): Boolean {
        when (action) {
            is KeyAction.Text -> query.append(action.text.lowercase()).also { shiftState.consumeOnce() }
            KeyAction.Space -> if (query.isNotEmpty() && query.last() != ' ') query.append(' ')
            KeyAction.Backspace -> if (query.isEmpty()) return true.also { leaveSearch(toPanel = true) } else query.setLength(query.length - 1)
            KeyAction.Enter -> return true.also { if (candidates.isNotEmpty()) pickFound(0) else leaveSearch(toPanel = false) }
            KeyAction.Emoji -> return true.also { leaveSearch(toPanel = true) }
            is KeyAction.SetMode -> {
                leaveSearch(toPanel = false)
                return false
            }
            is KeyAction.MoveCursor, is KeyAction.DeleteWords -> Unit
            else -> return false
        }
        refresh(0)
        return true
    }

    /** Sends search result [index] to the field and leaves the search, counting it as used. */
    private fun pickFound(index: Int) {
        val emoji = candidates.getOrNull(index) ?: return
        currentInputConnection?.commitText(emoji, 1)
        suppressQuickPasteInField(onlyWhenShown = false)
        if (!locked && remembers) memory()?.update { it.copy(emoji = it.emoji.sent(emoji)) }
        leaveSearch(toPanel = false)
    }

    /** Leaves the emoji search, back to the emoji panel ([toPanel]) or to the keys. */
    private fun leaveSearch(toPanel: Boolean) {
        emojiSearch = null
        candidateBar.search = null
        candidates = emptyList()
        if (toPanel) showEmoji()
        refresh(0)
    }

    /** Returns to typing and disposes the active tool, including pending translation work. */
    private fun showKeyboard() {
        closeToolPanel()
        popupOverlayActive = false
        japaneseSpeaker?.stop()
        formsView.value = null
        formsPanel = null
        formsPickAction = null
        formsSwitchChineseAction = null
        clearDetails()
        voicePanel = null
        voiceFieldSerial = -1
        if (!::panelHost.isInitialized || panelHost.getChildAt(0) === keyboard) return
        panelHost.removeAllViews()
        panelHost.addView(keyboard)
        updateQuickStrip()
    }

    /**
     * Opens the handwriting panel in the keys' place (PLAN §12), in Japanese in Japanese mode and
     * in the Chinese of the person's script otherwise.
     * Notes: not in direct fields (passwords, addresses), which take typed characters only; the
     * composition is committed first. Recognized text is committed as written and learns nothing.
     */
    private fun showHandwriting() {
        val info = currentInputEditorInfo ?: return
        if (Fields.direct(info.inputType, settings.urlEnglish)) return showNotice(getString(R.string.hw_off_here))
        commitComposition()
        refresh(0)
        val script = appScript ?: settings.chineseScript
        val height = keyboard.height
        val hwSerial = fieldSerial
        val panel = ComposeView(this).apply {
            setContent {
                HandwritingPanel(
                    start = InkLang.forMode(mode, script),
                    chinese = InkLang.chinese(script),
                    before = {
                        if (!mayPersonalize || hwSerial != fieldSerial) ""
                        else currentInputConnection?.getTextBeforeCursor(InkRecognizer.PRE_CONTEXT, 0)?.toString().orEmpty()
                    },
                    onText = {
                        if (hwSerial != fieldSerial) return@HandwritingPanel
                        currentInputConnection?.commitText(it, 1)
                        contextTracker.reset()
                        suppressQuickPasteInField(onlyWhenShown = false)
                    },
                    onSpace = {
                        if (hwSerial != fieldSerial) return@HandwritingPanel
                        currentInputConnection?.commitText(" ", 1)
                        contextTracker.reset()
                    },
                    onBackspace = {
                        if (hwSerial != fieldSerial) return@HandwritingPanel
                        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                        contextTracker.onBackspaceCommitted(1)
                    },
                    onBack = ::showKeyboard,
                    onDownloaded = { inkModels = null },
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /** The voice panel while it is shown; leaving it closes the recognizer and the microphone. */
    private var voicePanel: ComposeView? = null
    /** Field serial captured when [voicePanel] opened; late voice results must match (T23-C01). */
    private var voiceFieldSerial = -1

    /**
     * Opens the voice typing panel in the keys' place (PLAN §12), in the mode's language.
     * Notes: not in direct or non-personalizing fields (sensitive, incognito, per-app opt-out,
     * locked); the composition is committed first. Final results are committed as heard and learn
     * nothing.
     */
    private fun showVoice() {
        val info = currentInputEditorInfo ?: return
        if (Fields.direct(info.inputType, settings.urlEnglish) || !mayPersonalize) return showNotice(getString(R.string.voice_off_here))
        commitComposition()
        refresh(0)
        val script = appScript ?: settings.chineseScript
        val height = keyboard.height
        val panel = ComposeView(this).apply {
            setContent {
                VoicePanel(
                    start = VoiceLang.forMode(mode, script),
                    chinese = VoiceLang.chinese(script),
                    onAskPermission = {
                        startActivity(Intent(this@KotomoService, VoicePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    onText = ::commitVoice,
                    onBack = ::showKeyboard,
                )
            }
        }
        voicePanel = panel
        voiceFieldSerial = fieldSerial
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /** Commits what voice typing heard when the session, field, privacy gate and mic permission remain active (T23-C01). */
    private fun commitVoice(text: String) {
        if (text.isEmpty() || voiceFieldSerial != fieldSerial || voicePanel == null ||
            !::panelHost.isInitialized || panelHost.getChildAt(0) !== voicePanel || !mayPersonalize ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        fun latin(c: Char) = c.isLetterOrDigit() && c.code < LATIN_END
        ic.commitText(if (before.isNotEmpty() && latin(before.last()) && latin(text.first())) " $text" else text, 1)
        contextTracker.reset()
        suppressQuickPasteInField(onlyWhenShown = false)
    }

    /** The handwriting models on the device, as last asked in this process; null before the first stylus session. */
    private var inkModels: Set<InkLang>? = null
    private var inkCheck: Job? = null
    private var stylusRecognizer: InkRecognizer? = null
    private val stylusInk = StylusInk()
    private var stylusView: StylusInkView? = null
    /** Monotonic token invalidating in-flight stylus recognition on field change, session end, or new stroke (T22-C01). */
    private var stylusSessionSerial = 0
    private val stylusIdle = Runnable { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) recognizeStylus() }

    /** The language stylus writing is read in: as the handwriting panel opens ([InkLang.forMode]). */
    private fun stylusLang() = InkLang.forMode(mode, appScript ?: settings.chineseScript)

    private fun inkRecognizer() = stylusRecognizer ?: InkRecognizer().also { stylusRecognizer = it }

    /** Puts the view that draws the pen's strokes into the system's handwriting window (Android 14+). */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onPrepareStylusHandwriting() {
        val view = StylusInkView(this, stylusInk, KeyboardColors.color(this, R.color.kb_accent))
        stylusView = view
        stylusHandwritingWindow?.setContentView(view)
    }

    /**
     * Accepts stylus handwriting in a field (PLAN §12, Android 14 and later: "write in any field").
     * Returns: false in direct fields and when the language's model is known to be missing.
     * Notes: main thread. Which models are here is asked once per process, at the first session,
     * so ML Kit starts only for someone who writes with a stylus.
     */
    override fun onStartStylusHandwriting(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (Fields.direct(info.inputType, settings.urlEnglish)) return false
        val models = inkModels
        if (models != null && stylusLang() !in models) return false
        if (models == null && inkCheck == null) {
            inkCheck = lifecycleScope.launch {
                inkModels = runCatching { inkRecognizer().downloaded() }.getOrDefault(emptySet())
                inkCheck = null
            }
        }
        commitComposition()
        stylusSessionSerial++
        stylusInk.clear()
        return true
    }

    /** Collects the pen's strokes; recognition follows a short pause after the pen lifts. */
    override fun onStylusHandwritingMotionEvent(motionEvent: MotionEvent) {
        if (motionEvent.actionMasked == MotionEvent.ACTION_DOWN) {
            main.removeCallbacks(stylusIdle)
            stylusSessionSerial++
        }
        if (stylusInk.add(motionEvent)) main.postDelayed(stylusIdle, STYLUS_PAUSE_MS)
        stylusView?.invalidate()
    }

    /**
     * Reads what the pen wrote and commits the best candidate, then ends the session.
     * Side effects: commits text; without the model, says where to download it.
     * Notes: drops late results if the field changed, the session ended, or another stroke started;
     * omits pre-context whenever [mayPersonalize] is false (T22-C01).
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun recognizeStylus() {
        val strokes = stylusInk.strokes.toList()
        val view = stylusView
        val startField = fieldSerial
        val startStylus = stylusSessionSerial
        val allowCtx = mayPersonalize
        lifecycleScope.launch {
            inkCheck?.join()
            if (startField != fieldSerial || startStylus != stylusSessionSerial) return@launch
            val lang = stylusLang()
            val here = inkModels?.contains(lang) == true
            if (!here && strokes.isNotEmpty()) Toast.makeText(this@KotomoService, R.string.hw_stylus_needs_model, Toast.LENGTH_LONG).show()
            val text = if (here && strokes.isNotEmpty()) {
                val before = if (allowCtx && mayPersonalize) {
                    currentInputConnection?.getTextBeforeCursor(InkRecognizer.PRE_CONTEXT, 0)?.toString().orEmpty()
                } else {
                    ""
                }
                runCatching { inkRecognizer().recognize(lang, strokes, view?.width?.toFloat() ?: 0f, view?.height?.toFloat() ?: 0f, before) }.getOrNull()?.firstOrNull()
            } else {
                null
            }
            if (startField != fieldSerial || startStylus != stylusSessionSerial) return@launch
            text?.let {
                currentInputConnection?.commitText(it, 1)
                contextTracker.reset()
            }
            finishStylusHandwriting()
        }
    }

    override fun onFinishStylusHandwriting() {
        stylusSessionSerial++
        main.removeCallbacks(stylusIdle)
        stylusInk.clear()
        stylusView?.invalidate()
    }

    private fun showEmoji() {
        val height = keyboard.height
        val panel = emojiPanel ?: ComposeView(this).also { view ->
            emojiPanel = view
            val attachedAt = SystemClock.uptimeMillis()
            view.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
                override fun onDraw() {
                    if (Probe.composeFirstFrameMs == null) Probe.composeFirstFrameMs = SystemClock.uptimeMillis() - attachedAt
                    view.post { view.viewTreeObserver.removeOnDrawListener(this) }
                }
            })
            view.setContent {
                // Favorites and combinations follow the settings while the panel is open (PLAN §10.6).
                val s by store.flow.collectAsState()
                val lists = androidx.compose.runtime.remember(s.emojiFavorites, s.emojiCombos) {
                    EmojiLists(EmojiExtras.parseFavorites(s.emojiFavorites), EmojiExtras.COMBOS + EmojiExtras.parseCombos(s.emojiCombos))
                }
                // The emoji style draws the panel's emoji (PLAN §11.5); never read before the first unlock.
                val styles = if (locked) null else EmojiStyles.get(this@KotomoService)
                val style = styles?.config?.collectAsState()?.value
                val typeface = androidx.compose.runtime.remember(style) { styles?.typeface() }
                EmojiFont(typeface) {
                EmojiPanel(
                    onEmoji = {
                        currentInputConnection?.commitText(it, 1)
                        suppressQuickPasteInField(onlyWhenShown = false)
                    },
                    onBackspace = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
                    onSearch = ::startSearch,
                    onBack = ::showKeyboard,
                    // Sensitive fields record nothing, recent emoji included.
                    recordRecents = !locked && currentInputEditorInfo != null && remembers,
                    memory = memory(),
                    lists = lists,
                    large = s.largeEmoji,
                    // A favorite is the person's own choice, kept like a setting; never before the first unlock.
                    onFavorite = { e -> if (!locked) store.set { it.copy(emojiFavorites = EmojiExtras.toggleFavorite(EmojiExtras.parseFavorites(it.emojiFavorites), e)) } },
                )
                }
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    private companion object {
        const val ENGLISH_DICT = "main_en_us.dict"
        const val MOZC_DATA = "mozc.data"

        /** How much text before the cursor Mixed mode's engine is told (PLAN §9.7). */
        const val MIXED_CONTEXT = 32
        private const val LEARNED_REFRESH_MS = 6L * 3_600_000L
        /** The compiled cross-language lexicon (doc/en-us/lexicon-format.md), stored uncompressed. */
        const val LEXICON = "cross.klx"
        const val NOTICE_MS = 1500L
        /** Characters below this are Latin-script for voice typing's spacing. */
        const val LATIN_END = 0x0250
        /** How long the pen rests before stylus writing is read and committed. */
        const val STYLUS_PAUSE_MS = 700L
        /** The most of the screen's width a floating keyboard takes. */
        const val FLOAT_SHARE = 0.8f
        /** The API level that added TextAttribute.Builder.setTextSuggestionSelected. */
        const val API_TEXT_SUGGESTION_SELECTED = 37
        /** Conversion candidates passed to the field with the composition. */
        const val CONVERSION_HINTS = 5
        /** Two spaces closer than this make a full stop. */
        const val DOUBLE_SPACE_MS = 400L
        /** The most text handed to the AI screen at once. */
        const val AI_MAX_CHARS = 2000
        /** Grace period for the original editor to regain focus after the explanation closes. */
        const val AI_RETURN_TIMEOUT_MS = 10_000L
        const val RESIZE_TIMEOUT_MS = 2_000L
        // X11 keysyms that librime takes.
        const val SPACE = 0x20
        const val BACKSPACE = 0xff08
        const val RETURN = 0xff0d
    }
}

/** The text writing help or translation works on: the field, the text and its absolute range in it. */
private data class AiText(val info: EditorInfo, val text: String, val start: Int, val end: Int, val selectionStart: Int, val selectionEnd: Int)

/** Identifies an interrupted editor and exact preedit without retaining its surrounding text or connection. */
private data class EditorRange(
    val app: String, val fieldId: Int, val inputType: Int, val imeOptions: Int, val pid: Int?,
    val serial: Int, val shown: String, val end: Int,
) {
    /** Checks the target before asking the editor for any text. */
    fun sameEditor(info: EditorInfo, process: Int?): Boolean = info.packageName == app && info.fieldId == fieldId &&
        info.inputType == inputType && info.imeOptions == imeOptions && process == pid
}

/** One AI replacement that Undo can take back: the range it now fills and both texts. */
private data class AiUndo(val fieldSerial: Int, val start: Int, val end: Int, val original: String, val replacement: String)

/** Restores one confirmed Japanese preview to its editable raw input and choices, including mixed locks. */
private data class WordUndo(
    val range: EditorRange, val inserted: String, val mode: Mode, val raw: String, val taps: List<Pair<Int, Int>?>,
    val segments: List<Mozc.Segment>, val locks: List<Piece>, val view: FormsView, val returnToSegments: Boolean,
    val switchChinese: (() -> Unit)?,
)
