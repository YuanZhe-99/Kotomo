package com.yuanzhe.kotomo.ime

import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.ai.TranslateLang
import com.yuanzhe.kotomo.ime.clipboard.clipColumns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Exercises the adaptive keyboard's direction, capacity and width rules. */
class AdaptivePanelsTest {
    /** T18 keeps all directions distinct, even after correcting either endpoint. */
    @Test fun pickingTheOtherLanguageSwapsBothEndpoints() {
        for (source in TranslateLang.entries) {
            val pair = TranslationPair(source)
            assertEquals(pair, pair.swap().swap())
            assertEquals(pair.swap(), pair.pick(true, pair.target))
            assertEquals(pair.swap(), pair.pick(false, pair.source))
            for (lang in TranslateLang.entries) for (from in listOf(true, false)) {
                val changed = pair.pick(from, lang)
                assertNotEquals(changed.source, changed.target)
                assertEquals(lang, if (from) changed.source else changed.target)
            }
        }
    }

    /** T12 preserves the user's order without losing or repeating an overflow tool. */
    @Test fun everyToolHasOneDestinationEvenIfTheToolbarIsFullOrEmpty() {
        val order = Tool.configurable.reversed()
        for (hidden in listOf(emptySet(), Tool.offBar, order.toSet())) for (slots in -1..order.size + 1) {
            val (visible, grid) = toolRows(order, hidden, slots)
            assertEquals((order - hidden).take(slots.coerceAtLeast(0)), visible)
            assertEquals(order.filterNot { it in visible }, grid)
            assertEquals(order.size, (visible + grid).distinct().size)
        }
    }

    /** CLIP-35 keeps text legible in floating, cover, tablet and unfolded layouts. */
    @Test fun extraColumnsDependOnThePanelWidthAndFontSize() {
        val widths = listOf(260, 344, 390, 599, 600, 704, 760, 838, 1280)
        assertEquals(listOf(1, 2, 2, 2, 3, 3, 4, 4, 4), widths.map { clipColumns(it.dp, 1f) })
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 2, 2, 2), widths.map { clipColumns(it.dp, 2f) })
    }
}
