package com.yuanzhe.kotomo.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.backup.BackupContent
import com.yuanzhe.kotomo.backup.BackupFormat
import com.yuanzhe.kotomo.backup.BackupManifest
import com.yuanzhe.kotomo.backup.BackupModule
import com.yuanzhe.kotomo.backup.Backups
import com.yuanzhe.kotomo.backup.ModuleInfo
import com.yuanzhe.kotomo.fieldtest.FieldTestActivity
import com.yuanzhe.kotomo.settings.Settings
import com.yuanzhe.kotomo.settings.SettingsStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Permanent instrumentation regression tests for the Q11 issues reproduced on Android 16
 * (PLAN.md §9.11, `doc/en-us/platform-notes.md`):
 * - T12-C02: per-app no-learning neither uses pre-existing pins nor records choices
 * - T12-C03: backspace-restores-commit never restores across fields into a new no-learning field
 * - T12-C04: an active quick-paste strip hides upon switching to a no-learning field
 * - T09-P01: pinned prefix `ni -> 你` followed by punctuation preserves `nihao` (no lost tail)
 * - T09-P03: Japanese expanded panel uses panel index directly (independent of Mixed emoji)
 * - T09-P05: switching a Chinese 9-key composition to English keeps recoverable input
 * - T19-L03: `Backups.undo()` removes readings newly added by restore instead of merging them back
 * - T19-L04: `LearningData.clearChecked` scrubs learned data from the sealed internal undo copy
 * - T19-S02: malformed `SettingsStore.importRaw` leaves existing settings (incl. incognito) intact
 * - T10-C01 / T10-N01: `collocations.kcol` maps uncompressed from the APK and resolves `读+shu`/`种+shu`
 *
 * Notes: runs against the debug APK; covers behavior only, never device latency.
 */
