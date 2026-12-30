package com.yuanzhe.kotomo.ime

import android.content.Intent
import android.os.SystemClock
import android.view.WindowManager
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.fieldtest.FieldTestActivity
import com.yuanzhe.kotomo.settings.SettingsStore
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real toolbar, selection and view lifecycle with local synthetic text only. */
@RunWith(AndroidJUnit4::class)
class PanelDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val settings = SettingsStore.get(context)
    private val res = context.resources

    /** Resolves an action from its native accessibility node, without reading the editor tree. */
    private fun find(selector: BySelector) = checkNotNull(device.wait(Until.findObject(selector), 8_000)) { "Missing panel action $selector" }

    /** Waits for the label or its icon-only equivalent after the current frame settles. */
    private fun control(id: Int): androidx.test.uiautomator.UiObject2 {
        val name = res.getString(id)
        val end = SystemClock.uptimeMillis() + 8_000
        do {
            device.findObject(By.text(name))?.let { return it }
            device.findObject(By.desc(name))?.let { return it }
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < end)
        error("Missing panel action ${res.getResourceEntryName(id)}")
    }

    /** Uses a single visible shortcut and disables clip capture before selecting the test keyboard. */
    private fun field(shortcut: Tool, exercise: (ActivityScenario<FieldTestActivity>, Int, Int) -> Unit) {
        val before = runBlocking { settings.loaded.filterNotNull().first() }
        val original = device.executeShellCommand("settings get secure default_input_method").trim()
        val hardware = device.executeShellCommand("settings get secure show_ime_with_hard_keyboard").trim()
        val ime = testIme()
        try {
            runBlocking {
                settings.update { it.copy(ai = it.ai.copy(enabled = true), incognito = false,
                    clipboard = it.clipboard.copy(history = false, quickPaste = false),
                    hiddenTools = Tool.configurable.toSet() - shortcut) }
            }
            device.executeShellCommand("ime enable $ime")
            device.executeShellCommand("ime set $ime")
            device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
            ActivityScenario.launch<FieldTestActivity>(Intent(context, FieldTestActivity::class.java)).use { scenario ->
                scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                device.waitForIdle()
                val q = find(By.desc("q")).visibleBounds
                val inset = res.getDimensionPixelSize(R.dimen.toolbar_pad) + res.getDimensionPixelSize(R.dimen.toolbar_button) / 2
                val y = q.top - res.getDimensionPixelSize(R.dimen.kb_pad_top) - res.getDimensionPixelSize(R.dimen.bar_height) / 2
                exercise(scenario, inset, y)
            }
        } finally {
            if (original != ime && '/' in original) device.executeShellCommand("ime set $original")
            if (hardware == "null") device.executeShellCommand("settings delete secure show_ime_with_hard_keyboard")
            else device.executeShellCommand("settings put secure show_ime_with_hard_keyboard $hardware")
            runBlocking { settings.update { before } }
        }
    }

    /** T21 requires an actual width transition and always restores the preceding device state. */
    private fun changeDisplay(check: () -> Unit) {
        val args = InstrumentationRegistry.getArguments()
        val fold = args.getString("foldState")?.toIntOrNull()
        val size = args.getString("resizeTo")?.takeIf { it.matches(Regex("[0-9]{3,4}x[0-9]{3,4}")) }
        val original = device.executeShellCommand("wm user-rotation").trim()
        val originalSize = device.executeShellCommand("wm size").lineSequence().firstOrNull { it.startsWith("Override size: ") }
            ?.substringAfter(": ") ?: "reset"
        val (change, restore) = when {
            size != null -> "wm size $size" to "wm size $originalSize"
            fold != null -> "cmd device_state state $fold" to "cmd device_state state reset"
            else -> "wm user-rotation lock ${(device.displayRotation + 1) % 4}" to "wm user-rotation $original"
        }
        val before = res.configuration.screenWidthDp
        try {
            device.executeShellCommand(change)
            awaitWidth { it != before }
            check()
        } finally {
            device.executeShellCommand(restore)
            if (size != null || fold != null || original.startsWith("lock")) awaitWidth { it == before }
        }
        check()
    }

    /** Waits for the editor and keyboard to settle after a real system configuration change. */
    private fun awaitWidth(matches: (Int) -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (!matches(res.configuration.screenWidthDp) && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
        assertTrue("Expected another window width", matches(res.configuration.screenWidthDp))
        device.waitForIdle()
    }

    /** T18/T21 keeps the corrected language pair on both displays, without a model download or edit. */
    @Test fun translationDirectionSurvivesResize() = field(Tool.TRANSLATE) { scenario, inset, y ->
        scenario.onActivity {
            it.findViewById<EditText>(FieldTestActivity.FIELD_ID).apply { setText("hello world"); setSelection(length()) }
        }
        device.waitForIdle()
        device.click(device.displayWidth - inset, y)
        val swap = By.desc(res.getString(R.string.panel_swap))
        find(swap).click()
        val target = By.desc(res.getString(R.string.translate_to) + " " + res.getString(R.string.ai_lang_english))
        find(target)
        device.waitForIdle()
        find(target).click()
        control(R.string.translate_to)
        control(R.string.ai_lang_japanese).click()
        val corrected = By.desc(res.getString(R.string.translate_to) + " " + res.getString(R.string.ai_lang_japanese))
        find(corrected)
        changeDisplay {
            find(corrected)
            scenario.onActivity { assertEquals("hello world", it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text.toString()) }
        }
        control(R.string.clip_back).click()
        find(By.desc("q"))
        assertFalse(device.hasObject(swap))
    }

    /** T18 discards the preview as soon as the user moves the selection to another range. */
    @Test fun selectionChangeDismissesTranslation() = field(Tool.TRANSLATE) { scenario, inset, y ->
        scenario.onActivity {
            it.findViewById<EditText>(FieldTestActivity.FIELD_ID).apply { setText("hello world"); setSelection(0, 5) }
        }
        device.waitForIdle()
        device.click(device.displayWidth - inset, y)
        val swap = By.desc(res.getString(R.string.panel_swap))
        find(swap)
        scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setSelection(6, 11) }
        assertTrue(device.wait(Until.gone(swap), 5_000))
        find(By.desc("q"))
        scenario.onActivity { assertEquals("hello world", it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text.toString()) }
    }

    /** T12/T21 retains the app section when switching between the tabbed and two-pane settings. */
    @Test fun moreRetainsAppRules() = field(Tool.CLIPBOARD) { _, inset, y ->
        device.click(inset, y)
        device.waitForIdle()
        control(R.string.panel_app).click()
        control(R.string.pin_title)
        changeDisplay { control(R.string.pin_title) }
        control(R.string.clip_back).click()
        find(By.desc("q"))
    }

    /** CLIP-35 keeps paused history explicit and never offers app exceptions while recording is off. */
    @Test fun clipboardPrivacyFollowsTheField() = field(Tool.CLIPBOARD) { _, inset, y ->
        device.click(device.displayWidth - inset, y)
        control(R.string.panel_paused).click()
        control(R.string.panel_privacy)
        assertFalse(device.hasObject(By.text(res.getString(R.string.clip_app_exclude))))
        changeDisplay { control(R.string.panel_privacy) }
        control(R.string.panel_close).click()
        control(R.string.clip_back).click()
        find(By.desc("q"))
    }
}
