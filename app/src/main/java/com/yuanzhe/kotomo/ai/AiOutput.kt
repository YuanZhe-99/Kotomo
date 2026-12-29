package com.yuanzhe.kotomo.ai

/** Keeps the exact clipboard/editor payload independent of how the preview is styled. */
internal data class AiOutput(val plain: String, val blocks: List<AiBlock>, val safe: Boolean)

/** Describes one visible line. Consecutive quotes share a panel unless separated by a blank line. */
internal data class AiBlock(val kind: Kind, val text: String, val spans: List<AiSpan>, val spaceBefore: Boolean) {
    /** Limits rendering to native text, without links, images or HTML. */
    enum class Kind { PARAGRAPH, HEADING, LIST, QUOTE, CODE }
}

/** Styles a non-overlapping UTF-16 range of a preview as code or emphasis. */
internal data class AiSpan(val start: Int, val end: Int, val code: Boolean)

/** Records syntax separately so stripping model emphasis cannot silently strip the user's markup. */
private class Parsed {
    val blocks = mutableListOf<AiBlock>()
    val lines = mutableListOf<String>()
    val syntax = mutableListOf<Pair<Int, String>>()
    var incomplete = false
}

// Bound both text shaping and the number of native nodes created for an untrusted response.
private const val MAX_CHARS = 16_384
private const val MAX_LINES = 256
private const val MAX_MARKS = 512
private val lineBreak = Regex("\r\n|[\r\n]")
private val prefix = Regex("""^\h*(#{1,3}|[-*>]|[0-9]{1,9}\.) (?=\S)""")
private val inline = Regex("""\\[\\*_`]|`+|\*+|_+|~+|!?\[|]\([^()]*+\)|]|<[^<>]*+>""")

/** Parses the artboard's flat markup. A code span consumes its entire contents literally. */
private fun Parsed.line(line: String, gap: Boolean): AiBlock {
    val matched = prefix.find(line)?.value.orEmpty()
    val marker = matched.trimStart()
    val kind = when (marker.firstOrNull()) {
        '#' -> AiBlock.Kind.HEADING
        '>' -> AiBlock.Kind.QUOTE
        null -> AiBlock.Kind.PARAGRAPH
        else -> AiBlock.Kind.LIST
    }
    if (marker.isNotEmpty()) syntax += lines.size to marker
    val text = StringBuilder(when (marker) {
        "- ", "* " -> "• "
        else -> if (kind == AiBlock.Kind.LIST) marker else ""
    })
    val spans = mutableListOf<AiSpan>()
    var start = matched.length
    var token = inline.find(line, start)
    while (token != null) {
        val mark = token.value
        text.append(line, start, token.range.first)
        start = token.range.last + 1
        val next = token.next()
        if (mark == "`" || mark == "**") {
            val end = if (mark == "`") line.indexOf('`', start) else next?.range?.first ?: -1
            if (end > start && line.startsWith(mark, end) && line.getOrNull(end + mark.length) != mark.first() &&
                !line[start].isWhitespace() && !line[end - 1].isWhitespace()) {
                val content = line.substring(start, end)
                syntax += lines.size to if (mark == "`") "`$content`" else mark
                spans += AiSpan(text.length, text.length + content.length, mark == "`")
                text.append(content)
                start = end + mark.length
                token = inline.find(line, start)
                continue
            }
            incomplete = true
        }
        // Unsupported and unpaired markers stay visible and are never interpreted as a link.
        syntax += lines.size to mark
        text.append(mark)
        token = next
    }
    text.append(line, start, line.length)
    return AiBlock(kind, text.toString(), spans, gap)
}

/** Preserves blank lines for copy, and treats fenced code (including the fence) as literal text. */
private fun parse(text: String): Parsed? {
    if (text.length > MAX_CHARS || text.isBlank()) return null
    val result = Parsed()
    var fence: String? = null
    var gap = false
    for (line in text.lineSequence()) {
        if (result.lines.size >= MAX_LINES) return null
        val trimmed = line.trimStart()
        val block = when {
            fence != null || trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                if (fence == null) fence = trimmed.takeWhile { it == trimmed[0] }
                else if (trimmed.trimEnd() == fence) fence = null
                result.syntax += result.lines.size to line
                AiBlock(AiBlock.Kind.CODE, line, emptyList(), gap)
            }
            trimmed.isEmpty() -> {
                result.lines += line
                gap = true
                continue
            }
            else -> result.line(line, gap)
        }
        if (result.syntax.size > MAX_MARKS) return null
        result.blocks += block
        result.lines += block.text
        gap = false
    }
    if (fence != null) result.incomplete = true
    return result
}

