package com.yuanzhe.kotomo.ime

import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.fieldtest.FieldTestActivity
import com.yuanzhe.kotomo.settings.SettingsStore
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opens T15's no-learning field and verifies the requested mode on the keyboard itself.
 * Sensitive fields ignore per-app pins, so temporarily change the default and restore it on exit.
 */
internal fun timingField(mode: Mode, measure: (ActivityScenario<FieldTestActivity>) -> Unit) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val store = SettingsStore.get(context)
    val saved = runBlocking { withTimeout(8_000) { store.loaded.filterNotNull().first() } }
    val label = when (mode) {
        Mode.CHINESE -> R.string.space_chinese
        Mode.JAPANESE -> R.string.space_japanese
        Mode.ENGLISH -> R.string.space_english
        Mode.MIXED -> R.string.space_mixed
        Mode.PC -> error("Use a conversion mode for T15")
    }
    val changed = saved.defaultMode != mode || mode in saved.hiddenModes
    try {
        runBlocking {
            if (changed) store.update { it.copy(defaultMode = mode, hiddenModes = it.hiddenModes - mode) }
            withTimeout(8_000) { store.flow.first { it.usable(null) == mode } }
        }
        val intent = Intent(context, FieldTestActivity::class.java).putExtra(
            FieldTestActivity.EXTRA_IME_OPTIONS, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
        )
        ActivityScenario.launch<FieldTestActivity>(intent).use { scenario ->
            val space = context.getString(R.string.key_space, context.getString(label))
            check(UiDevice.getInstance(instrumentation).wait(Until.hasObject(By.desc(space)), 8_000) == true) {
                "Kotomo did not present the requested mode"
            }
            measure(scenario)
        }
    } finally {
        if (changed) runBlocking { store.update { it.copy(defaultMode = saved.defaultMode, hiddenModes = saved.hiddenModes) } }
    }
}

/**
 * T15 (PLAN §13.4): measures key typed → candidates drawn and the engine's work per key while
 * typing through Kotomo's keys in each mode, with the diagnostics page's own probes ([Probe]).
 *
 * Notes: an emulator's numbers describe the emulator (software rendering, a shared host), never a
 * device's latency; they are reported as instrumentation status (`kotomo.latency.*`, timings only,
 * nothing typed). The test requires the requested mode to be visible and samples to be taken.
 */
@RunWith(AndroidJUnit4::class)
class LatencyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    /** Selects the installed test keyboard and allows on-screen keys with hardware attached. */
    @Before
    fun selectKotomo() {
        device.executeShellCommand("ime enable $IME")
        device.executeShellCommand("ime set $IME")
        device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
    }

    /** T15 measures Chinese touch input. */
    @Test
    fun chinese() = measure(Mode.CHINESE, listOf("nihaoshijie", "womenyiqiqu", "jintiantianqihenhao"))

    /** T15 measures Japanese touch input. */
    @Test
    fun japanese() = measure(Mode.JAPANESE, listOf("watashiha", "kyouhaiitenki", "arigatou"))

    /** T15 measures Mixed touch input. */
    @Test
    fun mixed() = measure(Mode.MIXED, listOf("chidainikainiikou", "coffeeganomitai", "nihaosakura"))

    /** T15 measures English touch input. */
    @Test
    fun english() = measure(Mode.ENGLISH, listOf("hello", "keyboard", "tomorrow"))

    /** Types [words] [ROUNDS] times in [mode], ending each composition and reporting the probes. */
    private fun measure(mode: Mode, words: List<String>) {
        timingField(mode) { scenario ->
            checkNotNull(device.wait(Until.findObject(By.desc("q")), WAIT_MS)) { "Kotomo's keys did not appear" }
            Thread.sleep(SETTLE_MS)
            // Count from the first key after the initial keyboard display.
            instrumentation.runOnMainSync {
                Probe.candidateDraw.clear()
                Probe.engineWork.clear()
                Probe.engineQueue.clear()
                Probe.refinement.clear()
                Probe.superseded.clear()
            }
            val keys = "abcdefghijklmnopqrstuvwxyz".associateWith { c -> checkNotNull(device.findObject(By.desc(c.toString()))).visibleCenter }
            val enter = instrumentation.targetContext.getString(R.string.key_enter)
            val finish = checkNotNull(device.findObject(By.desc(enter))).visibleCenter
            repeat(ROUNDS) {
                for (w in words) {
                    for (c in w) {
                        val p = keys.getValue(c)
                        device.click(p.x, p.y)
                        Thread.sleep(KEY_MS)
                    }
                    device.click(finish.x, finish.y)
                    Thread.sleep(KEY_MS * 2)
                }
                scenario.onActivity { it.findViewById<EditText>(FieldTestActivity.FIELD_ID).setText("") }
            }
            Thread.sleep(SETTLE_MS)
            val report = Bundle()
            instrumentation.runOnMainSync {
                /** Reports actual sample counts and nearest-rank percentiles in milliseconds. */
                fun put(name: String, s: LatencyStats) {
                    report.putString("kotomo.latency.${mode.name.lowercase()}.$name", "n=${s.count} p50=${s.percentile(50)} p95=${s.percentile(95)} p99=${s.percentile(99)} max=${s.percentile(100)}")
                }
                put("candidates", Probe.candidateDraw)
                put("engine", Probe.engineWork)
                if (mode == Mode.MIXED) {
                    put("queue", Probe.engineQueue)
                    put("refine", Probe.refinement)
                    put("superseded", Probe.superseded)
                }
                report.putString("kotomo.latency.cold_start_ms", Probe.coldStartMs.toString())
                report.putString("kotomo.latency.pss_kb", Probe.pssKb.toString())
            }
            instrumentation.sendStatus(0, report)
            var n = 0
            instrumentation.runOnMainSync { n = Probe.candidateDraw.count }
            assertTrue("no candidate timings were taken", n > 0)
        }
    }

    private companion object {
        val IME get() = testIme()
        const val WAIT_MS = 8000L
        const val SETTLE_MS = 2000L
        /** Between keys: about a fast typist's pace. */
        const val KEY_MS = 150L
        const val ROUNDS = 4
    }
}
