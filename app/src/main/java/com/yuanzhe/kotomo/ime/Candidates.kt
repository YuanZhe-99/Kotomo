package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Origin

/**
 * Builds the candidate lists the candidate bar shows from each engine's results.
 *
 * Notes: pure functions, so the conversion corpus (tests/conversion) runs the same assembly on the
 * host that the keyboard runs on the device.
 */
internal object Candidates {
    /** The most emoji suggested for one composition. */
    const val EMOJI_SUGGESTIONS = 3
    /** The place emoji take in the list: after the two most likely words. */
    const val EMOJI_POSITION = 2
    /** The place the best emoji of a word typed in full takes: after the three most likely words (C2). */
    const val EMOJI_WHOLE = 3
    /** The most Chinese candidates read from librime per update. */
    const val CHINESE_LIMIT = 30

    /**
     * One Japanese candidate: what it commits, the hiragana reading it stands for, whether it is
     * [cross]-language (typed as pinyin or English, from the coordinator) and, for those, whether
     * the coordinator ranked it before its own reading of the letters as romaji ([leads]).
     */
    data class Japanese(
        val text: String,
        val reading: String,
        val cross: Boolean = false,
        val leads: Boolean = false,
        val particle: Boolean = false,
        /** Reached through a Japanese fuzzy rule (`japanese.fuzzy.*`, feedback B4). */
        val fuzzy: Boolean = false,
    )

    /** The most cross-language candidates Japanese mode adds to Mozc's own. */
    const val JAPANESE_CROSS = 3

    /** The most fuzzy-rule candidates Japanese mode adds, and how many of Mozc's stand before the later ones. */
    const val JAPANESE_FUZZY = 3
    const val JAPANESE_FUZZY_AFTER = 2

    /**
     * Picks Japanese mode's cross-language candidates out of the coordinator's [snapshot] of the
     * same letters (PLAN §2.3: Japanese mode also reads pinyin and English as Japanese).
     * Returns: its candidates written in Japanese that hold a cross-language piece, best first,
     * each with its reading; those the coordinator put before its first candidate typed as
     * romaji throughout are marked [Japanese.leads]. Before them comes the coordinator's best
     * sentence typed as romaji throughout when it reads a `wa`, `o` or `e` as the particle は, を
     * or へ ([Japanese.particle]): Mozc's own session reads those letters as わ, お and え
     * (`watashiwanihonjin`, PLAN §5.4); a sentence that ends in letters still being typed is
     * not one. With [fuzzy] (a `japanese.fuzzy.*` rule is on), the candidates the coordinator
     * reached through a fuzzy reading come too, marked [Japanese.fuzzy]. Empty for null.
     */
    fun japaneseCross(snapshot: Snapshot?, fuzzy: Boolean = false): List<Japanese> {
        val all = snapshot?.candidates.orEmpty().filter { it.target == Lang.JAPANESE }
        val plain = all.indexOfFirst { !it.crossLanguage && !it.fuzzy }.let { if (it < 0) all.size else it }
        // A rule piece is a particle unless it is letters still being typed (`shur` → しゅ + r),
        // which Mozc's own session already shows.
        val particle = all.getOrNull(plain)?.takeIf { c -> c.pieces.any { it.origin == Origin.RULE } && c.pieces.none { it.pending } }
            ?.let { c -> Japanese(c.text, c.pieces.joinToString("") { it.reading }, particle = true) }
        return listOfNotNull(particle) + all.withIndex().filter { it.value.crossLanguage || (fuzzy && it.value.fuzzy) }
            .map { (i, c) -> Japanese(c.text, c.pieces.joinToString("") { it.reading }, cross = c.crossLanguage, leads = i < plain, fuzzy = !c.crossLanguage) }
    }

