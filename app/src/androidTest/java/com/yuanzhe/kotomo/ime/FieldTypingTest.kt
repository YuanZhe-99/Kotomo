package com.yuanzhe.kotomo.ime

import android.content.Intent
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ai.AiHandoff
import com.yuanzhe.kotomo.ai.AiLanguage
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.dictionary.Entry
import com.yuanzhe.kotomo.dictionary.Lang as PackLang
import com.yuanzhe.kotomo.dictionary.PackInfo
import com.yuanzhe.kotomo.dictionary.Source
import com.yuanzhe.kotomo.dictionary.StudyLexicon
import com.yuanzhe.kotomo.fieldtest.FieldTestActivity
import com.yuanzhe.kotomo.settings.EnterKey
import com.yuanzhe.kotomo.settings.OneHanded
import com.yuanzhe.kotomo.settings.SpaceKey
import com.yuanzhe.kotomo.settings.Settings
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.StudySettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** G3 targets the first candidate after the pinned More button using the actual bar dimensions. */
internal fun firstCandidateX(left: Int): Int {
    val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    return left + resources.getDimensionPixelSize(R.dimen.toolbar_button) + 2 * resources.getDimensionPixelSize(R.dimen.bar_pad_start)
}

/**
 * Types through Kotomo's own keys into fields of each kind (T12, T13; PLAN §8.7, §14) on an
 * emulator or device, and checks what the field ends up holding.
 *
 * Notes: needs Kotomo installed as a debug build; the test enables and selects it, and lets
 * on-screen keyboards show next to the emulator's hardware keyboard. Keys are found through the
 * keyboard's accessibility nodes (their content descriptions are the key labels). Emulator results
 * cover behavior only, never latency.
 */
