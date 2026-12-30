package com.yuanzhe.kotomo.ime

import androidx.core.content.res.ResourcesCompat
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.withClip
import com.yuanzhe.kotomo.R

/**
 * Draws the row above the keys: candidates while composing, otherwise the toolbar, or a short
 * status [hint].
 *
 * Notes: main thread. As in the design, the first candidate is a highlighted pill (what space
 * commits), the others plain. Only the words scroll between More and the expand arrow. Emoji
 * search replaces More with its query. No candidate takes more than `bar_candidate_max_percent` of
 * the row (A7, device feedback 2026-11-13): a longer one loses its reading first, then the end of
 * its text, so the next candidate always shows beside it. When [show] carries a touch time, the next onDraw records
 * press → candidates drawn in [Probe.candidateDraw].
 */
@SuppressLint("ViewConstructor")
open class CandidateBar(
    context: Context,
    private val onPick: (index: Int) -> Unit,
    private val onExpand: () -> Unit,
    private val onTool: (Tool) -> Unit,
    /** Receives a long press on candidate n (show its details). */
    private val onLongPick: (index: Int) -> Unit = {},
    /** Receives a tap on the emoji search's query (leave the search). */
    private val onSearchTap: () -> Unit = {},
) : View(context) {

    private val res = context.resources
    private val barHeight = res.getDimensionPixelSize(R.dimen.bar_height)
    private val padStart = res.getDimension(R.dimen.bar_pad_start)
    private val pillHeight = res.getDimension(R.dimen.bar_pill_height)
    private val padFirst = res.getDimension(R.dimen.bar_pill_pad_first)
    private val pad = res.getDimension(R.dimen.bar_pill_pad)
    private val expandWidth = res.getDimension(R.dimen.bar_expand)
    private val toolbarPad = res.getDimension(R.dimen.toolbar_pad)
    private val toolButton = res.getDimension(R.dimen.toolbar_button)
    private val moreSize = res.getDimension(R.dimen.toolbar_more_size)
    private val moreRadius = res.getDimension(R.dimen.toolbar_more_radius)
    private val iconSize = res.getDimensionPixelSize(R.dimen.kb_icon)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.kb_expressive_bar_text)
        color = KeyboardColors.color(context, R.color.kb_ink)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val firstPaint = Paint(textPaint).apply {
        color = KeyboardColors.color(context, R.color.kb_on_accent_container)
        isFakeBoldText = true
    }
    private val hintPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.bar_hint_text)
        color = KeyboardColors.color(context, R.color.kb_ink_secondary)
    }
    private val tagGap = res.getDimension(R.dimen.bar_lang_gap)
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.bar_lang_text)
        color = KeyboardColors.color(context, R.color.kb_ink_secondary)
    }
    private val firstTagPaint = Paint(tagPaint).apply {
        color = KeyboardColors.color(context, R.color.kb_on_accent_container)
        alpha = 190
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KeyboardColors.color(context, R.color.kb_accent_container) }
    private val inkColor = KeyboardColors.color(context, R.color.kb_ink)
    private val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = hintPaint.color
        alpha = 48
        strokeWidth = res.getDimension(R.dimen.bar_divider_width)
    }
    private val morePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KeyboardColors.color(context, R.color.kb_key_function) }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KeyboardColors.color(context, R.color.kb_key_pressed) }
    private val pressedRadius = res.getDimension(R.dimen.kb_key_radius)
    private val readingPaint = android.text.TextPaint(hintPaint).apply {
        textSize = minOf(res.getDimension(R.dimen.kb_expressive_bar_reading), pillHeight * .30f)
    }
    private val firstReading = Paint(readingPaint).apply { color = firstPaint.color }
    private val stackReading get() = textPaint.fontSpacing + readingPaint.fontSpacing <= pillHeight

    /** Applies the More shape and candidate typography without changing the bar's height. */
    var expressive = true
        set(value) {
            if (field == value) return
            field = value
            textPaint.textSize = res.getDimension(if (value) R.dimen.kb_expressive_bar_text else R.dimen.bar_text)
            firstPaint.textSize = textPaint.textSize
            readingPaint.textSize = minOf(res.getDimension(if (value) R.dimen.kb_expressive_bar_reading else R.dimen.bar_reading_text), pillHeight * .30f)
            firstReading.textSize = readingPaint.textSize
            measure()
            invalidate()
        }

    private fun icon(id: Int) = ResourcesCompat.getDrawable(context.resources, id, context.theme)!!.mutate().apply { setTint(inkColor) }
    private val expandIcon = icon(R.drawable.art_down)
    private val collapseIcon = icon(R.drawable.art_up)
    private val searchIcon = icon(R.drawable.art_search)
    private val searchPrompt = res.getString(R.string.emoji_search_prompt)
    private val toolIcons = HashMap<Tool, android.graphics.drawable.Drawable>()

    /**
     * The tools the person put on the toolbar, in order, after More (PLAN §10.10); the bar shows
     * as many as fit ([shownTools]) and the rest wait under More.
     */
    var tools: List<Tool> = Tool.configurable.filter { it !in Tool.offBar }
        set(value) {
            field = value
            invalidate()
        }

    /** Lists visible tools, so More can offer all the tools displaced by the candidate strip. */
    val shownTools: List<Tool>
        get() {
            if (search != null) return emptyList()
            if (candidates.isNotEmpty()) return listOf(Tool.MORE)
            val room = if (width == 0) Int.MAX_VALUE else ((width - toolbarPad * 2) / toolButton).toInt().coerceAtLeast(2)
            return (listOf(Tool.MORE) + tools).take(room - slotsBefore)
        }

    /**
     * Whether autofill suggestions the person put aside wait behind a key at the toolbar's start
     * (A5): a tap on it brings them back ([onAutofill]).
     */
    var autofillWaiting = false
        set(value) {
            field = value
            invalidate()
        }

    /** Receives a tap on the toolbar's autofill key. */
    var onAutofill: (() -> Unit)? = null
    private val autofillIcon = icon(R.drawable.ic_tool_autofill)

    /** The toolbar slots before More: the autofill key, or none. */
    private val slotsBefore get() = if (autofillWaiting) 1 else 0

    private var candidates = emptyList<String>()
    /** Cancels an in-flight tap when refinement changes the action behind unchanged text. */
    internal var selectionRevision: Long = 0
        set(value) {
            if (value != field) cancelTouch()
            field = value
        }
    /** A short note drawn after a candidate (a Japanese reading), by index; "" or missing for none. */
    private var notes = emptyList<String>()
    /** A short language badge drawn beside a Mixed candidate (`中` / `EN` / `日`), by index. */
    private var tags = emptyList<String>()
    /** What is drawn of each candidate, its note and its badge, shortened to the widest allowed cell. */
    private var shownText = emptyList<CharSequence>()
    private var shownNote = emptyList<CharSequence>()
    private var shownTag = emptyList<String>()
    private val maxPercent = res.getInteger(R.integer.bar_candidate_max_percent)
    /** Left edges of the candidates in content coordinates, plus the end of the last one. */
    private var bounds = FloatArray(1)
    private var scroll = 0f
    private var pendingProbe = 0L
    private val box = RectF()

    /** A short status line shown in place of the toolbar when there are no candidates, or null. */
    var hint: String? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Haptic feedback when tapping a candidate pill (`keys.candidate_haptics`, Issue #5). */
    var candidateHaptics = true

    /** Whether an expanded candidate or segment panel is open in the keyboard's place. */
    var expanded = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Called whenever [show] receives a new candidate list (so external details bars close). */
    var onListChanged: (() -> Unit)? = null

    /**
     * The emoji search's query while the keys type into it (PLAN §8.6): drawn with a magnifier
     * before the results ("" shows the prompt); null when not searching. A tap on it leaves the
     * search ([onSearchTap]).
     */
    var search: String? = null
        set(value) {
            if (field == value) return
            cancelTouch()
            field = value
            if (value == null) shownQuery = ""
            measure()
            invalidate()
        }

    private var shownQuery: CharSequence = ""

    /** Reserves a fixed leading button or a bounded search query so results always have room. */
    private fun listStart(): Float {
        val q = search ?: return toolButton
        val paint = if (q.isEmpty()) hintPaint else textPaint
        val inset = padStart + iconSize + pad * 2
        val limit = if (candidates.isEmpty()) width.toFloat() else listEnd / 2
        shownQuery = android.text.TextUtils.ellipsize(q.ifEmpty { searchPrompt }, paint, (limit - inset).coerceAtLeast(0f), android.text.TextUtils.TruncateAt.END)
        return inset + paint.measureText(shownQuery, 0, shownQuery.length)
    }

    /**
     * The candidate the space key chose (`<mode>.space` = next), drawn as the pill in place of
     * the first one and scrolled into view; null for none. A new list clears it.
     */
    var chosen: Int? = null
        set(value) {
            field = value
            revealChoice()
            invalidate()
        }

    /** Keeps a choice visible when its bounds change or Space cycles back to the beginning. */
    private fun revealChoice() {
        val index = chosen ?: return
        if (index !in candidates.indices || width <= 0) return
        if (bounds[index] - scroll < bounds[0]) scroll = bounds[index] - bounds[0]
        if (bounds[index + 1] - scroll > listEnd) scroll = bounds[index + 1] - listEnd
    }

    /**
     * Replaces candidates and measures widths for [list], optional [readings] (PLAN §9.3),
     * and optional Mixed-mode [languageTags] (`中` / `EN` / `日`).
     * [downTime] is the touch that caused the update, or 0.
     */
    fun show(
        list: List<String>,
        downTime: Long,
        readings: List<String> = emptyList(),
        languageTags: List<String> = emptyList(),
    ) {
        if (list != candidates) {
            if (tapPending && (list.isEmpty() != candidates.isEmpty() ||
                    list.getOrNull(pressedCandidate) != candidates.getOrNull(pressedCandidate))) cancelTouch()
            scroll = 0f
            chosen = null
            onListChanged?.invoke()
        }
        candidates = list
        notes = readings
        tags = languageTags
        measure()
        if (downTime != 0L) pendingProbe = downTime
        invalidate()
    }

    /** Restores candidates, horizontal position and Space selection after rebuilding the input view. */
    internal fun restoreFrom(previous: CandidateBar) {
        selectionRevision = previous.selectionRevision
        search = previous.search
        show(previous.candidates, 0, previous.notes, previous.tags)
        scroll = previous.scroll
        chosen = previous.chosen
        hint = previous.hint
    }

    /**
     * Shortens each candidate to the widest one may be and computes their left edges after the
     * search query, if any.
     * Notes: before the first layout (no width) nothing is shortened; [onSizeChanged] measures again.
     */
    private fun measure() {
        val start = listStart()
        val widest = if (width == 0) Float.MAX_VALUE else (listEnd - start) * maxPercent / 100f
        val texts = ArrayList<CharSequence>(candidates.size)
        val shownNotes = ArrayList<CharSequence>(candidates.size)
        val shownTags = ArrayList<String>(candidates.size)
        val stacked = stackReading
        val notePaint = if (stacked) readingPaint else hintPaint
        bounds = FloatArray(candidates.size + 1)
        bounds[0] = start
        candidates.forEachIndexed { i, text ->
            val room = widest - (if (i == 0) padFirst else pad) * 2
            val tag = tags.getOrNull(i).orEmpty()
            val tagWidth = if (tag.isEmpty()) 0f else tagGap + tagPaint.measureText(tag)
            val keptTag = if (tag.isNotEmpty() && tagWidth <= room) tag else ""
            val usedTag = if (keptTag.isEmpty()) 0f else tagWidth
            val textRoom = (room - usedTag).coerceAtLeast(0f)
            val textWidth = textPaint.measureText(text)
            val note = notes.getOrNull(i).orEmpty()
            // The reading gives way first, then the end of the text; the language badge keeps its slot.
            val noteRoom = if (stacked) textRoom else textRoom - textWidth - pad / 2
            val shownNote: CharSequence = when {
                note.isEmpty() -> ""
                notePaint.measureText(note) <= noteRoom -> note
                noteRoom >= notePaint.measureText(MIN_NOTE) -> android.text.TextUtils.ellipsize(note, notePaint, noteRoom, android.text.TextUtils.TruncateAt.END)
                else -> ""
            }
            val shown: CharSequence = if (textWidth <= textRoom) text else android.text.TextUtils.ellipsize(text, textPaint, textRoom, android.text.TextUtils.TruncateAt.END)
            texts += shown
            shownNotes += shownNote
            shownTags += keptTag
            val noteWidth = if (shownNote.isEmpty()) 0f else notePaint.measureText(shownNote, 0, shownNote.length)
            val wordWidth = textPaint.measureText(shown, 0, shown.length)
            val content = if (stacked) maxOf(wordWidth, noteWidth) else wordWidth + if (noteWidth > 0) noteWidth + pad / 2 else 0f
            bounds[i + 1] = bounds[i] + content + usedTag + (if (i == 0) padFirst else pad) * 2
        }
        shownText = texts
        shownNote = shownNotes
        shownTag = shownTags
        scroll = scroll.coerceAtMost(maxScroll)
        revealChoice()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) measure()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), barHeight)
    }

    private val listEnd get() = width - expandWidth
    private val maxScroll get() = (bounds.last() + pad - listEnd).coerceAtLeast(0f)

    /** Receives whether the bar shows its toolbar (nothing typed, no hint), each time that changes. */
    var onIdle: ((Boolean) -> Unit)? = null
    private var idle = true

    override fun onDraw(canvas: Canvas) {
        val nowIdle = search == null && candidates.isEmpty() && hint == null
        if (nowIdle != idle) {
            idle = nowIdle
            onIdle?.let { listener -> post { listener(nowIdle) } }
        }
        when {
            search != null -> {
                drawSearch(canvas)
                if (candidates.isNotEmpty()) drawCandidates(canvas)
            }
            candidates.isNotEmpty() -> drawCandidates(canvas)
            hint != null -> {
                val baseline = height / 2 - (hintPaint.descent() + hintPaint.ascent()) / 2
                val shown = android.text.TextUtils.ellipsize(hint, hintPaint, width - (padStart + pad) * 2, android.text.TextUtils.TruncateAt.END)
                canvas.drawText(shown, 0, shown.length, padStart + pad, baseline, hintPaint)
            }
            else -> drawToolbar(canvas)
        }
        if (pendingProbe != 0L) {
            Probe.candidateDraw.add(SystemClock.uptimeMillis() - pendingProbe)
            pendingProbe = 0L
        }
    }

    /** Draws the emoji search's magnifier and query (or its prompt) at the start of the row. */
    private fun drawSearch(canvas: Canvas) {
        val q = search ?: return
        drawIcon(canvas, searchIcon, padStart + iconSize / 2f)
        val paint = if (q.isEmpty()) hintPaint else textPaint
        val baseline = height / 2f - (paint.descent() + paint.ascent()) / 2
        canvas.drawText(shownQuery, 0, shownQuery.length, padStart + iconSize + pad, baseline, paint)
    }

    private fun drawCandidates(canvas: Canvas) {
        val baseline = height / 2 - (textPaint.descent() + textPaint.ascent()) / 2
        val stacked = stackReading
        val selected = chosen ?: 0
        if (search == null) drawTool(canvas, Tool.MORE, toolButton / 2)
        canvas.withClip(bounds[0], 0f, listEnd, height.toFloat()) {
            shownText.forEachIndexed { i, text ->
                val x = bounds[i] - scroll
                if (x > listEnd || bounds[i + 1] - scroll < bounds[0]) return@forEachIndexed
                val inset = if (i == 0) padFirst else pad
                val pressed = i == pressedCandidate
                val highlighted = i == selected && !pressed
                if (pressed || highlighted) {
                    val top = (height - pillHeight) / 2
                    box.set(x, top, bounds[i + 1] - scroll, top + pillHeight)
                    val radius = if (pressed) pressedRadius else pillHeight / 2
                    drawRoundRect(box, radius, radius, if (pressed) pressedPaint else pillPaint)
                } else if (i > 0 && i - 1 != selected && i - 1 != pressedCandidate) {
                    drawLine(x, height * .35f, x, height * .65f, divider)
                }
                val textAdvance = textPaint.measureText(text, 0, text.length)
                val note = shownNote.getOrNull(i) ?: ""
                val paint = if (highlighted) firstPaint else textPaint
                val stackedHere = stacked && note.isNotEmpty()
                val notePaint = if (!stackedHere) hintPaint else if (highlighted) firstReading else readingPaint
                val noteWidth = if (note.isEmpty()) 0f else notePaint.measureText(note, 0, note.length)
                val contentWidth = if (stackedHere) maxOf(textAdvance, noteWidth) else textAdvance + if (noteWidth > 0) pad / 2 + noteWidth else 0f
                val start = x + inset
                val wordX = if (stackedHere) start + (contentWidth - textAdvance) / 2 else start
                drawText(text, 0, text.length, wordX, if (stackedHere) baseline - readingPaint.fontSpacing / 2 else baseline, paint)
                if (note.isNotEmpty()) drawText(note, 0, note.length,
                    if (stackedHere) start + (contentWidth - noteWidth) / 2 else start + textAdvance + pad / 2,
                    if (stackedHere) height / 2f + (textPaint.fontSpacing - notePaint.ascent() - notePaint.descent()) / 2 else baseline, notePaint)
                val tag = shownTag.getOrNull(i) ?: ""
                if (tag.isNotEmpty()) {
                    val tagX = start + contentWidth + tagGap
                    drawText(tag, tagX, baseline, if (highlighted) firstTagPaint else tagPaint)
                }
            }
        }
        drawIcon(canvas, if (expanded) collapseIcon else expandIcon, listEnd + expandWidth / 2)
    }

    /** Spreads the shown tools from one end of the bar to the other (one tool sits at the start). */
    private fun toolCenters(count: Int): List<Float> {
        val start = toolbarPad + toolButton / 2
        val end = width - toolbarPad - toolButton / 2
        return (0 until count).map { if (count == 1) start else start + (end - start) * it / (count - 1) }
    }

    private fun drawToolbar(canvas: Canvas) {
        val shown = shownTools
        val centers = toolCenters(shown.size + slotsBefore)
        if (autofillWaiting) drawIcon(canvas, autofillIcon, centers[0])
        shown.forEachIndexed { i, tool -> drawTool(canvas, tool, centers[i + slotsBefore]) }
    }

    /** Draws the same leading More control in both states of the strip. */
    private fun drawTool(canvas: Canvas, tool: Tool, x: Float) {
        if (tool == Tool.MORE) {
            val r = moreSize / 2
            val radius = if (expressive) moreRadius else r
            box.set(x - r, height / 2f - r, x + r, height / 2f + r)
            canvas.drawRoundRect(box, radius, radius, morePaint)
        }
        drawIcon(canvas, toolIcons.getOrPut(tool) { icon(tool.icon) }, x)
    }

    private fun drawIcon(canvas: Canvas, icon: android.graphics.drawable.Drawable, centerX: Float) {
        val l = (centerX - iconSize / 2).toInt()
        val t = (height - iconSize) / 2
        icon.setBounds(l, t, l + iconSize, t + iconSize)
        icon.draw(canvas)
    }

    private var downX = 0f
    private var lastX = 0f
    private var dragging = false
    private var tapPending = false
    private var pressedCandidate = -1

    /** Hit-tests only the visible scroll window, even after the first item slides behind More. */
    private fun candidateAt(x: Float): Int {
        if (x < bounds[0] || x >= listEnd) return -1
        val cx = x + scroll
        return candidates.indices.firstOrNull { cx >= bounds[it] && cx < bounds[it + 1] } ?: -1
    }

    /** Clears the pressed shape and prevents a late release from activating a different result. */
    private fun cancelTouch() {
        tapPending = false
        if (pressedCandidate < 0) return
        removeCallbacks(longPress)
        pressedCandidate = -1
        invalidate()
    }

    private val longPress = Runnable {
        val index = pressedCandidate
        if (index < 0 || index != candidateAt(downX)) return@Runnable
        cancelTouch()
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLongPick(index)
    }

    /** Stops pending inspection when leaving the keyboard or its preview. */
    override fun onDetachedFromWindow() {
        cancelTouch()
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                lastX = event.x
                dragging = false
                tapPending = true
                pressedCandidate = candidateAt(downX)
                if (pressedCandidate >= 0) {
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> if (candidates.isNotEmpty()) {
                if (!dragging && kotlin.math.abs(event.x - downX) > touchSlop) {
                    dragging = true
                    cancelTouch()
                }
                if (dragging && downX >= bounds[0] && downX < listEnd) {
                    scroll = (scroll - (event.x - lastX)).coerceIn(0f, maxScroll)
                    invalidate()
                }
                lastX = event.x
            }
            MotionEvent.ACTION_UP -> {
                val shouldTap = tapPending && pressedCandidate == candidateAt(downX)
                cancelTouch()
                if (shouldTap) tap(downX)
            }
            MotionEvent.ACTION_CANCEL -> cancelTouch()
        }
        return true
    }

    private fun tap(x: Float) {
        if (search != null && x < bounds[0]) return onSearchTap()
        when {
            search != null && candidates.isEmpty() -> Unit
            candidates.isNotEmpty() && x < bounds[0] -> onTool(Tool.MORE)
            candidates.isNotEmpty() -> if (x >= listEnd) {
                onExpand()
            } else {
                val index = candidateAt(x)
                if (index >= 0) {
                    if (candidateHaptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    onPick(index)
                }
            }
            hint == null -> {
                val shown = shownTools
                val centers = toolCenters(shown.size + slotsBefore)
                val i = centers.indices.minByOrNull { kotlin.math.abs(centers[it] - x) } ?: return
                if (kotlin.math.abs(centers[i] - x) > toolButton / 2) return
                if (i < slotsBefore) onAutofill?.invoke() else onTool(shown[i - slotsBefore])
            }
        }
    }
}

/** The shortest part of a reading worth drawing; a reading with less room is left out. */
private const val MIN_NOTE = "あい…"
