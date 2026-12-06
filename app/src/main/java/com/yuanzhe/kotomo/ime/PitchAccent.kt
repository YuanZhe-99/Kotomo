package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Computes Japanese pitch-accent mora boundaries and H/L step contours for dictionary headers and
 * conjugation bars (`ゆく ⓪`, `ならう ②`, etc.), paired with [PitchAccentText].
 */
object PitchAccent {
    /** Character span `[start, endExclusive)` inside the kana string for one phonetic mora. */
    data class MoraSpan(
        val text: String,
        val start: Int,
        val endExclusive: Int,
    )

    /** Behavior after the final mora of a pitch contour (particle attachment). */
    enum class TailMode {
        /** Inside-word drop has already occurred before the last mora; end level cleanly. */
        NONE,
        /** Heiban (`⓪`): stays HIGH past the last mora to indicate high following particles. */
        HIGH_EXTENSION,
        /** Odaka (`n = morae.size`, or 1-mora Atamadaka): drops vertically down right after the last mora. */
        DROP_DOWN,
    }

    /** Computed mora segmentation and H/L levels for one pitch accent nucleus. */
    data class Contour(
        val spans: List<MoraSpan>,
        val nucleus: Int,
        val levels: List<Boolean>,
        val tailMode: TailMode,
    ) {
        val morae: List<String> get() = spans.map { it.text }
    }

    private const val COMBINING_SMALL =
        "ゃゅょぁぃぅぇぉゎャュョァィゥェォヮ"

    /**
     * Splits [kana] into phonological morae (`[MoraSpan]`), merging small yoon/vowel kana (`ゃゅょ`
     * `ャュョぁぃぅぇぉゎァィゥェォヮ`) with the preceding base kana while keeping `っ`, `ッ`, `ー`,
     * `ん`, and `ン` as standalone 1-mora units.
     */
    fun splitMoraSpans(kana: String): List<MoraSpan> {
        if (kana.isEmpty()) return emptyList()
        val out = ArrayList<MoraSpan>(kana.length)
        var i = 0
        while (i < kana.length) {
            val start = i
            i++
            if (i < kana.length && kana[i] in COMBINING_SMALL) {
                i++
            }
            out += MoraSpan(text = kana.substring(start, i), start = start, endExclusive = i)
        }
        return out
    }

    /** Convenience helper returning the mora strings of [kana]. */
    fun splitMorae(kana: String): List<String> = splitMoraSpans(kana).map { it.text }

    /**
     * Computes the Japanese pitch-accent [Contour] for [kana] with accent [nucleus]:
     * - `0` (平板): L H H... with [TailMode.HIGH_EXTENSION]
     * - `1` (頭高): H L L... (plus [TailMode.DROP_DOWN] when 1 mora long)
     * - `2 <= nucleus < M` (中高): L H...H (up to `nucleus`) L...L
     * - `nucleus == M` (尾高): L H...H with [TailMode.DROP_DOWN] after the final mora
     */
    fun compute(kana: String, nucleus: Int): Contour {
        val spans = splitMoraSpans(kana)
        if (spans.isEmpty()) {
            return Contour(emptyList(), 0, emptyList(), TailMode.NONE)
        }
        val m = spans.size
        val n = nucleus.coerceIn(0, m)
        val levels = List(m) { index ->
            when {
                n == 0 -> index >= 1
                n == 1 -> index == 0
                else -> index in 1 until n
            }
        }
        val tailMode = when {
            n == 0 -> TailMode.HIGH_EXTENSION
            n >= m -> TailMode.DROP_DOWN
            else -> TailMode.NONE
        }
        return Contour(spans = spans, nucleus = n, levels = levels, tailMode = tailMode)
    }

    /** Formats accent [nucleus] as a circled digit (`⓪`, `①`..`⑳`, or `[n]` above 20). */
    fun circledNumber(nucleus: Int): String = when {
        nucleus == 0 -> "⓪"
        nucleus in 1..20 -> ('\u2460'.code + nucleus - 1).toChar().toString()
        else -> "[$nucleus]"
    }
}

/**
 * Renders [kana] with an aligned NHK-style pitch-accent contour drawn directly above each mora and
 * circled nucleus badges (`⓪`, `①`, `②`...) vertically centered alongside.
 *
 * Inputs:
 * - [kana] kana reading to segment by morae and measure.
 * - [pitches] list of pitch nuclei; [pitches.firstOrNull()] drives the drawn contour while all
 *   nuclei are displayed as circled digits when non-empty.
 * - [color] secondary ink color applied identically to kana text, contour line, and nucleus badge.
 */
@Composable
fun PitchAccentText(
    kana: String,
    pitches: List<Int>,
    color: Color,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = TextStyle(fontSize = 13.sp),
    contourHeight: Dp = 7.dp,
    lineWidth: Dp = 1.4.dp,
) {
    val primaryNucleus = pitches.firstOrNull()
    val contour = remember(kana, primaryNucleus) {
        primaryNucleus?.let { PitchAccent.compute(kana, it) }
    }
    var layout by remember(kana) { mutableStateOf<TextLayoutResult?>(null) }
    val tailExtendDp = if (contour != null && contour.tailMode != PitchAccent.TailMode.NONE) 6.dp else 0.dp

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = kana,
            color = color,
            style = textStyle,
            maxLines = 1,
            onTextLayout = { layout = it },
            modifier = Modifier
                .drawWithContent {
                    drawContent()
                    val textLayout = layout ?: return@drawWithContent
                    val c = contour ?: return@drawWithContent
                    if (c.spans.isEmpty()) return@drawWithContent

                    val headroomPx = contourHeight.toPx()
                    val strokePx = lineWidth.toPx()
                    val highY = strokePx * 0.6f
                    val lowY = headroomPx - strokePx * 0.6f
                    val tailPx = tailExtendDp.toPx()

                    val path = Path()
                    val lastIdx = c.spans.lastIndex
                    for (i in c.spans.indices) {
                        val span = c.spans[i]
                        if (span.start > textLayout.layoutInput.text.length ||
                            span.endExclusive > textLayout.layoutInput.text.length
                        ) {
                            break
                        }
                        val xStart = textLayout.getHorizontalPosition(span.start, usePrimaryDirection = true)
                        val xEnd = textLayout.getHorizontalPosition(span.endExclusive, usePrimaryDirection = true)
                        val y = if (c.levels[i]) highY else lowY
                        if (i == 0) {
                            path.moveTo(xStart, y)
                        } else {
                            path.lineTo(xStart, y)
                        }
                        path.lineTo(xEnd, y)
                        if (i == lastIdx) {
                            when (c.tailMode) {
                                PitchAccent.TailMode.HIGH_EXTENSION -> {
                                    if (!c.levels[i]) {
                                        path.lineTo(xEnd, highY)
                                    }
                                    path.lineTo(xEnd + tailPx, highY)
                                }
                                PitchAccent.TailMode.DROP_DOWN -> {
                                    path.lineTo(xEnd, lowY)
                                    path.lineTo(xEnd + tailPx * 0.75f, lowY)
                                }
                                PitchAccent.TailMode.NONE -> Unit
                            }
                        }
                    }
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(
                            width = strokePx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
                .padding(
                    top = if (contour != null) contourHeight + 2.dp else 0.dp,
                    end = tailExtendDp,
                ),
        )
        if (pitches.isNotEmpty()) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = pitches.joinToString("") { PitchAccent.circledNumber(it) },
                color = color,
                style = textStyle,
                maxLines = 1,
                modifier = Modifier.padding(top = if (contour != null) 2.dp else 0.dp),
            )
        }
    }
}
