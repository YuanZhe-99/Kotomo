package com.yuanzhe.kotomo.ai

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.settings.LocalSettingsDark

/** Applies the design's 79% brightness, 88% saturation and 8° hue rotation in one pass. */
private val nightArt = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(
        .68946f, .00344f, .09710f, 0f, 0f,
        .03547f, .77460f, -.02007f, 0f, 0f,
        -.05451f, .14180f, .70271f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )),
)

/**
 * Paints the source card behind its native text, with the plane or sun anchored to the right.
 * The parent supplies the card bounds. Long passages keep a bounded illustration at the top
 * so the vector cache never grows with the number of lines in the selection.
 */
@Composable
internal fun AiArtwork(explanation: Boolean, modifier: Modifier) {
    val art = painterResource(if (explanation) R.drawable.ai_art_grove else R.drawable.ai_art_flight)
    val paper = colorResource(if (explanation) R.color.ai_art_grove else R.color.ai_art_paper)
    val filter = if (LocalSettingsDark.current) nightArt else null
    Spacer(modifier.clipToBounds().drawWithCache {
        val aspect = art.intrinsicSize.width / art.intrinsicSize.height
        val limit = 200.dp.toPx()
        val height = size.height.coerceAtMost(limit)
        // Fill ordinary cards, limiting the vertical crop on wide ones to keep the tip in view.
        val imageHeight = (size.width / aspect).coerceIn(height, height / .9f)
        val image = Size(imageHeight * aspect, imageHeight)
        val left = size.width - image.width
        val fullText = fontScale >= 1.3f || size.width < 280.dp.toPx() || size.height > limit
        val clear = paper.copy(alpha = 0f)
        val tint = paper.copy(alpha = .97f)
        // Keep contrast at the right edge of the reading and the original passage in SourceCard.
        val start = left.coerceAtLeast(0f)
        val shade = if (explanation) {
            Brush.horizontalGradient(
                .14f to paper, .38f to tint, .55f to paper.copy(alpha = .9f), .75f to clear, startX = start,
            )
        } else {
            val edge = paper.copy(alpha = if (filter == null) .445f else .67f)
            Brush.horizontalGradient(.04f to paper, .44f to tint, .70f to edge, .92f to clear, startX = start)
        }
        val fade = if (size.height > limit) {
            Brush.verticalGradient(0f to clear, 1f to paper, startY = height * .7f, endY = height)
        } else null
        onDrawBehind {
            drawRect(paper)
            translate(left, (height - imageHeight) / 2f) {
                with(art) { draw(image, colorFilter = filter) }
            }
            drawRect(shade)
            if (fullText) drawRect(paper, alpha = .91f)
            if (fade != null) drawRect(fade)
        }
    })
}
