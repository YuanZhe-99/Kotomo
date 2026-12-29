package com.yuanzhe.kotomo.settings

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.yuanzhe.kotomo.ime.KeyAction
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Shift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the isolated typing playground and keyboard preferences (T14, T19). */
class PreviewSessionTest {
    private val settings = Settings()
    private val trial = PreviewSession(
        arrayOf("MIXED|Where?|Go to |dongjing", "JAPANESE|どこ？|明日は|ふじさん", "CHINESE|你好|去|yinghua"),
        arrayOf("dongjing|东京|東京~とうきょう", "ふじさん|富士山~ふじさん|富士さん", "yinghua,9464482|樱花", "emoji:yinghua|🌸"),
        Mode.MIXED,
    )

    /** A selection replaces only the composition and the outgoing message belongs to this session. */
    @Test fun localSendAndReset() {
        val word = trial.proposals(settings)[1]
        assertEquals("とうきょう", word.reading)
        trial.accept(word.text)
        trial.insert("🗻", settings)
        trial.send(settings)
        assertEquals("Go to 東京🗻", trial.sent)
        assertTrue(trial.draft.empty)
        trial.open = false
        trial.landscape = true
        trial.sample(Mode.CHINESE)
        trial.reset()
        assertTrue(trial.open)
        assertFalse(trial.landscape)
        assertEquals("", trial.sent)
        assertEquals("dongjing", trial.draft.raw)
    }

    /** Changing views or redrawing with new settings leaves typed text intact, including unknown input. */
    @Test fun typingSurvivesPresentationChanges() {
        trial.key(KeyAction.Text("x"), settings)
        trial.key(KeyAction.Text("y"), settings)
        trial.select(PreviewPanel.TOOLBAR)
        trial.select(PreviewPanel.EMOJI)
        trial.select(PreviewPanel.CANDIDATES)
        assertEquals(listOf(PreviewWord("xy")), trial.proposals(settings.copy(expressive = false, heightPercent = 110)))
        trial.key(KeyAction.SetMode(Mode.JAPANESE), settings)
        assertEquals("Go to xy", trial.draft.before)
        assertTrue(trial.draft.raw.isEmpty())
    }

    /** Cursor moves and deletion preserve combined accents, joined emoji, flags and following text. */
    @Test fun graphemeEditing() {
        val text = "e\u0301👩🏽‍💻🇯🇵"
        val draft = PreviewDraft(before = text)
        assertEquals("e\u0301", draft.erase().erase().before)
        assertEquals("👩🏽‍💻🇯🇵", draft.move(-2).after)
        assertEquals("e\u0301👩🏽‍💻", draft.place(3).before)
        assertEquals(text, draft.move(-2).move(2).before)
        assertEquals("a ", PreviewDraft(before = "a test ").deleteWords(1).before)
        trial.clear()
        trial.insert("a👩🏽‍💻b", settings)
        trial.key(KeyAction.MoveCursor(-1), settings)
        trial.key(KeyAction.Backspace, settings)
        trial.insert("🌸", settings)
        trial.send(settings)
        assertEquals("a🌸b", trial.sent)
    }

    /** Composition and committed text stay bounded even when repeatedly inserting at the start. */
    @Test fun longDraftStaysBounded() {
        val long = PreviewDraft().commit("🌸".repeat(200))
        assertEquals("🌸".repeat(128), long.before)
        val start = long.place(0).commit("a")
        assertEquals("🌸".repeat(127), start.after)
        assertEquals(start, start.type("x".repeat(257)))
    }

    /** The example follows the same mode-dependent Space and Enter choices as the IME. */
    @Test fun modeSpecificKeys() {
        trial.key(KeyAction.Space, settings)
        assertEquals("dongjing ", trial.draft.raw)
        trial.key(KeyAction.Enter, settings, long = true)
        assertEquals("Go to dongjing ", trial.draft.before)
        trial.sample(Mode.JAPANESE)
        trial.key(KeyAction.Space, settings)
        trial.key(KeyAction.Space, settings)
        trial.key(KeyAction.Enter, settings)
        assertEquals("明日は富士さん", trial.draft.before)
        trial.key(KeyAction.Shift, settings, time = 100)
        trial.key(KeyAction.Shift, settings, time = 200)
        trial.key(KeyAction.Text("A"), settings)
        assertEquals(Shift.LOCKED, trial.shift)
    }

    /** Emoji suggestions reflect explicit shortcuts and disabling them preserves literal candidates. */
    @Test fun shortcutAndNineKey() {
        trial.clear()
        trial.key(KeyAction.Text("yinghua"), settings)
        val mapped = settings.copy(emojiMappings = "yinghua=💮")
        assertEquals(listOf("樱花", "💮", "🌸", "yinghua"), trial.proposals(mapped).map { it.text })
        val off = mapped.copy(mixed = mapped.mixed.copy(cross = CrossLanguage(emoji = false)))
        assertEquals(listOf("樱花", "yinghua"), trial.proposals(off).map { it.text })
        trial.sample(Mode.CHINESE)
        trial.key(KeyAction.Text("9464482"), settings.copy(chineseNineKey = true))
        assertEquals("樱花", trial.proposals(settings).first().text)
    }

    /** T19 validates the Boolean preference and its default independently of emoji history. */
    @Test fun largeEmojiPreference() {
        val prefs = mutablePreferencesOf()
        assertFalse(SettingsFormat.read(prefs).largeEmoji)
        SettingsFormat.write(prefs, settings, settings.copy(largeEmoji = true), 1L)
        assertTrue(SettingsFormat.read(prefs).largeEmoji)
        assertTrue(SettingsFormat.validateRawEntry("emoji.large", "boolean", true))
        assertFalse(SettingsFormat.validateRawEntry("emoji.large", "string", "true"))
    }
}
