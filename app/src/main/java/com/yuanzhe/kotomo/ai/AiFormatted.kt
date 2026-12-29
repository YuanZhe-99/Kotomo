package com.yuanzhe.kotomo.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R

private val headingIcons = intArrayOf(R.drawable.art_book, R.drawable.ai_leaf, R.drawable.ai_chat)
private val headingSize = 19.dp
private val iconGap = 8.dp
private val sectionGap = 16.dp
private val paragraphGap = 10.dp
private val headingGap = 6.dp
private val quoteInset = 12.dp
private val quoteRadius = 14.dp
private val quoteRule = 3.dp
private val translationGap = 4.dp
private val writingStyle = TextStyle(fontSize = 17.sp, lineHeight = 29.sp)
private val meaningStyle = TextStyle(fontSize = 16.sp, lineHeight = 27.sp)
private val headingStyle = TextStyle(fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
private val translationStyle = TextStyle(fontSize = 14.sp, lineHeight = 24.sp)

/** Renders model text with native accessibility nodes and no interactive content or link annotations. */
@Composable
internal fun AiFormatted(output: AiOutput, explanation: Boolean) {
    val accent = colorResource(if (explanation) R.color.ai_green else R.color.ai_accent)
    val body = if (explanation) meaningStyle else writingStyle
    val blocks = output.blocks
    Column(Modifier.fillMaxWidth()) {
        var section = 0
        var index = 0
        while (index < blocks.size) {
            val block = blocks[index]
            val previous = blocks.getOrNull(index - 1)
            if (previous != null) {
                val gap = when {
                    block.kind == AiBlock.Kind.HEADING -> sectionGap
                    previous.kind == AiBlock.Kind.HEADING -> headingGap
                    block.spaceBefore -> paragraphGap
                    else -> 0.dp
                }
                if (gap > 0.dp) Spacer(Modifier.height(gap))
            }
            when (block.kind) {
                AiBlock.Kind.HEADING -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(iconGap), verticalAlignment = Alignment.CenterVertically) {
                        if (explanation && section < headingIcons.size) {
                            Icon(painterResource(headingIcons[section]), null, Modifier.size(headingSize), tint = accent)
                        }
                        Text(block.styled(accent), Modifier.semantics { heading() }, color = accent, style = headingStyle)
                    }
                    section++
                }
                AiBlock.Kind.QUOTE -> {
                    val first = index
                    while (index + 1 < blocks.size && blocks[index + 1].kind == AiBlock.Kind.QUOTE &&
                        !blocks[index + 1].spaceBefore) index++
                    Quote(blocks.subList(first, index + 1), explanation, accent)
                }
                else -> {
                    val style = when (block.kind) {
                        AiBlock.Kind.CODE -> body.copy(fontFamily = FontFamily.Monospace)
                        AiBlock.Kind.LIST -> body.copy(textIndent = TextIndent(restLine = 1.4.em))
                        else -> body
                    }
                    Text(block.styled(accent), color = MaterialTheme.colorScheme.onSurface, style = style)
                }
            }
            index++
        }
    }
}

/** Keeps the Japanese example and translation together, with one accent rule for a writing quote. */
@Composable
private fun Quote(lines: List<AiBlock>, explanation: Boolean, accent: Color) {
    val colors = MaterialTheme.colorScheme
    val panel = if (explanation) {
        Modifier.background(colors.background, RoundedCornerShape(quoteRadius))
            .padding(horizontal = quoteRadius, vertical = quoteInset)
    } else {
        Modifier.drawBehind { drawRect(accent, size = Size(quoteRule.toPx(), size.height)) }.padding(start = quoteInset)
    }
    Column(Modifier.fillMaxWidth().then(panel), verticalArrangement = Arrangement.spacedBy(translationGap)) {
        lines.forEachIndexed { index, line ->
            val example = explanation && index == 0
            val style = when {
                example -> meaningStyle.copy(fontWeight = FontWeight.Medium, localeList = LocaleList("ja-JP"))
                explanation -> translationStyle
                else -> writingStyle
            }
            Text(line.styled(accent), color = if (example) colors.onSurface else colors.onSurfaceVariant, style = style)
        }
    }
}

/** Applies only locally constructed spans, leaving the raw payload and all code punctuation intact. */
@Composable
private fun AiBlock.styled(accent: Color): AnnotatedString {
    val codeBackground = MaterialTheme.colorScheme.surfaceContainer
    return buildAnnotatedString {
        append(this@styled.text)
        for (span in spans) {
            val style = if (span.code) SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)
            else SpanStyle(fontWeight = FontWeight.SemiBold, color = accent)
            addStyle(style, span.start, span.end)
        }
    }
}
