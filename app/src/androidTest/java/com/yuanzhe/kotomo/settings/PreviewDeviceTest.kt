package com.yuanzhe.kotomo.settings

import android.content.Intent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import kotlin.math.abs
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the isolated example conversation, shared preview actions and real Settings editors. */
@RunWith(AndroidJUnit4::class)
class PreviewDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    /** Word practice uses the real panel, survives recreation and never opens a system input field. */
    @Test fun practiceInsertsAndUndoesOnlyTheSample() {
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, "SETUP")
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val practice = By.text(context.getString(R.string.word_practice))
            if (!device.wait(Until.hasObject(practice), 2000)) {
                device.swipe(device.displayWidth * 3 / 4, device.displayHeight * 3 / 4,
                    device.displayWidth * 3 / 4, device.displayHeight / 3, 30)
            }
            checkNotNull(device.wait(Until.findObject(practice), 3000)).click()
            checkNotNull(device.wait(Until.findObject(By.text("来て")), 3000)).longClick()
            checkNotNull(device.wait(Until.findObject(By.text(context.getString(R.string.jp_reg_polite))), 3000)).click()
            val preview = By.text("駅前に来てください")
            assertTrue(device.wait(Until.hasObject(preview), 3000))
            scenario.recreate()
            assertTrue(device.wait(Until.hasObject(preview), 3000))
            checkNotNull(device.wait(Until.findObject(By.text(context.getString(R.string.preview_insert))), 3000)).click()
            val undo = By.text(context.getString(R.string.tool_undo))
            checkNotNull(device.wait(Until.findObject(undo), 3000)).click()
            assertTrue(device.wait(Until.hasObject(By.text("駅前にkite")), 3000))
            assertTrue(device.wait(Until.hasObject(preview), 3000))
            assertFalse(device.hasObject(By.clazz("android.widget.EditText").pkg(context.packageName)))
        }
    }

    /** T14 checks that the scroll viewport ends at the docked IME, even with a keyboard preview above it. */
    @Test fun settingsEditorsAvoidTheKeyboardOnce() {
        val field = By.clazz("android.widget.EditText").pkg(context.packageName)
        for (page in listOf("SETUP", "EMOJI")) {
            val launch = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, page)
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                val scroll = By.scrollable(true).pkg(context.packageName)
                checkNotNull(device.wait(Until.findObject(scroll), 8_000L))
                // Swipe in the gutter so the isolated keyboard cannot consume the gesture.
                val pane = device.findObjects(scroll).maxBy { it.visibleBounds.width() }.visibleBounds
                val x = pane.right - pane.width() / 40
                val bottom = pane.bottom - pane.height() / 10
                val top = pane.top + pane.height() / 10
                repeat(3) { device.swipe(x, bottom, x, top, 32) }
                device.waitForIdle()
                if (page == "SETUP") {
                    lateinit var label: String
                    scenario.onActivity { label = it.getString(R.string.home_editor) }
                    checkNotNull(device.wait(Until.findObject(By.text(label)), 4_000L)) { "Missing toggle in $pane" }.click()
                    device.waitForIdle()
                    device.swipe(x, bottom, x, top, 32)
                    device.waitForIdle()
                }
                val editor = device.findObjects(field).filter { it.visibleBounds.centerX() in pane.left..pane.right }
                    .maxBy { it.visibleBounds.bottom }
                val target = editor.visibleBounds
                assertTrue("$page field $target outside $pane", !target.isEmpty && pane.contains(target))
                editor.click()
                val focused = By.clazz("android.widget.EditText").pkg(context.packageName).focused(true)
                checkNotNull(device.wait(Until.findObject(focused), 5_000L)) { "Focus failed in $page at $target" }
                device.waitForIdle()
                val bounds = checkNotNull(device.findObject(focused)) { page }.visibleBounds
                val viewport = checkNotNull(device.findObject(scroll.hasDescendant(focused))) { page }.visibleBounds
                scenario.onActivity { activity ->
                    val root = activity.window.decorView
                    val ime = checkNotNull(ViewCompat.getRootWindowInsets(root)).getInsets(WindowInsetsCompat.Type.ime())
                    assertTrue("$page requires a docked keyboard", ime.bottom > 0)
                    val edge = root.height - ime.bottom
                    assertTrue("$page editor $bounds outside the viewport", !bounds.isEmpty && viewport.contains(bounds))
                    assertTrue("$page viewport ends at ${viewport.bottom}, keyboard at $edge", abs(viewport.bottom - edge) <= 1)
                }
            }
        }
    }

    /** T14 changes the real slider and appearance while a cleared preview stays empty and unfocused. */
    @Test fun resizingAndChangingAppearanceKeepTheDraft() {
        val store = SettingsStore.get(context)
        val before = runBlocking { store.loaded.filterNotNull().first() }
        val slider = By.desc(context.getString(R.string.height_title))
        val placeholder = By.text(context.getString(R.string.preview_placeholder))
        try {
            runBlocking { store.update { it.copy(heightPercent = 100, appearance = 1) } }
            val launch = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, "LAYOUT")
            ActivityScenario.launch<MainActivity>(launch).use {
                checkNotNull(device.wait(Until.findObject(By.desc(context.getString(R.string.preview_clear))), 8_000L)).click()
                assertTrue(device.wait(Until.hasObject(placeholder), 4_000L))
                val track = checkNotNull(device.wait(Until.findObject(slider), 4_000L)).visibleBounds
                device.swipe(track.centerX(), track.centerY(), track.right - track.width() / 8, track.centerY(), 30)
                runBlocking { withTimeout(5_000L) { store.flow.first { it.heightPercent > 100 } } }
                device.waitForIdle()
                assertTrue(checkNotNull(device.findObject(slider)).visibleBounds.top > track.top)
                checkNotNull(device.findObject(By.desc(context.getString(R.string.home_dark)))).click()
                assertTrue(device.wait(Until.hasObject(By.desc(context.getString(R.string.home_light))), 4_000L))
                assertTrue(device.hasObject(placeholder))
                assertFalse(device.hasObject(By.clazz("android.widget.EditText").focused(true)))
            }
        } finally {
            runBlocking { store.update { it.copy(heightPercent = before.heightPercent, appearance = before.appearance) } }
        }
    }

    /** T14 checks a local send, draft clearing and sample reset without focusing a real editor. */
    @Test fun previewDraftIsLocalAndResettable() {
        val clear = By.desc(context.getString(R.string.preview_clear))
        val send = By.desc(context.getString(R.string.preview_send))
        val reset = By.desc(context.getString(R.string.home_reset_preview))
        val placeholder = By.text(context.getString(R.string.preview_placeholder))
        for (page in listOf("SETUP", "LAYOUT", "KEYS", "THEMES", "EMOJI")) {
            val launch = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, page)
            ActivityScenario.launch<MainActivity>(launch).use {
                checkNotNull(device.wait(Until.findObject(clear), 8_000L)) { page }.click()
                assertTrue(page, device.wait(Until.hasObject(placeholder), 4_000L))
                assertFalse(page, device.hasObject(By.clazz("android.widget.EditText").focused(true)))
                checkNotNull(device.findObject(reset)).click()
                assertTrue(page, device.wait(Until.hasObject(clear), 4_000L))
                checkNotNull(device.findObject(send)).click()
                assertTrue(page, device.wait(Until.hasObject(placeholder), 4_000L))
                assertFalse(page, device.hasObject(By.clazz("android.widget.EditText").focused(true)))
            }
        }
    }
}
