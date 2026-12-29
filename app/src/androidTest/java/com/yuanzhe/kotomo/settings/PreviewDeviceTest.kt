package com.yuanzhe.kotomo.settings

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the isolated example conversation and the same draft actions on the four preview pages. */
@RunWith(AndroidJUnit4::class)
class PreviewDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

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