@RunWith(AndroidJUnit4::class)
class FieldTypingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    /** Makes Kotomo the keyboard. */
    @Before
    fun selectKotomo() {
        device.executeShellCommand("ime enable $IME")
        device.executeShellCommand("ime set $IME")
        device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
    }

    /** Positive: an ordinary field converts pinyin in Chinese mode; space commits the first candidate. */
    @Test
    fun ordinaryFieldConvertsPinyin() {
        inMode(Mode.CHINESE) { assertEquals("你好", typeInto(InputType.TYPE_CLASS_TEXT, 0, "nihao", expected = "你好")) }
    }

    /** T11-009 selects the promoted Hong Kong word through the real grid and the original Rime index. */
    @Test fun hongKongVocabularyCommitsTheDisplayedWord() {
        val context = instrumentation.targetContext
        val memory = KeyboardMemory.get(context)
        val old = memory.current.app(context.packageName)
        try {
            memory.update { m -> m.withApp(context.packageName) {
                it.copy(pinned = Mode.CHINESE, script = com.yuanzhe.kotomo.settings.ChineseScript.HONG_KONG)
            } }
            expanded("dishi") { scenario ->
                pickExpanded("的士")
                assertEquals("的士", read(scenario))
            }
        } finally {
            memory.update { m -> m.withApp(context.packageName) { old } }
        }
    }

    /** G3 inspects Chinese and English words offline, then returns to the unmodified composition. */
    @Test
    fun chineseAndEnglishStudyPreserveComposition() {
        val context = instrumentation.targetContext
        for ((mode, input, word) in listOf(Triple(Mode.CHINESE, "nihao", "你好"), Triple(Mode.ENGLISH, "apple", "apple"))) {
            val source = if (mode == Mode.ENGLISH) PackLang.EN else PackLang.ZH
            val target = if (mode == Mode.ENGLISH) PackLang.JA else PackLang.EN
            val gloss = StudyLexicon.lookup(context, source.code, word).first { it.target == target.code }.gloss
            inMode(mode) {
                val prefs = if (mode == Mode.CHINESE) StudySettings() else StudySettings(nativeLanguage = target)
                withSettings({ it.copy(englishAutoCapitalize = false, defaultMode = mode, study = prefs) }) {
                    val intent = Intent(context, FieldTestActivity::class.java)
                        .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                        .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                    ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                        val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                        input.forEach { device.findObject(By.desc(it.toString())).click() }
                        Thread.sleep(READ_MS * 3)
                        val before = read(scenario)
                        val y = q.top - context.resources.getDimensionPixelSize(R.dimen.bar_height) / 2
                        device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                        check(device.wait(Until.hasObject(By.text(gloss)), WAIT_MS)) { "Missing offline $source definition" }
                        val save = By.desc(context.getString(R.string.study_save_sense))
                        val remove = By.desc(context.getString(R.string.study_remove_sense))
                        val button = checkNotNull(device.wait(Until.findObject(save), WAIT_MS))
                        if (!device.hasObject(remove)) {
                            button.click()
                            val saved = checkNotNull(device.wait(Until.findObject(remove), WAIT_MS)) { "Sense did not stay visible after saving" }
                            assertTrue(device.hasObject(By.text(gloss)))
                            saved.click()
                            assertTrue(device.wait(Until.gone(remove), WAIT_MS))
                            assertTrue(device.hasObject(By.text(gloss)))
                        }
                        assertEquals(before, read(scenario))
                        checkNotNull(device.findObject(By.desc(context.getString(R.string.jp_dict_back)))).click()
                        val returned = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS))
                        assertEquals(q.top, returned.visibleBounds.top)
                        assertEquals(before, read(scenario))
                        assertTrue(composing(scenario))
                    }
                }
            }
        }
    }

    /**
     * B1 (device feedback 2026-11-13): while pinyin is composed in Chinese and Mixed mode, Shift
     * becomes the syllable separator, so `xi'an` gives 西安 on the full keyboard. Negative: with
     * `keys.shift_separator` off, the key stays Shift and no separator is offered.
     */
    @Test
    fun shiftSeparatesSyllablesWhileComposing() {
        inMode(Mode.CHINESE) { assertEquals("西安", typeInto(InputType.TYPE_CLASS_TEXT, 0, "xi'an", expected = "西安")) }
        // Mixed mode's space is a boundary mark: Enter commits the best candidate there.
        inMode(Mode.MIXED) { assertEquals("西安", typeInto(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_ENTER_ACTION, "xi'an", expected = "西安", space = false, enter = true)) }
        inMode(Mode.CHINESE) {
            withSettings({ it.copy(shiftSeparator = false) }) {
                typeInto(InputType.TYPE_CLASS_TEXT, 0, "xi", expected = "xi", space = false) {
                    assertFalse("the separator replaced Shift with the switch off", device.hasObject(By.desc(Layout.SEPARATOR)))
                }
            }
        }
    }

    /**
     * A10 (device feedback 2026-11-13, second round): the separator takes Shift's place from the
     * first letter on and gives it back as the last letter is deleted, with no further key. Chinese
     * mode used to follow librime's previous answer, one key late. Chinese and Mixed: after `x`
     * the key is 分词; after one backspace it is Shift again. 9-key: the separator stays where it is.
     */
    @Test
    fun separatorFollowsTheCompositionAtOnce() {
        fun keyIs(desc: String, gone: String) {
            assertTrue("no $desc key", device.wait(Until.hasObject(By.desc(desc)), WAIT_MS))
            assertFalse("$gone is still shown", device.hasObject(By.desc(gone)))
        }
        withSettings({ it.copy(chineseNineKey = false) }) {
            for (mode in listOf(Mode.CHINESE, Mode.MIXED)) inMode(mode) {
                typeInto(InputType.TYPE_CLASS_TEXT, 0, "x", expected = "", space = false) {
                    keyIs(Layout.SEPARATOR, SHIFT)
                    device.findObject(By.desc(BACKSPACE)).click()
                    keyIs(SHIFT, Layout.SEPARATOR)
                }
            }
        }
        withSettings({ it.copy(chineseNineKey = true) }) {
            inMode(Mode.CHINESE) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                ActivityScenario.launch<FieldTestActivity>(intent).use {
                    checkNotNull(device.wait(Until.findObject(By.desc("WXYZ")), WAIT_MS)) { "no 9-key layout" }.click()
                    keyIs(Layout.SEPARATOR, SHIFT)
                    device.findObject(By.desc(BACKSPACE)).click()
                    keyIs(Layout.SEPARATOR, SHIFT)
                }
            }
        }
    }

    /**
     * A11 (device feedback 2026-11-13, second round, checklist 7.12): Mixed `yu`, expanded and
     * scrolled to the end, shows no candidate the font cannot draw (librime lists rare
     * characters from the CJK extensions). Positive: 语 is still offered and picking it types 语.
     */
    @Test
    fun expandedCandidatesShowOnlyWhatTheFontDraws() {
        val paint = android.graphics.Paint()
        val ideograph = java.util.regex.Pattern.compile(".*\\p{IsIdeographic}.*")
        inMode(Mode.MIXED) {
            expanded("yu") { scenario ->
                Thread.sleep(READ_MS * 3)
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "the keys are not shown" }
                val res = instrumentation.targetContext.resources
                val barY = q.visibleBounds.top - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.kb_pad_top) -
                    res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_height) / 2
                device.click(device.displayWidth - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_expand) / 2, barY)
                checkNotNull(device.wait(Until.findObject(By.desc(BACK)), WAIT_MS)) { "the expanded panel did not open" }
                checkNotNull(device.wait(Until.findObject(By.text(ideograph)), WAIT_MS)) { "no ideographs" }
                val seen = LinkedHashSet<String>()
                Thread.sleep(READ_MS * 3)
                // The list may still be redrawn (the later stage): a cell gone meanwhile is skipped.
                val panel = candidateGrid(barY).visibleBounds
                val top = panel.top
                val bottom = panel.bottom
                // Scrolls until three swipes in a row show nothing new: the end of the list.
                var idle = 0
                for (i in 0 until SCROLLS) {
                    val before = seen.size
                    seen += device.findObjects(By.text(ideograph)).mapNotNull { runCatching { it.text }.getOrNull() }
                    idle = if (seen.size == before) idle + 1 else 0
                    if (idle == 3) break
                    // From inside the cells (the collapse button sits below them) up by most of a page.
                    device.swipe(device.displayWidth / 2, bottom - (bottom - top) / 4, device.displayWidth / 2, top, SWIPE_STEPS)
                    Thread.sleep(READ_MS)
                }
                assertTrue("only ${seen.size} candidates were listed", seen.size > SCROLLED_PAST)
                assertTrue("语 was missing from the expanded list", "语" in seen)
                val boxes = seen.filter { t -> t.codePoints().anyMatch { Character.isIdeographic(it) && !paint.hasGlyph(String(Character.toChars(it))) } }
                assertTrue("shown without a glyph: ${boxes.joinToString(" ") { t -> t.codePoints().toArray().joinToString("+") { "U+%X".format(it) } }}", boxes.isEmpty())
                device.findObject(By.desc(BACK)).click()
                checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS))
                pickExpanded("语")
                assertEquals("语", read(scenario))
            }
        }
    }

    /**
     * A1 (device feedback 2026-11-13, checklist 2.6): a pick in the panel the bar's expand arrow
     * opens returns to the keys. Chinese: 你 alone keeps 好's pinyin composed with the keys back,
     * then 好 finishes 你好; Mixed: the whole sentence commits with the keys back.
     */
    @Test
    fun expandedCandidatesReturnToTheKeysAfterAPick() {
        withSettings({ it.copy(chineseNineKey = false) }) {
            inMode(Mode.CHINESE) {
                expanded("nihao") { scenario ->
                    pickExpanded("你")
                    assertTrue("the composition ended after 你", composing(scenario))
                    pickExpanded("好")
                    assertEquals("你好", read(scenario))
                }
            }
            inMode(Mode.MIXED) {
                expanded("nihao") { scenario ->
                    pickExpanded("你好")
                    assertEquals("你好", read(scenario))
                }
            }
        }
    }

    /** T17: commits real supplemental index hits through the expanded English, Japanese and Mixed panels. */
    @Test
    fun supplementalPacksReachTheEditor() {
        val store = DictionaryStore.get(instrumentation.targetContext)
        val packs = listOf(
            Entry(PackLang.EN, "QzxvTool", null, 80, Source.DOWNLOAD),
            Entry(PackLang.JA, "言友丸", "こともまる", 80, Source.DOWNLOAD),
        )
        val installed = mutableListOf<String>()
        try {
            runBlocking {
                assertTrue(store.load())
                for (entry in packs) {
                    val id = "field-test-${entry.lang.code}"
                    check(store.state.value.packs.none { it.meta.id == id })
                    val pack = PackInfo(id, mapOf("en" to "Fixture"), entry.lang, "test", "", "", "1", true)
                    assertTrue(store.install(pack, sequenceOf(entry)))
                    installed += id
                }
            }
            withSettings({ it.copy(englishAutoCapitalize = false, englishSuggestions = true, japaneseFlick = false) }) {
                for (mode in listOf(Mode.ENGLISH, Mode.JAPANESE, Mode.MIXED)) inMode(mode) {
                    val japanese = mode == Mode.JAPANESE
                    val word = if (japanese) packs.last().text else packs.first().text
                    expanded(if (japanese) "kotomomaru" else "qzxv") { scenario ->
                        pickExpanded(word)
                        assertEquals(if (mode == Mode.ENGLISH) "$word " else word, read(scenario))
                        assertFalse(composing(scenario))
                    }
                }
            }
        } finally {
            runBlocking { installed.forEach { store.uninstall(it) } }
        }
    }

    /**
     * B8 (device feedback 2026-11-13, checklist 27.2): with 日本語 chosen as Kotomo's interface
     * language the keyboard opens in Japanese (削除 for backspace) on an English system; following
     * the system again, it opens in English.
     */
    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun keyboardFollowsTheChosenInterfaceLanguage() {
        val manager = instrumentation.targetContext.getSystemService(android.app.LocaleManager::class.java)
        val before = manager.applicationLocales
        fun opened(locales: android.os.LocaleList, delete: String) {
            instrumentation.runOnMainSync { manager.applicationLocales = locales }
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, 0)
            ActivityScenario.launch<FieldTestActivity>(intent).use {
                checkNotNull(device.wait(Until.findObject(By.desc(delete)), WAIT_MS)) { "the keyboard is not in ${locales.toLanguageTags()}" }
            }
        }
        try {
            opened(android.os.LocaleList.forLanguageTags("ja"), "削除")
            opened(android.os.LocaleList.getEmptyLocaleList(), BACKSPACE)
        } finally {
            instrumentation.runOnMainSync { manager.applicationLocales = before }
        }
    }

    /** Opens a plain text field, taps [letters] and runs [block] with the field. */
    private fun expanded(letters: String, block: (ActivityScenario<FieldTestActivity>) -> Unit) {
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
            checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
            letters.forEach { device.findObject(By.desc(it.toString())).click() }
            block(scenario)
        }
    }

    /** Finds the vertical candidate area below the bar, excluding the row of segment chips. */
    private fun candidateGrid(barY: Int) = checkNotNull(device.findObjects(By.scrollable(true))
        .filter { it.visibleBounds.top >= barY }.maxByOrNull { it.visibleBounds.height() }) { "no scrollable candidates" }

    /**
     * Opens the expand arrow's panel once the candidates are shown, picks [text] there and checks
     * that the keys came back in the panel's place.
     */
    private fun pickExpanded(text: String) {
        Thread.sleep(READ_MS * 3)
        val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "the keys are not shown" }
        val res = instrumentation.targetContext.resources
        val barY = q.visibleBounds.top - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.kb_pad_top) -
            res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_height) / 2
        device.click(device.displayWidth - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_expand) / 2, barY)
        checkNotNull(device.wait(Until.findObject(By.desc(BACK)), WAIT_MS)) { "the expanded panel did not open" }
        // Supplemental suggestions follow the native list, often below the first screen of tiles.
        val target = By.text(text)
        if (!device.hasObject(target)) {
            candidateGrid(barY).scrollUntil(Direction.DOWN, Until.hasObject(target))
        }
        checkNotNull(device.wait(Until.findObject(target), WAIT_MS)) { "no $text" }
        // The segment panel lists the sentence's pieces above its candidates: take the lowest.
        device.findObjects(By.text(text)).maxBy { it.visibleBounds.top }.click()
        assertTrue("the panel stayed open after picking $text", device.wait(Until.gone(By.desc(BACK)), WAIT_MS))
        checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "the keys did not come back after picking $text" }
    }

    /**
     * T13-quick (PLAN §10.4, §10.8): v then rq offers today's date first (Space types it); with the
     * quick input off, vrq goes to librime and the date is not typed.
     */
    @Test
    fun quickInputTypesTheDate() {
        val today = java.time.LocalDate.now().let { "${it.year}年${it.monthValue}月${it.dayOfMonth}日" }
        inMode(Mode.CHINESE) {
            assertEquals(today, typeInto(InputType.TYPE_CLASS_TEXT, 0, "vrq", expected = today))
            withSettings({ it.copy(quickInput = false) }) {
                assertTrue(typeInto(InputType.TYPE_CLASS_TEXT, 0, "vrq", expected = today) != today)
            }
        }
    }

    /**
     * T13-quick, C1 (PLAN §10.4): the digits after v come from the symbol page or from a long press
     * on a letter, and the query survives both: `v1234` → 一千二百三十四, `v1+2*3` → 7. Negative:
     * a long-pressed digit with no v before it is typed as a digit.
     */
    @Test
    fun quickInputTakesDigitsFromTheSymbolPageAndLongPress() {
        inMode(Mode.CHINESE) {
            val viaPage = typeInto(InputType.TYPE_CLASS_TEXT, 0, "v", expected = "一千二百三十四") {
                key("Symbols")
                "1234".forEach { key(it.toString()) }
                key("Letters")
            }
            assertEquals("一千二百三十四", viaPage)
            val sum = typeInto(InputType.TYPE_CLASS_TEXT, 0, "v", expected = "7") {
                key("Symbols")
                "1+2".forEach { key(it.toString()) }
                key("Letters")
                // Also exercise letter long-press: z -> *, e -> 3.
                "ze".forEach { device.findObject(By.desc(it.toString())).longClick() }
                Thread.sleep(READ_MS)
            }
            assertEquals("7", sum)
            // q w e r carry 1 2 3 4 in their corners.
            val held = typeInto(InputType.TYPE_CLASS_TEXT, 0, "v", expected = "一千二百三十四") {
                "qwer".forEach { device.findObject(By.desc(it.toString())).longClick() }
                Thread.sleep(READ_MS)
            }
            assertEquals("一千二百三十四", held)
            val plain = typeInto(InputType.TYPE_CLASS_TEXT, 0, "n", expected = "你1", space = false) {
                device.findObject(By.descStartsWith(SPACE)).click()
                Thread.sleep(READ_MS)
                device.findObject(By.desc("q")).longClick()
                Thread.sleep(READ_MS)
            }
            assertEquals("你1", plain)
        }
    }

    /** T13-strokes (PLAN §10.4): u then h s looks up 十 by its strokes. */
    @Test
    fun strokeLookupTypesACharacter() {
        inMode(Mode.CHINESE) { assertEquals("十", typeInto(InputType.TYPE_CLASS_TEXT, 0, "uhs", expected = "十")) }
    }

    /** T12 positive: a field asking for no personalized learning still converts Chinese. */
    @Test
    fun noLearningFieldStillConvertsPinyin() {
        // Such a field reads nothing remembered per app, not even a fixed mode, so Chinese mode
        // comes from the default mode here.
        withSettings({ it.copy(defaultMode = Mode.CHINESE) }) {
            val text = typeInto(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, "nihao", expected = "你好")
            assertEquals("你好", text)
        }
    }

    /** T12 negative: a password field gets direct typing, never a conversion. */
    @Test
    fun passwordFieldTypesLettersDirectly() {
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        assertEquals("nihao", typeInto(password, 0, "nihao", expected = "nihao", space = false))
    }

    /**
     * T03 positive (ADR-010, `japanese.space` = next): space converts without committing, a
     * second space shows another candidate, backspace returns to the kana, and Enter commits the
     * candidate shown.
     */
    @Test
    fun japaneseSpaceConvertsAndEnterCommits() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                checkNotNull(device.wait(Until.findObject(By.desc("n")), WAIT_MS)) { "Kotomo's keys did not appear" }
                "nihon".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                device.findObject(By.descStartsWith(SPACE)).click()
                assertEquals("日本", read(scenario))
                assertTrue("space committed the candidate", composing(scenario))
                device.findObject(By.descStartsWith(SPACE)).click()
                val second = read(scenario)
                assertTrue("a second space showed $second", second.isNotEmpty() && second != "日本" && composing(scenario))
                device.findObject(By.desc(BACKSPACE)).click()
                assertEquals("にほん", read(scenario))
                device.findObject(By.descStartsWith(SPACE)).click()
                device.findObject(By.descStartsWith(ENTER)).click()
                assertEquals("日本", read(scenario))
                assertFalse("Enter left the candidate uncommitted", composing(scenario))
            }
        }
    }

    /** `japanese.space` = commit_first: space commits the first candidate at once. */
    @Test
    fun japaneseSpaceCommitsWhenThePersonChoseSo() {
        inMode(Mode.JAPANESE) {
            withSettings({ it.copy(japaneseKeys = it.japaneseKeys.copy(space = SpaceKey.COMMIT_FIRST)) }) {
                assertEquals("日本", typeInto(InputType.TYPE_CLASS_TEXT, 0, "nihon", expected = "日本", committed = true))
            }
        }
    }

    /** `japanese.enter` = first: Enter commits the first candidate, not the kana. */
    @Test
    fun japaneseEnterCommitsTheFirstCandidateWhenThePersonChoseSo() {
        inMode(Mode.JAPANESE) {
            withSettings({ it.copy(japaneseKeys = it.japaneseKeys.copy(enter = EnterKey.FIRST)) }) {
                val text = typeInto(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_ENTER_ACTION, "nihon", expected = "日本", space = false, enter = true)
                assertEquals("日本", text)
            }
        }
    }

    /**
     * `chinese.space` = next and `chinese.enter` (ADR-010): space shows the first candidate
     * without committing it and Enter commits it; without a space Enter commits the letters, or
     * the first candidate when the person chose so.
     */
    @Test
    fun chineseSpaceAndEnterFollowTheSettings() {
        inMode(Mode.CHINESE) {
            val enter = EditorInfo.IME_FLAG_NO_ENTER_ACTION
            assertEquals("nihao", typeInto(InputType.TYPE_CLASS_TEXT, enter, "nihao", expected = "nihao", space = false, enter = true))
            withSettings({ it.copy(chineseKeys = it.chineseKeys.copy(enter = EnterKey.FIRST)) }) {
                assertEquals("你好", typeInto(InputType.TYPE_CLASS_TEXT, enter, "nihao", expected = "你好", space = false, enter = true, committed = true))
            }
            withSettings({ it.copy(chineseKeys = it.chineseKeys.copy(space = SpaceKey.NEXT)) }) {
                assertEquals("你好", typeInto(InputType.TYPE_CLASS_TEXT, enter, "nihao", expected = "你好", committed = false))
                assertEquals("你好", typeInto(InputType.TYPE_CLASS_TEXT, enter, "nihao", expected = "你好", enter = true, committed = true))
            }
        }
    }

    /**
     * Issue #6: long-pressing Enter in Chinese and Japanese modes commits the first candidate by
     * default while short-press keeps raw letters or kana.
     */
    @Test
    fun chineseAndJapaneseLongPressEnterFollowSettings() {
        val noAction = EditorInfo.IME_FLAG_NO_ENTER_ACTION
        inMode(Mode.CHINESE) {
            assertEquals("你好", typeWithLongPressEnter(noAction, "nihao", expected = "你好"))
            assertEquals("nihao", typeInto(InputType.TYPE_CLASS_TEXT, noAction, "nihao", expected = "nihao", space = false, enter = true))
        }
        inMode(Mode.JAPANESE) {
            assertEquals("日本", typeWithLongPressEnter(noAction, "nihon", expected = "日本"))
            assertEquals("にほん", typeInto(InputType.TYPE_CLASS_TEXT, noAction, "nihon", expected = "にほん", space = false, enter = true))
        }
    }

    /**
     * T03 negative: Enter keeps the kana as typed instead of converting.
     * Notes: the field asks for no Enter action, so the key is the plain Enter (a single-line
     * field would make it Done).
     */
    @Test
    fun japaneseEnterKeepsTheKana() {
        inMode(Mode.JAPANESE) {
            val text = typeInto(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_ENTER_ACTION, "nihon", expected = "にほん", space = false, enter = true)
            assertEquals("にほん", text)
        }
    }

    /**
     * PLAN §2.3: letters typed in Chinese stay uncommitted when the mode changes, and Japanese
     * converts them. The switch comes from hiding the mode in use (the keyboard then moves to the
     * default mode), the same path as choosing a mode from the language choice.
     */
    @Test
    fun switchingModeKeepsTheLetters() {
        inMode(Mode.CHINESE) {
            withSettings({ it.copy(defaultMode = Mode.JAPANESE) }) {
                val text = typeInto(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_ENTER_ACTION, "nihon", expected = "にほん", space = false, enter = true) {
                    changeSettings { it.copy(hiddenModes = setOf(Mode.CHINESE)) }
                }
                assertEquals("にほん", text)
            }
        }
    }

    /** PLAN §2.3, the other way: romaji typed in Japanese becomes a pinyin composition in Chinese. */
    @Test
    fun switchingFromJapaneseKeepsTheLetters() {
        inMode(Mode.JAPANESE) {
            withSettings({ it.copy(defaultMode = Mode.CHINESE) }) {
                val text = typeInto(InputType.TYPE_CLASS_TEXT, 0, "nihao", expected = "你好") {
                    changeSettings { it.copy(hiddenModes = setOf(Mode.JAPANESE)) }
                }
                assertEquals("你好", text)
            }
        }
    }

    /**
     * PLAN §8.2, §5.6 (T03): the segment panel. `watashihanihonjin` converts as 私は + 日本人; the
     * expand arrow opens the segments; Shorter splits 私は into 私 + は, Longer joins them again,
     * Shorter once more and choosing 渡し for 私 keeps the panel open on the next segment, は (C6),
     * and keeps は and 日本人 (a chosen segment never rewrites the others); choosing the last
     * segment's candidate brings the keys back, and Enter commits the conversion as shown.
     */
    @Test
    fun japaneseSegmentPanelShortensLengthensAndCommits() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                "watashihanihonjin".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                // The expand arrow is drawn at the candidate bar's end, right above the keys.
                val res = instrumentation.targetContext.resources
                val barY = q.visibleBounds.top - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.kb_pad_top) -
                    res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_height) / 2
                val arrow = device.displayWidth - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_expand) / 2
                device.click(arrow, barY)
                checkNotNull(device.wait(Until.findObject(By.text(WHOLE)), WAIT_MS)) { "the segment panel did not open" }
                tap("私は")
                tap(SHORTER)
                checkNotNull(device.wait(Until.findObject(By.text("私")), WAIT_MS)) { "Shorter did not split 私は" }
                tap(LONGER)
                checkNotNull(device.wait(Until.findObject(By.text("私は")), WAIT_MS)) { "Longer did not join 私 and は again" }
                tap(SHORTER)
                checkNotNull(device.wait(Until.findObject(By.text("私")), WAIT_MS))
                tap("渡し")
                checkNotNull(device.wait(Until.findObject(By.textStartsWith(SEGMENT_2)), WAIT_MS)) { "the panel did not move on to は" }
                assertTrue("the panel closed after picking 渡し", device.hasObject(By.desc(BACK)))
                checkNotNull(device.wait(Until.findObject(By.text("渡し")), WAIT_MS)) { "渡し was not kept" }
                assertTrue("は and 日本人 stay", device.hasObject(By.text("は")) && device.hasObject(By.text("日本人")))
                tap("日本人")
                checkNotNull(device.wait(Until.findObject(By.textStartsWith("Segment 3 of")), WAIT_MS)) { "the panel did not move to 日本人" }
                // The last segment's own first candidate: the keys come back after it.
                device.findObjects(By.text("日本人")).maxBy { it.visibleBounds.top }.click()
                assertTrue("the panel stayed open after the last segment", device.wait(Until.gone(By.desc(BACK)), WAIT_MS))
                checkNotNull(device.wait(Until.findObject(By.descStartsWith(ENTER)), WAIT_MS)).click()
                assertEquals("渡しは日本人", read(scenario))
            }
        }
    }

    /**
     * PLAN §10.8 (T13-punct): with both switches on, an opening bracket and a quote type their
     * closing marks, and backspace right away removes each empty pair; with them off the same keys
     * type as they are.
     */
    @Test
    fun smartPunctuationPairsAndUnpairs() {
        inMode(Mode.ENGLISH) {
            withSettings({ it.copy(smartQuotes = true, autoPair = true) }) {
                assertEquals("(“”)", punctuate("(\"") {})
                assertEquals("()", punctuate("(\"") { key(BACKSPACE) })
                assertEquals("", punctuate("(\"") { key(BACKSPACE); key(BACKSPACE) })
            }
            withSettings({ it.copy(smartQuotes = false, autoPair = false) }) {
                assertEquals("(\"", punctuate("(\"") {})
            }
        }
    }

    /**
     * T14-toolbar-3 (PLAN §10.10): with Edit put on the bar, its panel moves the cursor, selects with
     * the arrows and cuts and pastes; hidden tools wait under More and tools on the bar do not.
     */
    @Test
    fun toolbarEditPanelSelectsCutsAndPastes() {
        inMode(Mode.ENGLISH) {
            withSettings({ it.copy(toolOrder = listOf(Tool.EDIT) + (Tool.configurable - Tool.EDIT), hiddenTools = Tool.configurable.toSet() - Tool.EDIT) }) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, 0)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                    scenario.onActivity { a -> a.findViewById<EditText>(FieldTestActivity.FIELD_ID).apply { setText("hello"); setSelection(5) } }
                    val res = instrumentation.targetContext.resources
                    val barY = q.visibleBounds.top - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.kb_pad_top) -
                        res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_height) / 2
                    val pad = res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.toolbar_pad) + res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.toolbar_button) / 2
                    // More sits at the start; with one tool on the bar, Edit sits at the end.
                    device.click(pad, barY)
                    checkNotNull(device.wait(Until.findObject(By.text(res.getString(R.string.tool_clipboard))), WAIT_MS)) { "the hidden Clipboard tool is not under More" }
                    assertFalse("The grid repeated the visible edit shortcut", device.hasObject(By.text(res.getString(R.string.panel_edit))))
                    val back = res.getString(R.string.clip_back)
                    checkNotNull(device.findObject(By.desc(back)) ?: device.findObject(By.text(back))).click()
                    checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS))
                    device.click(device.displayWidth - pad, barY)
                    checkNotNull(device.wait(Until.findObject(By.desc(EDIT_LEFT)), WAIT_MS)) { "the edit panel did not open" }
                    listOf(EDIT_SELECT, EDIT_LEFT, EDIT_LEFT, EDIT_CUT).forEach { key(it) }
                    assertEquals("hel", read(scenario))
                    listOf(EDIT_HOME, EDIT_PASTE).forEach { key(it) }
                    assertEquals("lohel", read(scenario))
                    // T14-undo (PLAN §10.8): Undo takes the paste back, Redo brings it again.
                    key(EDIT_UNDO)
                    assertEquals("hel", read(scenario))
                    key(EDIT_REDO)
                    assertEquals("lohel", read(scenario))
                }
            }
        }
    }

    /**
     * T13-app (PLAN §10.10): with "Code in this app" on, the app's ordinary text fields type plain
     * quotes and no pairs even with smart punctuation on; with it off they pair again.
     */
    @Test
    fun codeInThisAppKeepsPunctuationPlain() {
        val context = instrumentation.targetContext
        val memory = KeyboardMemory.get(context)
        inMode(Mode.ENGLISH) {
            withSettings({ it.copy(smartQuotes = true, autoPair = true) }) {
                memory.update { m -> m.withApp(context.packageName) { it.copy(code = true) } }
                try {
                    assertEquals("(\"", punctuate("(\"") {})
                } finally {
                    memory.update { m -> m.withApp(context.packageName) { it.copy(code = false) } }
                }
                assertEquals("(“”)", punctuate("(\"") {})
            }
        }
    }

    /** Opens a text field, taps [marks] on the first symbol page, runs [then] and returns the text. */
    private fun punctuate(marks: String, then: () -> Unit): String {
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, 0)
        ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
            key(SYMBOLS)
            marks.forEach { key(it.toString()) }
            then()
            device.waitForIdle()
            return read(scenario)
        }
    }

    /** Taps the key described as [desc] once it is there. */
    private fun key(desc: String) {
        checkNotNull(device.wait(Until.findObject(By.desc(desc)), WAIT_MS)) { "no key $desc" }.click()
        Thread.sleep(READ_MS)
    }

    /** Taps the first view whose text is [text] once it is there (Compose panel content). */
    private fun tap(text: String) {
        checkNotNull(device.wait(Until.findObject(By.text(text)), WAIT_MS)) { "no $text" }.click()
        device.waitForIdle()
        Thread.sleep(READ_MS)
    }

    /**
     * PLAN §8.10: one-handed mode on this screen and orientation, at the width kept for it, puts
     * the keys on the right side; back to full width they span the screen.
     */
    @Test
    fun oneHandedWidthIsKeptPerScreen() {
        val context = instrumentation.targetContext
        val config = context.resources.configuration
        val screen = Posture.screenKey(config.smallestScreenWidthDp, config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        val memory = KeyboardMemory.get(context)
        val before = memory.current.oneHanded[screen]
        fun qLeft(): Int {
            val intent = Intent(context, FieldTestActivity::class.java).putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            ActivityScenario.launch<FieldTestActivity>(intent).use {
                return checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }.visibleBounds.left
            }
        }
        try {
            memory.update { m -> m.withOneHanded(screen, OneHanded.OFF) { OneHandedMemory(OneHanded.RIGHT, 70) } }
            val narrow = qLeft()
            memory.update { m -> m.withOneHanded(screen, OneHanded.OFF) { OneHandedMemory(OneHanded.OFF, 70) } }
            val full = qLeft()
            val width = device.displayWidth
            assertTrue("one-handed q at $narrow", narrow > width * 0.25)
            assertTrue("full-width q at $full", full < width * 0.05)
        } finally {
            memory.update { m -> m.copy(oneHanded = if (before == null) m.oneHanded - screen else m.oneHanded + (screen to before)) }
        }
    }

    /**
     * PLAN §8.8: clearing the learning data while the keyboard runs closes and reopens librime,
     * and Chinese still converts afterwards.
     */
    @Test
    fun typingWorksAfterClearingLearningData() = inMode(Mode.CHINESE) {
        assertEquals("你好", typeInto(InputType.TYPE_CLASS_TEXT, 0, "nihao", expected = "你好"))
        val cleared = java.util.concurrent.CountDownLatch(1)
        instrumentation.runOnMainSync { LearningData.clear(instrumentation.targetContext) { cleared.countDown() } }
        check(cleared.await(WAIT_MS * 3, java.util.concurrent.TimeUnit.MILLISECONDS)) { "clearing did not finish" }
        assertEquals("你好", typeInto(InputType.TYPE_CLASS_TEXT, 0, "nihao", expected = "你好"))
    }

    /**
     * PLAN §8.6: the emoji panel's search types "cat" into its own query, never into the field,
     * and Enter sends the first result.
     */
    @Test
    fun emojiSearchSendsTheFirstResult() {
        val expected = Candidates.emojiSearch(runBlocking { EmojiIndex.load(instrumentation.targetContext) }, "cat").first()
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
            checkNotNull(device.wait(Until.findObject(By.descStartsWith(EMOJI)), WAIT_MS)) { "Kotomo's keys did not appear" }.click()
            checkNotNull(device.wait(Until.findObject(By.desc(SEARCH)), WAIT_MS)) { "no emoji search" }.click()
            checkNotNull(device.wait(Until.findObject(By.desc("c")), WAIT_MS)) { "the keys did not come back" }
            "cat".forEach { device.findObject(By.desc(it.toString())).click() }
            // Negative: the query stays in the keyboard.
            assertEquals("", read(scenario))
            device.findObject(By.descStartsWith(ENTER)).click()
            assertEquals(expected, read(scenario))
        }
    }

    /**
     * T16 (PLAN §10.1, §10.2): a long press on 食べます opens the fused 2D panel directly; selecting
     * `-nai` and `Plain` commits 食べない in place of the composition.
     */
    @Test
    fun japaneseFormsReplaceTheComposition() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS * 3)) { "Kotomo's keys did not appear" }.visibleBounds
                "tabemasu".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                // Long-press the first candidate directly to open the fused 2D conjugation panel.
                val dp = instrumentation.targetContext.resources.displayMetrics.density
                val y = (q.top - 32 * dp).toInt()
                device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                checkNotNull(device.wait(Until.findObject(By.text("Plain")), WAIT_MS)) { "no Plain register tab" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("食べない")), WAIT_MS)) { "食べない card missing" }.click()
                assertTrue("Selecting a form must leave the editor composing", composing(scenario))
                insertPreview()
                assertEquals("食べない", read(scenario))
                assertFalse("the form was left composing", composing(scenario))
                val again = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                device.click(firstCandidateX(again.left), (again.top - 32 * dp).toInt())
                check(device.wait(Until.hasObject(By.text("食べない")), WAIT_MS))
                assertEquals("たべます", read(scenario))
                assertTrue("Undo must restore an editable reading", composing(scenario))
                insertPreview()
                assertEquals("食べない", read(scenario))
            }
        }
    }

    /**
     * Built-in Japanese dictionary inside the fused panel: opening `行く` from long-press -> `Dict`,
     * switching readings `いく` / `ゆく` updates senses, and bookmark toggles persist across opens.
     */
    @Test
    fun japaneseDictionaryMultiReadingPitchAndBookmark() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { _ ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }.visibleBounds
                "iku".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                val dp = instrumentation.targetContext.resources.displayMetrics.density
                val y = (q.top - 32 * dp).toInt()
                device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)) { "no Dict capsule" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("ゆく")), WAIT_MS)) { "alternate reading ゆく missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.textContains("pass away")), WAIT_MS)) { "ゆく-scoped sense missing" }
                val saveBtn = device.findObject(By.desc("Save word"))
                if (saveBtn != null) {
                    saveBtn.click()
                    checkNotNull(device.wait(Until.findObject(By.desc("Remove bookmark")), WAIT_MS)) { "bookmark did not toggle on" }
                }
                checkNotNull(device.findObject(By.desc("Back"))).click()
                // The tab strip stays in place across views. Wait for the actual form content.
                check(device.wait(Until.hasObject(By.desc("Close candidate details")), WAIT_MS))
                checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)).click()
                check(device.wait(Until.hasObject(By.desc("Pronounce reading")), WAIT_MS))
                checkNotNull(device.wait(Until.findObject(By.text("ゆく")), WAIT_MS)).click()
                checkNotNull(device.wait(Until.findObject(By.desc("Remove bookmark")), WAIT_MS)) { "bookmark did not persist" }.click()
                checkNotNull(device.wait(Until.findObject(By.desc("Save word")), WAIT_MS)) { "bookmark did not toggle off" }
                checkNotNull(device.findObject(By.desc("Back"))).click()
                checkNotNull(device.wait(Until.findObject(By.desc("Close candidate details")), WAIT_MS)).click()
            }
        }
    }

    /**
     * v0.2.2 Issue 1 & 3: long-pressing a suru-noun (`勉強`) preserves the base lemma
     * without mutating the header/primary card into `〜する`, displays `Beta` indicators on
     * conjugation/patterns, and looks up the base lemma in Dictionary.
     */
    @Test
    fun japaneseSuruNounPreservesBaseLemmaAndShowsBeta() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }.visibleBounds
                "benkyou".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                val dp = instrumentation.targetContext.resources.displayMetrics.density
                val y = (q.top - 32 * dp).toInt()
                device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                checkNotNull(device.wait(Until.findObject(By.desc("Beta")), WAIT_MS)) { "Rule information missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("勉強する")), WAIT_MS)) { "勉強する alt chip missing" }
                checkNotNull(device.findObject(By.desc("Beta"))).click()
                assertTrue("勉強 card should be shown cleanly without auto-mutating", device.findObjects(By.text("勉強")).isNotEmpty())
                checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)).click()
                val context = instrumentation.targetContext
                val dictionary = By.desc(context.getString(R.string.jp_dict_speak)).pkg(context.packageName)
                check(device.wait(Until.hasObject(dictionary), WAIT_MS)) { "Dictionary did not open" }
                checkNotNull(device.wait(Until.findObject(By.text("勉強")), WAIT_MS)) { "Dictionary header did not preserve 勉強" }
                checkNotNull(device.wait(Until.findObject(By.textContains("study")), WAIT_MS)) { "Built-in definition for 勉強 missing" }
                checkNotNull(device.findObject(By.desc(context.getString(R.string.jp_dict_back)).pkg(context.packageName))).click()
                check(device.wait(Until.hasObject(By.text("Plain")), WAIT_MS)) { "Dictionary did not close" }
                insertPreview()
                assertEquals("勉強", read(scenario))
            }
        }
    }

    /**
     * v0.2.2 Issue 2: Japanese Dictionary's `AI Explain` pill follows the master `ai.enabled` switch
     * (no separate setting) and stays hidden inside sensitive (`IME_FLAG_NO_PERSONALIZED_LEARNING`
     * or password) fields even when `ai.enabled` is true.
     */
    @Test
    fun japaneseDictionaryAiExplainFollowsMasterSwitch() {
        inMode(Mode.JAPANESE) {
            val normal = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)

            withSettings({ it.copy(ai = it.ai.copy(enabled = false)) }) {
                ActivityScenario.launch<FieldTestActivity>(normal).use {
                    val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                    "benkyou".forEach { device.findObject(By.desc(it.toString())).click() }
                    Thread.sleep(READ_MS * 3)
                    val dp = instrumentation.targetContext.resources.displayMetrics.density
                    val y = (q.top - 32 * dp).toInt()
                    device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                    checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)).click()
                    checkNotNull(device.wait(Until.findObject(By.text("勉強")), WAIT_MS))
                    assertTrue(
                        "AI Explain must stay hidden while ai.enabled is false",
                        device.findObjects(By.text("AI Explain")).isEmpty(),
                    )
                }
            }

            withSettings({ it.copy(ai = it.ai.copy(enabled = true), defaultMode = Mode.JAPANESE,
                study = StudySettings(nativeLanguage = PackLang.EN)) }) {
                ActivityScenario.launch<FieldTestActivity>(normal).use {
                    val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                    "benkyou".forEach { device.findObject(By.desc(it.toString())).click() }
                    Thread.sleep(READ_MS * 3)
                    val dp = instrumentation.targetContext.resources.displayMetrics.density
                    val y = (q.top - 32 * dp).toInt()
                    device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                    checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)).click()
                    checkNotNull(device.wait(Until.findObject(By.text("AI Explain")), WAIT_MS)) {
                        "AI Explain should appear when ai.enabled is true"
                    }
                }

                val noLearn = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(
                        FieldTestActivity.EXTRA_IME_OPTIONS,
                        EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
                    )
                ActivityScenario.launch<FieldTestActivity>(noLearn).use {
                    val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                    "benkyou".forEach { device.findObject(By.desc(it.toString())).click() }
                    Thread.sleep(READ_MS * 3)
                    val dp = instrumentation.targetContext.resources.displayMetrics.density
                    val y = (q.top - 32 * dp).toInt()
                    device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                    checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)).click()
                    checkNotNull(device.wait(Until.findObject(By.text("勉強")), WAIT_MS))
                    assertTrue(
                        "AI Explain must stay hidden in IME_FLAG_NO_PERSONALIZED_LEARNING fields",
                        device.findObjects(By.text("AI Explain")).isEmpty(),
                    )
                    val context = instrumentation.targetContext
                    check(device.wait(Until.hasObject(By.textContains("study")), WAIT_MS))
                    for (label in listOf(R.string.jp_dict_bookmark_add, R.string.jp_dict_bookmark_remove,
                        R.string.study_save_sense, R.string.study_remove_sense)) {
                        assertFalse("Sensitive fields cannot change saved words", device.hasObject(By.desc(context.getString(label))))
                    }
                }
            }
        }
    }

    /** T18 returns from an explanation with the alternate reading and editable kana still in place. */
    @Test
    fun japaneseExplanationBackRestoresDictionaryAndComposition() {
        val context = instrumentation.targetContext
        inMode(Mode.JAPANESE) {
            withSettings({ it.copy(ai = it.ai.copy(enabled = true), study = StudySettings(nativeLanguage = PackLang.EN)) }) {
                val intent = Intent(context, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                    "iku".forEach { key(it.toString()) }
                    assertEquals("いく", read(scenario))
                    assertTrue(composing(scenario))
                    val x = firstCandidateX(q.left)
                    val y = (q.top - 32 * context.resources.displayMetrics.density).toInt()
                    device.swipe(x, y, x, y, 120)
                    checkNotNull(device.wait(Until.findObject(By.text("Dict")), WAIT_MS)).click()
                    checkNotNull(device.wait(Until.findObject(By.text("ゆく")), WAIT_MS)).click()
                    val sense = By.textContains("pass away")
                    assertTrue(device.wait(Until.hasObject(sense), WAIT_MS))
                    val explain = By.text(context.getString(R.string.jp_dict_ai_explain))
                    checkNotNull(device.wait(Until.findObject(explain), WAIT_MS)).click()
                    val title = By.text(context.getString(R.string.ai_explain_title))
                    assertTrue(device.wait(Until.hasObject(title), WAIT_MS))
                    instrumentation.runOnMainSync {
                        val request = checkNotNull(AiHandoff.explainRequest)
                        assertEquals("行く", request.word)
                        assertEquals("ゆく", request.reading)
                        assertEquals(context.packageName, request.app)
                    }
                    device.pressBack()
                    assertTrue(device.wait(Until.gone(title), WAIT_MS))
                    assertTrue("Expected the original dictionary after Back", device.wait(Until.hasObject(explain), WAIT_MS))
                    assertTrue(device.wait(Until.hasObject(sense), WAIT_MS))
                    assertEquals("いく", read(scenario))
                    assertTrue(composing(scenario))
                    checkNotNull(device.findObject(By.desc(context.getString(R.string.jp_dict_back)))).click()
                    checkNotNull(device.wait(Until.findObject(By.desc("Close candidate details")), WAIT_MS)).click()
                    key("a")
                    assertEquals("いくあ", read(scenario))
                    assertTrue(composing(scenario))
                }
            }
        }
    }

    /** T18 checks Back, confirmation and Undo on a real editor, supplying a synthetic result without a model. */
    @Test
    fun chineseWritingBackReplacementAndUndo() {
        val context = instrumentation.targetContext
        val source = "请明天来"
        val original = "【$source】"
        val changed = "请明天过来"
        inMode(Mode.CHINESE) {
            withSettings({ it.copy(ai = it.ai.copy(enabled = true), clipboard = it.clipboard.copy(quickPaste = false),
                toolOrder = listOf(Tool.AI) + (Tool.configurable - Tool.AI), hiddenTools = Tool.configurable.toSet() - Tool.AI) }) {
                ActivityScenario.launch<FieldTestActivity>(Intent(context, FieldTestActivity::class.java)).use { scenario ->
                    val res = context.resources
                    val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)).visibleBounds
                    val barY = q.top - res.getDimensionPixelSize(R.dimen.kb_pad_top) - res.getDimensionPixelSize(R.dimen.bar_height) / 2
                    val pad = res.getDimensionPixelSize(R.dimen.toolbar_pad) + res.getDimensionPixelSize(R.dimen.toolbar_button) / 2
                    val title = By.text(context.getString(R.string.ai_title))
                    scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setText(original) }
                    for (confirm in listOf(false, true)) {
                        scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setSelection(1, 1 + source.length) }
                        device.waitForIdle()
                        device.click(device.displayWidth - pad, barY)
                        assertTrue(device.wait(Until.hasObject(title), WAIT_MS))
                        instrumentation.runOnMainSync {
                            val request = checkNotNull(AiHandoff.request)
                            assertEquals(source, request.text)
                            assertEquals(AiLanguage.ZH_CN, request.language)
                            if (confirm) AiHandoff.confirm(request, changed)
                        }
                        device.pressBack()
                        assertTrue(device.wait(Until.gone(title), WAIT_MS))
                        assertTrue(device.wait(Until.hasObject(By.desc("q")), WAIT_MS))
                        assertEquals(if (confirm) "【$changed】" else original, read(scenario))
                    }
                    device.click(firstCandidateX(q.left), barY)
                    assertEquals(original, read(scenario))
                    assertFalse(composing(scenario))
                }
            }
        }
    }

    /**
     * Grammar Patterns two-level view: switching to `Patterns` on `習う`, filtering/selecting `～でしょう`,
     * and committing `習うでしょう` directly in place of the composition.
     */
    @Test
    fun japaneseGrammarPatternsTwoLevelCommit() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }.visibleBounds
                "narau".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                val dp = instrumentation.targetContext.resources.displayMetrics.density
                val y = (q.top - 32 * dp).toInt()
                device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                checkNotNull(device.wait(Until.findObject(By.text("Patterns")), WAIT_MS)) { "Patterns toggle missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("習うでしょう")), WAIT_MS)) { "Joined pattern missing" }.click()
                assertTrue(composing(scenario))
                insertPreview()
                assertEquals("習うでしょう", read(scenario))
                assertFalse("grammar pattern left composing", composing(scenario))
            }
        }
    }

    /**
     * Category B non-conjugable Japanese word (`天気`) opens Dictionary directly on long-press
     * without showing the conjugation/patterns toggle.
     */
    @Test
    fun japaneseNounOpensDictionaryDirectly() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }.visibleBounds
                "tenki".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                val dp = instrumentation.targetContext.resources.displayMetrics.density
                val y = (q.top - 32 * dp).toInt()
                device.swipe(firstCandidateX(q.left), y, firstCandidateX(q.left), y, 120)
                checkNotNull(device.wait(Until.findObject(By.desc("Pronounce reading")), WAIT_MS)) { "Dictionary speaker missing" }
                assertFalse("Forms | Patterns toggle should stay hidden for Category B", device.hasObject(By.text("Patterns")))
                checkNotNull(device.wait(Until.findObject(By.text("→ 中 天气")), WAIT_MS)) { "→ 中 天气 pill missing" }.click()
                assertEquals("天气", read(scenario))
            }
        }
    }

    /**
     * C4: a candidate's details (a long press) close on the next key and after a commit; they
     * stayed in the bar after Space converted or committed in Japanese mode.
     */
    @Test
    fun candidateDetailsCloseOnTheNextKey() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }.visibleBounds
                val dp = instrumentation.targetContext.resources.displayMetrics.density
                val x = firstCandidateX(q.left)
                val y = (q.top - 32 * dp).toInt()
                fun detailsAfter(key: String) {
                    device.swipe(x, y, x, y, 120)
                    checkNotNull(device.wait(Until.findObject(By.descStartsWith("とうきょうは")), WAIT_MS)) { "no details" }
                    device.findObject(By.descStartsWith(key)).click()
                    assertTrue("the details stayed after $key", device.wait(Until.gone(By.descStartsWith("とうきょうは")), WAIT_MS))
                }
                "toukyouha".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                detailsAfter(SPACE)
                detailsAfter(ENTER)
                assertFalse("Enter left the candidate uncommitted", composing(scenario))
                assertTrue(read(scenario).isNotEmpty())
            }
        }
    }

    /**
     * T16 + v0.1.8 (PLAN §10.1): Japanese typing keeps keyboard height constant (`0px` jump);
     * expanding the candidate bar opens `SegmentPanel` with its `Forms` button for single words
     * (`tabemasu` -> Honorific `召し上がります`) and multi-segment sentences (`gakkouniiku` -> Humble
     * `参ります`), preserving prefix and replacing the whole sentence.
     */
    @Test
    fun japaneseFormsSwitchRegistersAndWholeSentence() {
        inMode(Mode.JAPANESE) {
            val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            val res = instrumentation.targetContext.resources
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val baselineTop = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) {
                    "Kotomo's keys did not appear"
                }.visibleBounds.top
                "tabemasu".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                assertEquals("Japanese word shifted keyboard height", baselineTop, checkNotNull(device.findObject(By.desc("q"))).visibleBounds.top)
                val barY = baselineTop - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.kb_pad_top) -
                    res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_height) / 2
                device.click(device.displayWidth - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_expand) / 2, barY)
                checkNotNull(device.wait(Until.findObject(By.text("Forms")), WAIT_MS)) { "SegmentPanel Forms button missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("Honorific")), WAIT_MS)) { "Honorific tab missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("召し上がります")), WAIT_MS)) { "召し上がります card missing" }.click()
                insertPreview()
                assertEquals("召し上がります", read(scenario))
                assertFalse("the form was left composing", composing(scenario))
            }
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val baselineTop = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) {
                    "Kotomo's keys did not appear"
                }.visibleBounds.top
                "gakkouniiku".forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 3)
                assertEquals("Japanese sentence shifted keyboard height", baselineTop, checkNotNull(device.findObject(By.desc("q"))).visibleBounds.top)
                val barY = baselineTop - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.kb_pad_top) -
                    res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_height) / 2
                device.click(device.displayWidth - res.getDimensionPixelSize(com.yuanzhe.kotomo.R.dimen.bar_expand) / 2, barY)
                checkNotNull(device.wait(Until.findObject(By.text("Forms")), WAIT_MS)) { "Whole-sentence Forms button missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("行く")), WAIT_MS)) { "Whole-sentence header missing" }
                checkNotNull(device.wait(Until.findObject(By.text("Humble")), WAIT_MS)) { "Humble tab missing" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("参ります")), WAIT_MS)) { "参ります card missing" }.click()
                insertPreview()
                assertEquals("学校に参ります", read(scenario))
                assertFalse("the form was left composing", composing(scenario))
            }
        }
    }

    /**
     * T14-emoji-panel (PLAN §10.6): a favorite is sent from Favorites, the long-press card removes
     * it, and a kaomoji is sent from Kaomoji.
     */
    @Test
    fun emojiPanelFavoritesAndKaomoji() {
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        withSettings({ it.copy(emojiFavorites = "🍎") }) {
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                checkNotNull(device.wait(Until.findObject(By.descStartsWith(EMOJI)), WAIT_MS)) { "Kotomo's keys did not appear" }.click()
                checkNotNull(device.wait(Until.findObject(By.desc(FAVORITES)), WAIT_MS)) { "no Favorites tab" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("🍎")), WAIT_MS)) { "the favorite is not shown" }.click()
                assertEquals("🍎", read(scenario))
                // The field shows the sent emoji too: the panel's cell is the last match.
                device.findObjects(By.text("🍎")).last().longClick()
                checkNotNull(device.wait(Until.findObject(By.desc(FAVORITE_REMOVE)), WAIT_MS)) { "no favorite switch" }.click()
                Thread.sleep(READ_MS)
                assertEquals("", SettingsStore.get(instrumentation.targetContext).current.emojiFavorites)
                // The section tabs scroll: swipe them to the end, where Kaomoji is.
                val bar = device.findObject(By.desc(FAVORITES)).visibleBounds
                repeat(3) { device.swipe(device.displayWidth * 4 / 5, bar.centerY(), device.displayWidth / 5, bar.centerY(), 20) }
                checkNotNull(device.wait(Until.findObject(By.desc(KAOMOJI)), WAIT_MS)) { "no Kaomoji tab" }.click()
                checkNotNull(device.wait(Until.findObject(By.text(EmojiExtras.KAOMOJI.first())), WAIT_MS)) { "no kaomoji" }.click()
                assertEquals("🍎" + EmojiExtras.KAOMOJI.first(), read(scenario))
            }
        }
    }

    /**
     * C7 (checklist 13.2, 13.4): a long press on an emoji with skin tones (👋, from Favorites)
     * opens the tone card with its five tones; choosing one sends that tone.
     */
    @Test
    fun emojiLongPressOffersSkinTones() {
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        withSettings({ it.copy(emojiFavorites = "👋") }) {
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                checkNotNull(device.wait(Until.findObject(By.descStartsWith(EMOJI)), WAIT_MS)) { "Kotomo's keys did not appear" }.click()
                checkNotNull(device.wait(Until.findObject(By.desc(FAVORITES)), WAIT_MS)) { "no Favorites tab" }.click()
                checkNotNull(device.wait(Until.findObject(By.text("👋")), WAIT_MS)) { "the favorite is not shown" }.longClick()
                checkNotNull(device.wait(Until.findObject(By.desc(TONES)), WAIT_MS)) { "no tone card" }
                assertTrue("not every tone is offered", listOf("👋🏻", "👋🏼", "👋🏽", "👋🏾", "👋🏿").all { device.hasObject(By.text(it)) })
                device.findObject(By.text("👋🏽")).click()
                assertEquals("👋🏽", read(scenario))
            }
        }
    }

    /**
     * Commit 1 regression test: multi-line fields with `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (common in
     * messaging, notes and AI chat boxes) keep the user's Chinese mode and full-width symbols
     * instead of auto-switching to `Field.CODE` (English + forced half-width).
     */
    @Test
    fun multiLineNoSuggestionsStaysInChineseMode() {
        val context = instrumentation.targetContext
        val memory = KeyboardMemory.get(context)
        val beforeApp = memory.current.app(context.packageName)
        val multiLineNoSuggest = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        withSettings({ it.copy(defaultMode = Mode.CHINESE, chineseNineKey = false) }) {
            memory.update { m -> m.withApp(context.packageName) { AppMemory() } }
            try {
                assertEquals("你好", typeInto(multiLineNoSuggest, 0, "nihao", expected = "你好"))
                val intent = Intent(context, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, multiLineNoSuggest)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, 0)
                ActivityScenario.launch<FieldTestActivity>(intent).use {
                    checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                    key(SYMBOLS)
                    assertTrue("symbol page was forced to ASCII half-width", device.wait(Until.hasObject(By.desc("（")), WAIT_MS))
                }
            } finally {
                memory.update { m -> m.withApp(context.packageName) { beforeApp } }
            }
        }
    }

    /**
     * Commit 2 regression test: right-edge letter keys (`i` -> `8`, `o` -> `9`) commit their corner
     * default on long press, and full-width symbols on bottom row, Symbol Page 0 and Symbol Page 1
     * default to their half-width counterpart.
     */
    @Test
    fun longPressDefaultsOnRightLettersAndFullWidthSymbols() {
        withSettings({ it.copy(chineseNineKey = false, smartQuotes = false, autoPair = false) }) {
            inMode(Mode.CHINESE) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                    listOf("i", "o", "，", "。").forEach { d ->
                        checkNotNull(device.wait(Until.findObject(By.desc(d)), WAIT_MS)) { "no key $d" }.longClick()
                        Thread.sleep(READ_MS)
                    }
                    assertEquals("89,.", read(scenario))

                    key(SYMBOLS)
                    checkNotNull(device.wait(Until.findObject(By.desc("（")), WAIT_MS)) { "no full-width symbol page 0" }
                    listOf("（", "？", "；").forEach { d ->
                        checkNotNull(device.wait(Until.findObject(By.desc(d)), WAIT_MS)) { "no key $d" }.longClick()
                        Thread.sleep(READ_MS)
                    }
                    assertEquals("89,.(?;", read(scenario))

                    key(SYMBOLS)
                    checkNotNull(device.wait(Until.findObject(By.desc("【")), WAIT_MS)) { "no full-width symbol page 1" }
                    listOf("【", "「", "～", "《").forEach { d ->
                        checkNotNull(device.wait(Until.findObject(By.desc(d)), WAIT_MS)) { "no key $d" }.longClick()
                        Thread.sleep(READ_MS)
                    }
                    assertEquals("89,.(?;[[~<", read(scenario))
                }
            }
        }
    }

    /** Letter pages type full-width comma/period while symbol pages type half-width `,`/`.` in Mixed, Chinese and Japanese modes. */
    @Test
    fun symbolPageBottomPunctuationIsHalfWidthInCjkModes() {
        withSettings({ it.copy(chineseNineKey = false, japaneseFlick = false, smartQuotes = false, autoPair = false) }) {
            for ((mode, expected) in listOf(
                Mode.MIXED to "，。,.，。,.，。",
                Mode.CHINESE to "，。,.，。,.，。",
                Mode.JAPANESE to "、。,.、。,.、。",
            )) {
                val (fullComma, fullStop) = Layout.punctuation(mode)
                inMode(mode) {
                    val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                        .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                        .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                    ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                        checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                        key(fullComma); key(fullStop)
                        key(SYMBOLS)
                        checkNotNull(device.wait(Until.findObject(By.desc(",")), WAIT_MS)) { "$mode symbol page 0 missing half-width comma" }.click()
                        checkNotNull(device.findObject(By.desc("."))).click()
                        checkNotNull(device.findObject(By.desc(","))).longClick()
                        Thread.sleep(READ_MS)
                        checkNotNull(device.findObject(By.desc("."))).longClick()
                        Thread.sleep(READ_MS)
                        key(SYMBOLS)
                        checkNotNull(device.wait(Until.findObject(By.desc(",")), WAIT_MS)) { "$mode symbol page 1 missing half-width comma" }.click()
                        checkNotNull(device.findObject(By.desc("."))).click()
                        checkNotNull(device.findObject(By.desc(","))).longClick()
                        Thread.sleep(READ_MS)
                        checkNotNull(device.findObject(By.desc("."))).longClick()
                        Thread.sleep(READ_MS)
                        assertEquals("$mode punctuation mismatch", expected, read(scenario))
                    }
                }
            }
        }
    }

    /**
     * Gboard-style Shift double-tap Caps Lock:
     * - English auto-caps: single tap turns Shift off; quick double-tap locks capitals across letters;
     *   single tap unlocks.
     * - Slow second tap from Shift.OFF cancels instead of locking; quick double-tap from Shift.OFF locks.
     * - Mixed mode with `shiftSeparator` on: Caps Lock stays visible and toggleable while composing.
     */
    @Test
    fun shiftDoubleTapEntersCapsLock() {
        inMode(Mode.ENGLISH) {
            withSettings({ it.copy(englishAutoCapitalize = true) }) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    checkNotNull(device.wait(Until.findObject(By.desc("A")), WAIT_MS)) { "auto-caps did not start uppercase" }
                    val bounds = checkNotNull(device.wait(Until.findObject(By.desc(SHIFT)), WAIT_MS)) { "no Shift key" }.visibleBounds
                    val cx = bounds.centerX()
                    val cy = bounds.centerY()

                    // Single tap cancels auto-caps.
                    device.click(cx, cy)
                    assertTrue("single tap did not cancel auto-caps", device.wait(Until.hasObject(By.desc("a")), WAIT_MS))
                    assertFalse("single tap from auto-caps locked", device.hasObject(By.desc(CAPS_LOCK)))

                    // Wait past the double-tap window, then verify a slow second tap cancels instead of locking.
                    Thread.sleep(ShiftState.DOUBLE_TAP_MS + 150)
                    device.click(cx, cy)
                    assertTrue("tap did not latch Shift", device.wait(Until.hasObject(By.desc("A")), WAIT_MS))
                    Thread.sleep(ShiftState.DOUBLE_TAP_MS + 150)
                    device.click(cx, cy)
                    assertTrue("slow second tap did not cancel Shift", device.wait(Until.hasObject(By.desc("a")), WAIT_MS))
                    assertFalse("slow second tap locked capitals", device.hasObject(By.desc(CAPS_LOCK)))

                    // Quick double-tap from Shift.OFF locks capitals across multiple typed letters.
                    Thread.sleep(ShiftState.DOUBLE_TAP_MS + 150)
                    device.click(cx, cy)
                    device.click(cx, cy)
                    assertTrue("quick double-tap from OFF did not enter Caps lock", device.wait(Until.hasObject(By.desc(CAPS_LOCK)), WAIT_MS))
                    assertTrue("keyboard did not stay uppercase in Caps lock", device.wait(Until.hasObject(By.desc("A")), WAIT_MS))
                    listOf("A", "B", "C").forEach { checkNotNull(device.findObject(By.desc(it))).click() }
                    Thread.sleep(READ_MS)
                    assertTrue("Caps lock turned off while typing", device.hasObject(By.desc(CAPS_LOCK)))
                    assertEquals("ABC", read(scenario))

                    // Single tap unlocks Caps lock.
                    device.click(cx, cy)
                    assertTrue("single tap did not unlock Caps lock", device.wait(Until.hasObject(By.desc("a")), WAIT_MS))
                    assertTrue("Shift description did not return after unlocking", device.wait(Until.hasObject(By.desc(SHIFT)), WAIT_MS))
                }

                // Quick double-tap starting from auto-caps (Shift.ONCE) also enters Caps lock.
                ActivityScenario.launch<FieldTestActivity>(intent).use {
                    checkNotNull(device.wait(Until.findObject(By.desc("A")), WAIT_MS)) { "auto-caps did not start uppercase" }
                    val bounds = checkNotNull(device.wait(Until.findObject(By.desc(SHIFT)), WAIT_MS)) { "no Shift key" }.visibleBounds
                    device.click(bounds.centerX(), bounds.centerY())
                    device.click(bounds.centerX(), bounds.centerY())
                    assertTrue("quick double-tap from auto-caps did not enter Caps lock", device.wait(Until.hasObject(By.desc(CAPS_LOCK)), WAIT_MS))
                    assertTrue("keyboard not uppercase in Caps lock", device.hasObject(By.desc("A")))
                }
            }
        }

        inMode(Mode.MIXED) {
            withSettings({ it.copy(shiftSeparator = true, chineseNineKey = false) }) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    checkNotNull(device.wait(Until.findObject(By.desc("a")), WAIT_MS)) { "Mixed keys did not appear" }
                    val bounds = checkNotNull(device.wait(Until.findObject(By.desc(SHIFT)), WAIT_MS)) { "no Shift key" }.visibleBounds
                    val cx = bounds.centerX()
                    val cy = bounds.centerY()

                    device.click(cx, cy)
                    device.click(cx, cy)
                    assertTrue("Mixed mode did not enter Caps lock", device.wait(Until.hasObject(By.desc(CAPS_LOCK)), WAIT_MS))
                    checkNotNull(device.wait(Until.findObject(By.desc("A")), WAIT_MS)).click()
                    checkNotNull(device.findObject(By.desc("B"))).click()
                    Thread.sleep(READ_MS)
                    assertTrue("Caps lock was hidden by separator while composing", device.hasObject(By.desc(CAPS_LOCK)))
                    assertFalse("separator appeared during Caps lock", device.hasObject(By.desc(Layout.SEPARATOR)))
                    assertEquals("AB", read(scenario))

                    // Unlocking Caps lock mid-composition restores the syllable separator.
                    device.click(cx, cy)
                    assertTrue("separator did not return after unlocking Caps lock", device.wait(Until.hasObject(By.desc(Layout.SEPARATOR)), WAIT_MS))
                }
            }
        }
    }

    /**
     * Symbol-page audit (v0.1.7): `/`, `*`, `_`, `\`, brackets, backtick and `%` are directly
     * reachable across Mixed, Chinese, Japanese and English symbol pages, and `/` / `*` / `\` offer
     * `÷`, `×` and `/` on long press.
     */
    @Test
    fun symbolPagesTypeSlashAsteriskAndBracketsAcrossModes() {
        withSettings({ it.copy(chineseNineKey = false, japaneseFlick = false, smartQuotes = false, autoPair = false) }) {
            inMode(Mode.MIXED) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                    key(SYMBOLS)
                    checkNotNull(device.wait(Until.findObject(By.desc("/")), WAIT_MS)) { "Mixed symbol page 0 missing /" }
                    listOf("/", "*", "_").forEach(::key)
                    listOf("/", "*").forEach { d ->
                        checkNotNull(device.wait(Until.findObject(By.desc(d)), WAIT_MS)) { "no key $d" }.longClick()
                        Thread.sleep(READ_MS)
                    }
                    key(SYMBOLS)
                    checkNotNull(device.wait(Until.findObject(By.desc("\\")), WAIT_MS)) { "Mixed symbol page 1 missing \\" }
                    listOf("\\", "[", "]", "{", "}", "`", "%").forEach(::key)
                    checkNotNull(device.findObject(By.desc("\\"))).longClick()
                    Thread.sleep(READ_MS)
                    assertEquals("/*_÷×\\[]{}`%/", read(scenario))
                }
            }

            inMode(Mode.CHINESE) {
                val divided = typeInto(InputType.TYPE_CLASS_TEXT, 0, "v", expected = "3") {
                    key(SYMBOLS)
                    "6/2".forEach { key(it.toString()) }
                }
                assertEquals("3", divided)
            }

            inMode(Mode.JAPANESE) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                    key(SYMBOLS)
                    checkNotNull(device.wait(Until.findObject(By.desc("/")), WAIT_MS)) { "Japanese symbol page 0 missing /" }
                    listOf("/", "*", "_", "「", "」").forEach(::key)
                    key(SYMBOLS)
                    checkNotNull(device.wait(Until.findObject(By.desc("\\")), WAIT_MS)) { "Japanese symbol page 1 missing \\" }
                    listOf("\\", "\"", "'", "[", "]", "`").forEach(::key)
                    assertEquals("/*_「」\\\"'[]`", read(scenario))
                }
            }

            inMode(Mode.ENGLISH) {
                val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
                    .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
                    .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                    checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
                    key(SYMBOLS)
                    listOf("/", "*").forEach(::key)
                    key(SYMBOLS)
                    key("\\")
                    assertEquals("/*\\", read(scenario))
                }
            }
        }
    }

    /**
     * Runs [block] with the current app fixed to [mode] in Kotomo's memory (the quick panel's
     * "Fix this mode here"), and releases it afterwards.
     */
    private fun inMode(mode: Mode, block: () -> Unit) {
        val context = instrumentation.targetContext
        val memory = KeyboardMemory.get(context)
        val app = context.packageName
        memory.update { m -> m.withApp(app) { it.copy(pinned = mode) } }
        try {
            block()
        } finally {
            memory.update { m -> m.withApp(app) { it.copy(pinned = null) } }
        }
    }

    /** Runs [block] with [change] applied to the settings, and puts the settings back afterwards. */
    private fun withSettings(change: (Settings) -> Settings, block: () -> Unit) {
        val before = SettingsStore.get(instrumentation.targetContext).current
        changeSettings(change)
        try {
            block()
        } finally {
            changeSettings { before }
        }
    }

    /** Changes the settings and waits until the change is stored (the keyboard follows the store). */
    private fun changeSettings(change: (Settings) -> Settings) = runBlocking {
        SettingsStore.get(instrumentation.targetContext).update(change)
        Thread.sleep(READ_MS)
    }

    /** Launches a field, types [letters], holds Enter past the long-press timeout, and reads text. */
    private fun typeWithLongPressEnter(imeOptions: Int, letters: String, expected: String): String {
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, InputType.TYPE_CLASS_TEXT)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, imeOptions)
        ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
            var text = ""
            repeat(ATTEMPTS) {
                checkNotNull(device.wait(Until.findObject(By.desc(letters.first().toString())), WAIT_MS)) { "Kotomo's keys did not appear" }
                letters.forEach { device.findObject(By.desc(it.toString())).click() }
                Thread.sleep(READ_MS * 2)
                val bounds = checkNotNull(device.findObject(By.descStartsWith(ENTER))).visibleBounds
                val cx = bounds.centerX()
                val cy = bounds.centerY()
                device.swipe(cx, cy, cx, cy, 140)
                device.waitForIdle()
                text = read(scenario)
                if (text == expected) return text
                scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setText("") }
                Thread.sleep(WAIT_MS)
            }
            return text
        }
    }

    /**
     * Opens a field of the given kind, taps [letters] (then runs [afterLetters], then space unless
     * [space] is false, then Enter if [enter]) on Kotomo's keyboard and returns the field's text.
     * With [committed] set, the text only counts when the field's composition is over (true) or
     * still open (false); otherwise "" is returned.
     * Notes: the first field of a run may come up before librime has opened its data; then the
     * letters type directly, so the field is cleared and the typing repeated a few times.
     */
    private fun typeInto(
        inputType: Int, imeOptions: Int, letters: String, expected: String, space: Boolean = true, enter: Boolean = false,
        committed: Boolean? = null, afterLetters: () -> Unit = {},
    ): String {
        val intent = Intent(instrumentation.targetContext, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, inputType)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, imeOptions)
        ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
            var text = ""
            repeat(ATTEMPTS) {
                checkNotNull(device.wait(Until.findObject(By.desc(letters.first().toString())), WAIT_MS)) { "Kotomo's keys did not appear" }
                // ' is the syllable separator, in Shift's place while pinyin is composed (B1). It is
                // waited for: before librime opens its data nothing composes and the key stays Shift,
                // so the attempt types wrong and is repeated instead of failing here.
                letters.forEach {
                    if (it == '\'') device.wait(Until.findObject(By.desc(Layout.SEPARATOR)), READ_MS)?.click()
                    else device.findObject(By.desc(it.toString())).click()
                }
                Thread.sleep(READ_MS)
                afterLetters()
                if (space) device.findObject(By.descStartsWith(SPACE)).click()
                if (enter) {
                    Thread.sleep(READ_MS)
                    device.findObject(By.descStartsWith(ENTER)).click()
                }
                device.waitForIdle()
                text = read(scenario)
                if (committed != null && composing(scenario) == committed) text = ""
                if (text == expected) return text
                device.wait(Until.hasObject(By.desc(letters.first().toString())), WAIT_MS)
                scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setText("") }
                Thread.sleep(WAIT_MS)
            }
            return text
        }
    }

    /** Whether the field still holds an uncommitted composition. */
    private fun composing(scenario: ActivityScenario<FieldTestActivity>): Boolean {
        var start = -1
        scenario.onActivity { start = BaseInputConnection.getComposingSpanStart(it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text) }
        return start >= 0
    }

    /** Reads the field's text, waiting briefly for the keyboard's last commit to land. */
    private fun read(scenario: ActivityScenario<FieldTestActivity>): String {
        var text = ""
        repeat(READS) {
            Thread.sleep(READ_MS)
            scenario.onActivity { text = it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text.toString() }
        }
        return text
    }

    /** Changing the host selection invalidates a pending insert, including if the new text has the same length. */
    @Test fun movingTheCaretDiscardsWordPreview() {
        val context = instrumentation.targetContext
        inMode(Mode.JAPANESE) {
            val intent = Intent(context, FieldTestActivity::class.java).putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS * 3)).visibleBounds
                "kite".forEach { key(it.toString()) }
                assertEquals("きて", read(scenario))
                val x = firstCandidateX(q.left)
                val y = (q.top - 32 * context.resources.displayMetrics.density).toInt()
                device.swipe(x, y, x, y, 120)
                val insert = By.text(context.getString(R.string.preview_insert))
                assertTrue(device.wait(Until.hasObject(insert), WAIT_MS))
                scenario.onActivity { activity ->
                    val editor = activity.findViewById<EditText>(FieldTestActivity.FIELD_ID)
                    editor.setText("別文")
                    editor.setSelection(0)
                }
                assertTrue(device.wait(Until.gone(insert), WAIT_MS))
                assertEquals("別文", read(scenario))
                assertFalse(composing(scenario))
            }
        }
    }

    /** Checks a rotation, or an explicit foldable display override, with the editor and word panel open. */
    @Test fun rotationPreservesJapaneseInspection() {
        val context = instrumentation.targetContext
        inMode(Mode.JAPANESE) {
            val intent = Intent(context, FieldTestActivity::class.java)
                .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS * 3)).visibleBounds
                "kite".forEach { key(it.toString()) }
                assertEquals("きて", read(scenario))
                val x = firstCandidateX(q.left)
                val y = (q.top - 32 * context.resources.displayMetrics.density).toInt()
                device.swipe(x, y, x, y, 120)
                val polite = By.text(context.getString(R.string.jp_reg_polite))
                checkNotNull(device.wait(Until.findObject(polite), WAIT_MS)).click()
                val result = By.text("来てください")
                assertTrue(device.wait(Until.hasObject(result), WAIT_MS))
                val before = context.resources.configuration.screenWidthDp
                val landscape = context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
                val fold = InstrumentationRegistry.getArguments().getString("foldState")?.toIntOrNull()
                val resize = InstrumentationRegistry.getArguments().getString("resizeTo")?.takeIf { it.matches(Regex("[0-9]{3,4}x[0-9]{3,4}")) }
                val originalSize = if (resize == null) null else device.executeShellCommand("wm size")
                    .lineSequence().firstOrNull { it.startsWith("Override size: ") }?.substringAfter(": ") ?: "reset"
                val original = device.executeShellCommand("wm user-rotation").trim()
                val rotateDisplay = original == "free" || original.matches(Regex("lock [0-3]"))
                try {
                    if (resize != null) {
                        device.executeShellCommand("wm size $resize")
                    } else if (fold != null) {
                        device.executeShellCommand("cmd device_state state $fold")
                    } else if (rotateDisplay) {
                        device.executeShellCommand("wm user-rotation lock ${(device.displayRotation + 1) % 4}")
                    } else scenario.onActivity {
                        it.requestedOrientation = if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    checkResizedInspection(scenario, before, result)
                    if (fold != null || resize != null) {
                        val inner = context.resources.configuration.screenWidthDp
                        device.executeShellCommand(if (resize != null) "wm size $originalSize" else "cmd device_state state reset")
                        checkResizedInspection(scenario, inner, result)
                    }
                    insertPreview()
                    assertEquals("来てください", read(scenario))
                    assertFalse(composing(scenario))
                } finally {
                    if (resize != null) device.executeShellCommand("wm size $originalSize")
                    else if (fold != null) device.executeShellCommand("cmd device_state state reset")
                    else if (rotateDisplay) device.executeShellCommand("wm user-rotation $original")
                    device.waitForIdle()
                }
            }
        }
    }

    /** Requires a real width change and the same editable span, not merely a surviving field value. */
    private fun checkResizedInspection(scenario: ActivityScenario<FieldTestActivity>, before: Int, result: androidx.test.uiautomator.BySelector) {
        val resources = instrumentation.targetContext.resources
        val end = android.os.SystemClock.uptimeMillis() + WAIT_MS * 2
        while (resources.configuration.screenWidthDp == before && android.os.SystemClock.uptimeMillis() < end) Thread.sleep(50)
        assertTrue("The editor width did not change", resources.configuration.screenWidthDp != before)
        device.waitForIdle()
        assertTrue("The form panel was dismissed", device.wait(Until.hasObject(result), WAIT_MS))
        assertEquals("きて", read(scenario))
        assertTrue("The composing region was lost", composing(scenario))
    }

    /** Confirms the preview separately from selecting a form or joined pattern. */
    private fun insertPreview() {
        checkNotNull(device.wait(Until.findObject(By.text(instrumentation.targetContext.getString(R.string.preview_insert))), WAIT_MS)).click()
    }

    private companion object {
        val IME get() = testIme()
        /** The space key's description starts with this (R.string.key_space, English). */
        const val SPACE = "Space"
        /** The Enter key's description starts with this (R.string.key_enter, English). */
        const val ENTER = "Enter"
        /** The Emoji key's description starts with this (R.string.key_emoji, English). */
        const val EMOJI = "Emoji"
        /** The segment panel's labels (R.string.segment_whole, segment_shorter, segment_longer, candidates_collapse; English). */
        const val WHOLE = "Whole sentence"
        const val SHORTER = "Shorter"
        const val LONGER = "Longer"
        const val BACK = "Back to the keyboard"
        /** The segment panel's position line for the second segment (R.string.segment_position, English). */
        const val SEGMENT_2 = "Segment 2 of"
        /** The emoji panel's search tab (R.string.emoji_search, English). */
        const val SEARCH = "Search emoji"
        /** The emoji panel's Favorites and Kaomoji tabs and the card's switch (R.string.emoji_*, English). */
        const val FAVORITES = "Favorites"
        const val KAOMOJI = "Kaomoji"
        const val FAVORITE_REMOVE = "Remove from favorites"
        /** The tone card's description (R.string.emoji_tones, English). */
        const val TONES = "Choose a skin tone"
        /** The symbols and backspace keys' descriptions (R.string.key_symbols, key_backspace; English). */
        const val SYMBOLS = "Symbols"
        const val BACKSPACE = "Delete"
        /** The Shift and Caps lock keys' descriptions (R.string.key_shift, key_caps_lock; English). */
        const val SHIFT = "Shift"
        const val CAPS_LOCK = "Caps lock"
        /** Tool labels and edit keys (R.string.tool_*, edit_*; English). */
        const val EDIT_LEFT = "Left"
        const val EDIT_SELECT = "Select"
        const val EDIT_CUT = "Cut"
        const val EDIT_HOME = "Line start"
        const val EDIT_PASTE = "Paste"
        const val EDIT_UNDO = "Undo"
        const val EDIT_REDO = "Redo"
        const val ATTEMPTS = 3
        const val WAIT_MS = 3000L
        const val READS = 3
        const val READ_MS = 300L
        /** A11: the most swipes down the expanded list, steps per swipe, and how many candidates `yu` lists at least. */
        const val SCROLLS = 120
        const val SWIPE_STEPS = 30
        const val SCROLLED_PAST = 200
    }
}