    /**
     * Adds up to [JAPANESE_CROSS] cross-language candidates to Mozc's list for Japanese mode.
     * Inputs: [own] Mozc's candidates ([japanese]); [cross] from [japaneseCross]; [reading] the
     * kana Mozc's romaji table made of the letters.
     * Returns: [own] with the new texts of [cross]: those that lead go right after Mozc's best
     * (romaji first, cross-language next, PLAN §2.3), or in front when the reading still holds
     * letters (`dongjing` is not Japanese as typed, so Mozc's reading of it is a guess); the
     * others, which the coordinator itself ranks below the romaji reading, go last. A sentence
     * read with a particle goes first: it is the romaji reading itself, read correctly.
     * Up to [JAPANESE_FUZZY] fuzzy-rule candidates come as well: those the coordinator ranks
     * before the reading as typed right after Mozc's best (never in its place: what was typed
     * comes first), the others after [JAPANESE_FUZZY_AFTER] of Mozc's own.
     */
    fun japaneseWithCross(own: List<Japanese>, cross: List<Japanese>, reading: String): List<Japanese> {
        val texts = own.mapTo(HashSet()) { it.text }
        val fresh = cross.filter { texts.add(it.text) }
        val added = fresh.filter { !it.fuzzy }.take(JAPANESE_CROSS)
        val (fuzzyLeading, fuzzyTrailing) = fresh.filter { it.fuzzy }.take(JAPANESE_FUZZY).partition { it.leads }
        if (added.isEmpty() && fuzzyLeading.isEmpty() && fuzzyTrailing.isEmpty()) return own
        val first = added.filter { it.particle }
        val (leading, trailing) = added.filter { !it.particle }.partition { it.leads }
        val at = when {
            reading.any { it in 'a'..'z' || it in 'A'..'Z' } -> 0
            reading.length in 1..2 && own.getOrNull(1)?.text == reading -> 2
            else -> minOf(1, own.size)
        }
        val rest = own.drop(at)
        val early = (JAPANESE_FUZZY_AFTER - at).coerceIn(0, rest.size)
        return first + own.take(at) + leading + fuzzyLeading + rest.take(early) + fuzzyTrailing + rest.drop(early) + trailing
    }

    /** The most predicted words placed right after the best sentence. */
    const val JAPANESE_PREDICTIONS = 3

    /**
     * Lists Japanese candidates for a conversion: the whole sentence, the first
     * [JAPANESE_PREDICTIONS] words predicted from the whole reading that are longer than it
     * (completions such as ありがとう for ありがと), the first segment's alternatives with the
     * rest of the sentence, other predictions and kana. After a choice, only free spans may vary.
     * Inputs: [segments] of the whole composition; [predicted] Mozc's predictions for its reading.
     * Returns: each candidate with its reading (a sentence's is the whole reading, a word's its
     * own); empty for no segments; no text twice.
     */
    fun japanese(segments: List<Mozc.Segment>, predicted: List<Mozc.Candidate> = emptyList()): List<Japanese> {
        if (segments.isEmpty()) return emptyList()
        val reading = segments.joinToString("") { it.reading }
        val firsts = segments.map { s -> s.candidates.firstOrNull()?.value ?: s.reading }
        if (segments.any { it.pinned }) {
            val text = firsts.joinToString("")
            return buildList {
                add(Japanese(text, reading))
                var start = 0
                for ((i, part) in segments.withIndex()) {
                    val end = start + firsts[i].length
                    if (!part.pinned) {
                        for (choice in segment(part)) {
                            if (choice.reading == part.reading && choice.text != firsts[i]) {
                                add(Japanese(text.replaceRange(start, end, choice.text), reading))
                            }
                        }
                    }
                    start = end
                }
            }.distinctBy { it.text }
        }
        val rest = firsts.drop(1).joinToString("")
        val restReading = segments.drop(1).joinToString("") { it.reading }
        val seen = HashSet<String>()
        val (completions, others) = predicted.partition { it.reading.length > reading.length && it.reading.startsWith(reading) }
        val early = completions.take(JAPANESE_PREDICTIONS)
        return buildList {
            add(Japanese(firsts.joinToString(""), reading))
            if (reading.length in 1..2 && reading.all { it in 'ぁ'..'ゖ' }) add(Japanese(reading, reading))
            early.forEach { add(Japanese(it.value, it.reading)) }
            segments.first().candidates.filter { it.reading == segments.first().reading }
                .forEach { add(Japanese(it.value + rest, it.reading + restReading)) }
            (completions.drop(early.size) + others).forEach { add(Japanese(it.value, it.reading)) }
            add(Japanese(reading, reading))
            add(Japanese(katakana(reading), reading))
        }.filter { seen.add(it.text) }
    }

    /**
     * Lists the candidates of one segment while it is being edited: its alternatives, then its
     * reading in hiragana and katakana.
     * Returns: the alternatives with the segment's reading; no text twice.
     */
    fun segment(segment: Mozc.Segment): List<Japanese> {
        val seen = HashSet<String>()
        return (segment.candidates.filter { it.reading == segment.reading }.map { Japanese(it.value, it.reading) } +
            Japanese(segment.reading, segment.reading) + Japanese(katakana(segment.reading), segment.reading))
            .filter { seen.add(it.text) }
    }

