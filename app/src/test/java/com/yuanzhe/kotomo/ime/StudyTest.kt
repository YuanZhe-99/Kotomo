package com.yuanzhe.kotomo.ime

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuanzhe.kotomo.dictionary.Lang
import com.yuanzhe.kotomo.dictionary.StudySense
import com.yuanzhe.kotomo.settings.SettingsFormat
import com.yuanzhe.kotomo.settings.StudySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** G3 and T19-S02 exercise the on-device study language controls independently of Android locale. */
class StudyTest {
    /** G3 follows the device language until an explicit native preference or source-specific choice wins. */
    @Test
    fun systemLanguageAndManualChoicesStayIndependent() {
        val prefs = mutablePreferencesOf()
        val initial = SettingsFormat.read(prefs)
        for (native in Lang.entries) {
            for (source in Lang.entries - native) {
                assertEquals(native, initial.study.languages(source, native).first())
                assertEquals(native, initial.study.copy(nativeLanguage = native).languages(source, source).first())
            }
        }
        val manual = initial.copy(study = initial.study.copy(nativeLanguage = Lang.JA)
            .choose(Lang.EN, Lang.ZH, true).choose(Lang.JA, null, false))
        SettingsFormat.write(prefs, initial, manual, 1L)
        val loaded = SettingsFormat.read(prefs)
        assertEquals(manual, loaded)
        assertEquals(listOf(Lang.ZH, Lang.JA), loaded.study.languages(Lang.EN, Lang.EN))
        assertEquals(Lang.JA, loaded.study.languages(Lang.ZH, Lang.EN).first())
        assertTrue(loaded.study.languages(Lang.JA, Lang.EN).isEmpty())
        SettingsFormat.write(prefs, loaded, initial, 2L)
        assertEquals(initial, SettingsFormat.read(prefs))
        assertEquals("system", prefs[stringPreferencesKey("study.native")])
        assertTrue(SettingsFormat.validateRawEntry("study.native", "string", "system"))
        assertFalse(SettingsFormat.validateRawEntry("study.native", "string", "fr"))
    }

    /** G3 keeps secondary meanings across equivalent source pronunciations and genuine alternatives separate. */
    @Test
    fun pronunciationVariantsFromDifferentDictionaries() {
        assertEquals(studyReading(Lang.ZH, "xuéxiào"), studyReading(Lang.ZH, "xue2 xiao4"))
        assertEquals(studyReading(Lang.EN, "/ˈæpl̩/"), studyReading(Lang.EN, "/ˈæp(ə)l/"))
        assertEquals(studyReading(Lang.JA, "イク"), studyReading(Lang.JA, "いく"))
        assertFalse(studyReading(Lang.JA, "いく") == studyReading(Lang.JA, "ゆく"))
        assertFalse(studyReading(Lang.ZH, "háng") == studyReading(Lang.ZH, "xíng"))
    }

    /** Verifies display order, one-language and disabled states, script preference and backup validation. */
    @Test
    fun independentSourceSettingsRoundTrip() {
        val prefs = mutablePreferencesOf()
        val original = SettingsFormat.read(prefs)
        val study = original.study.choose(Lang.JA, Lang.EN, true).choose(Lang.EN, Lang.JA, false)
            .choose(Lang.ZH, null, false).copy(readings = false, examples = false, traditional = true)
        SettingsFormat.write(prefs, original, original.copy(study = study), 1000)
        assertEquals(study, SettingsFormat.read(prefs).study)
        assertEquals("en,zh", prefs[stringPreferencesKey("study.ja")])
        assertEquals("ja", prefs[stringPreferencesKey("study.en")])
        assertEquals("", prefs[stringPreferencesKey("study.zh")])
        assertTrue(SettingsFormat.validateRawEntry("study.en", "string", "ja,zh"))
        assertTrue(SettingsFormat.validateRawEntry("study.en", "string", ""))
        for (bad in listOf("en", "zh,zh", "ja,", "ko")) assertFalse(SettingsFormat.validateRawEntry("study.en", "string", bad))
        assertFalse(SettingsFormat.validateRawEntry("study.examples", "string", "true"))
        assertFalse(SettingsFormat.validateRawEntry("study.ja", "boolean", true))
    }

    /** Keeps each example paired only with its own meaning and drops hidden targets before saving. */
    @Test
    fun glossPriorityPreservesProvenance() {
        val zh = StudySense("letter", target = "zh", gloss = "信", example = "A letter", translation = "一封信", source = "A")
        val ja = StudySense("letter", target = "ja", gloss = "文字", source = "B")
        val senses = listOf(zh, ja, zh)
        val settings = StudySettings().choose(Lang.EN, Lang.JA, true)
        val result = studyLines(Lang.EN, settings, senses, null)
        assertEquals(listOf(ja, zh), result.map { it.sense })
        assertEquals(listOf("", "一封信"), result.map { it.translation })
        val single = studyLines(Lang.EN, settings.choose(Lang.EN, Lang.JA, false), senses, null)
        val saved = savedWord(Lang.EN, "letter", "", "", single)
        assertEquals("文字", saved.jaSummary)
        assertEquals("", saved.zhSummary)
        assertTrue(studyLines(Lang.EN, settings.choose(Lang.EN, null, false), senses, null).isEmpty())
    }
}
