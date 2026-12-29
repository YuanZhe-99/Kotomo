package com.yuanzhe.kotomo.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yuanzhe.kotomo.ime.EmojiExtras
import com.yuanzhe.kotomo.ime.Kana
import com.yuanzhe.kotomo.ime.KeyAction
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Shift
import com.yuanzhe.kotomo.ime.ShiftState
import com.yuanzhe.kotomo.ime.Tool

/** Identifies the currently visible part of the example keyboard. */
internal enum class PreviewPanel { KEYS, TOOLBAR, CANDIDATES, EMOJI, TOOLS, MODES, EDIT, CLIPS }

/** A sample word with an optional pronunciation for its second line. */
internal data class PreviewWord(val text: String, val reading: String = "")

/** Owns the page's temporary conversation independently of the keyboard views, the IME and saved state. */
internal class PreviewSession(examples: Array<String>, words: Array<String>, private val initial: Mode) {
    private val scenes = examples.associate { row ->
        val (name, incoming, prefix, raw) = row.split('|')
        Mode.valueOf(name) to (incoming to PreviewDraft(prefix, raw, example = true))
    }
    private val candidates = buildMap {
        for (row in words) {
            val cells = row.split('|')
            val line = cells.drop(1).map { PreviewWord(it.substringBefore('~'), it.substringAfter('~', "")) }
            for (alias in cells.first().split(',')) put(alias, line)
        }
    }
    private var shiftState = ShiftState()
    private var shortcutText = ""
    private var shortcuts = emptyMap<String, List<String>>()
    var mode by mutableStateOf(initial)
        private set
    val incoming get() = scenes.getValue(mode).first
    var draft by mutableStateOf(scenes.getValue(mode).second)
        private set
    var sent by mutableStateOf("")
        private set
    var panel by mutableStateOf(PreviewPanel.KEYS)
    var inspection by mutableStateOf<PreviewWord?>(null)
    var open by mutableStateOf(true)
    var landscape by mutableStateOf(false)
    var symbols by mutableStateOf<Int?>(null)
        private set
    var shift by mutableStateOf(Shift.OFF)
        private set
    var side by mutableStateOf<OneHanded?>(null)
    var widthPercent by mutableStateOf<Int?>(null)

    /** Restores the starting example and all local view controls, leaving saved preferences alone. */
    fun reset() {
        open = true
        landscape = false
        side = null
        widthPercent = null
        sample(initial)
    }

    /** Loads the selected language's example for the explicit mode selector. */
    fun sample(next: Mode) {
        clear()
        mode = next
        sent = ""
        draft = scenes.getValue(next).second
    }

    /** Clears only the draft, keeping the previous message in the local conversation. */
    fun clear() {
        draft = PreviewDraft()
        panel = PreviewPanel.KEYS
        inspection = null
        symbols = null
        shiftState.reset()
        shift = Shift.OFF
    }

    /** Looks up only the packaged examples and the user's explicit emoji shortcuts. */
    fun proposals(settings: Settings): List<PreviewWord> {
        val raw = draft.raw
        if (raw.isEmpty()) return emptyList()
        val key = raw.lowercase().filterNot { it == ' ' || it == '\'' }
        val line = candidates[key].orEmpty().toMutableList()
        val cross = if (mode == Mode.JAPANESE) settings.japanese else settings.mixed.cross
        if (cross.emoji) {
            if (shortcutText != settings.emojiMappings) {
                shortcutText = settings.emojiMappings
                shortcuts = EmojiExtras.parseMappings(shortcutText)
            }
            val emoji = shortcuts[key].orEmpty() + candidates["emoji:$key"].orEmpty().map { it.text }
            line.addAll(minOf(2, line.size), emoji.distinct().take(4).map { PreviewWord(it) })
        }
        if (line.none { it.text == raw }) line += PreviewWord(raw)
        return line
    }

    /** Opens a panel without accepting the composition, restoring a sample if the candidate list is empty. */
    fun select(next: PreviewPanel) {
        if ((next == PreviewPanel.KEYS || next == PreviewPanel.CANDIDATES) && draft.raw.isEmpty()) {
            draft = draft.copy(raw = scenes.getValue(mode).second.raw, example = true)
        }
        panel = next
        open = true
    }

