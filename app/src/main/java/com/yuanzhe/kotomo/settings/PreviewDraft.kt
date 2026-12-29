package com.yuanzhe.kotomo.settings

import java.text.BreakIterator

/** Keeps an example composition between the two halves of an in-memory draft, with no editor or history. */
internal data class PreviewDraft(
    val before: String = "",
    val raw: String = "",
    val after: String = "",
    val example: Boolean = false,
    val chosen: Int? = null,
) {
    val empty get() = before.isEmpty() && raw.isEmpty() && after.isEmpty()

    /** Starts a fresh composition on the first keystroke over an example. */
    fun type(text: String): PreviewDraft {
        val next = (if (example) "" else raw) + text
        return if (next.length > LIMIT) this else copy(raw = next, example = false, chosen = null)
    }

    /** Replaces only the underlined text, retaining text to the right of the cursor. */
    fun commit(text: String = raw): PreviewDraft {
        val full = before + text
        val start = full.length - LIMIT
        val kept = if (start <= 0) full else full.substring(clusters.findAll(full).firstOrNull { it.range.first >= start }?.range?.first ?: full.length)
        val tail = if (kept.length + after.length <= LIMIT) after else {
            val end = clusters.findAll(after).lastOrNull { it.range.last < LIMIT - kept.length }?.range?.last?.plus(1) ?: 0
            after.take(end)
        }
        return PreviewDraft(before = kept, after = tail)
    }

    /** Erases one extended grapheme cluster, including combining marks and joined emoji. */
    fun erase(): PreviewDraft = if (raw.isNotEmpty()) {
        copy(raw = raw.dropLastCluster(), example = false, chosen = null)
    } else copy(before = before.dropLastCluster(), example = false)

    /** Returns the portion preceding the last user-perceived character. */
    private fun String.dropLastCluster() = substring(0, clusters.findAll(this).lastOrNull()?.range?.first ?: 0)

    /** Moves across committed characters, snapping taps and drags to grapheme boundaries. */
    fun move(steps: Int): PreviewDraft {
        val offset = if (steps < 0) {
            clusters.findAll(before).toList().takeLast(-steps).firstOrNull()?.range?.first ?: before.length
        } else before.length + (clusters.findAll(after).take(steps).lastOrNull()?.range?.last?.plus(1) ?: 0)
        return place(offset)
    }

    /** Places the cursor at a UTF-16 offset in the committed portion of the draft. */
    fun place(offset: Int): PreviewDraft {
        val text = before + after
        val boundary = clusters.findAll(text).firstOrNull { it.range.first >= offset }?.range?.first ?: text.length
        return copy(before = text.take(boundary), after = text.drop(boundary))
    }

    /** Deletes words to the left, including trailing spaces, without erasing the rest of the draft. */
    fun deleteWords(count: Int): PreviewDraft {
        val text = before + raw
        val words = BreakIterator.getWordInstance().apply { setText(text) }
        var end = text.length
        repeat(count) {
            while (end > 0 && text[end - 1].isWhitespace()) end--
            if (end > 0) end = words.preceding(end).coerceAtLeast(0)
        }
        val boundary = clusters.findAll(text).lastOrNull { it.range.last < end }?.range?.last?.plus(1) ?: 0
        return PreviewDraft(before = before.take(boundary), raw = raw.take((boundary - before.length).coerceAtLeast(0)), after = after)
    }

    private companion object {
        const val LIMIT = 256
        val clusters = Regex("\\X")
    }
}