/** Restores surrounding whitespace, indentation, hard breaks and the editor's line separators. */
private fun restoreSpacing(source: String, lines: List<String>): String? {
    val original = source.trim().lines()
    if (original.size > 1 && original.size != lines.size) return null
    val breaks = lineBreak.findAll(source.trim()).iterator()
    return buildString {
        append(source.takeWhile(Char::isWhitespace))
        for ((i, line) in lines.withIndex()) {
            if (i > 0) append(if (breaks.hasNext()) breaks.next().value else "\n")
            if (original.size == 1) append(line) else {
                val before = original[i]
                if (before.isBlank() != line.isBlank()) return null
                append(before.takeWhile(Char::isWhitespace))
                if (before.isNotBlank()) append(line.trim()).append(before.takeLastWhile(Char::isWhitespace))
            }
        }
        append(source.takeLastWhile(Char::isWhitespace))
    }
}

// Preserve complete tokens (including sign, time, decimal separator and URL query), in order.
private const val HAN_DIGITS = "零〇一二三四五六七八九十百千万萬两兩廿"
private val url = Regex("""(?i)(?:[a-z]{2,12}://|www\.)[^\s<>`，。！？；、（）「」]+""")
internal val protectedToken = Regex(
    url.pattern + "|" +
        """[a-z0-9._%+-]{1,64}@[a-z0-9.-]+|[+\-−]?\p{Nd}++(?:[.,:/\-]\p{Nd}++)*+[%％]?|""" +
        """(?:周|週|星期)[一二三四五六日天]|(?<![$HAN_DIGITS])[$HAN_DIGITS]++(?=[年月日号號点點時时分秒週周岁歲元])|""" +
        """[a-z_][a-z_0-9.]{0,63}\([^()\r\n]*+\)|[「『“][^「『“」』”\r\n]*+[」』”]""",
)

/** Compares literal data even when the model has emphasized the surrounding phrase. */
private fun tokens(text: String): List<String> = protectedToken.findAll(text).map { it.value.trimEnd('.', ',', '!', '?', ')') }.toList()

private val refusal = Regex(
    """(?im)^\h*(?:(?:i['’]m |i am )?sorry[!,.:]|as an ai|i (?:can['’]t|cannot|am unable to) (?:help|assist|comply|provide)|""" +
        """(?:抱歉|很抱歉|对不起|對不起)[，,。]|(?:我)?(?:无法|無法|不能)(?:为你|為你|帮助|幫助|提供|完成|满足|滿足|处理|處理)|""" +
        """申し訳ありません|申し訳ございません|お手伝いできません)""",
)
private val commentary = Regex(
    """(?im)(?:^|[.!?。！？])\h*(?:here(?:['’]s| is| are) (?:the|your|a) (?:revised|corrected|rewritten|edited|polished|suggested)|""" +
        """(?:sure|certainly)[!,.:]|(?:i['’]ve|i have) (?:corrected|rewritten|changed|edited)|""" +
        """(?:corrected|revised|rewritten|edited|improved|original)(?: (?:version|text|sentence))?\s*[:：]|""" +
        """(?:changes?|explanation|note|suggestion|output|proofread|rewrite|answer)\s*[:：]|""" +
        """(?:当然|當然|好的)[，。！]|(?:以下|下面|这里|這裡)(?:是|为|為)|""" +
        """(?:校对|校對|修改|改写|改寫|润色|潤色|修正|修訂|修订|更正|改行)(?:后|後|建议|建議|版|案)?(?:的)?(?:正文|文本|文章|内容|內容)?\s*[:：]|""" +
        """(?:原文|正文|说明|說明|注释|註釋|备注|備註|原因|理由|解説|説明|変更点|回答|書き換え|校正|提案|修正文|校正後の文章)\s*[:：]|""" +
        """(?:以下のように|こちらが修正|次のように修正))""",
)

