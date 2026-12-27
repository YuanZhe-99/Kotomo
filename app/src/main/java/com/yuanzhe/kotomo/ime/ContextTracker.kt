package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.PrecedingText
import com.yuanzhe.kotomo.engine.SnapshotCandidate

/** Uses the chosen reading for shared Han and only the consumed pieces for a prefix commit. */
internal fun SnapshotCandidate.commitLanguage(end: Int = Int.MAX_VALUE): Lang? {
    val tail = pieces.lastOrNull { it.end <= end && !it.pending } ?: return null
    return when {
        tail.locked -> tail.typed
        sharedZhJa && tail.typed != Lang.ENGLISH -> tail.typed
        tail.origin == Origin.PINYIN_JA || tail.origin == Origin.EN_JA -> Lang.JAPANESE
        else -> tail.typed
    }
}

/**
 * In-memory, per-field context tracker for ranking and next-word suggestions (T09-C01, T10-C04,
 * PLAN §9.11, §14).
 *
 * Keeps at most [MAX_WINDOW] UTF-16 code units of confirmed text before the cursor (never splitting
 * a surrogate pair), seeded once from `EditorInfoCompat.getInitialTextBeforeCursor` on
 * `onStartInputView` and updated incrementally from confirmed commits so the key path never performs
 * blocking `InputConnection.getTextBeforeCursor` calls.
 *
 * Also records ephemeral in-field `(previousToken, chosenSurface)` co-occurrence counts to favor
 * repeated pairings inside the same field; wiped immediately on field switch, cursor jump, or any
 * transition to a non-personalizing state. Never persisted to disk and never logged.
 */
internal class ContextTracker {
    /** Captured on the main thread once per request, allocated only when the context changes. */
    var preceding = PrecedingText.EMPTY
        private set
    private val window get() = preceding.text
    // Absolute UTF-16 offset before the preview. A conversion can move the caret backwards.
    private var confirmedEnd = -1
    private var pendingDelete = 0
    private var undoEnd = -1
    private var undoToken = ""
    private var undoWindow: PrecedingText? = null
    private val undoPairs = ArrayList<Pair<String, String>>(2)
    private var lastCommittedToken: String = ""
    private var totalPairs: Int = 0
    private val inField = HashMap<String, LinkedHashMap<String, Int>>()
    /** Skips display reranking entirely until the user confirms a pair in this field. */
    val hasPairs get() = inField.isNotEmpty()

    /** Returns the confirmed text immediately before the composition (at most [MAX_WINDOW] UTF-16 units). */
    fun current(): String = window

    /** Seeds the window from an initial cursor snapshot (no pairs recorded). */
    fun seed(initialBefore: CharSequence?, cursor: Int = -1) {
        reset()
        preceding = PrecedingText(trimSurrogateSafe(initialBefore?.toString().orEmpty()))
        confirmedEnd = cursor
        lastCommittedToken = extractLastToken(window)
    }

    /** Marks an editor-handled Backspace. Only a matching caret callback confirms the deletion. */
    fun expectBackspace() {
        pendingDelete = if (window.isEmpty() || confirmedEnd < 0) 0 else Character.charCount(window.codePointBefore(window.length))
    }

    /** Checks the confirmed boundary and discards stale context after a selection or cursor jump. */
    fun align(start: Int, end: Int, composingStart: Int, composingEnd: Int): Boolean {
        val boundary = when {
            start < 0 || start != end -> -1
            composingStart == -1 && composingEnd == -1 -> end
            composingStart in 0..end && composingEnd == end -> composingStart
            else -> -1
        }
        if (pendingDelete > 0 && boundary >= 0 && confirmedEnd - boundary == pendingDelete) {
            onBackspaceCommitted(pendingDelete)
        }
        pendingDelete = 0
        val matches = boundary >= 0 && (confirmedEnd < 0 || confirmedEnd == boundary)
        if (!matches) reset()
        confirmedEnd = boundary
        return matches
    }