    /**
     * Lists English suggestions: what was typed stays first (space commits it), then the engine's
     * words, capitalized when the typed word starts with a capital.
     * Inputs: [typed] may be empty, for next-word prediction.
     */
    fun english(typed: String, words: List<String>): List<String> {
        val capital = typed.firstOrNull()?.isUpperCase() == true
        val shown = words.map { if (capital) it.replaceFirstChar(Char::uppercase) else it }
        return if (typed.isEmpty()) shown.distinct() else (listOf(typed) + shown).distinct()
    }

    /**
     * Finds emoji for a composition (English words, pinyin, romaji; CLDR keywords), the person's
     * own mappings for exactly these letters first (PLAN §10.6).
     * Returns: up to [EMOJI_SUGGESTIONS] emoji, best first; none for fewer than two letters.
     */
    fun emoji(index: EmojiIndex?, typed: String, mine: Map<String, List<String>> = emptyMap()): List<String> {
        val key = typed.lowercase().filter { it in 'a'..'z' }
        if (key.length < 2) return emptyList()
        return (mine[key].orEmpty() + index?.lookup(key, EMOJI_SUGGESTIONS).orEmpty()).distinct().take(EMOJI_SUGGESTIONS)
    }

    /**
     * Whether [typed] is a whole emoji word (a key of the index or of the person's own mappings),
     * not just the start of one (C2): the best emoji of a word typed in full is shown early
     * ([EMOJI_WHOLE]), where the bar usually shows it without scrolling.
     */
    fun emojiWhole(index: EmojiIndex?, typed: String, mine: Map<String, List<String>> = emptyMap()): Boolean {
        val key = typed.lowercase().filter { it in 'a'..'z' }
        return key.length >= 2 && (key in mine || index?.has(key) == true)
    }

    /**
     * Finds emoji for the emoji search's [query] (PLAN §8.6): English words, pinyin or romaji
     * matched against the CLDR keywords, spaces ignored (the keys are stored without them).
     * Returns: up to [EMOJI_SEARCH_RESULTS] emoji, best first; none for an empty query.
     */
    fun emojiSearch(index: EmojiIndex?, query: String): List<String> {
        val key = query.lowercase().filter { !it.isWhitespace() }
        if (key.isEmpty()) return emptyList()
        return index?.lookup(key, EMOJI_SEARCH_RESULTS).orEmpty()
    }

    /** The most results the emoji search shows (the bar scrolls; the expand arrow shows all). */
    const val EMOJI_SEARCH_RESULTS = 48

    /** Marks an entry of [chinese] that is not one of librime's candidates. */
    const val TYPED = -2
    const val EMOJI = -1

    /**
     * Lists Chinese candidates: librime's two best, then the letters as typed (English typed in
     * Chinese mode, PLAN §8.2), then the emoji after the first [emojiPosition] of librime's
     * candidates ([emojiPosition], PLAN §10.6), with the rest of librime's around them. With
     * [whole] ([emojiWhole]) the best emoji comes after the first [EMOJI_WHOLE] of librime's.
     * Inputs: [texts] are librime's candidates, best first; [typed] is librime's raw input.
     * Returns: each entry's text with where it comes from: its index in [texts], [TYPED] or
     * [EMOJI]; no text twice. The typed letters are left out when they are empty or are already
     * one of librime's candidates.
     */
    fun chinese(texts: List<String>, typed: String, emoji: List<String>, emojiPosition: Int = EMOJI_POSITION, whole: Boolean = false): List<Pair<String, Int>> {
        val indexed = texts.withIndex().map { it.value to it.index }
        val at = maxOf(emojiPosition, EMOJI_POSITION)
        val letters = if (typed.isEmpty() || typed in texts) emptyList() else listOf(typed to TYPED)
        val seen = HashSet<String>()
        val first = minOf(EMOJI_WHOLE, at)
        val early = if (whole) emoji.take(1) else emptyList()
        return (indexed.take(EMOJI_POSITION) + letters + indexed.subList(minOf(EMOJI_POSITION, indexed.size), minOf(first, indexed.size)) + early.map { it to EMOJI } +
            indexed.drop(first).take(at - first) + emoji.map { it to EMOJI } + indexed.drop(at)).filter { seen.add(it.first) }
    }

