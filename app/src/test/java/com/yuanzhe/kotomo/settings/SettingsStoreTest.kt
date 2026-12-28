package com.yuanzhe.kotomo.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuanzhe.kotomo.ime.FuzzyRule
import com.yuanzhe.kotomo.ime.JapaneseFuzzyRule
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Tool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Checks the settings store's format: defaults, round trip, unknown keys and a missing file. */
class SettingsStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file get() = File(folder.root, "settings.preferences_pb")

    /**
     * Opens a DataStore over [file] and runs [block]; closes it so the file can be reopened.
     * Notes: uses the okio storage, whose replacing move also works on a Windows host (the Android
     * file storage renames, which Windows refuses over an existing file).
     */
    private fun <T> withData(block: suspend (DataStore<Preferences>, CoroutineScope) -> T): T = runBlocking {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.IO + job)
        try {
            val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer, producePath = { file.toOkioPath() })
            block(DataStoreFactory.create(storage, scope = scope), scope)
        } finally {
            job.cancelAndJoin()
        }
    }

    private val changed = Settings(
        defaultMode = Mode.JAPANESE,
        modeOrder = listOf(Mode.CHINESE, Mode.JAPANESE, Mode.MIXED, Mode.ENGLISH, Mode.PC),
        hiddenModes = setOf(Mode.MIXED),
        mixed = Mixed(
            level = MixedLevel.AGGRESSIVE,
            cross = CrossLanguage(englishToKatakana = false, emoji = false),
            weightEmoji = 0,
            emojiEager = false,
            languageTags = false,
            keys = CompositionKeys(SpaceKey.NEXT, EnterKey.SHOWN),
        ),
        japanese = CrossLanguage(readings = false),
        japaneseKeys = CompositionKeys(SpaceKey.COMMIT_FIRST, EnterKey.FIRST),
        chineseKeys = CompositionKeys(SpaceKey.NEXT, EnterKey.FIRST),
        chineseScript = ChineseScript.TAIWAN,
        chineseFuzzy = setOf(FuzzyRule.Z_ZH, FuzzyRule.AN_ANG),
        japaneseFuzzy = setOf(JapaneseFuzzyRule.LONG_VOWEL, JapaneseFuzzyRule.CU),
        englishAutoCapitalize = false,
        split = SplitLayout.NEVER,
        thumbZoneDp = 300,
        oneHanded = OneHanded.LEFT,
        heightPercent = 85,
        keyHints = false,
        keyPreview = false,
        expressive = false,
        candidateHaptics = false,
        keySound = true,
        gestures = Gestures(spaceCursor = false, deleteSwipe = false, doubleSpacePeriod = false, spaceLanguage = false, smartSpace = false),
        incognito = true,
        clipboard = ClipboardSettings(history = false, retentionDays = 30, quickPaste = false, excludedApps = setOf("com.example.bank", "org.example.notes")),
        ai = AiSettings(enabled = true),
    )

    @Test
    fun emptyFileReadsAsDefaults() {
        val s = SettingsFormat.read(emptyPreferences())
        assertEquals(Settings(), s)
        assertEquals(Mode.MIXED, s.defaultMode)
        assertEquals(MixedLevel.BALANCED, s.mixed.level)
        assertTrue(s.mixed.languageTags)
        assertTrue(s.candidateHaptics)
        assertEquals(CrossLanguage(), s.japanese)
        assertFalse(s.incognito)
        assertEquals(ClipboardSettings(history = true, retentionDays = 7, quickPaste = true), s.clipboard)
        // The behavior contract: AI is off until the person turns it on (PLAN §11).
        assertFalse(s.ai.enabled)
    }

    /**
     * ADR-010: each mode's space and Enter defaults, and a space choice a mode does not offer
     * (a boundary outside Mixed mode) reads as that mode's default.
     */
    @Test
    fun compositionKeysDefaultPerModeAndRejectWhatAModeDoesNotOffer() {
        val d = Settings()
        assertEquals(CompositionKeys(SpaceKey.SEPARATE, EnterKey.FIRST, EnterLongPress.SHOWN), d.mixed.keys)
        assertEquals(CompositionKeys(SpaceKey.NEXT, EnterKey.SHOWN, EnterLongPress.FIRST), d.japaneseKeys)
        assertEquals(CompositionKeys(SpaceKey.COMMIT_FIRST, EnterKey.SHOWN, EnterLongPress.FIRST), d.chineseKeys)
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf(
            stringPreferencesKey("chinese.space") to "separate",
            stringPreferencesKey("japanese.space") to "separate",
            stringPreferencesKey("mixed.space") to "commit_first",
            stringPreferencesKey("mixed.enter") to "sometimes",
            stringPreferencesKey("mixed.enter_long_press") to "sometimes",
        )
        val s = SettingsFormat.read(prefs)
        assertEquals(SpaceKey.COMMIT_FIRST, s.chineseKeys.space)
        assertEquals(SpaceKey.NEXT, s.japaneseKeys.space)
        assertEquals(CompositionKeys(SpaceKey.COMMIT_FIRST, EnterKey.FIRST, EnterLongPress.SHOWN), s.mixed.keys)
    }

    /** Issue #6: `withEnter` swaps paired long-press actions while leaving `OFF` intact, and `OFF` round-trips. */
    @Test
    fun enterAndLongPressEnterSwapAndPersist() {
        val mixed = CompositionKeys.MIXED
        assertEquals(EnterKey.FIRST, mixed.resolveEnter(longPress = false))
        assertEquals(EnterKey.SHOWN, mixed.resolveEnter(longPress = true))

        val swapped = mixed.withEnter(EnterKey.SHOWN)
        assertEquals(CompositionKeys(SpaceKey.SEPARATE, EnterKey.SHOWN, EnterLongPress.FIRST), swapped)
        assertEquals(EnterKey.SHOWN, swapped.resolveEnter(longPress = false))
        assertEquals(EnterKey.FIRST, swapped.resolveEnter(longPress = true))

        val disabledLong = mixed.copy(enterLong = EnterLongPress.OFF)
        assertEquals(CompositionKeys(SpaceKey.SEPARATE, EnterKey.SHOWN, EnterLongPress.OFF), disabledLong.withEnter(EnterKey.SHOWN))
        assertEquals(EnterKey.FIRST, disabledLong.resolveEnter(longPress = true))

        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update {
                it.copy(
                    mixed = it.mixed.copy(keys = swapped),
                    chineseKeys = it.chineseKeys.copy(enterLong = EnterLongPress.OFF),
                    japaneseKeys = it.japaneseKeys.withEnter(EnterKey.FIRST),
                )
            }
            val read = SettingsFormat.read(data.data.first())
            assertEquals(swapped, read.mixed.keys)
            assertEquals(EnterLongPress.OFF, read.chineseKeys.enterLong)
            assertEquals(CompositionKeys(SpaceKey.NEXT, EnterKey.FIRST, EnterLongPress.SHOWN), read.japaneseKeys)
        }
    }

    @Test
    fun noFileMigratesToCurrentVersionOnFirstWrite() {
        assertFalse(file.exists())
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            assertEquals(Settings(), store.current)
            assertEquals(Settings(), SettingsFormat.read(data.data.first()))
            store.update { it.copy(haptics = false) }
            val prefs = data.data.first()
            assertEquals(SettingsFormat.VERSION, prefs[SettingsFormat.version])
            assertEquals(false, store.flow.first { !it.haptics }.haptics)
        }
    }

    @Test
    fun changesSurviveReopening() {
        withData { data, scope -> SettingsStore(data, scope).update { changed } }
        val read = withData { data, _ -> SettingsFormat.read(data.data.first()) }
        assertEquals(changed, read)
    }

    @Test
    fun unknownKeysAndNewerValuesAreKept() {
        val future = stringPreferencesKey("future.setting")
        val split = stringPreferencesKey("layout.split")
        withData { data, _ ->
            data.edit {
                it[future] = "kept"
                it[split] = "sometimes"
                it[SettingsFormat.version] = SettingsFormat.VERSION + 1
            }
        }
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(heightPercent = 110) }
            val prefs = data.data.first()
            assertEquals("kept", prefs[future])
            assertEquals("sometimes", prefs[split])
            assertEquals(SettingsFormat.VERSION + 1, prefs[SettingsFormat.version])
            val s = SettingsFormat.read(prefs)
            assertEquals(SplitLayout.AUTO, s.split)
            assertEquals(110, s.heightPercent)
        }
    }

    @Test
    fun outOfRangeNumbersReadAsDefaults() {
        withData { data, _ ->
            data.edit {
                it[intPreferencesKey("layout.height_percent")] = 400
                it[intPreferencesKey("mixed.weight_emoji")] = -1
                it[intPreferencesKey("clipboard.retention_days")] = 0
            }
            val s = SettingsFormat.read(data.data.first())
            assertEquals(Settings().heightPercent, s.heightPercent)
            assertEquals(Settings().mixed.weightEmoji, s.mixed.weightEmoji)
            assertEquals(Settings().clipboard.retentionDays, s.clipboard.retentionDays)
        }
    }

    /** CLIP-25: the excluded apps are package names; anything else in the stored list is dropped. */
    @Test
    fun excludedAppsKeepOnlyPackageNames() {
        withData { data, _ ->
            data.edit { it[stringPreferencesKey("clipboard.excluded_apps")] = "com.example.bank, not a package,,org.x" }
            assertEquals(setOf("com.example.bank", "org.x"), SettingsFormat.read(data.data.first()).clipboard.excludedApps)
        }
    }

    /** Feedback B4: each Japanese fuzzy rule is its own switch, `japanese.fuzzy.<rule>`, all off by default. */
    @Test
    fun japaneseFuzzyRulesAreOneKeyEach() {
        assertEquals(emptySet<JapaneseFuzzyRule>(), Settings().japaneseFuzzy)
        assertEquals(0, JapaneseFuzzyRule.mask(emptySet()))
        // The bits are the contract's: every rule its own, together the engine's whole list.
        assertEquals(com.yuanzhe.kotomo.engine.Core.FUZZY_ALL, JapaneseFuzzyRule.mask(JapaneseFuzzyRule.entries.toSet()))
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(japaneseFuzzy = setOf(JapaneseFuzzyRule.VOICED)) }
            val prefs = data.data.first()
            assertEquals(true, prefs[booleanPreferencesKey("japanese.fuzzy.voiced")])
            // Negative: a rule that shares a kana is not turned on with it, and is not written.
            assertEquals(null, prefs[booleanPreferencesKey("japanese.fuzzy.semi_voiced")])
            assertEquals(setOf(JapaneseFuzzyRule.VOICED), SettingsFormat.read(prefs).japaneseFuzzy)
            store.update { it.copy(japaneseFuzzy = emptySet()) }
            assertEquals(false, data.data.first()[booleanPreferencesKey("japanese.fuzzy.voiced")])
            assertEquals(emptySet<JapaneseFuzzyRule>(), SettingsFormat.read(data.data.first()).japaneseFuzzy)
        }
    }

    /** T08: each fuzzy-pinyin rule is its own switch, `chinese.fuzzy.<rule>`, all off by default. */
    @Test
    fun fuzzyRulesAreOneKeyEach() {
        assertEquals(emptySet<FuzzyRule>(), Settings().chineseFuzzy)
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(chineseFuzzy = setOf(FuzzyRule.N_L)) }
            val prefs = data.data.first()
            assertEquals(true, prefs[booleanPreferencesKey("chinese.fuzzy.n_l")])
            // Rules never turned on are not written.
            assertEquals(null, prefs[booleanPreferencesKey("chinese.fuzzy.l_r")])
            store.update { it.copy(chineseFuzzy = emptySet()) }
            assertEquals(false, data.data.first()[booleanPreferencesKey("chinese.fuzzy.n_l")])
            assertEquals(emptySet<FuzzyRule>(), SettingsFormat.read(data.data.first()).chineseFuzzy)
        }
    }

    /** The keyboard's fuzzy-pinyin deploy waits for [SettingsStore.loaded], which carries the stored values. */
    @Test
    fun loadedCarriesTheStoredValues() {
        withData { data, scope -> SettingsStore(data, scope).update { changed } }
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            assertEquals(changed, store.loaded.first { it != null })
        }
    }

    @Test
    fun unchangedUpdateWritesNothing() {
        withData { data, scope ->
            SettingsStore(data, scope).update { it }
            assertEquals(emptyPreferences(), data.data.first())
        }
    }

    /** PLAN §2.3: the language choice follows the order, skips hidden modes and never empties. */
    @Test
    fun modeOrderAndHiddenModes() {
        val s = Settings(modeOrder = listOf(Mode.ENGLISH, Mode.JAPANESE, Mode.CHINESE, Mode.MIXED), hiddenModes = setOf(Mode.MIXED, Mode.CHINESE))
        assertEquals(listOf(Mode.ENGLISH, Mode.JAPANESE), s.modes)
        // The default (Mixed) is hidden: the first mode shown is used instead, and a hidden wish too.
        assertEquals(Mode.ENGLISH, s.usable(null))
        assertEquals(Mode.ENGLISH, s.usable(Mode.CHINESE))
        assertEquals(Mode.JAPANESE, s.usable(Mode.JAPANESE))
        // PC is never offered as the fallback for "everything hidden" (PLAN §10.11).
        assertEquals(Mode.entries - Mode.PC, Settings(hiddenModes = Mode.entries.toSet()).modes)
    }

    /** Unknown mode names (a newer version's) are skipped when read and kept when the order changes. */
    @Test
    fun modeListsKeepUnknownNames() {
        val order = stringPreferencesKey("modes.order")
        withData { data, _ -> data.edit { it[order] = "english,korean,japanese" } }
        withData { data, scope ->
            val read = SettingsFormat.read(data.data.first())
            // Modes missing from the stored order (PC, from an older file) join at the end.
            assertEquals(listOf(Mode.ENGLISH, Mode.JAPANESE, Mode.MIXED, Mode.CHINESE, Mode.PC), read.modeOrder)
            SettingsStore(data, scope).update { it.copy(modeOrder = listOf(Mode.JAPANESE, Mode.ENGLISH, Mode.MIXED, Mode.CHINESE)) }
            assertEquals("japanese,english,mixed,chinese,korean", data.data.first()[order])
        }
    }

    /** T14-toolbar-1: the toolbar's order and hidden tools survive reopening; More is never in the list. */
    @Test
    fun toolbarOrderAndHiddenTools() {
        assertEquals(listOf(Tool.CLIPBOARD, Tool.AI, Tool.TRANSLATE, Tool.SETTINGS), Settings().tools)
        val wanted = Settings(toolOrder = listOf(Tool.EDIT) + (Tool.configurable - Tool.EDIT), hiddenTools = setOf(Tool.AI, Tool.TRANSLATE))
        withData { data, scope -> SettingsStore(data, scope).update { wanted } }
        withData { data, _ ->
            val read = SettingsFormat.read(data.data.first())
            assertEquals(wanted.toolOrder, read.toolOrder)
            assertEquals(listOf(Tool.EDIT, Tool.CLIPBOARD, Tool.SETTINGS, Tool.EMOJI, Tool.LANGUAGE, Tool.DICTIONARIES, Tool.THEMES, Tool.FLOATING, Tool.UNDO, Tool.REDO, Tool.HANDWRITING, Tool.VOICE), read.tools)
            assertFalse(Tool.MORE in read.toolOrder)
        }
    }

    /**
     * T14-toolbar-2: a tool missing from a stored list (added by a later version) takes its default place:
     * under More when it starts there; an unknown tool name is kept.
     */
    @Test
    fun toolListsKeepUnknownNamesAndDefaultNewTools() {
        val order = stringPreferencesKey("toolbar.order")
        val hidden = stringPreferencesKey("toolbar.hidden")
        withData { data, _ -> data.edit { it[order] = "settings,hologram,clipboard,ai,translate"; it[hidden] = "ai" } }
        withData { data, scope ->
            val read = SettingsFormat.read(data.data.first())
            assertEquals(listOf(Tool.SETTINGS, Tool.CLIPBOARD, Tool.TRANSLATE), read.tools)
            assertEquals(setOf(Tool.AI) + Tool.offBar, read.hiddenTools)
            SettingsStore(data, scope).update { it.copy(hiddenTools = it.hiddenTools - Tool.EDIT) }
            assertEquals("settings,clipboard,ai,translate,edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice,hologram", data.data.first()[order])
            assertEquals("ai,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice", data.data.first()[hidden])
        }
    }

    /** Issue #5: `keys.candidate_haptics` toggles candidate tap haptics independently of key-press haptics. */
    @Test
    fun candidateHapticsTogglesIndependentlyOfKeyHaptics() {
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(candidateHaptics = false) }
            val prefs = data.data.first()
            assertEquals(false, prefs[booleanPreferencesKey("keys.candidate_haptics")])
            assertEquals(null, prefs[booleanPreferencesKey("keys.haptics")])
            val read = SettingsFormat.read(prefs)
            assertFalse(read.candidateHaptics)
            assertTrue(read.haptics)
        }
    }

    /** T14-keys-3 (PLAN §10.9): the key style and floating survive reopening; out-of-range numbers read as defaults. */
    @Test
    fun keyStyleAndFloatingRoundTrip() {
        val wanted = Settings(keyStyle = KeyStyle(gapDp = 3, textPercent = 120, numberRow = true, spacePercent = 80, mirrored = true, longPress = mapOf('a' to "@á")), floating = true)
        withData { data, scope -> SettingsStore(data, scope).update { wanted } }
        withData { data, _ -> assertEquals(wanted, SettingsFormat.read(data.data.first())) }
        withData { data, _ -> data.edit { it[intPreferencesKey("keys.gap_dp")] = 99; it[stringPreferencesKey("keys.long_press_custom")] = "nonsense" } }
        withData { data, _ ->
            val read = SettingsFormat.read(data.data.first()).keyStyle
            assertEquals(KeyStyle().gapDp, read.gapDp)
            assertEquals(emptyMap<Char, String>(), read.longPress)
        }
    }
}