    /** Accepts a candidate or an inspected form at the cursor. */
    fun accept(word: String) {
        draft = draft.commit(word)
        inspection = null
        panel = PreviewPanel.KEYS
    }

    /** Resolves the highlighted sample, falling back to the literal composition. */
    private fun highlighted(settings: Settings) = proposals(settings).getOrNull(draft.chosen ?: 0)?.text ?: draft.raw

    /** Appends a sample or favorite locally, accepting the active composition first. */
    fun insert(text: String, settings: Settings) {
        open = true
        draft = draft.commit(highlighted(settings)).commit(text)
    }

    /** Moves the current draft to the single local outgoing bubble. */
    fun send(settings: Settings) {
        if (draft.empty) return
        sent = draft.before + highlighted(settings) + draft.after
        clear()
    }

    /** Places a tap in the displayed line without requesting input focus or changing the composition. */
    fun place(offset: Int, display: String) {
        val left = draft.before.length
        draft = draft.place(when {
            offset <= left -> offset
            offset < left + display.length -> left
            else -> offset - display.length
        })
        panel = PreviewPanel.KEYS
    }

    /** Opens only tools that have a local counterpart in the playground. */
    fun tool(tool: Tool) {
        panel = when (tool) {
            Tool.EDIT -> PreviewPanel.EDIT
            Tool.EMOJI -> PreviewPanel.EMOJI
            Tool.LANGUAGE -> PreviewPanel.MODES
            Tool.CLIPBOARD -> PreviewPanel.CLIPS
            else -> PreviewPanel.TOOLS
        }
    }

    /** Routes real keyboard actions into the bounded draft and applies the configured space and Enter behavior. */
    fun key(action: KeyAction, settings: Settings, long: Boolean = false, time: Long = 0L) {
        val keys = settings.keys(mode)
        when (action) {
            is KeyAction.Text -> {
                val text = action.text
                val compose = symbols == null && (text.all { it.isLetter() || it == '\'' } ||
                    mode == Mode.CHINESE && settings.chineseNineKey && text.all { it.isDigit() })
                if (compose) draft = (if (text == "'") draft.copy(example = false) else draft).type(text) else insert(text, settings)
                shiftState.consumeOnce()
                shift = shiftState.state
                panel = PreviewPanel.KEYS
            }
            is KeyAction.Symbols -> symbols = action.page
            KeyAction.Letters -> symbols = null
            KeyAction.Shift -> shift = shiftState.tap(time)
            KeyAction.Backspace -> draft = draft.erase()
            KeyAction.Space -> when {
                draft.raw.isEmpty() || keys == null -> insert(" ", settings)
                keys.space == SpaceKey.SEPARATE -> draft = draft.copy(example = false).type(" ")
                keys.space == SpaceKey.NEXT -> draft = draft.copy(chosen = ((draft.chosen ?: -1) + 1) % proposals(settings).size, example = false)
                else -> accept(highlighted(settings))
            }
            KeyAction.Enter -> when {
                draft.raw.isEmpty() -> send(settings)
                keys?.resolveEnter(long) == EnterKey.SHOWN && draft.chosen == null -> accept(draft.raw)
                else -> accept(highlighted(settings))
            }
            KeyAction.KanaModify -> draft.raw.lastOrNull()?.let { draft = draft.copy(raw = draft.raw.dropLast(1) + Kana.modify(it), example = false, chosen = null) }
            is KeyAction.MoveCursor -> draft = draft.commit(highlighted(settings)).move(action.steps)
            is KeyAction.DeleteWords -> draft = draft.deleteWords(action.count)
            is KeyAction.SetMode -> if (action.mode != Mode.PC) {
                if (draft.example) sample(action.mode) else {
                    val keep = draft.commit()
                    clear()
                    mode = action.mode
                    draft = keep
                }
            }
            KeyAction.Emoji -> panel = PreviewPanel.EMOJI
            is KeyAction.SetOneHanded -> side = action.side
            is KeyAction.SetOneHandedWidth -> widthPercent = action.percent
            is KeyAction.Pc -> Unit
        }
    }
}