    /**
     * Leaves out the entries whose text holds an ideograph the font cannot draw (A11: librime
     * lists rare characters from the CJK extensions that the device's fonts may lack, and they
     * would show as empty boxes).
     * Inputs: [entries] from [chinese] or [mixed]; [canDraw] answers for one ideograph's code
     * point and is asked about ideographs only (emoji come from what the font draws already,
     * letters always draw).
     * Returns: the other entries in order with their source indexes unchanged, so a pick still
     * reaches the engine's own candidate.
     */
    fun drawable(entries: List<Pair<String, Int>>, canDraw: (Int) -> Boolean): List<Pair<String, Int>> =
        entries.filter { (text, _) -> text.codePoints().allMatch { !Character.isIdeographic(it) || canDraw(it) } }

    /**
     * Puts [emoji] into [list] after its first [position] entries, without duplicates; with
     * [whole] ([emojiWhole]) the best one comes after the first [EMOJI_WHOLE] entries.
     */
    fun withEmoji(list: List<String>, emoji: List<String>, position: Int = EMOJI_POSITION, whole: Boolean = false): List<String> {
        if (emoji.isEmpty()) return list
        val at = minOf(position, list.size)
        val first = minOf(EMOJI_WHOLE, at)
        val early = if (whole) emoji.take(1) else emptyList()
        return (list.take(first) + early + list.subList(first, at) + emoji + list.drop(at)).distinct()
    }

    /** Marks an entry of [mixed] that is not one of the snapshot's candidates. */
    const val MIXED_TYPED = -2
    const val MIXED_EMOJI = -1

    /**
     * Lists Mixed-mode candidates from the coordinator's snapshot (PLAN §2.3): its candidates in
     * the engine's order, the emoji after the first [emojiPosition] of them, and last the letters
     * as typed when no candidate is exactly them, so anything typed can always be committed.
     * With [whole] ([emojiWhole]) the best emoji comes after the first [EMOJI_WHOLE] candidates.
     * Inputs: [texts] are the snapshot's candidate texts, best first; [typed] is its composition.
     * Returns: each entry's text with where it comes from: its index in the snapshot,
     * [MIXED_EMOJI] or [MIXED_TYPED]. Identical text is distinct only for different consumption ends.
     */
    fun mixed(texts: List<String>, typed: String, emoji: List<String>, emojiPosition: Int, whole: Boolean = false,
              native: List<SnapshotCandidate> = emptyList()): List<Pair<String, Int>> {
        val indexed = texts.withIndex().map { it.value to it.index }
        val at = minOf(emojiPosition, indexed.size)
        val letters = typed.trim().let { if (it.isEmpty()) emptyList() else listOf(it to MIXED_TYPED) }
        val seen = HashSet<String>()
        val prefixes = HashSet<Pair<String, Int>>()
        val first = minOf(EMOJI_WHOLE, at)
        val early = if (whole) emoji.take(1) else emptyList()
        return (indexed.take(first) + early.map { it to MIXED_EMOJI } + indexed.subList(first, at) + emoji.map { it to MIXED_EMOJI } + indexed.drop(at) + letters)
            .filter { (text, index) ->
                val candidate = native.getOrNull(index)
                val end = candidate?.takeUnless { it.sentence }?.pieces?.lastOrNull()?.end ?: typed.length
                if (end in 1 until typed.length) prefixes.add(text to end) else seen.add(text)
            }
    }

    /** Labels only ambiguous prefix actions with their original input, even when badges are disabled. */
    fun prefixLabels(snapshot: Snapshot): Map<Int, String> {
        if (snapshot.candidates.none { !it.sentence }) return emptyMap()
        val counts = snapshot.candidates.groupingBy { it.text }.eachCount()
        return buildMap {
            snapshot.candidates.forEachIndexed { i, choice ->
                if (choice.sentence || counts[choice.text] == 1 && choice.text != snapshot.input.trim()) return@forEachIndexed
                val end = choice.pieces.lastOrNull()?.end ?: return@forEachIndexed
                if (end in 1 until snapshot.input.length) put(i, snapshot.input.take(end))
            }
        }
    }

    /**
     * Returns the reading the candidate bar shows next to a Mixed-mode candidate (PLAN §9.3):
     * the hiragana of a Japanese candidate that was not typed as romaji throughout (池袋 typed
     * `chidai` shows いけぶくろ), and "" for every other candidate: one typed in its own language
     * needs no reading, and a reading equal to the text says nothing.
     */
    fun mixedReading(candidate: SnapshotCandidate): String {
        if (candidate.target != Lang.JAPANESE || !candidate.crossLanguage) return ""
        val reading = candidate.pieces.joinToString("") { it.reading }
        return if (reading == candidate.text) "" else reading
    }

