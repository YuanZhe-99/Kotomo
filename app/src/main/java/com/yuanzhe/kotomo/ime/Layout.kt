package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.settings.KeyStyle

/** Names what a key does; the keyboard view hands it to the service unchanged. */
sealed interface KeyAction {
    /** Types [text] (a letter, digit or punctuation mark). */
    data class Text(val text: String) : KeyAction
    data object Shift : KeyAction
    data object Backspace : KeyAction
    data object Enter : KeyAction
    data object Space : KeyAction
    /** Shows symbol page [page] (0: digits and common marks, 1: more symbols). */
    data class Symbols(val page: Int) : KeyAction
    data object Letters : KeyAction
    /** Opens the emoji panel; a long press opens the language choice instead. */
    data object Emoji : KeyAction
    /** Switches to [mode] (chosen from the Emoji key's long-press popup). */
    data class SetMode(val mode: Mode) : KeyAction
    /** Moves the cursor [steps] characters (negative: left), from dragging along the space bar. */
    data class MoveCursor(val steps: Int) : KeyAction
    /** Deletes [count] words before the cursor, from dragging left from backspace. */
    data class DeleteWords(val count: Int) : KeyAction
    /** Moves the one-handed keyboard to [side], or back to full width for OFF. */
    data class SetOneHanded(val side: com.yuanzhe.kotomo.settings.OneHanded) : KeyAction
    /** Sets the one-handed keyboard's width to [percent] of the full width (dragging its inner edge). */
    data class SetOneHandedWidth(val percent: Int) : KeyAction
    /** A key of the PC layout that has no counterpart above (PLAN §10.11). */
    data class Pc(val key: PcKey) : KeyAction
    /** Turns the last kana typed into its voiced, half-voiced or small form, in turn (the flick layout's ゛゜小 key). */
    data object KanaModify : KeyAction
}

/**
 * Input modes the keyboard offers; Mixed accepts pinyin, romaji and English in one string. PC
 * (PLAN §10.11) converts nothing: it sends PC key events to apps such as remote desktops.
 */
enum class Mode { MIXED, CHINESE, JAPANESE, ENGLISH, PC }

/**
 * Describes one key: what it shows, what it does and how much of its row it takes.
 *
 * Notes: [hint] is drawn in the key's corner; [more] lists what a long press offers in its popup
 * (the first is preselected); [width] is relative to the other keys of the row; [function] keys
 * use the darker key color. [flick] (the 12-key Japanese layout, PLAN §10.9) holds what a tap and
 * a flick left, up, right and down type, in that order; empty strings mean nothing.
 */
data class Key(
    val label: String,
    val action: KeyAction,
    val width: Float = 1f,
    val hint: String? = null,
    val more: List<String> = emptyList(),
    val function: Boolean = false,
    val flick: List<String> = emptyList(),
)

/**
 * One keyboard row. [lead] and [trail] are empty widths (in key units) that centre a shorter row.
 * In a split layout, [splitAt] is the index of the first key of the right half; a row without
 * one spans the whole width, its [Key.width]s counted in units of a half's letter key, and its
 * space bar takes what is left.
 */
data class Row(val keys: List<Key>, val lead: Float = 0f, val trail: Float = 0f, val splitAt: Int = -1)

/** Places a key in view coordinates (pixels); the box excludes the gap around the key. */
data class PlacedKey(val key: Key, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
}

/**
 * Places a long-press popup of choices above a key within a keyboard width, with each cell at
 * most [cellWidth] wide.
 *
 * Notes: for character/symbol choices the default choice (caller index 0) sits at [selected]
 * directly over the key while secondary choices fan outward; [order] maps each visual slot left to
 * right to the caller's choice index.
 */
data class PlacedPopup(
    val left: Float,
    val cellWidth: Float,
    val selected: Int,
    val order: List<Int>,
)

/** Holds the rows of one keyboard page and maps it to view coordinates. */
data class Layout(val rows: List<Row>) {