/** Finds Japanese letters without treating middle dots as language evidence. */
private fun containsKana(text: String) = text.any { it in 'ぁ'..'ゖ' || it in 'ァ'..'ヺ' || it in 'ｦ'..'ﾝ' }

/** Checks script evidence, allowing names in a second script already present in the selection. */
internal fun matchesWritingLanguage(original: String, body: String, language: AiLanguage): Boolean {
    for (pattern in listOf(refusal, commentary)) {
        if (pattern.findAll(body).map { it.value }.toList() != pattern.findAll(original).map { it.value }.toList()) return false
    }
    val letters = url.replace(body, " ")
    val han = letters.any { it in '㐀'..'鿿' }
    val kana = containsKana(letters)
    val sourceKana = containsKana(original)
    return when (language) {
        AiLanguage.ZH_CN, AiLanguage.ZH_TW -> han && (!kana || sourceKana) &&
            (chineseScriptHint(letters) ?: language) == language
        AiLanguage.JAPANESE -> kana || (!sourceKana && han &&
            (chineseScriptHint(letters) != AiLanguage.ZH_CN || chineseScriptHint(original) == AiLanguage.ZH_CN))
        AiLanguage.ENGLISH -> letters.any { it in 'a'..'z' || it in 'A'..'Z' } &&
            (!kana || sourceKana) && (!han || original.any { it in '㐀'..'鿿' })
    }
}

private val controls = Regex("""[\p{Cs}\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F\uFFFD\u200B\u202A-\u202E\u2066-\u2069\uFEFF]""")
private val unfinished = Regex("""(?:\.\.\.|[，,、:：;；…]|\b(?:and|or|the|to|with|of))$""", RegexOption.IGNORE_CASE)
private val sentenceEnd = Regex("""[.!?。！？][」』”"')）\]]*$""")

/** Detects visible truncation in addition to the API's finish reason and prompt envelope. */
private fun complete(source: String, result: String): Boolean {
    if (unfinished.containsMatchIn(result) && !unfinished.containsMatchIn(source)) return false
    if (sentenceEnd.containsMatchIn(source) && !sentenceEnd.containsMatchIn(result)) return false
    if (source.startsWith(result) && source.drop(result.length).any(Char::isLetterOrDigit)) return false
    if (source.count { it == '"' } % 2 == 0 && result.count { it == '"' } % 2 != 0) return false
    for ((open, close) in listOf('(' to ')', '[' to ']', '{' to '}', '（' to '）', '「' to '」', '『' to '』', '“' to '”')) {
        if (result.count { it == open } != result.count { it == close } &&
            source.count { it == open } == source.count { it == close }) return false
    }
    return true
}

/**
 * Checks a single bare suggestion after inference has validated any required response envelope.
 * Only model-added emphasis and inline code on an unmarked source can be removed for transfer.
 * Returns null for unusable data. Unsafe previews and unchanged bodies cannot be transferred.
 */
internal fun writingOutput(original: String, raw: String, language: AiLanguage): AiOutput? {
    if (original.length > MAX_CHARS || raw.length > MAX_CHARS || controls.containsMatchIn(raw)) return null
    val source = parse(original.trim()) ?: return null
    val result = parse(raw.trim()) ?: return null
    val preserve = source.syntax.isNotEmpty()
    val compatible = if (preserve) source.syntax == result.syntax else
        result.syntax.all { (_, mark) -> mark == "**" || mark.startsWith('`') && !mark.startsWith("``") }
    val restored = restoreSpacing(original, if (preserve) raw.trim().lines() else result.lines)
    val before = source.lines.joinToString("\n")
    val after = result.lines.joinToString("\n")
    val safe = restored != null && restored != original && compatible && !result.incomplete &&
        tokens(before) == tokens(after) && complete(before, after) && matchesWritingLanguage(before, after, language)
    return AiOutput(restored ?: raw, result.blocks, safe)
}

/** Copies visible explanation prose with blank lines, list numbers, example and translation intact. */
internal fun explanationOutput(raw: String): AiOutput? {
    if (raw.length > MAX_CHARS || controls.containsMatchIn(raw)) return null
    val result = parse(raw.trim()) ?: return null
    val plain = result.lines.joinToString("\n")
    return AiOutput(plain, result.blocks, safe = !refusal.containsMatchIn(plain))
}