@RunWith(AndroidJUnit4::class)
class Q11RegressionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val store = SettingsStore.get(context)
    private val memory = KeyboardMemory.get(context)
    private val learning = MixedLearning.get(context)
    private val backups = Backups(context)
    private lateinit var settingsBefore: Settings
    private lateinit var learnedBefore: Learned

    @Before
    fun setUp() {
        device.executeShellCommand("ime enable $IME")
        device.executeShellCommand("ime set $IME")
        device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
        settingsBefore = store.current
        learnedBefore = learning.current
        learning.update { Learned() }
        memory.update { m -> m.withApp(context.packageName) { it.copy(pinned = Mode.MIXED, incognito = false) } }
    }

    @After
    fun tearDown() = runBlocking {
        memory.update { m -> m.withApp(context.packageName) { it.copy(pinned = null, incognito = false) } }
        store.update { settingsBefore }
        learning.setEncrypted(settingsBefore.learnedEncrypted)
        learning.update { learnedBefore }
        File(context.filesDir, "backup/before-restore.kbak").delete()
        Unit
    }

    @Test
    fun perAppNoLearningIgnoresPinAndRecordsNothing() { // T12-C02
        val pin = LearnedReading("ai", "愛")
        learning.update { Learned().ranked(pin, LearnedRank.PINNED) }
        memory.update { m -> m.withApp(context.packageName) { it.copy(pinned = Mode.MIXED, incognito = true) } }
        Thread.sleep(POLL_MS)

        launchField().use { scenario ->
            tapKeys("ai")
            tapEnter()
            val aiText = readField(scenario)
            assertFalse("per-app incognito must ignore pinned 愛 (got '$aiText')", aiText == "愛")
            setFieldText(scenario, "")
            tapKeys("nihao")
            tapEnter()
            val zhText = readField(scenario)
            assertEquals("nihao must still convert in per-app incognito", "你好", zhText)
        }
        Thread.sleep(POLL_MS)
        assertFalse("per-app incognito must not record nihao", learning.current.readings.containsKey("nihao" to "你好"))
    }

    @Test
    fun backspaceRestoreDoesNotCrossIntoNewNoLearningField() { // T12-C03
        runBlocking { store.update { it.copy(backspaceRestores = true) } }
        Thread.sleep(POLL_MS)

        launchField().use { scenarioA ->
            tapKeys("nihao")
            tapEnter()
            assertEquals("你好", readField(scenarioA))
        }
        Thread.sleep(POLL_MS)

        launchField(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING).use { scenarioB ->
            setFieldText(scenarioB, "你好")
            scenarioB.onActivity {
                val et = it.findViewById<EditText>(FieldTestActivity.FIELD_ID)
                et.setSelection(et.text.length)
            }
            Thread.sleep(POLL_MS)
            checkNotNull(device.wait(Until.findObject(By.desc("Delete")), WAIT_MS)) { "Delete key missing" }.click()
            val after = readField(scenarioB)
            assertEquals("Backspace in field B must delete normally, not restore 'nihao' from field A", "你", after)
        }
    }

    @Test
    fun quickPasteHidesWhenSwitchingToNoLearningField() { // T12-C04
        runBlocking { store.update { it.copy(clipboard = it.clipboard.copy(history = true, quickPaste = true)) } }
        val code = (200000..899999).random().toString()
        launchField().use { scenarioA ->
            checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "keys missing" }
            scenarioA.onActivity {
                it.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText(null, "Verification code $code"))
            }
            checkNotNull(device.wait(Until.findObject(By.text(code)), WAIT_MS)) { "quick-paste chip did not appear" }
        }
        launchField(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING).use {
            checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "keys missing in field B" }
            Thread.sleep(POLL_MS * 2)
            assertTrue(
                "quick-paste strip leaked into no-learning field",
                device.findObject(By.text(code)) == null &&
                    device.findObject(By.desc(context.getString(R.string.quick_close))) == null,
            )
        }
    }

    @Test
    fun pinnedPrefixFollowedByPunctuationKeepsWholeWord() { // T09-P01
        val pin = LearnedReading("ni", "你")
        learning.update { Learned().ranked(pin, LearnedRank.PINNED) }
        Thread.sleep(POLL_MS)

        launchField().use { scenario ->
            tapKeys("nihao")
            Thread.sleep(POLL_MS)
            checkNotNull(device.wait(Until.findObject(By.desc("，")), WAIT_MS)) { "comma key missing" }.click()
            val text = readField(scenario)
            assertFalse("pinned prefix must not drop 'hao' before comma (got '$text')", text == "你，")
            assertEquals("你好，", text)
        }
    }

    @Test
    fun japaneseExpandedPanelIgnoresMixedEmojiOffset() { // T09-P03
        runBlocking {
            store.update {
                it.copy(
                    japanese = it.japanese.copy(emoji = false),
                    mixed = it.mixed.copy(cross = it.mixed.cross.copy(emoji = true)),
                )
            }
        }
        memory.update { m -> m.withApp(context.packageName) { it.copy(pinned = Mode.JAPANESE) } }
        Thread.sleep(POLL_MS)

        launchField().use { scenario ->
            val q = checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "keys missing" }
            tapKeys("neko")
            Thread.sleep(POLL_MS * 2)
            val res = context.resources
            val barY = q.visibleBounds.top - res.getDimensionPixelSize(R.dimen.kb_pad_top) -
                res.getDimensionPixelSize(R.dimen.bar_height) / 2
            val arrowX = device.displayWidth - res.getDimensionPixelSize(R.dimen.bar_expand) / 2
            device.click(arrowX, barY)
            checkNotNull(device.wait(Until.findObject(By.text("Whole sentence")), WAIT_MS)) { "segment panel did not open" }
            // With Japanese emoji off, no cat emoji should appear in the expanded panel even when Mixed emoji is on.
            assertTrue("cat emoji leaked into Japanese panel", device.findObject(By.textContains("🐱")) == null)
            assertTrue("cat face leaked into Japanese panel", device.findObject(By.textContains("🐈")) == null)
            val candidate = checkNotNull(device.findObject(By.text("ネコ")) ?: device.findObject(By.text("猫"))) {
                "expected Japanese candidate missing"
            }
            val label = candidate.text
            candidate.click()
            assertEquals(label, readField(scenario))
        }
    }

    @Test
    fun chineseNineKeyPreservesInputWhenSwitchingToEnglish() { // T09-P05
        runBlocking { store.update { it.copy(chineseNineKey = true) } }
        memory.update { m -> m.withApp(context.packageName) { it.copy(pinned = Mode.CHINESE) } }
        Thread.sleep(POLL_MS)

        launchField().use { scenario ->
            checkNotNull(device.wait(Until.findObject(By.desc("WXYZ")), WAIT_MS)) { "9-key WXYZ missing" }.click()
            Thread.sleep(250)
            checkNotNull(device.wait(Until.findObject(By.desc("MNO")), WAIT_MS)) { "9-key MNO missing" }.click()
            Thread.sleep(POLL_MS * 2)
            assertTrue("9-key composition should be non-empty before switching", readField(scenario).isNotEmpty())
            val abcSwitch = device.findObjects(By.desc("ABC")).maxByOrNull { it.visibleBounds.top }
            checkNotNull(abcSwitch) { "bottom-left ABC switch key missing" }.click()
            checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "did not switch to English QWERTY" }
            val after = readField(scenario)
            assertTrue("switching from 9-key to English must preserve recoverable input (got empty)", after.isNotEmpty())
        }
    }

    @Test
    fun backupUndoRemovesRestoredReadingAndClearScrubsUndoCopy() = runBlocking { // T19-L03, T19-L04
        val sentinel = "q11_secret_word_xyz"
        learning.setEncrypted(true)
        store.update { it.copy(learnedEncrypted = true) }
        learning.update { Learned() }
        Thread.sleep(POLL_MS)

        val payload = LearnedFormat.write(
            Learned().ranked(LearnedReading("qtest", sentinel), LearnedRank.PINNED, nowUtcMs = System.currentTimeMillis()),
            System.currentTimeMillis(),
        ).toByteArray(Charsets.UTF_8)
        val content = BackupContent(
            manifest = BackupManifest(
                formatVersion = BackupFormat.VERSION,
                createdUtcMs = System.currentTimeMillis(),
                appVersion = "0.2.2",
                modules = mapOf(BackupModule.LEARNED to ModuleInfo(System.currentTimeMillis(), 1, payload.size.toLong())),
            ),
            files = mapOf("learned/learned.json" to payload),
        )
        // T19-L03: restore from empty -> undo must remove the newly imported reading.
        assertEquals(setOf(BackupModule.LEARNED), backups.restore(content, setOf(BackupModule.LEARNED)))
        assertTrue(learning.current.readings.containsKey("qtest" to sentinel))
        val undoFile = File(context.filesDir, "backup/before-restore.kbak")
        assertTrue("undo file missing", undoFile.isFile)
        val header = undoFile.readBytes().copyOfRange(0, 4).toString(Charsets.US_ASCII)
        assertEquals("internal undo copy must be sealed with KUND header", "KUND", header)
        assertTrue("undo failed", backups.undo())
        assertTrue("T19-L03: undo must leave empty learned table", learning.current.readings.isEmpty())

        // T19-L04: restore over a non-empty encrypted reading, then clearChecked -> undo copy must scrub learned.
        val prior = "q11_prior_secret_987"
        learning.update { Learned().ranked(LearnedReading("qprior", prior), LearnedRank.PINNED) }
        Thread.sleep(POLL_MS)
        assertEquals(setOf(BackupModule.LEARNED), backups.restore(content, setOf(BackupModule.LEARNED)))
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        LearningData.clearChecked(context) {
            ok.set(it)
            latch.countDown()
        }
        assertTrue("clearChecked timed out", latch.await(10, TimeUnit.SECONDS))
        assertTrue("clearChecked reported failure", ok.get())
        assertTrue("in-memory learned table must be empty", learning.current.readings.isEmpty())
        if (undoFile.isFile) {
            assertFalse("plaintext prior sentinel leaked into undo file", undoFile.readBytes().toString(Charsets.UTF_8).contains(prior))
            // Even if undo is invoked after clear, the scrubbed reading must not resurrect.
            backups.undo()
            assertTrue("T19-L04: prior reading resurrected after clear + undo", learning.current.readings.isEmpty())
        }
    }

    @Test
    fun malformedSettingsImportPreservesIncognito() = runBlocking { // T19-S02
        store.update { it.copy(incognito = true) }
        withTimeout(3_000) { store.flow.first { it.incognito } }
        assertTrue(store.current.incognito)
        val bad = """{"format_version":1,"values":{"layout.height_percent":{"type":"int","value":"not_a_number"}}}"""
        assertFalse("invalid integer entry must be rejected", store.importRaw(bad))
        assertTrue("T19-S02: incognito must remain enabled after rejected import", store.current.incognito)
    }

    @Test
    fun collocationsAssetMapsFromApkAndDistinguishesHomophones() { // T10-C01, T10-N01
        val coll = context.assets.openFd(Collocations.ASSET_NAME).use { afd ->
            Collocations.open(File(context.applicationInfo.sourceDir), afd.startOffset, afd.length)
        }
        assertNotNull("collocations.kcol did not map from APK assets", coll)
        coll!!
        assertTrue("读->书 must be strong", coll.lookup("读", "书", Collocations.LANG_ZH) >= 180)
        assertTrue("种->树 must be strong", coll.lookup("种", "树", Collocations.LANG_ZH) >= 100)
        assertTrue("新聞->記者 must exist for JA", coll.lookup("新聞", "記者", Collocations.LANG_JA) >= 100)
        val next = Collocations.suggestNextWords(coll, emptyList(), "读", Collocations.LANG_ZH)
        assertTrue("T10-N01: next-word after '读' should include '书' (got $next)", "书" in next)
    }

    private fun launchField(
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        imeOptions: Int = 0,
    ): ActivityScenario<FieldTestActivity> {
        val intent = Intent(context, FieldTestActivity::class.java)
            .putExtra(FieldTestActivity.EXTRA_INPUT_TYPE, inputType)
            .putExtra(FieldTestActivity.EXTRA_IME_OPTIONS, imeOptions or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        return ActivityScenario.launch(intent)
    }

    private fun tapKeys(keys: String) {
        checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo keys did not appear" }
        for (ch in keys) {
            checkNotNull(device.findObject(By.desc(ch.toString()))) { "key '$ch' missing" }.click()
        }
    }

    private fun tapEnter() {
        Thread.sleep(POLL_MS)
        checkNotNull(device.wait(Until.findObject(By.descStartsWith("Enter")), WAIT_MS)) { "Enter key missing" }.click()
        device.waitForIdle()
    }

    private fun setFieldText(scenario: ActivityScenario<FieldTestActivity>, text: String) {
        scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setText(text) }
        Thread.sleep(250)
    }

    private fun readField(scenario: ActivityScenario<FieldTestActivity>): String {
        var text = ""
        repeat(3) {
            Thread.sleep(250)
            scenario.onActivity { text = it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text.toString() }
        }
        return text
    }

    private companion object {
        const val IME = "com.yuanzhe.kotomo/.ime.KotomoService"
        const val WAIT_MS = 5000L
        const val POLL_MS = 400L
    }
}