    /**
     * Records confirmed committed text into the rolling window and, when [recordPair] and [explicit]
     * are both true, increments the in-field co-occurrence count for `(previousToken, surface)`.
     */
    fun onCommit(committedText: String, recordPair: Boolean = true, explicit: Boolean = true, language: Lang? = null) {
        if (committedText.isEmpty()) return
        pendingDelete = 0
        undoWindow = preceding
        undoToken = lastCommittedToken
        undoEnd = confirmedEnd
        if (confirmedEnd >= 0) confirmedEnd += committedText.length
        undoPairs.clear()
        val surface = committedText.trim()
        val prev = lastCommittedToken.ifEmpty { extractLastToken(window) }
        if (recordPair && explicit && prev.isNotEmpty() && surface.isNotEmpty() &&
            surface.length <= MAX_TOKEN_LEN && !endsSentence(window) && !isAllPunctOrSpace(surface)
        ) {
            recordInField(prev, surface)
            // A sentence and a separately committed word can share their trailing two characters.
            // A single common final character would mix unrelated words such as 学校 and 母校.
            val suffix = extractLastToken(window)
            if (suffix.length == 2 && suffix != prev && isCjkOrKana(suffix.last())) recordInField(suffix, surface)
        }
        preceding = advance(committedText, language, explicit)
        lastCommittedToken = if (endsSentence(committedText)) {
            ""
        } else if (surface.isNotEmpty() && surface.length <= MAX_TOKEN_LEN && !isAllPunctOrSpace(surface)) {
            if (surface.all { it.code < 128 && it.isLetter() }) surface.lowercase() else surface
        } else {
            extractLastToken(window)
        }
    }

    /**
     * Decays recent confirmed readings. One short Latin insertion inside a CJK clause stays weak,
     * while successive complete words can switch the preference. The native scorer also sees text.
     */
    private fun advance(inserted: String, language: Lang?, explicit: Boolean): PrecedingText {
        val text = trimSurrogateSafe(window + inserted)
        if (inserted.any { it in ".。!！?？\n\r" }) return PrecedingText(text)
        val token = inserted.trim()
        if (token.isEmpty()) return preceding.copy(text = text)
        val comma = token.last() in ",，、;；:："
        val word = token.trimEnd(',', '，', '、', ';', '；', ':', '：')
        val acronym = language == Lang.ENGLISH && (word.length == 1 || word.length <= 4 && word.all { it in 'A'..'Z' })
        val weak = acronym || token.none { it.isLetter() }
        val embedded = language == Lang.ENGLISH && maxOf(preceding.chinese, preceding.japanese) > 0 && preceding.english == 0
        val retain = when {
            comma -> 35
            weak || embedded -> 80
            explicit -> 35
            else -> 55
        }
        val strength = when {
            language == null || weak -> 0
            embedded -> 18
            comma -> if (explicit) 26 else 12
            explicit -> 75
            else -> 36
        }
        /** Combines one recent score and this commit, bounded by the wire format. */
        fun score(old: Int, target: Lang) = (old * retain / 100 + if (language == target) strength else 0).coerceAtMost(100)
        return PrecedingText(text, score(preceding.chinese, Lang.CHINESE), score(preceding.japanese, Lang.JAPANESE),
            score(preceding.english, Lang.ENGLISH))
    }

    /** Rolls back the window and in-field pair recorded by the immediately preceding [onCommit]. */
    fun onUndo() {
        val prevWin = undoWindow ?: return
        preceding = prevWin
        confirmedEnd = undoEnd
        undoWindow = null
        for ((prev, surface) in undoPairs) decrementInField(prev, surface)
        undoPairs.clear()
        lastCommittedToken = undoToken
        undoToken = ""
    }

    /** Drops [count] trailing UTF-16 units without splitting a surrogate pair. */
    fun onBackspaceCommitted(count: Int = 1) {
        if (window.isEmpty() || count <= 0) return
        var end = (window.length - count).coerceAtLeast(0)
        if (end > 0 && end < window.length && Character.isHighSurrogate(window[end - 1]) &&
            Character.isLowSurrogate(window[end])
        ) {
            end--
        }
        if (confirmedEnd >= 0) confirmedEnd = (confirmedEnd - (window.length - end)).coerceAtLeast(0)
        preceding = PrecedingText(window.substring(0, end))
        undoWindow = null
        undoPairs.clear()
        lastCommittedToken = extractLastToken(window)
    }

    /** Clears all in-memory context, undo history, and ephemeral in-field pairs. */
    fun reset() {
        preceding = PrecedingText.EMPTY
        confirmedEnd = -1
        pendingDelete = 0
        undoEnd = -1
        undoToken = ""
        undoWindow = null
        undoPairs.clear()
        lastCommittedToken = ""
        totalPairs = 0
        inField.clear()
    }

    /** Returns the highest in-field repeat count for choosing [surface] right after the current context. */
    fun inFieldCount(surface: String, keys: List<String> = currentLookupKeys()): Int {
        val clean = surface.trim()
        if (clean.isEmpty() || inField.isEmpty() || endsSentence(window)) return 0
        var best = 0
        for (key in keys) {
            val c = inField[key]?.get(clean) ?: 0
            if (c > best) best = c
        }
        return best
    }

