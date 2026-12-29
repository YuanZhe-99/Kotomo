package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.settings.ChineseScript
import java.io.File

/**
 * Ranks existing Taiwan and Hong Kong candidates using OpenCC phrase outputs and supplementary
 * Hong Kong vocabulary from CLDR. Supplemental evidence never displaces the first suggestion.
 *
 * Notes: pure Kotlin besides [words], which reads a file (engine thread); unit-tested
 * (RegionalTest) and run by the conversion corpus (T11). Words are matched as librime shows them,
 * after its OpenCC filter.
 */
object Regional {
    const val HK_NAMES = "regional-hk.txt"
    /** How far down the list a regional word may be and still move to the front. */
    const val WITHIN = 8

    /** Names the phrase table of [script], or null for a script without regional words. */
    fun table(script: ChineseScript): String? = when (script) {
        ChineseScript.TAIWAN -> "TWPhrases.txt"
        ChineseScript.HONG_KONG -> "HKPhrases.txt"
        else -> null
    }

    /**
     * Reads the regional words of an OpenCC phrase table: every value after the tab (`鼠標	滑鼠`
     * gives 滑鼠), several separated by spaces; comments and malformed lines are skipped.
     * Returns: the words; empty when the file is missing or unreadable.
     */
    fun words(file: File): Set<String> = runCatching { parse(file.readText()) }.getOrDefault(emptySet())

    /** Parses an OpenCC phrase table's text into its values (see [words]). */
    fun parse(text: String): Set<String> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line -> line.substringAfter('\t', "").takeIf { it.isNotBlank() } }
        .flatMap { it.trim().split(' ') }
        .filter { it.length >= 2 }
        .toSet()

    /**
     * Moves OpenCC phrases in the first [WITHIN] slots first, followed by supplemental names.
     * Preserves the leading candidate ahead of supplemental names and retains each engine index.
     * Only the bounded head needs inspection. Entries outside the head stay in place.
     */
    fun <T> promote(entries: List<Pair<String, T>>, words: Set<String>, names: Set<String> = emptySet(),
                    isEngine: (T) -> Boolean): List<Pair<String, T>> {
        if (entries.size < 2 || (words.isEmpty() && names.isEmpty())) return entries
        val end = minOf(WITHIN, entries.size)
        val head = entries.subList(0, end)
        if (head.none { (text, at) -> isEngine(at) && (text in words || text in names) }) return entries
        val sorted = head.sortedBy { (text, at) ->
            when {
                !isEngine(at) -> 2
                text in words -> 0
                text in names -> 1
                else -> 2
            }
        }.toMutableList()
        if (sorted.first().first !in words) sorted.add(0, sorted.removeAt(sorted.indexOf(entries.first())))
        return sorted + entries.subList(end, entries.size)
    }
}