    /**
     * Lays the rows out from the top of a [width]-wide area.
     *
     * Inputs: [keyHeight] and [rowGap] per row; [gap] between keys; [half] > 0 lays split rows
     * out as two halves of exactly that width at both edges, the middle left empty (the thumb
     * zones stay the same size on any screen).
     * Returns: every key with its box, rows top to bottom and keys left to right.
     */
    fun place(width: Float, keyHeight: Float, rowGap: Float, gap: Float, half: Float = 0f): List<PlacedKey> {
        val out = mutableListOf<PlacedKey>()
        val splitRows = half > 0f && rows.any { it.splitAt >= 0 }
        rows.forEachIndexed { index, row ->
            val top = index * (keyHeight + rowGap)
            fun segment(keys: List<Key>, from: Float, to: Float, lead: Float, trail: Float) {
                val units = lead + trail + keys.sumOf { it.width.toDouble() }.toFloat()
                val unit = (to - from + gap) / units
                var x = from + lead * unit
                for (key in keys) {
                    val w = key.width * unit
                    out += PlacedKey(key, x, top, x + w - gap, top + keyHeight)
                    x += w
                }
            }
            when {
                // A keypad has no split point. Stretching just the Space row would offset its columns.
                !splitRows -> segment(row.keys, 0f, width, row.lead, row.trail)
                row.splitAt >= 0 -> {
                    segment(row.keys.subList(0, row.splitAt), 0f, half, row.lead, 0f)
                    segment(row.keys.subList(row.splitAt, row.keys.size), width - half, width, 0f, row.trail)
                }
                else -> {
                    // A whole-width row: keys keep a half's key unit and the space bar stretches.
                    val unit = (half + gap) / 5.5f
                    val fixed = row.keys.filter { it.action != KeyAction.Space }.sumOf { it.width.toDouble() }.toFloat() * unit
                    val space = width + gap - fixed
                    var x = 0f
                    for (key in row.keys) {
                        val w = if (key.action == KeyAction.Space) space else key.width * unit
                        out += PlacedKey(key, x, top, x + w - gap, top + keyHeight)
                        x += w
                    }
                }
            }
        }
        return out
    }

