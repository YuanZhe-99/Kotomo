package com.yuanzhe.kotomo.ime

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A7 (device feedback 2026-11-13): a very wide candidate (a long word with its reading) never
 * fills the whole candidate bar; the next candidate stays on screen beside it, and the long one is
 * still there to pick.
 */
@RunWith(AndroidJUnit4::class)
class CandidateBarTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val res = context.resources
    private val start = res.getDimension(R.dimen.toolbar_button)
    private val firstX = start + res.getDimension(R.dimen.bar_pad_start) * 2

    /**
     * Positive: with a long first candidate, a tap just past the most a candidate may take of the
     * row (bar_candidate_max_percent) picks the second one, which is therefore on screen.
     */
    @Test
    fun aLongCandidateLeavesRoomForTheNext() {
        assertEquals(1, pickPastTheCap(listOf(LONG, "二", "三"), listOf(LONG_READING, "", "")))
    }

    /** Negative: the shortened candidate is not dropped; a tap at the row's start picks it. */
    @Test
    fun theLongCandidateStaysPickable() {
        assertEquals(0, pick(listOf(LONG, "二", "三"), listOf(LONG_READING, "", "")) { firstX })
    }

    /** A language badge (`日`) beside a wide candidate still fits inside `bar_candidate_max_percent`. */
    @Test
    fun longCandidateWithLanguageBadgeLeavesRoomForNext() {
        assertEquals(1, pickPastTheCap(listOf(LONG, "二", "三"), listOf(LONG_READING, "", ""), listOf("日", "中", "EN")))
        assertEquals(0, pick(listOf(LONG, "二", "三"), listOf(LONG_READING, "", ""), listOf("日", "中", "EN")) { firstX })
    }

    /** T14: the leading tool and expand arrow keep their targets as words scroll past them. */
    @Test
    fun fixedButtonsAndSearchDoNotPickScrolledWords() {
        instrumentation.runOnMainSync {
            val picked = mutableListOf<Int>()
            val tools = mutableListOf<Tool>()
            var expanded = 0
            var closed = 0
            val bar = CandidateBar(context, { picked += it }, { expanded++ }, { tools += it }, onSearchTap = { closed++ })
            val width = (res.displayMetrics.density * 320).toInt()
            bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            bar.layout(0, 0, width, bar.measuredHeight)
            val idleTools = bar.shownTools
            val words = List(12) { LONG + it }
            val expandX = width - res.getDimension(R.dimen.bar_expand) / 2
            for (style in listOf(true, false)) {
                bar.expressive = style
                bar.show(words, 0)
                assertEquals(listOf(Tool.MORE), bar.shownTools)
                bar.chosen = words.lastIndex
                touch(bar, start / 2)
                touch(bar, expandX)
                assertEquals(listOf(Tool.MORE), tools)
                assertEquals(1, expanded)
                assertEquals(emptyList<Int>(), picked)
                bar.chosen = 0
                touch(bar, firstX)
                assertEquals(listOf(0), picked)
                bar.search = LONG.repeat(3)
                touch(bar, start / 2)
                touch(bar, width / 2f)
                assertEquals(1, closed)
                assertEquals(listOf(0, 0), picked)
                assertEquals(listOf(Tool.MORE), tools)
                bar.search = null
                bar.show(emptyList(), 0)
                assertEquals(idleTools, bar.shownTools)
                picked.clear()
                tools.clear()
                expanded = 0
                closed = 0
            }
        }
    }

    /** T14: moving through the More target during a swipe never opens the tool panel. */
    @Test
    fun draggingCandidatesOverMoreOnlyScrolls() {
        instrumentation.runOnMainSync {
            val picked = mutableListOf<Int>()
            val bar = CandidateBar(context, { picked += it }, { error("unexpected expand") }, { error("unexpected tool") })
            val width = (res.displayMetrics.density * 320).toInt()
            bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            bar.layout(0, 0, width, bar.measuredHeight)
            bar.show(List(12) { LONG + it }, 0)
            touch(bar, width * .55f, start / 2)
            assertEquals(emptyList<Int>(), picked)
            touch(bar, firstX)
            assertTrue(picked.single() > 0)
        }
    }

    /** T14: a refined list may keep the pressed word but cannot substitute another under a finger. */
    @Test
    fun aChangedWordIsNeverPickedOnRelease() {
        instrumentation.runOnMainSync {
            val picked = mutableListOf<Int>()
            val bar = CandidateBar(context, { picked += it }, {}, {})
            val width = (res.displayMetrics.density * 320).toInt()
            bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            bar.layout(0, 0, width, bar.measuredHeight)
            bar.show(listOf("一"), 0)
            touch(bar, firstX) { bar.show(listOf("二"), 0) }
            assertTrue(picked.isEmpty())
            // T09-R01: refinement can change the consumed range without changing a label.
            touch(bar, firstX) { bar.selectionRevision++ }
            assertTrue(picked.isEmpty())
            touch(bar, firstX) { bar.show(listOf("二", "三"), 0) }
            assertEquals(listOf(0), picked)
        }
    }

    /** Dispatches a tap or horizontal swipe along the middle of the strip. */
    private fun touch(bar: CandidateBar, x: Float, end: Float = x, whileDown: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, at: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at, bar.height / 2f, 0)
            try {
                bar.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, x)
        whileDown()
        if (x != end) send(MotionEvent.ACTION_MOVE, end)
        send(MotionEvent.ACTION_UP, end)
    }

    /** Issue #5: tapping a candidate vibrates when `candidateHaptics` is enabled and stays silent when off or expanding. */
    @Test
    fun tappingCandidateTriggersHapticsOnlyWhenEnabled() {
        val haptics = mutableListOf<Int>()
        var expanded = false
        instrumentation.runOnMainSync {
            val bar = object : CandidateBar(context, onPick = {}, onExpand = { expanded = true }, onTool = {}) {
                override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                    haptics += feedbackConstant
                    return true
                }
            }
            val width = res.displayMetrics.widthPixels
            bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            bar.layout(0, 0, width, bar.measuredHeight)
            bar.show(listOf("你好", "拟好"), 0)

            val expandX = width - res.getDimension(R.dimen.bar_expand) / 2f

            touch(bar, firstX)
            assertEquals(listOf(HapticFeedbackConstants.KEYBOARD_TAP), haptics)

            bar.candidateHaptics = false
            touch(bar, firstX)
            assertEquals(1, haptics.size)

            bar.candidateHaptics = true
            touch(bar, expandX)
            assertEquals(1, haptics.size)
            assertEquals(true, expanded)
        }
    }

    /** Taps one pill padding past the widest a candidate may be, measured from the row's start. */
    private fun pickPastTheCap(
        list: List<String>,
        readings: List<String>,
        tags: List<String> = emptyList(),
    ): Int = pick(list, readings, tags) { width ->
        val row = width - res.getDimension(R.dimen.bar_expand) - start
        start + row * res.getInteger(R.integer.bar_candidate_max_percent) / 100f + res.getDimension(R.dimen.bar_pill_pad)
    }

    /** Lays out a phone-width bar so the long word reaches the cap even when running on a tablet. */
    private fun pick(
        list: List<String>,
        readings: List<String>,
        tags: List<String> = emptyList(),
        at: (Int) -> Float,
    ): Int {
        var picked = -1
        instrumentation.runOnMainSync {
            val bar = CandidateBar(context, onPick = { picked = it }, onExpand = {}, onTool = {})
            val width = (res.displayMetrics.density * 320).toInt()
            bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            bar.layout(0, 0, width, bar.measuredHeight)
            bar.show(list, 0, readings, tags)
            touch(bar, at(width))
        }
        return picked
    }

    private companion object {
        /** The long Japanese proper noun of the feedback screenshot, and its reading. */
        const val LONG = "スモールヒル都市再生機構"
        const val LONG_READING = "すもーるひるとしさいせいきこう"
    }
}
