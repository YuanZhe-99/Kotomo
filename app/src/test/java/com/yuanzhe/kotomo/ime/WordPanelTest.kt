package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.ime.Inflection.ConjugationForm
import com.yuanzhe.kotomo.ime.Inflection.Register
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers candidate inspection independently of Android view sizes and UI translations. */
class WordPanelTest {
    /** Builds the practice predicate with an extra trailing particle to catch accidental replacement. */
    private fun inspection(): FormsView {
        val input = JapaneseResolver.CandidateInfo("駅前に来てね", "きて", listOf("駅前に" to "", "来て" to "きて", "ね" to "ね"))
        return FormsView(checkNotNull(JapaneseResolver.resolve(input, { _, _ -> null }, dict = null)))
    }

    /** Selecting and inspecting a form must not change the fixed prefix or trailing particle. */
    @Test fun previewKeepsTheRestOfTheSentence() {
        val view = inspection()
        assertEquals("来る", view.lemma)
        assertEquals(ConjugationForm.TE, view.form)
        val choices = formChoices(checkNotNull(view.conjugation).target, Register.POLITE)
        val te = choices.single { it.form == ConjugationForm.TE }
        view.choose(te)
        view.open(PanelTab.DICTIONARY)
        assertFalse(view.fromPatterns)
        assertEquals("駅前に来てくださいね", view.joined(te.variants.first()).text)
        assertTrue(te.variants.size > 1)
        assertTrue(choices.all { it.variants.isNotEmpty() })
    }

    /** Joining and JLPT filters preserve the selected pattern across dictionary detours. */
    @Test fun patternsExcludeOtherFormsAndLevels() {
        val view = inspection()
        val patterns = GrammarPatterns.parse(File("src/main/assets/jp_grammar_patterns.json").readText())
        view.open(PanelTab.PATTERNS)
        view.base = ConjugationForm.TE
        view.level = GrammarPatterns.JlptLevel.N5
        val rows = patternChoices(view, patterns)
        val request = rows.first { it.variants.first().text == "来てください" }
        assertTrue(rows.all { it.form == ConjugationForm.TE && it.pattern?.jlptLevel == view.level })
        view.choose(request)
        view.open(PanelTab.DICTIONARY)
        assertTrue(view.fromPatterns)
        assertEquals(request.id, view.patternId)
        view.level = GrammarPatterns.JlptLevel.N1
        assertTrue(patternChoices(view, patterns).none { it.id == request.id })
    }
}