    companion object {
        /** The syllable separator key's label, on the 9-key page and in Shift's place (B1). */
        const val SEPARATOR = "分词"

        /**
         * Finds the key a touch at ([x], [y]) means.
         *
         * Returns: the key whose box contains the point, otherwise the nearest key in the touched
         * row (touches in gaps, margins and the split's middle still type), or null for none.
         */
        fun hit(keys: List<PlacedKey>, x: Float, y: Float): PlacedKey? {
            keys.firstOrNull { x >= it.left && x < it.right && y >= it.top && y < it.bottom }?.let { return it }
            val row = keys.minByOrNull { kotlin.math.abs(it.centerY - y) }?.centerY ?: return null
            return keys.filter { it.centerY == row }.minByOrNull { kotlin.math.abs(it.centerX - x) }
        }

        /** The corner hints of the letter keys (design: digits on the top row, symbols below). */
        private val hints = mapOf(
            'q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5", 'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0",
            'a' to "@", 's' to "#", 'd' to "$", 'f' to "%", 'g' to "&", 'h' to "-", 'j' to "+", 'k' to "(", 'l' to ")",
            'z' to "*", 'x' to "\"", 'c' to "'", 'v' to ":", 'b' to ";", 'n' to "!", 'm' to "?",
        )

        /** Accented letters a long press offers after the hint. */
        private val accents = mapOf(
            'a' to "àáâäæãåā", 'c' to "çćč", 'e' to "èéêëē", 'i' to "ìíîïī", 'n' to "ñń",
            'o' to "òóôöõøōœ", 's' to "ßśš", 'u' to "ùúûüū", 'y' to "ýÿ", 'z' to "žźż",
        )

        /**
         * Builds one letter key: its corner hint and long-press symbols are the person's own
         * ([custom], PLAN §10.9) when set for it, otherwise the design's; accents follow.
         */
        private fun letter(c: Char, shifted: Boolean, custom: Map<Char, String>): Key {
            val s = if (shifted) c.uppercase() else c.toString()
            val own = custom[c]?.codePoints()?.toArray()?.map { String(Character.toChars(it)) }
            val hint = own?.first() ?: hints.getValue(c)
            val accented = accents[c].orEmpty().map { if (shifted) it.uppercase() else it.toString() }
            return Key(s, KeyAction.Text(s), hint = hint, more = ((own ?: listOf(hint)) + accented).distinct())
        }

        private fun letters(chars: String, shifted: Boolean, custom: Map<Char, String> = emptyMap()) = chars.map { letter(it, shifted, custom) }

        /** The row of digits above the letters (PLAN §10.9), split after 5 in a split layout. */
        private fun numberRow(split: Boolean) = Row(symbolKeys("1234567890"), splitAt = if (split) 5 else -1)

        /**
         * Mirrors a row for function keys on the other side (PLAN §10.9): the keys in reverse order,
         * a split row's halves swapped with it.
         */
        private fun Row.mirrored(): Row = Row(keys.reversed(), lead = trail, trail = lead, splitAt = if (splitAt >= 0) keys.size - splitAt else -1)

        /**
         * Applies [style] to a page whose last two rows hold the function keys: the space bar's
         * width, and with [KeyStyle.mirrored] those two rows reversed.
         */
        private fun styled(rows: List<Row>, style: KeyStyle): List<Row> = rows.mapIndexed { i, row ->
            val spaced = if (style.spacePercent == 100) row else row.copy(keys = row.keys.map { k ->
                if (k.action == KeyAction.Space && row.splitAt < 0) k.copy(width = k.width * style.spacePercent / 100f) else k
            })
            if (style.mirrored && i >= rows.size - 2) spaced.mirrored() else spaced
        }

        private fun shift() = Key("⇧", KeyAction.Shift, 1.5f, function = true)
        /** The syllable separator in Shift's place while pinyin is composed (B1), labeled as on the 9-key page. */
        private fun separator() = Key(SEPARATOR, KeyAction.Text("'"), 1.5f, function = true)
        private fun backspace() = Key("⌫", KeyAction.Backspace, 1.5f, function = true)

        /**
         * Builds the letter page for [mode]; [shifted] shows capitals; [split] marks the rows for
         * the split layout (g and v appear on both halves, as on the design); [field] adapts the
         * bottom row (PLAN §8.7): e-mail fields put @ in the comma's place, web addresses / and a
         * .com key in place of Emoji; both, and code-like fields, use ASCII punctuation. [hinge]
         * (split only) gives the bottom row a space bar on each side of a vertical hinge. [style]
         * adds the number row, custom long-press symbols, the space width and mirroring (PLAN §10.9).
         * [separator] puts the syllable separator `'` in Shift's place (B1: Chinese or Mixed mode
         * composing pinyin, `keys.shift_separator` on).
         */
        fun letters(
            mode: Mode, shifted: Boolean, split: Boolean = false, field: Field = Field.TEXT, hinge: Boolean = false, style: KeyStyle = KeyStyle(),
            separator: Boolean = false,
        ): Layout {
            val first = if (separator) separator() else shift()
            val custom = style.longPress
            val rows = if (split) {
                listOf(
                    Row(letters("qwertyuiop", shifted, custom), splitAt = 5),
                    Row(letters("asdfgghjkl", shifted, custom), lead = 0.35f, trail = 0.35f, splitAt = 5),
                    Row(listOf(first) + letters("zxcvvbnm", shifted, custom) + backspace(), splitAt = 5),
                )
            } else {
                listOf(
                    Row(letters("qwertyuiop", shifted, custom)),
                    Row(letters("asdfghjkl", shifted, custom), lead = 0.5f, trail = 0.5f),
                    Row(listOf(first) + letters("zxcvbnm", shifted, custom) + backspace()),
                )
            }
            val digits = if (style.numberRow) listOf(numberRow(split)) else emptyList()
            return Layout(styled(digits + rows + bottomRow(mode, split, KeyAction.Symbols(0), "?123", field).aroundHinge(split && hinge), style))
        }

        /**
         * Builds the keypad of a phone (digits, * # +, separators) or number field (digits, sign,
         * comma and decimal point; a date or time field gets / and : instead).
         * Notes: one layout for every width; the last column holds the function keys.
         */
        fun pad(field: Field): Layout {
            fun k(s: String, vararg more: String) = Key(s, KeyAction.Text(s), more = if (more.isEmpty()) emptyList() else listOf(*more, s))
            val (bottomLeft, bottomRight) = when (field) {
                Field.PHONE -> k("*", "#", ";", ",") to k("#")
                Field.DATETIME -> k("/", "-", ".") to k(":")
                else -> k(",") to k(".")
            }
            val dash = if (field == Field.PHONE) k("-", "(", ")", "/", ".", ",", "N") else k("-", "+")
            return Layout(
                listOf(
                    Row(listOf(k("1"), k("2"), k("3"), dash.copy(function = true))),
                    Row(listOf(k("4"), k("5"), k("6"), Key("", KeyAction.Space, function = true))),
                    Row(listOf(k("7"), k("8"), k("9"), backspace().copy(width = 1f))),
                    Row(listOf(bottomLeft, if (field == Field.PHONE) k("0", "+") else k("0"), bottomRight, Key("⏎", KeyAction.Enter, function = true))),
                ),
            )
        }

        /**
         * Builds the 12-key Japanese flick layout (PLAN §10.9): the kana rows あ–わ, each key typing
         * its あ-column kana on a tap and the い, う, え, お kana on a flick left, up, right and
         * down; ゛゜小 changes the last kana; the side columns hold symbols, Emoji, English,
         * backspace, space and Enter. [style] mirrors the side columns.
         */
        fun flick(style: KeyStyle = KeyStyle()): Layout {
            fun kana(row: String): Key {
                val k = row.map { it.toString() }.let { if (it.size < 5) it + List(5 - it.size) { "" } else it }
                val flick = listOf(k[0], k[1], k[2], k[3], k[4])
                return Key(k[0], KeyAction.Text(k[0]), hint = null, flick = flick)
            }
            fun mark(label: String, flick: List<String>) = Key(label, KeyAction.Text(flick[0]), flick = flick)
            val rows = listOf(
                Row(listOf(Key("?123", KeyAction.Symbols(0), function = true), kana("あいうえお"), kana("かきくけこ"), kana("さしすせそ"), backspace().copy(width = 1f))),
                Row(listOf(Key("☺", KeyAction.Emoji, function = true), kana("たちつてと"), kana("なにぬねの"), kana("はひふへほ"), Key("", KeyAction.Space, function = true))),
                Row(listOf(Key("ABC", KeyAction.SetMode(Mode.ENGLISH), function = true), kana("まみむめも"), kana("や「ゆ」よ"), kana("らりるれろ"), Key("⏎", KeyAction.Enter, function = true))),
                Row(listOf(
                    mark("ー", listOf("ー", "～", "…", "", "")),
                    Key("゛゜小", KeyAction.KanaModify, function = true),
                    mark("わ", listOf("わ", "を", "ん", "ー", "")),
                    mark("、", listOf("、", "，", "・", "：", "；")),
                    mark("。", listOf("。", "？", "！", "…", "")),
                )),
            )
            return Layout(if (style.mirrored) rows.map { r -> r.copy(keys = listOf(r.keys.last()) + r.keys.subList(1, r.keys.size - 1) + r.keys.first()) } else rows)
        }

        /**
         * Builds the Chinese 9-key layout (PLAN §10.9): keys 2–9 carry the letters abc … wxyz and
         * type their digit, which librime's 9-key schema reads as pinyin (64426 → nihao); 分词 types
         * ' to separate syllables. The side columns match the flick layout's (symbols, Emoji,
         * English, backspace, space, Enter); the bottom row holds Chinese punctuation, each with
         * more on a flick. [style] mirrors the side columns.
         */
        fun nineKey(style: KeyStyle = KeyStyle()): Layout {
            fun digit(d: String, letters: String) = Key(letters, KeyAction.Text(d), hint = d)
            fun mark(label: String, flick: List<String>) = Key(label, KeyAction.Text(flick[0]), flick = flick)
            val rows = listOf(
                Row(listOf(Key("?123", KeyAction.Symbols(0), function = true), Key(SEPARATOR, KeyAction.Text("'"), hint = "1"), digit("2", "ABC"), digit("3", "DEF"), backspace().copy(width = 1f))),
                Row(listOf(Key("☺", KeyAction.Emoji, function = true), digit("4", "GHI"), digit("5", "JKL"), digit("6", "MNO"), Key("", KeyAction.Space, function = true))),
                Row(listOf(Key("ABC", KeyAction.SetMode(Mode.ENGLISH), function = true), digit("7", "PQRS"), digit("8", "TUV"), digit("9", "WXYZ"), Key("⏎", KeyAction.Enter, function = true))),
                Row(listOf(
                    mark("，", listOf("，", "、", "；", "：", "…")),
                    mark("。", listOf("。", "…", "·", "—", "")),
                    mark("？", listOf("？", "（", "）", "“", "”")),
                    mark("！", listOf("！", "～", "《", "》", "")),
                    mark("、", listOf("、", "「", "」", "【", "】")),
                )),
            )
            return Layout(if (style.mirrored) rows.take(3).map { r -> r.copy(keys = listOf(r.keys.last()) + r.keys.subList(1, r.keys.size - 1) + r.keys.first()) } + rows.last() else rows)
        }

        /**
         * Picks what a flick from ([dx], [dy]) types on a key with [Key.flick]: the tap's kana
         * within [slop], otherwise the direction the finger moved most (left, up, right, down).
         * Returns: the text, or null when that direction has none.
         */
        fun flickText(key: Key, dx: Float, dy: Float, slop: Float): String? {
            val i = when {
                kotlin.math.hypot(dx, dy) < slop -> 0
                kotlin.math.abs(dx) >= kotlin.math.abs(dy) -> if (dx < 0) 1 else 3
                else -> if (dy < 0) 2 else 4
            }
            return key.flick.getOrNull(i)?.takeIf { it.isNotEmpty() }
        }

        /**
         * Long-press variants of symbols: for full-width symbols the half-width counterpart comes first
         * and the full-width mark second (so [widthMarks] labels both widths); for half-width symbols
         * the primary variant comes first and the key's own mark last.
         */
        private val symbolMore: Map<String, List<String>> = mapOf(
            // Full-width symbols (Page 0 and Page 1 in Chinese, Mixed and Japanese modes):
            "￥" to listOf("¥", "￥", "$", "€", "£"),
            "（" to listOf("(", "（", "【", "〔"),
            "）" to listOf(")", "）", "】", "〕"),
            "“" to listOf("\"", "“", "「", "『"),
            "”" to listOf("\"", "”", "」", "』"),
            "‘" to listOf("'", "‘", "『"),
            "’" to listOf("'", "’", "』"),
            "「" to listOf("[", "「", "『", "\""),
            "」" to listOf("]", "」", "』", "\""),
            "『" to listOf("[", "『", "「", "\""),
            "』" to listOf("]", "』", "」", "\""),
            "【" to listOf("[", "【", "〔", "("),
            "】" to listOf("]", "】", "〕", ")"),
            "《" to listOf("<", "《", "〈", "«"),
            "》" to listOf(">", "》", "〉", "»"),
            "〈" to listOf("<", "〈", "《", "‹"),
            "〉" to listOf(">", "〉", "》", "›"),
            "、" to listOf(",", "、", "\\", "，"),
            "；" to listOf(";", "；"),
            "：" to listOf(":", "："),
            "・" to listOf("/", "・", ".", "·", "•"),
            "·" to listOf("`", "·", ".", "•"),
            "？" to listOf("?", "？", "¿"),
            "！" to listOf("!", "！", "¡"),
            "…" to listOf("...", "…", ".", "⋯"),
            "—" to listOf("-", "—", "–", "_"),
            "～" to listOf("~", "～", "〜"),
            "｜" to listOf("|", "｜", "¦"),
            // Half-width symbols:
            "$" to listOf("€", "£", "¥", "¢", "₩", "$"),
            "¥" to listOf("￥", "$", "€", "£", "¥"),
            "-" to listOf("—", "–", "_", "ー", "-"),
            "_" to listOf("-", "—", "_"),
            "\"" to listOf("“", "”", "„", "«", "»", "\""),
            "'" to listOf("‘", "’", "‚", "‹", "›", "'"),
            "?" to listOf("？", "¿", "?"),
            "!" to listOf("！", "¡", "!"),
            ":" to listOf("：", ":"),
            ";" to listOf("；", ";"),
            "%" to listOf("‰", "%"),
            "(" to listOf("[", "{", "<", "（", "("),
            ")" to listOf("]", "}", ">", "）", ")"),
            "[" to listOf("【", "「", "『", "〔", "["),
            "]" to listOf("】", "」", "』", "〕", "]"),
            "*" to listOf("×", "★", "†", "‡", "*"),
            "=" to listOf("≠", "≈", "∞", "="),
            "/" to listOf("÷", "\\", "/"),
            "\\" to listOf("/", "|", "\\"),
            "|" to listOf("｜", "¦", "|"),
            "~" to listOf("～", "〜", "~"),
            "`" to listOf("·", "・", "•", "`"),
            "+" to listOf("±", "+"),
            "<" to listOf("≤", "«", "《", "<"),
            ">" to listOf("≥", "»", "》", ">"),
            "°" to listOf("℃", "℉", "′", "″", "°"),
            "." to listOf("…", "。", "."),
        )

        private fun symbolKeys(s: String) = s.codePoints().toArray().map { cp ->
            val c = String(Character.toChars(cp))
            Key(c, KeyAction.Text(c), more = symbolMore[c].orEmpty())
        }

        /**
         * Builds symbol page [page] for [mode]: page 0 has the digits and the marks used most
         * (including `/`, `*`, and `_` in every mode), page 1 more symbols (including `\`, `[ ]`,
         * `{ }`, `< >`, `` ` ``, `|`, `%`, `=`, `^`); Chinese and Mixed use full-width Chinese
         * punctuation, Japanese its own marks, English and PC ASCII. Across both pages every mode
         * exposes all 32 printable ASCII symbols with no duplicate keys and unbroken bracket/quote
         * pairs in split layouts. The third row's first key switches page; the bottom row returns
         * to letters. Many symbols offer variants on long press. [style] sets the space width and
         * mirroring (PLAN §10.9).
         */
        fun symbols(mode: Mode, split: Boolean = false, page: Int = 0, hinge: Boolean = false, style: KeyStyle = KeyStyle()): Layout {
            val (row2, row3) = when (mode) {
                Mode.ENGLISH, Mode.PC -> if (page == 0) "@#\$_&-+()/" to "*\"':;!?" else "~`|•√π÷×¶∆" to "%©®™✓[]<>"
                Mode.JAPANESE -> if (page == 0) "@#￥_&-+（）/" to "*「」；：・？！" else "…『』【】〈〉《》～" to "\"'[]{}<>"
                Mode.MIXED, Mode.CHINESE -> if (page == 0) "@#￥_&-+（）/" to "*“”、；：？！" else "·【】《》「」—…～" to "‘’[]{}<>"
            }
            val row1 = if (page == 0) "1234567890" else when (mode) {
                Mode.ENGLISH, Mode.PC -> "£€¥¢^°={}\\"
                else -> "£€\$%^°=`|\\"
            }
            val switch = Key(if (page == 0) "=\\<" else "?123", KeyAction.Symbols(1 - page), 1.5f, function = true)
            val third = listOf(switch) + symbolKeys(row3) + backspace()
            val rows = if (split) {
                listOf(
                    Row(symbolKeys(row1), splitAt = 5),
                    Row(symbolKeys(row2), splitAt = 5),
                    Row(third, splitAt = 1 + (third.size - 2) / 2),
                )
            } else {
                listOf(Row(symbolKeys(row1)), Row(symbolKeys(row2)), Row(third))
            }
            return Layout(styled(rows + bottomRow(mode, split, KeyAction.Letters, "ABC", halfWidth = true).aroundHinge(split && hinge), style))
        }

        /**
         * The design's bottom row: page switch, comma, Emoji, space, full stop, enter.
         * Notes: on the phone the comma and full stop are light keys and Emoji a dark one; split,
         * the other way round. [halfWidth] (used on symbol pages) makes the comma and full stop
         * half-width (`,` and `.`) with full-width defaults on long press.
         */
        private fun bottomRow(
            mode: Mode,
            split: Boolean,
            page: KeyAction,
            pageLabel: String,
            field: Field = Field.TEXT,
            halfWidth: Boolean = false,
        ): Row {
            val emoji = Key("☺", KeyAction.Emoji, function = !split)
            when (field) {
                Field.EMAIL, Field.URL -> {
                    val email = field == Field.EMAIL
                    val first = if (email) Key("@", KeyAction.Text("@"), more = listOf("-", "_", "+", "@"), function = split)
                    else Key("/", KeyAction.Text("/"), more = listOf(":", "-", "_", "?", "=", "&", "#", "/"), function = split)
                    val domains = listOf(".com", ".net", ".org", ".cn", ".jp", ".io")
                    return Row(
                        listOf(
                            Key(pageLabel, page, if (split) 1.5f else 1.4f, function = true),
                            first,
                            if (email) emoji else Key(".com", KeyAction.Text(".com"), more = domains, function = !split),
                            Key("", KeyAction.Space, 4.6f),
                            Key(".", KeyAction.Text("."), more = if (email) domains else listOf("-", "_", "."), function = split),
                            Key("⏎", KeyAction.Enter, 1.5f, function = true),
                        ),
                    )
                }
                Field.CODE -> return bottomRow(Mode.ENGLISH, split, page, pageLabel)
                else -> Unit
            }
            // On letter pages full-width bottom-row keys default to half-width first (C5 inverse);
            // on symbol pages (halfWidth) they type half-width `,`/`.` and default to full-width first.
            val (comma, stop) = if (halfWidth) "," to "." else punctuation(mode)
            val (commaMore, stopMore) = when {
                mode == Mode.ENGLISH || mode == Mode.PC -> listOf("，", ",", "、", ";", ":", "'", "\"") to listOf("。", ".", "．", "…", "?", "!")
                halfWidth && mode == Mode.JAPANESE -> listOf("、", ",", "，", "；", "：", "・") to listOf("。", ".", "．", "…", "？", "！")
                halfWidth -> listOf("，", ",", "、", "；", "：", "“”") to listOf("。", ".", "．", "…", "？", "！")
                mode == Mode.JAPANESE -> listOf(",", "、", "，", "；", "：", "・") to listOf(".", "。", "．", "…", "？", "！")
                else -> listOf(",", "，", "、", "；", "：", "“”") to listOf(".", "。", "．", "…", "？", "！")
            }
            return Row(
                listOf(
                    Key(pageLabel, page, if (split) 1.5f else 1.4f, function = true),
                    Key(comma, KeyAction.Text(comma), more = commaMore, function = split),
                    emoji,
                    Key("", KeyAction.Space, 4.6f),
                    Key(stop, KeyAction.Text(stop), more = stopMore, function = split),
                    Key("⏎", KeyAction.Enter, 1.5f, function = true),
                ),
            )
        }

        /**
         * Splits a whole-width bottom row around a hinge when [apply] is set: the space bar becomes
         * one bar on each side, so no key spans the hinge (PLAN §8.10).
         */
        private fun Row.aroundHinge(apply: Boolean): Row {
            val i = keys.indexOfFirst { it.action == KeyAction.Space }
            if (!apply || i < 0) return this
            val bar = keys[i].copy(width = HINGE_SPACE)
            return Row(keys.subList(0, i) + bar + bar + keys.subList(i + 1, keys.size), splitAt = i + 1)
        }

        /** The width of each space bar beside a hinge, in key units. */
        private const val HINGE_SPACE = 2.3f

        /**
         * Lays out a long-press popup row of [count] items over a key centred at [anchorCenter]
         * within [width] pixels, shrinking cells below [maxCell] only when the row would overflow
         * [width].
         *
         * Inputs: [reorder] is true for a key's [Key.more] choices (index 0 moves directly over the
         * key and the remaining choices fan outward left on right-side keys and right on left-side
         * keys) and false for fixed-order popups such as the language choice (where [selected] keeps
         * its place).
         * Returns: the popup's [PlacedPopup] geometry and slot-to-choice mapping.
         */
        fun placePopup(
            count: Int,
            selected: Int,
            anchorCenter: Float,
            width: Float,
            maxCell: Float,
            reorder: Boolean = true,
        ): PlacedPopup {
            if (count <= 0) return PlacedPopup(0f, maxCell, 0, emptyList())
            val cellW = if (width > 0f && count * maxCell > width) width / count else maxCell
            val maxLeft = (width - count * cellW).coerceAtLeast(0f)
            if (!reorder) {
                val left = (anchorCenter - cellW * (selected + 0.5f)).coerceIn(0f, maxLeft)
                return PlacedPopup(left, cellW, selected.coerceIn(0, count - 1), (0 until count).toList())
            }
            val rightHalf = width > 0f && anchorCenter > width * 0.5f
            val desiredLeft = if (rightHalf) anchorCenter - cellW * (count - 0.5f) else anchorCenter - cellW * 0.5f
            val left = desiredLeft.coerceIn(0f, maxLeft)
            val anchorSlot = ((anchorCenter - left) / cellW).toInt().coerceIn(0, count - 1)
            val slots = ArrayList<Int>(count)
            slots.add(anchorSlot)
            for (d in 1 until count) {
                val first = if (rightHalf) anchorSlot - d else anchorSlot + d
                val second = if (rightHalf) anchorSlot + d else anchorSlot - d
                if (first in 0 until count) slots.add(first)
                if (second in 0 until count) slots.add(second)
            }
            val order = IntArray(count)
            slots.forEachIndexed { choiceIndex, slot -> order[slot] = choiceIndex }
            return PlacedPopup(left, cellW, anchorSlot, order.toList())
        }

        /**
         * Marks which popup choices are full-width (true) or half-width (false), for a popup that
         * offers both kinds; null where it says nothing (letters, or a popup with one kind only).
         * Notes: full-width covers the fullwidth forms block, CJK symbols and punctuation, and the
         * curly quotes, ellipsis, middle dot and dash used in Chinese text; half-width covers
         * printable ASCII punctuation (including multi-character ASCII such as `...`) and `¥`.
         */
        fun widthMarks(choices: List<String>): List<Boolean?> {
            fun kind(s: String): Boolean? {
                if (s.isEmpty()) return null
                if (s.all { it.code in 0x21..0x7E && !it.isLetterOrDigit() }) return false
                if (s.codePointCount(0, s.length) != 1) return null
                val cp = s.codePointAt(0)
                return when {
                    cp in 0xFF01..0xFF60 || cp in 0xFFE0..0xFFE6 || cp in 0x3000..0x303F ||
                        cp in listOf(0x00B7, 0x2018, 0x2019, 0x201C, 0x201D, 0x2026, 0x2014, 0x22EF, 0x30FB) -> true
                    cp == 0x00A5 -> false
                    else -> null
                }
            }
            val kinds = choices.map(::kind)
            return if (true in kinds && false in kinds) kinds else choices.map { null }
        }

        /** Returns the comma and full stop for [mode]: Chinese and Japanese forms or ASCII. */
        fun punctuation(mode: Mode) = when (mode) {
            Mode.MIXED, Mode.CHINESE -> "，" to "。"
            Mode.JAPANESE -> "、" to "。"
            Mode.ENGLISH, Mode.PC -> "," to "."
        }
    }
}