    /**
     * Returns up to [limit] next-word surfaces chosen at least [minCount] times right after the
     * current context inside this field, ordered by descending count (for Stage E-1, T10-N01).
     */
    fun topNextWords(limit: Int = 5, minCount: Int = 2): List<String> {
        if (inField.isEmpty() || window.isEmpty() || endsSentence(window)) return emptyList()
        val scores = LinkedHashMap<String, Int>()
        for (key in currentLookupKeys()) {
            inField[key]?.forEach { (surface, count) ->
                if (count >= minCount) {
                    val prev = scores[surface] ?: 0
                    if (count > prev) scores[surface] = count
                }
            }
        }
        return scores.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    /** Returns candidate lookup keys derived from the trailing token of [window] (longest first). */
    fun currentLookupKeys(): List<String> {
        if (window.isEmpty() || endsSentence(window)) return emptyList()
        val out = ArrayList<String>(3)
        if (lastCommittedToken.isNotEmpty()) out += lastCommittedToken
        val extracted = extractLastToken(window)
        if (extracted.isNotEmpty() && extracted !in out) out += extracted
        if (extracted.length >= 2 && isCjkOrKana(extracted.last())) {
            val tail1 = extracted.substring(extracted.length - 1)
            if (tail1 !in out) out += tail1
        }
        return out
    }

    /** Records only effective increments so undo preserves saturated and capacity-limited counts. */
    private fun recordInField(prev: String, surface: String) {
        if (totalPairs >= MAX_PAIRS && inField[prev]?.containsKey(surface) != true) return
        val bucket = inField.getOrPut(prev) { LinkedHashMap() }
        val before = bucket[surface]
        if (before == null) totalPairs++
        if (before == 100) return
        bucket[surface] = (before ?: 0) + 1
        undoPairs += prev to surface
    }

    /** Reverts one increment and releases an empty bucket's capacity. */
    private fun decrementInField(prev: String, surface: String) {
        val bucket = inField[prev] ?: return
        val cur = bucket[surface] ?: return
        if (cur <= 1) {
            bucket.remove(surface)
            totalPairs = (totalPairs - 1).coerceAtLeast(0)
            if (bucket.isEmpty()) inField.remove(prev)
        } else {
            bucket[surface] = cur - 1
        }
    }

    companion object {
        /** Maximum UTF-16 code units kept before the cursor (PLAN §9.11). */
        const val MAX_WINDOW = 32
        private const val MAX_TOKEN_LEN = 24
        private const val MAX_PAIRS = 256

        /** Trims [s] from the left to at most [MAX_WINDOW] UTF-16 units without leaving a lone low surrogate. */
        fun trimSurrogateSafe(s: String, maxUnits: Int = MAX_WINDOW): String {
            if (s.length <= maxUnits) return s
            var start = s.length - maxUnits
            if (Character.isLowSurrogate(s[start]) && start > 0 && Character.isHighSurrogate(s[start - 1])) {
                start++
            }
            return s.substring(start)
        }

        /** Whether [s] ends with sentence-terminating punctuation or a newline (ignoring trailing spaces). */
        fun endsSentence(s: String): Boolean {
            var i = s.length - 1
            while (i >= 0 && s[i] == ' ') i--
            if (i < 0) return false
            return s[i] in ".。!！?？\n\r"
        }

        private fun isAllPunctOrSpace(s: String): Boolean =
            s.all { it.isWhitespace() || it in ".。!！?？,，、;；:：()（）[]{}\"'" }

        private fun isCjkOrKana(c: Char): Boolean =
            c in '\u3040'..'\u30ff' || c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf'

        /** Extracts the trailing lowercase ASCII word or trailing 1–2 CJK/kana characters from [s]. */
        fun extractLastToken(s: String): String {
            if (s.isEmpty() || endsSentence(s)) return ""
            var end = s.length
            var hadSpace = false
            while (end > 0 && s[end - 1] == ' ') {
                hadSpace = true
                end--
            }
            if (end == 0) return ""
            val last = s[end - 1]
            if (last in 'a'..'z' || last in 'A'..'Z') {
                var start = end - 1
                while (start > 0 && (s[start - 1] in 'a'..'z' || s[start - 1] in 'A'..'Z' || s[start - 1] == '\'')) {
                    start--
                }
                return s.substring(start, end).lowercase().takeLast(MAX_TOKEN_LEN)
            }
            if (hadSpace) return ""
            if (isCjkOrKana(last)) {
                val start = if (end >= 2 && isCjkOrKana(s[end - 2])) end - 2 else end - 1
                return s.substring(start, end)
            }
            return ""
        }
    }
}
