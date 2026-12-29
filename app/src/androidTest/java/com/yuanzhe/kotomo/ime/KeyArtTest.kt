package com.yuanzhe.kotomo.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** T14: exercises the shared preview and live keyboard views without changing the active theme. */
@RunWith(AndroidJUnit4::class)
class KeyArtTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** A press at the outer edge keeps its original key, and cancel hides the preview without typing. */
    @Test
    fun pressedOutlineDoesNotChangeTheTouchTarget() {
        instrumentation.runOnMainSync {
            val context = KeyboardColors.PreviewContext(instrumentation.targetContext, mapOf(
                R.color.kb_key_pressed to Color.MAGENTA,
                R.color.kb_accent to Color.GREEN,
            ))
            val res = context.resources
            val actions = mutableListOf<KeyAction>()
            val popups = PopupLayer(context)
            val keyboard = KeyboardView(context, popups) { action, _, _ -> actions += action }
            keyboard.haptics = false
            val width = (320 * res.displayMetrics.density).toInt()
            keyboard.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            keyboard.layout(0, 0, width, keyboard.measuredHeight)
            popups.layout(0, 0, width, keyboard.height)
            val side = res.getDimension(R.dimen.kb_side)
            val y = res.getDimension(R.dimen.kb_pad_top) + res.getDimension(R.dimen.kb_key_height) / 2
            val bitmap = Bitmap.createBitmap(width, keyboard.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            try {
                for (style in listOf(false, true)) {
                    keyboard.expressive = style
                    actions.clear()
                    for (x in listOf(side, width - side - .1f)) {
                        val down = SystemClock.uptimeMillis()
                        fun send(action: Int) {
                            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                            try {
                                keyboard.dispatchTouchEvent(event)
                            } finally {
                                event.recycle()
                            }
                        }
                        send(MotionEvent.ACTION_DOWN)
                        keyboard.draw(canvas)
                        val edge = if (x == side) 0 until width / 5 else width * 4 / 5 until width
                        assertTrue(edge.any { bitmap.getPixel(it, y.toInt()) == Color.MAGENTA })
                        bitmap.eraseColor(Color.TRANSPARENT)
                        popups.draw(canvas)
                        assertTrue(edge.any { bitmap.getPixel(it, y.toInt()) == Color.GREEN })
                        send(MotionEvent.ACTION_CANCEL)
                        bitmap.eraseColor(Color.TRANSPARENT)
                        popups.draw(canvas)
                        assertTrue((0 until width).all { bitmap.getPixel(it, y.toInt()) == Color.TRANSPARENT })
                        send(MotionEvent.ACTION_DOWN)
                        send(MotionEvent.ACTION_UP)
                    }
                    assertEquals(listOf(KeyAction.Text("q"), KeyAction.Text("p")), actions)
                }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
