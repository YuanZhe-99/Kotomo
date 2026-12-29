package com.yuanzhe.kotomo.settings

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the adaptive launcher, system keyboard status and independent appearance setting. */
class HomeSettingsTest {
    /** G3 keeps setup available before selection and never reports a disabled IME as ready. */
    @Test
    fun setupFollowsBothSystemSignals() {
        assertEquals(SetupStep.ENABLE, setupStep(enabled = false, selected = false))
        assertEquals(SetupStep.ENABLE, setupStep(enabled = false, selected = true))
        assertEquals(SetupStep.SELECT, setupStep(enabled = true, selected = false))
        assertEquals(SetupStep.READY, setupStep(enabled = true, selected = true))
    }

    /** G3 keeps each top-level destination reachable once on phones and on the navigation rail. */
    @Test
    fun launcherCoversEveryRootAndEveryLanguage() {
        val roots = homeGroups.flatMap { it.second }.map { it.page }
        assertEquals(5, homeGroups.size)
        assertEquals(roots.distinct(), roots)
        assertEquals(Page.entries.filter { it.root == it && it != Page.SETUP }.toSet(), roots.toSet())
        assertTrue(Page.CLIPBOARD in roots && Page.PRIVACY in roots && Page.LEARNING in roots)
        val languages = languageLinks.map { it.page }
        assertEquals(setOf(Page.CHINESE, Page.JAPANESE, Page.ENGLISH), languages.toSet())
        languages.forEach { assertEquals(Page.LANGUAGES, it.root) }
    }

    /** G3 preserves keyboard shortcuts and rejects unknown intents and nested privacy pages. */
    @Test
    fun shortcutsResolveOnlyPublicDestinations() {
        assertEquals(Page.DICTIONARIES, settingsDestination(MainActivity.PAGE_DICTIONARIES))
        assertEquals(Page.THEMES, settingsDestination(MainActivity.PAGE_THEMES))
        assertEquals(Page.JAPANESE, settingsDestination("JAPANESE"))
        assertNull(settingsDestination("LEARNED"))
        assertNull(settingsDestination("LICENSES"))
        assertNull(settingsDestination("unknown"))
    }

    /** G4 and T19-S02 keep the keyboard palette intact and reject malformed appearance imports. */
    @Test
    fun settingsAppearanceRoundTripsIndependentlyOfKeyboard() {
        val prefs = mutablePreferencesOf()
        val key = intPreferencesKey("theme.appearance")
        val original = SettingsFormat.read(prefs)
        assertEquals(0, original.appearance)
        var prior = original
        for (value in listOf(2, 1, 0)) {
            val next = original.copy(appearance = value)
            SettingsFormat.write(prefs, prior, next, 1L)
            assertEquals(next, SettingsFormat.read(prefs))
            assertEquals(value, prefs[key])
            assertTrue(SettingsFormat.validateRawEntry(key.name, "int", value.toLong()))
            prior = next
        }
        prefs[key] = 3
        assertEquals(original, SettingsFormat.read(prefs))
        assertFalse(SettingsFormat.validateRawEntry(key.name, "int", 3L))
        assertFalse(SettingsFormat.validateRawEntry(key.name, "int", -1L))
        assertFalse(SettingsFormat.validateRawEntry(key.name, "string", "dark"))
    }
}
