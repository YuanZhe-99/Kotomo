package com.yuanzhe.kotomo.ime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Verifies all five strict failure branches, `KNOWN_FAIL` / `RANK_SLIP` reporting, whitespace
 * preservation in `context`, and metrics computation in [CorpusEvaluator] (T10-G01).
 */
class CorpusRunnerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun sampleLines(vararg rows: String) = CorpusEvaluator.parse(
        listOf("id\tmode\tcontext\tinput\texpected\trank\tnotes") + rows.toList(),
    )

    private fun writeBaseline(name: String, vararg rows: String): File =
        folder.newFile(name).apply {
            writeText((listOf(CorpusEvaluator.RESULTS_HEADER) + rows.toList()).joinToString("\n", postfix = "\n"))
        }

    @Test
    fun parsePreservesTrailingSpaceInContext() { // T10-G01
        val lines = sampleLines("C-1\tmixed\tWe use \tai\tAI\t1\tspace kept")
        assertEquals("We use ", lines.single().context)
    }

    @Test
    fun failsOnMissingBaseline() { // T10-G01
        val lines = sampleLines("L-1\tmixed\t\tshu\t书\t1\t")
        val outcomes = mapOf("L-1" to CorpusEvaluator.judge(lines[0], listOf("书")))
        val report = CorpusEvaluator.evaluate(lines, outcomes, File(folder.root, "missing.tsv"))
        assertTrue(report.failures.any { "missing baseline file" in it })
    }

    @Test
    fun failsOnZeroExecutedLines() { // T10-G01
        val base = writeBaseline("empty.tsv")
        val report = CorpusEvaluator.evaluate(emptyList(), emptyMap(), base)
        assertTrue(report.failures.any { "zero corpus lines" in it })
    }

    @Test
    fun failsOnMissingBaselineRow() { // T10-G01
        val lines = sampleLines("L-1\tmixed\t\tshu\t书\t1\t")
        val outcomes = mapOf("L-1" to CorpusEvaluator.judge(lines[0], listOf("书")))
        val base = writeBaseline("b.tsv", "L-1\tPASS\t1\t书", "L-2\tPASS\t1\t树")
        val report = CorpusEvaluator.evaluate(lines, outcomes, base)
        assertEquals(listOf("L-2"), report.missingBaselineIds)
        assertTrue(report.failures.any { "missing baseline rows" in it })
    }

    @Test
    fun failsOnFailingNewLine() { // T10-G01
        val lines = sampleLines("L-1\tmixed\t\tshu\t书\t1\t", "L-NEW\tmixed\t\tshu\t树\t1\t")
        val outcomes = mapOf(
            "L-1" to CorpusEvaluator.judge(lines[0], listOf("书")),
            "L-NEW" to CorpusEvaluator.judge(lines[1], listOf("书", "树")),
        )
        val base = writeBaseline("b.tsv", "L-1\tPASS\t1\t书")
        val report = CorpusEvaluator.evaluate(lines, outcomes, base)
        assertEquals(listOf("L-NEW"), report.failingNew)
        assertTrue(report.failures.any { "new corpus lines failed" in it })
        assertTrue("NEW_FAIL L-NEW" in report.text)
    }

    @Test
    fun failsOnRegressionAndSeparatesKnownFailAndRankSlip() { // T10-G01
        val lines = sampleLines(
            "L-REG\tmixed\t\tshu\t书\t1\t",
            "L-KNOWN\tmixed\t\tshu\t输\t1\t",
            "L-SLIP\tmixed\t\tshu\t树\t3\t",
            "L-STAGE\tmixed\t\tyu\t语\t3\t",
        )
        val outcomes = mapOf(
            "L-REG" to CorpusEvaluator.judge(lines[0], listOf("树", "书")),
            "L-KNOWN" to CorpusEvaluator.judge(lines[1], listOf("书")),
            "L-SLIP" to CorpusEvaluator.judge(lines[2], listOf("书", "数", "树")),
            "L-STAGE" to CorpusEvaluator.judge(lines[3], listOf("语", "与"), stage0Shown = listOf("与", "于")),
        )
        val base = writeBaseline(
            "b.tsv",
            "L-REG\tPASS\t1\t书",
            "L-KNOWN\tFAIL\t-\t书",
            "L-SLIP\tPASS\t2\t书 / 树",
            "L-STAGE\tPASS\t1\t语",
        )
        val report = CorpusEvaluator.evaluate(lines, outcomes, base)
        assertEquals(listOf("L-REG"), report.regressions)
        assertEquals(listOf("L-KNOWN"), report.knownFails)
        assertEquals(listOf("L-SLIP (2 -> 3)"), report.rankSlips)
        assertTrue("KNOWN_FAIL L-KNOWN" in report.text)
        assertTrue("RANK_SLIP L-SLIP (2 -> 3)" in report.text)
        assertTrue("REGRESSED L-REG" in report.text)
        assertTrue("s0=-*" in report.text)
        assertEquals(1, report.failures.size)

        // Known fail and rank slip alone do not fail the run.
        val okOutcomes = outcomes + ("L-REG" to CorpusEvaluator.judge(lines[0], listOf("书")))
        val okReport = CorpusEvaluator.evaluate(lines, okOutcomes, base)
        assertTrue(okReport.failures.isEmpty())
        assertFalse(okReport.knownFails.isEmpty())
        assertFalse(okReport.rankSlips.isEmpty())
    }
}