    /**
     * Places emoji by the emoji weight (`mixed.weight_emoji`, 0–100) in every mode (PLAN §10.6:
     * their own weight, after the words by default): after the two best candidates at 100, one
     * place later for every 20 points below, so at the default of 30 they follow the
     * cross-language candidates as in PLAN §2.3's examples.
     */
    fun emojiPosition(weight: Int): Int = EMOJI_POSITION + (100 - weight.coerceIn(0, 100)) / 20

    /**
     * Builds the spans that choosing [surface] for segment [index] asks Mozc to convert: the
     * segments before it keep their boundaries (and their pinned surface, if any), the segment is
     * pinned, and the segments after it are converted again around it, except those already pinned.
     * Returns: spans in reading order; null for an index out of range.
     * Notes: PLAN §5.6: changing one segment never rewrites the segments already chosen.
     */
    fun pick(segments: List<Mozc.Segment>, index: Int, surface: String): List<Mozc.Span>? {
        if (index !in segments.indices) return null
        val spans = ArrayList<Mozc.Span>()
        segments.forEachIndexed { i, s ->
            spans += when {
                i == index -> Mozc.Span(s.reading, surface)
                s.pinned -> Mozc.Span(s.reading, s.candidates.firstOrNull()?.value ?: s.reading)
                i < index -> Mozc.Span(s.reading, fixed = true)
                else -> Mozc.Span(s.reading)
            }
        }
        return merged(spans)
    }

    /**
     * Builds the spans that shrinking or extending segment [index] by [delta] characters asks
     * Mozc to convert: the segments before it keep their boundaries, the segment keeps its new
     * length, and the remaining free reading is converted up to the next pinned segment.
     * Returns: spans in reading order; null when the segment cannot change that way (it would be
     * empty, or reach past the end of the reading, or [index] is out of range).
     */
    fun resize(segments: List<Mozc.Segment>, index: Int, delta: Int): List<Mozc.Span>? {
        if (index !in segments.indices || delta == 0 || segments[index].pinned) return null
        val reading = segments.joinToString("") { it.reading }
        val start = segments.take(index).sumOf { it.reading.length }
        val length = segments[index].reading.length + delta
        val nextLock = (index + 1 until segments.size).firstOrNull { segments[it].pinned } ?: segments.size
        val freeEnd = segments.take(nextLock).sumOf { it.reading.length }
        if (length <= 0 || length > freeEnd - start) return null
        val spans = ArrayList<Mozc.Span>()
        segments.take(index).forEach { s ->
            spans += if (s.pinned) Mozc.Span(s.reading, s.candidates.firstOrNull()?.value ?: s.reading) else Mozc.Span(s.reading, fixed = true)
        }
        spans += Mozc.Span(reading.substring(start, start + length), fixed = true)
        if (start + length < freeEnd) spans += Mozc.Span(reading.substring(start + length, freeEnd))
        for (s in segments.drop(nextLock)) {
            spans += Mozc.Span(s.reading, if (s.pinned) s.candidates.firstOrNull()?.value ?: s.reading else null)
        }
        return merged(spans)
    }

    /**
     * Preserves complete choices in the unchanged prefix when typing, deleting or finishing romaji.
     * Returns null when no confirmed segment survives the edit.
     */
    fun extend(segments: List<Mozc.Segment>, reading: String): List<Mozc.Span>? {
        if (segments.none { it.pinned }) return null
        var end = 0
        var freeStart = 0
        val spans = mutableListOf<Mozc.Span>()
        for (s in segments) {
            if (!reading.startsWith(s.reading, end)) break
            if (s.pinned) {
                if (freeStart < end) spans += Mozc.Span(reading.substring(freeStart, end))
                spans += Mozc.Span(s.reading, s.candidates.firstOrNull()?.value ?: s.reading)
                freeStart = end + s.reading.length
            }
            end += s.reading.length
        }
        if (spans.isEmpty()) return null
        if (freeStart < reading.length) spans += Mozc.Span(reading.substring(freeStart))
        return spans
    }

    /** Joins neighbouring free spans, so Mozc segments them as one stretch of reading. */
    private fun merged(spans: List<Mozc.Span>): List<Mozc.Span> = buildList {
        for (span in spans) {
            val last = lastOrNull()
            if (last != null && span.surface == null && !span.fixed && last.surface == null && !last.fixed) {
                set(size - 1, Mozc.Span(last.reading + span.reading))
            } else {
                add(span)
            }
        }
    }

    /** Converts hiragana to katakana; other characters stay. */
    fun katakana(text: String) = buildString {
        for (c in text) append(if (c in '\u3041'..'\u3096') c + 0x60 else c)
    }
}
