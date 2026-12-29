package com.yuanzhe.kotomo.dictionary

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanzhe.kotomo.ime.JapaneseDict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises all six study directions against the indexes inside the installed APK. */
@RunWith(AndroidJUnit4::class)
class StudyDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** G3 requires real dictionary data on first launch, without downloads or a running IME. */
    @Test fun packagedIndexesSupportEveryLanguagePair() {
        val words = mapOf("zh" to "学校", "en" to "apple", "ja" to "行く")
        for ((source, word) in words) {
            val targets = words.keys - source
            for (target in targets) {
                val index = JapaneseDict.openAsset(context, "study-$source-$target.kdic")
                assertNotNull(index)
                assertTrue(checkNotNull(index).size > 1000)
                assertTrue(index.lookupExact(word).any { entry -> entry.senses.any { it.zh.isNotBlank() } })
            }
            val results = StudyLexicon.lookup(context, source, word)
            assertEquals(targets, results.map { it.target }.toSet())
            assertTrue(results.all { it.gloss.isNotBlank() && it.source.isNotBlank() })
            assertTrue(StudyLexicon.lookup(context, source, "zzzz-no-such-entry-2891").isEmpty())
        }
    }

    /** G3 validates case folding, traditional aliases and isolation of shared Chinese/Japanese words. */
    @Test fun scriptAndSourceLanguageConstrainLookup() {
        assertTrue(StudyLexicon.lookup(context, "en", "Apple").any { it.target == "zh" })
        assertTrue(StudyLexicon.lookup(context, "zh", "學校").any { it.target == "en" })
        val chinese = StudyLexicon.lookup(context, "zh", "大丈夫")
        val japanese = StudyLexicon.lookup(context, "ja", "大丈夫", "だいじょうぶ")
        assertTrue(chinese.any { it.target == "en" })
        assertTrue(japanese.any { it.target == "en" })
        assertTrue(chinese.none { it.reading == "だいじょうぶ" })
        assertTrue(japanese.none { it.target == "ja" })
        assertTrue(StudyLexicon.lookup(context, "zh", "ABC\u0000").isEmpty())
    }
}
