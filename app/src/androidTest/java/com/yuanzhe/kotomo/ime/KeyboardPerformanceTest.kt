package com.yuanzhe.kotomo.ime

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.fieldtest.FieldTestActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** T15 measures actual keyboard visibility, process memory and Mixed candidate draws on request. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class KeyboardPerformanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** Runs 100 visibility cycles and synthetic typing, optionally repeating typing for 30 minutes. */
    @Test
    fun visibilityAndTyping() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Enable with -e keyboardPerformance true", args.getString("keyboardPerformance") == "true")
        val active = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        check(active?.substringBefore('/') == context.packageName) { "Select the tested Kotomo keyboard first" }
        timingField(Mode.MIXED) { scenario ->
            val animation = ImeAnimation()
            scenario.onActivity { activity ->
                // Insets requests do not count as user activity during the 100 visibility cycles.
                val field = activity.findViewById<EditText>(FieldTestActivity.FIELD_ID)
                field.keepScreenOn = true
                field.setWindowInsetsAnimationCallback(animation)
            }
            val show = LatencyStats()
            val hide = LatencyStats()
            visibility(scenario, animation, false)
            val idle = Debug.getPss()
            val shown = mutableListOf<Long>()
            val hidden = mutableListOf<Long>()
            repeat(100) { index ->
                val sample = index == 0 || (index + 1) % 25 == 0
                show.add(visibility(scenario, animation, true))
                if (sample) shown += Debug.getPss()
                hide.add(visibility(scenario, animation, false))
                if (sample) hidden += Debug.getPss()
            }
            var cold: Long? = null
            instrumentation.runOnMainSync { cold = Probe.coldStartMs }
            status("visibility", "first_draw_ms=$cold count/p50/p95/p99_ms show=${show.summary()} hide=${hide.summary()} " +
                "idle_kib=$idle shown_kib=$shown hidden_kib=$hidden")
            visibility(scenario, animation, true)
            replay(scenario, args.getString("longReplay") == "true")
            visibility(scenario, animation, false)
            status("after", "hidden_kib=${Debug.getPss()}")
        }
    }

    /** Tracks IME animation on the editor thread so a new request cannot reverse a pending one. */
    private class ImeAnimation : WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
        private val pending = mutableSetOf<WindowInsetsAnimation>()
        val settled get() = pending.isEmpty()

        /** Marks the transition before the editor receives its target insets. */
        override fun onPrepare(animation: WindowInsetsAnimation) {
            if (animation.typeMask and WindowInsets.Type.ime() != 0) pending += animation
        }

        /** Leaves the editor's normal insets unchanged. */
        override fun onProgress(insets: WindowInsets, runningAnimations: MutableList<WindowInsetsAnimation>) = insets

        /** Allows the next transition after the last active animation finishes. */
        override fun onEnd(animation: WindowInsetsAnimation) {
            pending -= animation
        }
    }

    /** Times an insets request through the editor observing its settled visibility. */
    private fun visibility(scenario: ActivityScenario<FieldTestActivity>, animation: ImeAnimation, visible: Boolean): Long {
        val start = SystemClock.elapsedRealtime()
        val ime = WindowInsets.Type.ime()
        scenario.onActivity { activity ->
            val controller = checkNotNull(activity.window.insetsController)
            if (visible) controller.show(ime) else controller.hide(ime)
        }
        var reached = false
        do {
            Thread.sleep(16)
            scenario.onActivity { activity ->
                val insets = activity.window.decorView.rootWindowInsets
                reached = animation.settled && insets?.isVisible(ime) == visible
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            if (reached) return elapsed
            check(elapsed < 8_000) { "Timed out waiting for IME visibility=$visible" }
        } while (true)
    }

    /** Replays genuine taps, separating typing and deletion by the resulting number of letters. */
    private fun replay(scenario: ActivityScenario<FieldTestActivity>, long: Boolean) {
        val device = UiDevice.getInstance(instrumentation)
        val input = PERFORMANCE_PINYIN
        val keys = input.toSet().associateWith { checkNotNull(device.findObject(By.desc(it.toString()))).visibleCenter }
        val delete = checkNotNull(device.findObject(By.desc(context.getString(R.string.key_backspace)))).visibleCenter
        val start = SystemClock.elapsedRealtime()
        var rounds = 0
        var nextSample = start
        do {
            for (range in listOf(1..15, 16..30, 31..input.length, input.lastIndex downTo 31, 30 downTo 16, 15 downTo 1)) {
                val typing = range.step > 0
                if (rounds == 0) instrumentation.runOnMainSync {
                    Probe.candidateDraw.clear()
                    Probe.engineWork.clear()
                    Probe.engineQueue.clear()
                    Probe.refinement.clear()
                    Probe.superseded.clear()
                }
                for (length in range) {
                    scenario.onActivity { check(it.hasWindowFocus()) { "Test editor lost focus" } }
                    val p = if (typing) keys.getValue(input[length - 1]) else delete
                    check(device.click(p.x, p.y))
                    Thread.sleep(80)
                }
                settle(scenario)
                scenario.onActivity {
                    val field = it.findViewById<EditText>(FieldTestActivity.FIELD_ID)
                    check(field.text.toString() == input.take(range.last)) { "Composition mismatch at length ${range.last}" }
                }
                if (rounds == 0) reportDraws(range)
                if (range.last == input.length && SystemClock.elapsedRealtime() >= nextSample) {
                    val now = SystemClock.elapsedRealtime()
                    status("active", "elapsed_ms=${now - start} composing_kib=${Debug.getPss()}")
                    nextSample = now + 60_000
                }
            }
            check(device.click(delete.x, delete.y))
            settle(scenario)
            scenario.onActivity { check(it.findViewById<EditText>(FieldTestActivity.FIELD_ID).text.isEmpty()) }
            rounds++
        } while (long && SystemClock.elapsedRealtime() - start < 30 * 60_000L)
        status("replay", "rounds=$rounds elapsed_ms=${SystemClock.elapsedRealtime() - start} visible_kib=${Debug.getPss()}")
    }

    /** Drains initial work and the refinement it posts, then lets pending draws reach the screen. */
    private fun settle(scenario: ActivityScenario<FieldTestActivity>) {
        val frames = CountDownLatch(1)
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            val worker = EngineSession.worker
            worker.post { worker.post { view.postOnAnimation { view.postOnAnimation { frames.countDown() } } } }
        }
        check(frames.await(8, TimeUnit.SECONDS)) { "Timed out draining keyboard updates" }
    }

    /** Captures probe counts on their owning thread and excludes empty draw or queue runs. */
    private fun reportDraws(range: IntProgression) {
        var line = ""
        var sampled = false
        instrumentation.runOnMainSync {
            line = "length=${range.first}..${range.last} attempts=${range.count()} count/p50/p95/p99_ms " +
                "draw=${Probe.candidateDraw.summary()} engine=${Probe.engineWork.summary()} queue=${Probe.engineQueue.summary()} " +
                "refine=${Probe.refinement.summary()} superseded=${Probe.superseded.summary()}"
            sampled = Probe.candidateDraw.count > 0 && Probe.engineQueue.count > 0 && Probe.engineWork.count > 0
        }
        status("draw", line)
        check(sampled) { "Missing Mixed timing samples" }
    }

    /** Summarizes numeric observations only, retaining null percentiles for empty series. */
    private fun LatencyStats.summary() = "$count/${percentile(50)}/${percentile(95)}/${percentile(99)}"

    /** Sends instrumentation status without writing device logs. */
    private fun status(name: String, metrics: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("kotomo.$name", metrics) })
    }
}
