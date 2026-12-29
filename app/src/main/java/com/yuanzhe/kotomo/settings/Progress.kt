package com.yuanzhe.kotomo.settings

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import com.yuanzhe.kotomo.R

/** Shows one rounded stroke for a measured fraction, or a travelling segment when the total is unknown. */
@Composable
internal fun KotomoProgress(
    modifier: Modifier = Modifier,
    fraction: Float? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    track: Color = MaterialTheme.colorScheme.surfaceVariant,
) {
    val measured = fraction?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
    val semantics = if (measured == null) Modifier.progressSemantics() else Modifier.progressSemantics(measured)
    val position = if (measured == null) {
        rememberInfiniteTransition(label = "transfer").animateFloat(0f, 1f, infiniteRepeatable(tween(950), RepeatMode.Reverse), label = "position")
    } else animateFloatAsState(measured, tween(140, easing = LinearEasing), label = "fraction")
    Canvas(modifier.fillMaxWidth().then(semantics).padding(vertical = dimensionResource(R.dimen.transfer_spacing))
        .height(dimensionResource(R.dimen.transfer_height)).clip(CircleShape).background(track)) {
        val width = size.width * if (measured == null) .32f else position.value
        val offset = if (measured == null) position.value * (size.width - width) else 0f
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - width - offset else offset
        drawRoundRect(color, Offset(x, 0f), Size(width, size.height), CornerRadius(size.height / 2))
    }
}

/** Keeps Material slider gestures, keyboard controls and accessibility, with an unticked track and slim thumb. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSlider(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val width = dimensionResource(R.dimen.control_thumb_width)
    val height = dimensionResource(R.dimen.control_thumb_height)
    val spacing = dimensionResource(R.dimen.control_thumb_gap)
    val slider = remember(valueRange, steps) { SliderState(value, steps, valueRange) }
    slider.value = value
    Slider(slider, onValueChange, Modifier.fillMaxWidth().semantics { contentDescription = title },
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(Modifier.size(width + spacing * 2, height).background(colors.surface, CircleShape)
                .padding(horizontal = spacing).background(colors.primary, CircleShape))
        },
        track = { state ->
            val fraction = ((state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(dimensionResource(R.dimen.control_track_height)).clip(CircleShape)
                .background(colors.primaryContainer)) {
                val boundary = size.width * fraction
                val rtl = layoutDirection == LayoutDirection.Rtl
                clipRect(left = if (rtl) size.width - boundary else 0f, right = if (rtl) size.width else boundary) {
                    drawRect(colors.primary)
                }
            }
        })
}
