package com.yuanzhe.kotomo.ime

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Verifies all five strict failure branches, `KNOWN_FAIL` / `RANK_SLIP` reporting, whitespace
 * preservation in `context`, five-category failure attribution, pool recall, cross-language noise,
 * and split/freeze leakage checks in [CorpusEvaluator] (T10-G01, T10-Q01).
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

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes().filter { it != '\r'.code.toByte() }.toByteArray())
            .joinToString("") { "%02x".format(it) }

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

    @Test
    fun attributesAllFiveFailureCategoriesAndComputesQ12Metrics() { // T10-Q01
        val lines = sampleLines(
            "Q-OK\tmixed\t\tnihao\t你好\t1\t",
            "Q-MISS\tmixed\t\thelo\thello\t3\t",
            "Q-BEAM\tmixed\t\txian\t西安\t3\t",
            "Q-FIN\tmixed\t\tzailiucard\t在留card\t3\t",
            "Q-LOW\tmixed\t\tchange\tchange\t1\t",
            "Q-DISP\tmixed\t\tai\t爱\t1\t",
            "Q-NEG\tmixed\t\tzagura\t!ざぐら\t1\t",
        )
        val outcomes = mapOf(
            "Q-OK" to CorpusEvaluator.judge(lines[0], listOf("你好"), stage0Shown = listOf("你好"), top1Cross = false),
            "Q-MISS" to CorpusEvaluator.judge(lines[1], listOf("helo"), poolShown = emptyList(), absentCause = CorpusEvaluator.FailureCause.LATTICE_MISSING_EDGE),
            "Q-BEAM" to CorpusEvaluator.judge(lines[2], listOf("先"), poolShown = listOf("先"), absentCause = CorpusEvaluator.FailureCause.BEAM_PRUNED),
            "Q-FIN" to CorpusEvaluator.judge(lines[3], listOf("在刘card"), poolShown = listOf("在刘card"), absentCause = CorpusEvaluator.FailureCause.FINISH_TRUNCATED),
            "Q-LOW" to CorpusEvaluator.judge(lines[4], listOf("刬革", "嫦娥", "change"), poolShown = listOf("刬革", "嫦娥", "change"), stage0Shown = listOf("change"), top1Cross = true),
            "Q-DISP" to CorpusEvaluator.judge(lines[5], listOf("愛", "爱"), rawShown = listOf("爱", "愛"), poolShown = listOf("爱", "愛"), top1Cross = true),
            "Q-NEG" to CorpusEvaluator.judge(lines[6], listOf("ざぐら")),
        )
        assertEquals(CorpusEvaluator.FailureCause.NONE, outcomes.getValue("Q-OK").cause)
        assertEquals(CorpusEvaluator.FailureCause.LATTICE_MISSING_EDGE, outcomes.getValue("Q-MISS").cause)
        assertEquals(CorpusEvaluator.FailureCause.BEAM_PRUNED, outcomes.getValue("Q-BEAM").cause)
        assertEquals(CorpusEvaluator.FailureCause.FINISH_TRUNCATED, outcomes.getValue("Q-FIN").cause)
        assertEquals(CorpusEvaluator.FailureCause.RANKED_TOO_LOW, outcomes.getValue("Q-LOW").cause)
        assertEquals(CorpusEvaluator.FailureCause.DISPLAY_RERANKED, outcomes.getValue("Q-DISP").cause)
        assertEquals(CorpusEvaluator.FailureCause.NEGATIVE_TOO_HIGH, outcomes.getValue("Q-NEG").cause)

        val report = CorpusEvaluator.evaluate(lines, outcomes, baselineFile = null, summaryOnly = true, title = "Q12")
        val m = report.overallMetrics
        assertEquals(6, m.count)
        assertEquals(1, m.top1)
        assertEquals(3, m.top3)
        assertEquals(3, m.top5)
        assertEquals(3, m.poolHit)
        assertEquals(2, m.stagedCount)
        assertEquals(1, m.top1Changed)
        assertEquals(2, m.crossNoiseCount)
        assertEquals(6, m.nonCrossCount)
        assertTrue("attribution: lattice_missing_edge=1 beam_pruned=1 finish_truncated=1 ranked_too_low=1 display_reranked=1 negative_too_high=1" in report.text)
        assertFalse("Q-LOW" in report.text) // summary-only redacts per-line details
        assertTrue("REDACTED\t" in report.metricsTsv)
    }

    @Test
    fun detectsLeakageAndTamperedHoldoutFreeze() { // T10-Q01
        val base = sampleLines("B-1\tmixed\t\tnihao\t你好\t1\tbase")
        val cal = sampleLines("C-1\tmixed\t\tchange\tchange\t1\tstem=change;pattern=cal_en_zh")
        val cleanHoldFile = folder.newFile("holdout-clean.tsv").apply {
            writeText("id\tmode\tcontext\tinput\texpected\trank\tnotes\nH-1\tmixed\t\trange\trange\t1\tstem=range;pattern=hold_en_zh\n")
        }
        val freezeFile = folder.newFile("holdout.sha256").apply {
            writeText("${sha256(cleanHoldFile)}  holdout.tsv\n")
        }
        val cleanHold = CorpusEvaluator.parse(cleanHoldFile.readLines())
        assertTrue(CorpusEvaluator.verifySplitAndFreeze(base, cal, cleanHold, cleanHoldFile, freezeFile).isEmpty())

        // Tampered holdout fails SHA-256 check.
        cleanHoldFile.appendText("# tamper\n")
        val tamperErrors = CorpusEvaluator.verifySplitAndFreeze(base, cal, cleanHold, cleanHoldFile, freezeFile)
        assertTrue(tamperErrors.any { "SHA-256 mismatch" in it })

        // Shared normalized input, stem, or pattern fails leakage check.
        val leakyHoldFile = folder.newFile("holdout-leaky.tsv").apply {
            writeText("id\tmode\tcontext\tinput\texpected\trank\tnotes\nH-2\tmixed\t\tchang'e\tchange\t1\tstem=change;pattern=cal_en_zh\n")
        }
        val leakyFreeze = folder.newFile("holdout-leaky.sha256").apply {
            writeText("${sha256(leakyHoldFile)}  holdout.tsv\n")
        }
        val leakyErrors = CorpusEvaluator.verifySplitAndFreeze(
            base, cal, CorpusEvaluator.parse(leakyHoldFile.readLines()), leakyHoldFile, leakyFreeze,
        )
        assertTrue(leakyErrors.any { "input leakage" in it })
        assertTrue(leakyErrors.any { "stem leakage" in it })
        assertTrue(leakyErrors.any { "pattern leakage" in it })
    }

    @Test
    fun repositoryCalibrationAndFrozenHoldoutAreIsolated() { // T10-Q01
        val dir = listOf(File("tests/conversion"), File("../tests/conversion")).firstOrNull { it.isDirectory }
            ?: return
        val base = CorpusEvaluator.parse(dir.resolve("corpus.tsv").readLines())
        val cal = CorpusEvaluator.parse(dir.resolve("calibration.tsv").readLines())
        val holdFile = dir.resolve("holdout.tsv")
        val freezeFile = dir.resolve("holdout.sha256")
        val hold = CorpusEvaluator.parse(holdFile.readLines())
        assertTrue("calibration.tsv should hold Q12 cases", cal.size >= 40)
        assertTrue("holdout.tsv should hold Q12 cases", hold.size >= 40)
        val errors = CorpusEvaluator.verifySplitAndFreeze(base, cal, hold, holdFile, freezeFile)
        assertTrue("repo split/freeze failed: ${errors.joinToString("; ")}", errors.isEmpty())
    }
}
