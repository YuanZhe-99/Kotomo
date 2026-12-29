package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Rime
import com.yuanzhe.kotomo.engine.Snapshot
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Pure parsing, five-category failure attribution, split/freeze leakage verification, scoring,
 * baseline comparison, and report formatting for the conversion corpus (T10-G01, T10-Q01,
 * PLAN.md §13.3, §9.12). Separated from engine execution so [CorpusRunnerTest] can test every
 * failure branch on synthetic files without native libraries.
 */
internal object CorpusEvaluator {
    /** Five-category mechanistic failure attribution plus negative-bound violation (T10-Q01). */
    enum class FailureCause(val key: String) {
        NONE("none"),
        LATTICE_MISSING_EDGE("lattice_missing_edge"),
        BEAM_PRUNED("beam_pruned"),
        FINISH_TRUNCATED("finish_truncated"),
        RANKED_TOO_LOW("ranked_too_low"),
        DISPLAY_RERANKED("display_reranked"),
        NEGATIVE_TOO_HIGH("negative_too_high"),
    }

    /**
     * One corpus line; [context] preserves exact leading and trailing whitespace so entries such as
     * `"We use "` test trailing-space context retention.
     */
    data class Line(
        val id: String,
        val mode: Mode,
        val context: String,
        val input: String,
        val expected: List<String>,
        val negative: Boolean,
        val rank: Int,
        val fuzzy: Set<FuzzyRule> = emptySet(),
        val double: DoublePinyin? = null,
        val script: String? = null,
        val nine: Boolean = false,
        val correction: Boolean = true,
        val japaneseFuzzy: Set<JapaneseFuzzyRule> = emptySet(),
        val eager: Boolean = true,
        val notes: String = "",
    ) {
        /** Names the librime build the line needs (its rules and scheme), for grouping and the report. */
        val build: String get() = (if (fuzzy.isEmpty()) "" else "+fuzzy:" + fuzzy.joinToString(",") { it.key }) +
            (double?.let { "+double:${it.key}" } ?: "") + (if (correction) "" else "+nocorrection")

        /** Full mode label as written in the report. */
        val modeLabel: String get() = mode.name.lowercase(Locale.ROOT) + build +
            (script?.let { "+script:$it" } ?: "") + (if (nine) "+nine" else "") +
            (if (japaneseFuzzy.isEmpty()) "" else "+jfuzzy:" + japaneseFuzzy.joinToString(",") { it.key }) +
            (if (eager) "" else "+noeager")
    }

    /**
     * One line's evaluated outcome: final (Stage 1 / complete) result, pre-display raw engine rank,
     * internal candidate-pool rank, cross-language noise flags, and five-category failure cause.
     */
    data class Outcome(
        val pass: Boolean,
        val position: Int?,
        val shown: List<String>,
        val stage0Position: Int? = position,
        val stage0Top1: String? = shown.firstOrNull(),
        val staged: Boolean = false,
        val poolPosition: Int? = position,
        val rawPosition: Int? = position,
        val top1Cross: Boolean = false,
        val expectedCross: Boolean = false,
        val cause: FailureCause = FailureCause.NONE,
    ) {
        /** True when refinement changed the top-1 candidate between Stage 0 and Stage 1. */
        val top1Changed: Boolean get() = staged && stage0Top1 != shown.firstOrNull()
    }

    /** One row of a baseline TSV (`id`, `status`, optional numeric `position`). */
    data class BaselineRow(val status: String, val position: Int?)

    /** Aggregated ranking metrics over a set of positive lines plus failure-cause breakdown. */
    data class Metrics(
        val count: Int,
        val top1: Int,
        val top3: Int,
        val top5: Int,
        val poolHit: Int,
        val firstBatchHit: Int,
        val firstBatchTop3: Int,
        val mrrSum: Double,
        val notProduced: Int,
        val rankedTooLow: Int,
        val stagedCount: Int,
        val top1Changed: Int,
        val crossNoiseCount: Int,
        val nonCrossCount: Int,
        val causes: Map<FailureCause, Int> = emptyMap(),
    ) {
        val mrr: Double get() = if (count == 0) 0.0 else mrrSum / count
        val poolRecall: Double get() = if (count == 0) 0.0 else poolHit.toDouble() / count
        val flipRate: Double get() = if (stagedCount == 0) 0.0 else top1Changed.toDouble() / stagedCount
        val crossNoiseRate: Double get() = if (nonCrossCount == 0) 0.0 else crossNoiseCount.toDouble() / nonCrossCount

        fun format(label: String): String = String.format(
            Locale.ROOT,
            "  %-18s n=%3d top1=%3d (%.1f%%) top3=%3d (%.1f%%) top5=%3d (%.1f%%) pool=%3d (%.1f%%) " +
                "stage0_hit=%3d stage0_top3=%3d MRR=%.4f staged=%d flip=%d (%.1f%%) xnoise=%d/%d (%.1f%%) miss=%d low=%d",
            label, count,
            top1, pct(top1, count),
            top3, pct(top3, count),
            top5, pct(top5, count),
            poolHit, pct(poolHit, count),
            firstBatchHit, firstBatchTop3,
            mrr, stagedCount, top1Changed, pct(top1Changed, stagedCount),
            crossNoiseCount, nonCrossCount, pct(crossNoiseCount, nonCrossCount),
            notProduced, rankedTooLow,
        )

        fun formatAttribution(): String = String.format(
            Locale.ROOT,
            "  attribution: lattice_missing_edge=%d beam_pruned=%d finish_truncated=%d " +
                "ranked_too_low=%d display_reranked=%d negative_too_high=%d",
            causes[FailureCause.LATTICE_MISSING_EDGE] ?: 0,
            causes[FailureCause.BEAM_PRUNED] ?: 0,
            causes[FailureCause.FINISH_TRUNCATED] ?: 0,
            causes[FailureCause.RANKED_TOO_LOW] ?: 0,
            causes[FailureCause.DISPLAY_RERANKED] ?: 0,
            causes[FailureCause.NEGATIVE_TOO_HIGH] ?: 0,
        )
    }

    /** Strict evaluation summary returned by [evaluate]. */
    data class Report(
        val resultsTsv: String,
        val metricsTsv: String,
        val text: String,
        val failures: List<String>,
        val regressions: List<String>,
        val failingNew: List<String>,
        val missingBaselineIds: List<String>,
        val knownFails: List<String>,
        val rankSlips: List<String>,
        val overallMetrics: Metrics,
    )

    private const val SHOWN = 5
    private val SCRIPTS = setOf("traditional", "taiwan", "hong_kong")
    const val RESULTS_HEADER = "id\tstatus\tposition\tshown"
    private const val METRICS_HEADER =
        "id\tmode\thas_context\tnegative\trank\tstatus\tposition\tpool_position\tstage0_position\t" +
            "staged\ttop1_changed\ttop1_cross\texpected_cross\tcause"

    /**
     * Parses a corpus TSV preserving exact whitespace inside `context` (column 2).
     * Notes: enforces 7 columns, unique IDs, valid mode/options, rank in {0,1,3,5}, and unmixed `!`.
     */
    fun parse(text: List<String>): List<Line> {
        val lines = text.withIndex()
            .filter { (_, l) -> l.isNotBlank() && !l.startsWith("#") && !l.startsWith("id\t") }
            .map { (n, raw) ->
                val l = raw.trimEnd('\r')
                val c = l.split('\t')
                require(c.size == 7) { "corpus line ${n + 1}: ${c.size} columns, want 7" }
                val modeName = c[1].substringBefore('+')
                val mode = Mode.entries.firstOrNull { it.name.equals(modeName, ignoreCase = true) }
                    ?: error("corpus line ${n + 1}: unknown mode ${c[1]}")
                val opts = c[1].split('+').drop(1)
                val double = opts.firstOrNull { it.startsWith("double:") }?.let { option ->
                    require(mode == Mode.CHINESE) { "corpus line ${n + 1}: double pinyin is for chinese lines" }
                    DoublePinyin.entries.firstOrNull { it.key == option.removePrefix("double:") }
                        ?: error("corpus line ${n + 1}: unknown scheme $option")
                }
                val script = opts.firstOrNull { it.startsWith("script:") }?.let { option ->
                    require(mode == Mode.CHINESE) { "corpus line ${n + 1}: a script is for chinese lines" }
                    option.removePrefix("script:").also { require(it in SCRIPTS) { "corpus line ${n + 1}: unknown script $it" } }
                }
                val nine = "nine" in opts
                require(!nine || mode == Mode.CHINESE) { "corpus line ${n + 1}: the 9-key layout is for chinese lines" }
                val correction = "nocorrection" !in opts
                require(correction || mode == Mode.CHINESE || mode == Mode.MIXED) { "corpus line ${n + 1}: key correction is for chinese and mixed lines" }
                val eager = "noeager" !in opts
                val japaneseFuzzy = opts.firstOrNull { it.startsWith("jfuzzy:") }?.let { option ->
                    require(mode == Mode.JAPANESE || mode == Mode.MIXED) { "corpus line ${n + 1}: Japanese fuzzy rules are for japanese and mixed lines" }
                    val names = option.removePrefix("jfuzzy:")
                    if (names == "all") {
                        JapaneseFuzzyRule.entries.toSet()
                    } else {
                        names.split(',').mapTo(mutableSetOf()) { name ->
                            JapaneseFuzzyRule.entries.firstOrNull { it.key == name }
                                ?: error("corpus line ${n + 1}: unknown Japanese fuzzy rule $name")
                        }
                    }
                }.orEmpty()
                val fuzzyOption = opts.firstOrNull {
                    !it.startsWith("double:") && !it.startsWith("script:") && !it.startsWith("jfuzzy:") &&
                        it != "nine" && it != "nocorrection" && it != "noeager"
                }
                val fuzzy = if (fuzzyOption != null) {
                    require(fuzzyOption.startsWith("fuzzy:") && (mode == Mode.CHINESE || mode == Mode.MIXED)) {
                        "corpus line ${n + 1}: unknown option $fuzzyOption for ${mode.name.lowercase(Locale.ROOT)}"
                    }
                    val names = fuzzyOption.removePrefix("fuzzy:")
                    if (names == "all") {
                        FuzzyRule.entries.toSet()
                    } else {
                        names.split(',').mapTo(mutableSetOf()) { name ->
                            FuzzyRule.entries.firstOrNull { it.key == name }
                                ?: error("corpus line ${n + 1}: unknown fuzzy rule $name")
                        }
                    }
                } else {
                    emptySet()
                }
                val rank = c[5].toIntOrNull()
                require(rank in setOf(0, 1, 3, 5)) { "corpus line ${n + 1}: rank ${c[5]}" }
                val alternatives = c[4].split('|')
                val negative = alternatives.all { it.startsWith("!") }
                require(negative || alternatives.none { it.startsWith("!") }) { "corpus line ${n + 1}: mixed ! and plain outputs" }
                require(alternatives.all { it.removePrefix("!").isNotEmpty() }) { "corpus line ${n + 1}: empty output" }
                Line(
                    c[0], mode, c[2], c[3], alternatives.map { it.removePrefix("!") }, negative,
                    rank!!, fuzzy, double, script, nine, correction, japaneseFuzzy, eager, c[6],
                )
            }
        val duplicates = lines.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "duplicate corpus ids: $duplicates" }
        return lines
    }

    /**
     * Decides a line on [shown], optional [stage0Shown], optional pre-display [rawShown],
     * optional full internal candidate [poolShown], cross-language flags, and optional mechanistic
     * [absentCause] when absent from the candidate pool (`LATTICE_MISSING_EDGE`, `BEAM_PRUNED`,
     * or `FINISH_TRUNCATED`).
     */
    fun judge(
        line: Line,
        shown: List<String>,
        stage0Shown: List<String>? = null,
        rawShown: List<String>? = null,
        poolShown: List<String>? = null,
        top1Cross: Boolean = false,
        expectedCross: Boolean = false,
        absentCause: FailureCause = FailureCause.LATTICE_MISSING_EDGE,
    ): Outcome {
        val within = if (line.rank == 0) shown.size else minOf(line.rank, shown.size)
        val stage0Pos = stage0Shown?.let { list ->
            val at = list.indexOfFirst { it in line.expected }
            if (at < 0) null else at + 1
        }
        val rawPos = (rawShown ?: shown).let { list ->
            val at = list.indexOfFirst { it in line.expected }
            if (at < 0) null else at + 1
        }
        val poolPos = (poolShown ?: rawShown ?: shown).let { list ->
            val at = list.indexOfFirst { it in line.expected }
            if (at < 0) null else at + 1
        }
        return if (line.negative) {
            val hit = shown.take(within).indexOfFirst { it in line.expected }
            val pass = hit < 0
            Outcome(
                pass = pass,
                position = if (hit < 0) null else hit + 1,
                shown = shown,
                stage0Position = stage0Pos ?: (if (hit < 0) null else hit + 1),
                stage0Top1 = (stage0Shown ?: shown).firstOrNull(),
                staged = stage0Shown != null,
                poolPosition = poolPos,
                rawPosition = rawPos,
                top1Cross = top1Cross,
                expectedCross = expectedCross,
                cause = if (pass) FailureCause.NONE else FailureCause.NEGATIVE_TOO_HIGH,
            )
        } else {
            val at = shown.indexOfFirst { it in line.expected }
            val pos = if (at < 0) null else at + 1
            val pass = at in 0 until within
            val rawPassed = rawPos != null && (line.rank == 0 || rawPos <= line.rank)
            val cause = when {
                pass -> FailureCause.NONE
                rawShown != null && rawPassed -> FailureCause.DISPLAY_RERANKED
                poolPos != null -> FailureCause.RANKED_TOO_LOW
                else -> absentCause
            }
            Outcome(
                pass = pass,
                position = pos,
                shown = shown,
                stage0Position = if (stage0Shown != null) stage0Pos else pos,
                stage0Top1 = (stage0Shown ?: shown).firstOrNull(),
                staged = stage0Shown != null,
                poolPosition = poolPos,
                rawPosition = rawPos,
                top1Cross = top1Cross,
                expectedCross = expectedCross,
                cause = cause,
            )
        }
    }

    /**
     * Verifies physical isolation between [calibration] and [holdout] (zero duplicate IDs across
     * all three corpora, zero shared normalized inputs, zero shared `stem=` or `pattern=` tags)
     * and checks that [holdoutFile] matches its frozen SHA-256 in [freezeFile] (T10-Q01).
     * Returns: a list of human-readable violations; empty means PASS.
     */
    fun verifySplitAndFreeze(
        baselineCorpus: List<Line>,
        calibration: List<Line>,
        holdout: List<Line>,
        holdoutFile: File,
        freezeFile: File,
    ): List<String> {
        val errors = mutableListOf<String>()
        if (!holdoutFile.isFile || !freezeFile.isFile) {
            errors += "missing holdout or freeze file: ${freezeFile.path}"
        } else {
            val normalizedBytes = holdoutFile.readBytes().filter { it != '\r'.code.toByte() }.toByteArray()
            val actual = sha256Hex(normalizedBytes)
            val expected = freezeFile.readLines().firstOrNull()?.trim()?.substringBefore(' ')?.substringBefore('\t').orEmpty()
            if (actual != expected) {
                errors += "holdout SHA-256 mismatch: got $actual, frozen $expected"
            }
        }
        val seenIds = mutableSetOf<String>()
        for (line in baselineCorpus + calibration + holdout) {
            if (!seenIds.add(line.id)) errors += "duplicate id across corpora: ${line.id}"
        }
        val calInputs = mutableSetOf<String>()
        val calStems = mutableSetOf<String>()
        val calPatterns = mutableSetOf<String>()
        for (line in calibration) {
            calInputs += normalizeInput(line.input)
            val stem = extractTag(line.notes, "stem")
            val pattern = extractTag(line.notes, "pattern")
            if (stem.isEmpty()) errors += "calibration line missing stem= tag: ${line.id}" else calStems += stem
            if (pattern.isEmpty()) errors += "calibration line missing pattern= tag: ${line.id}" else calPatterns += pattern
        }
        for (line in holdout) {
            val norm = normalizeInput(line.input)
            if (norm in calInputs) errors += "holdout input leakage (${line.id}): $norm"
            val stem = extractTag(line.notes, "stem")
            val pattern = extractTag(line.notes, "pattern")
            if (stem.isEmpty()) {
                errors += "holdout line missing stem= tag: ${line.id}"
            } else if (stem in calStems) {
                errors += "holdout stem leakage (${line.id}): $stem"
            }
            if (pattern.isEmpty()) {
                errors += "holdout line missing pattern= tag: ${line.id}"
            } else if (pattern in calPatterns) {
                errors += "holdout pattern leakage (${line.id}): $pattern"
            }
        }
        return errors
    }

    /**
     * Parses a baseline TSV (`id\tstatus\tposition\tshown`).
     * Returns: null when [file] does not exist.
     */
    fun readBaseline(file: File): Map<String, BaselineRow>? {
        if (!file.isFile) return null
        val out = LinkedHashMap<String, BaselineRow>()
        for (raw in file.readLines()) {
            val line = raw.trimEnd('\r')
            if (line.isBlank() || line.startsWith("#") || line.startsWith("id\t")) continue
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val pos = parts.getOrNull(2)?.toIntOrNull()
            out[parts[0]] = BaselineRow(parts[1], pos)
        }
        return out
    }

    /**
     * Evaluates [outcomes] against [baselineFile] (when provided) and builds the TSV and
     * human-readable reports. Enforces all five T10-G01 failure conditions when [baselineFile] is
     * non-null. When [summaryOnly] is true, per-line outputs are omitted from the report to keep
     * frozen holdout evaluation aggregate-only (T10-Q01).
     */
    fun evaluate(
        lines: List<Line>,
        outcomes: Map<String, Outcome>,
        baselineFile: File?,
        skipped: List<Pair<String, String>> = emptyList(),
        allowUpdate: Boolean = false,
        summaryOnly: Boolean = false,
        title: String = "Conversion corpus",
    ): Report {
        val executedLines = lines.filter { it.id in outcomes }
        val results = if (summaryOnly) {
            emptyList()
        } else {
            executedLines.map { line ->
                val o = outcomes.getValue(line.id)
                listOf(line.id, if (o.pass) "PASS" else "FAIL", o.position?.toString() ?: "-", o.shown.take(SHOWN).joinToString(" / "))
                    .joinToString("\t")
            }
        }
        val resultsTsv = (listOf(RESULTS_HEADER) + results).joinToString("\n", postfix = "\n")

        val metricsRows = executedLines.map { line ->
            val o = outcomes.getValue(line.id)
            listOf(
                if (summaryOnly) "REDACTED" else line.id,
                line.mode.name.lowercase(Locale.ROOT),
                if (line.context.isNotEmpty()) "1" else "0",
                if (line.negative) "1" else "0",
                line.rank.toString(),
                if (o.pass) "PASS" else "FAIL",
                o.position?.toString() ?: "-",
                o.poolPosition?.toString() ?: "-",
                o.stage0Position?.toString() ?: "-",
                if (o.staged) "1" else "0",
                if (o.top1Changed) "1" else "0",
                if (o.top1Cross) "1" else "0",
                if (o.expectedCross) "1" else "0",
                o.cause.key,
            ).joinToString("\t")
        }
        val metricsTsv = (listOf(METRICS_HEADER) + metricsRows).joinToString("\n", postfix = "\n")

        val baseline = baselineFile?.let(::readBaseline)
        val now = outcomes.mapValues { if (it.value.pass) "PASS" else "FAIL" }
        val regressions = mutableListOf<String>()
        val fixed = mutableListOf<String>()
        val failingNew = mutableListOf<String>()
        val passingNew = mutableListOf<String>()
        val knownFails = mutableListOf<String>()
        val rankSlips = mutableListOf<String>()
        val missingBaselineIds = mutableListOf<String>()

        if (baseline != null) {
            for (line in executedLines) {
                val base = baseline[line.id]
                val cur = outcomes.getValue(line.id)
                val status = if (cur.pass) "PASS" else "FAIL"
                when {
                    base == null && !cur.pass -> failingNew += line.id
                    base == null -> passingNew += line.id
                    base.status == "PASS" && status == "FAIL" -> regressions += line.id
                    base.status == "FAIL" && status == "PASS" -> fixed += line.id
                    base.status == "FAIL" && status == "FAIL" -> knownFails += line.id
                    base.status == "PASS" && status == "PASS" && !line.negative -> {
                        val oldPos = base.position
                        val newPos = cur.position
                        if (oldPos != null && newPos != null && newPos > oldPos) {
                            rankSlips += "${line.id} ($oldPos -> $newPos)"
                        }
                    }
                }
            }
            for (id in baseline.keys) {
                if (id !in outcomes) missingBaselineIds += id
            }
        }

        val failures = mutableListOf<String>()
        if (executedLines.isEmpty()) failures += "zero corpus lines executed"
        if (baselineFile != null && !allowUpdate) {
            if (baseline == null) failures += "missing baseline file: ${baselineFile.path}"
            if (missingBaselineIds.isNotEmpty()) failures += "missing baseline rows (${missingBaselineIds.size}): $missingBaselineIds"
            if (failingNew.isNotEmpty()) failures += "new corpus lines failed (${failingNew.size}): $failingNew"
            if (regressions.isNotEmpty()) failures += "corpus lines regressed (${regressions.size}): $regressions"
        }

        val positive = executedLines.filter { !it.negative }
        val overall = summarize(positive, executedLines, outcomes)
        val text = buildString {
            appendLine("$title: ${now.count { it.value == "PASS" }} of ${executedLines.size} lines pass (${skipped.size} skipped)")
            executedLines.groupBy { it.id.substringBefore('-') }.forEach { (area, group) ->
                appendLine("  $area: ${group.count { now[it.id] == "PASS" }} of ${group.size}")
            }
            appendLine()
            appendLine("Metrics (positive lines):")
            appendLine(overall.format("ALL"))
            for (mode in Mode.entries) {
                val subset = positive.filter { it.mode == mode }
                if (subset.isNotEmpty()) appendLine(summarize(subset, executedLines.filter { it.mode == mode }, outcomes).format(mode.name.lowercase(Locale.ROOT)))
            }
            val withCtx = positive.filter { it.context.isNotEmpty() }
            val noCtx = positive.filter { it.context.isEmpty() }
            if (withCtx.isNotEmpty()) appendLine(summarize(withCtx, executedLines.filter { it.context.isNotEmpty() }, outcomes).format("with_context"))
            if (noCtx.isNotEmpty()) appendLine(summarize(noCtx, executedLines.filter { it.context.isEmpty() }, outcomes).format("no_context"))
            appendLine(overall.formatAttribution())
            if (!summaryOnly) {
                appendLine()
                executedLines.forEach { line ->
                    val o = outcomes.getValue(line.id)
                    val want = line.expected.joinToString("|") { if (line.negative) "!$it" else it }
                    val ctxTag = if (line.context.isEmpty()) "" else " ctx='${line.context}'"
                    val stageTag = if (o.staged) " s0=${o.stage0Position ?: "-"}${if (o.top1Changed) "*" else ""}" else ""
                    val causeTag = if (o.pass) "" else " -- cause: ${o.cause.key}"
                    appendLine("${now[line.id]} ${line.id} ${line.modeLabel}$ctxTag '${line.input}' want $want within ${line.rank}: " +
                        "at ${o.position ?: "-"} (pool=${o.poolPosition ?: "-"})$stageTag [${o.shown.take(SHOWN).joinToString(" / ")}]$causeTag")
                }
                if (skipped.isNotEmpty()) {
                    appendLine()
                    appendLine("Skipped (${skipped.size}):")
                    skipped.forEach { (id, reason) -> appendLine("  SKIPPED $id $reason") }
                }
            }
            if (baselineFile != null) {
                appendLine()
                val label = baselineFile.name
                appendLine("Against $label: ${regressions.size} regressed, ${fixed.size} fixed, " +
                    "${passingNew.size + failingNew.size} new (${failingNew.size} failing), " +
                    "${missingBaselineIds.size} missing, ${knownFails.size} known_fail, ${rankSlips.size} rank_slip")
                regressions.forEach { appendLine("  REGRESSED $it") }
                failingNew.forEach { appendLine("  NEW_FAIL $it") }
                missingBaselineIds.forEach { appendLine("  MISSING $it") }
                fixed.forEach { appendLine("  FIXED $it") }
                passingNew.forEach { appendLine("  NEW_PASS $it") }
                if (knownFails.isNotEmpty()) {
                    appendLine("KNOWN_FAIL (${knownFails.size}):")
                    knownFails.forEach { appendLine("  KNOWN_FAIL $it") }
                }
                if (rankSlips.isNotEmpty()) {
                    appendLine("RANK_SLIP (${rankSlips.size}):")
                    rankSlips.forEach { appendLine("  RANK_SLIP $it") }
                }
            }
        }
        return Report(resultsTsv, metricsTsv, text, failures, regressions, failingNew, missingBaselineIds, knownFails, rankSlips, overall)
    }

    private fun summarize(positive: List<Line>, allLines: List<Line>, outcomes: Map<String, Outcome>): Metrics {
        var top1 = 0
        var top3 = 0
        var top5 = 0
        var poolHit = 0
        var s0Hit = 0
        var s0Top3 = 0
        var mrrSum = 0.0
        var miss = 0
        var low = 0
        var staged = 0
        var flip = 0
        var crossNoise = 0
        var nonCross = 0
        val causes = LinkedHashMap<FailureCause, Int>()
        for (line in allLines) {
            val o = outcomes.getValue(line.id)
            if (!o.pass) causes[o.cause] = (causes[o.cause] ?: 0) + 1
        }
        for (line in positive) {
            val o = outcomes.getValue(line.id)
            if (o.poolPosition != null) poolHit++
            val pos = o.position
            if (pos == null) {
                miss++
            } else {
                if (pos == 1) top1++
                if (pos <= 3) top3++
                if (pos <= 5) top5++
                mrrSum += 1.0 / pos
                if (!o.pass) low++
            }
            val s0 = o.stage0Position
            if (s0 != null) {
                s0Hit++
                if (s0 <= 3) s0Top3++
            }
            if (o.staged) staged++
            if (o.top1Changed) flip++
            if (!o.expectedCross) {
                nonCross++
                if (o.top1Cross) crossNoise++
            }
        }
        return Metrics(
            positive.size, top1, top3, top5, poolHit, s0Hit, s0Top3,
            mrrSum, miss, low, staged, flip, crossNoise, nonCross, causes,
        )
    }

    private fun normalizeInput(input: String): String =
        buildString(input.length) {
            for (c in input) {
                if (c in 'A'..'Z') append(c + ('a' - 'A'))
                else if (c in 'a'..'z') append(c)
            }
        }

    private fun extractTag(notes: String, key: String): String {
        val needle = "$key="
        val at = notes.indexOf(needle)
        if (at < 0) return ""
        val start = at + needle.length
        var end = start
        while (end < notes.length && notes[end] != ';' && notes[end] != ' ' && notes[end] != '\t') end++
        return notes.substring(start, end)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun pct(part: Int, total: Int): Double = if (total == 0) 0.0 else 100.0 * part / total
}

/**
 * Runs the conversion corpus (`tests/conversion/corpus.tsv`, PLAN.md §13.3) plus the Q12
 * calibration and frozen holdout suites (`T10-Q01`, PLAN.md §9.12) on the host through the app's
 * engine facades and candidate assembly, and compares every baseline line against
 * `tests/conversion/baseline.tsv`.
 *
 * Notes: runs only when `kotomo.corpus.root` is set (by `tests/conversion/run.sh`); a plain
 * `./gradlew check` skips it. Sends exact `context` (preserving trailing spaces), clears engine
 * state between lines, records Stage 0/1 positions, internal candidate-pool recall, cross-language
 * noise, and five-category failure attribution, and enforces T10-G01 & T10-Q01 failure rules.
 */
class ConversionCorpusTest {
    private data class EvalLists(
        val finalShown: List<String>,
        val stage0Shown: List<String>? = null,
        val rawShown: List<String>? = null,
        val poolShown: List<String>? = null,
        val top1Cross: Boolean = false,
        val expectedCross: Boolean = false,
    )

    private lateinit var mozc: Mozc
    private lateinit var english: English
    private var core: Core? = null
    private lateinit var lexicon: File
    private var collocationsFile: File? = null
    private var collocations: Collocations? = null
    private var generation = 0L
    private lateinit var emoji: EmojiIndex
    private lateinit var rimeShared: File
    private lateinit var hongKongNames: Set<String>
    private lateinit var tmp: File
    private var rimeRules = emptySet<FuzzyRule>()
    private var rimeDouble: DoublePinyin? = null
    private var rimeCorrection = true

    @Test
    fun corpusHasNoRegressions() {
        val root = System.getProperty("kotomo.corpus.root")?.let(::File)
        assumeTrue("run tests/conversion/run.sh", root?.isDirectory == true)
        root!!
        val lines = CorpusEvaluator.parse(root.resolve("tests/conversion/corpus.tsv").readLines())
        val calFile = root.resolve("tests/conversion/calibration.tsv")
        val holdFile = root.resolve("tests/conversion/holdout.tsv")
        val freezeFile = root.resolve("tests/conversion/holdout.sha256")
        val calLines = if (calFile.isFile) CorpusEvaluator.parse(calFile.readLines()) else emptyList()
        val holdLines = if (holdFile.isFile) CorpusEvaluator.parse(holdFile.readLines()) else emptyList()
        if (calFile.isFile || holdFile.isFile) {
            val splitErrors = CorpusEvaluator.verifySplitAndFreeze(lines, calLines, holdLines, holdFile, freezeFile)
            assertTrue("T10-Q01 split/freeze check failed: ${splitErrors.joinToString("; ")}", splitErrors.isEmpty())
        }

        tmp = Files.createTempDirectory("kotomo-corpus").toFile()
        try {
            open(root, tmp)
            val out = root.resolve("build/conversion").apply { mkdirs() }

            val outcomes = runSuite(lines)
            val report = CorpusEvaluator.evaluate(
                lines = lines,
                outcomes = outcomes,
                baselineFile = root.resolve("tests/conversion/baseline.tsv"),
                allowUpdate = System.getProperty("kotomo.corpus.update") == "1",
            )
            out.resolve("results.tsv").writeText(report.resultsTsv)
            out.resolve("metrics.tsv").writeText(report.metricsTsv)
            out.resolve("report.txt").writeText(report.text)

            val probes = root.resolve("tests/conversion/replay.tsv")
            val blind = root.resolve("tests/conversion/unseen.tsv")
            val dev = CorpusEvaluator.parse(probes.readLines())
            val unseen = CorpusEvaluator.parse(blind.readLines())
            val errors = CorpusEvaluator.verifySplitAndFreeze(lines, dev, unseen, blind, blind.resolveSibling("unseen.sha256"))
            check(errors.isEmpty() && dev.isNotEmpty() && unseen.isNotEmpty()) { "Invalid replay split: $errors" }
            val devResults = runSuite(dev)
            out.resolve("development.tsv").writeText(CorpusEvaluator.evaluate(dev, devResults, null).metricsTsv)
            val scores = runSuite(unseen)
            val comparison = blind.resolveSibling("unseen-baseline.tsv").readLines().drop(1)
                .associate { it.substringBefore('\t') to it.substringAfter('\t').toInt() }
            check(comparison.keys == scores.keys && comparison.size == unseen.size) { "Frozen baseline IDs changed" }
            out.resolve("unseen-summary.tsv").printWriter().use { writer ->
                writer.println("mode\tn\tpass\ttop1\ttop3\tmrr\timproved\tsame\tworse")
                for ((mode, cases) in unseen.groupBy { it.mode }) {
                    val ranks = cases.map { scores.getValue(it.id).position ?: Int.MAX_VALUE }
                    val delta = cases.mapIndexed { i, line -> ranks[i].compareTo(comparison.getValue(line.id)) }
                    val mrr = ranks.sumOf { if (it == Int.MAX_VALUE) 0.0 else 1.0 / it } / cases.size
                    writer.println(listOf(mode, cases.size, cases.count { scores.getValue(it.id).pass }, ranks.count { it == 1 },
                        ranks.count { it <= 3 }, mrr, delta.count { it < 0 }, delta.count { it == 0 }, delta.count { it > 0 }).joinToString("\t"))
                }
            }
            check(devResults.size == dev.size && devResults.values.all { it.pass }) { "Development replay failed" }
            check(scores.values.all { it.pass }) { "Independent evaluation regressed. See unseen-summary.tsv" }

            if (calLines.isNotEmpty()) {
                val calReport = CorpusEvaluator.evaluate(
                    lines = calLines,
                    outcomes = runSuite(calLines),
                    baselineFile = null,
                    title = "Q12 calibration set (JVM)",
                )
                out.resolve("jvm-calibration-results.tsv").writeText(calReport.resultsTsv)
                out.resolve("jvm-calibration-metrics.tsv").writeText(calReport.metricsTsv)
                out.resolve("jvm-calibration-report.txt").writeText(calReport.text)
            }
            if (holdLines.isNotEmpty()) {
                val holdReport = CorpusEvaluator.evaluate(
                    lines = holdLines,
                    outcomes = runSuite(holdLines),
                    baselineFile = null,
                    summaryOnly = true,
                    title = "Q12 frozen holdout set (JVM, summary-only)",
                )
                out.resolve("jvm-holdout-metrics.tsv").writeText(holdReport.metricsTsv)
                out.resolve("jvm-holdout-summary.txt").writeText(holdReport.text)
            }

            assertTrue(
                "corpus check failed: ${report.failures.joinToString("; ")} (build/conversion/report.txt)",
                report.failures.isEmpty(),
            )
        } finally {
            core?.close()
            Rime.shutdown()
            if (::mozc.isInitialized) mozc.close()
            if (::english.isInitialized) english.close()
            tmp.deleteRecursively()
        }
    }

    private fun runSuite(lines: List<CorpusEvaluator.Line>): Map<String, CorpusEvaluator.Outcome> =
        lines.sortedBy { it.build }.associate { line ->
            val lists = candidates(line)
            line.id to CorpusEvaluator.judge(
                line = line,
                shown = lists.finalShown,
                stage0Shown = lists.stage0Shown,
                rawShown = lists.rawShown,
                poolShown = lists.poolShown,
                top1Cross = lists.top1Cross,
                expectedCross = lists.expectedCross,
            )
        }

    /** Opens the three engines and the emoji index on the host builds under [root]/build. */
    private fun open(root: File, tmp: File) {
        val build = root.resolve("build")
        rimeShared = build.resolve("rime-prebuilt")
        hongKongNames = build.resolve("emoji/${Regional.HK_NAMES}").readLines().toSet()
        val rimeUser = tmp.resolve("rime").apply { mkdirs() }
        check(Rime.initialize(rimeShared.path, rimeUser.path)) { "librime did not open on build/rime-prebuilt" }
        Rime.setOption("zh_hans", true)
        mozc = checkNotNull(Mozc.open(build.resolve("mozc/out/host/mozc.data").path, tmp.resolve("mozc").apply { mkdirs() }.path)) {
            "Mozc did not open build/mozc/out/host/mozc.data"
        }
        english = checkNotNull(English.open(build.resolve("lexicon/english/main_en_us.dict").path)) {
            "the English dictionary did not open"
        }
        lexicon = build.resolve("lexicon/cross.klx")
        check(lexicon.isFile) { "no compiled cross-language lexicon (kotomo_lexicon_compile)" }
        collocationsFile = build.resolve("lexicon/${Collocations.ASSET_NAME}").takeIf { it.isFile }
        collocations = collocationsFile?.let { Collocations.open(it) }
        emoji = build.resolve("emoji/emoji.tsv").bufferedReader().useLines { EmojiIndex.parse(it.toList().asSequence()) }
    }

    /** Returns final, Stage-0, pre-display raw, and full pool candidate lists for [line]. */
    private fun candidates(line: CorpusEvaluator.Line): EvalLists = when (line.mode) {
        Mode.CHINESE -> {
            useRules(line.fuzzy, line.double, line.correction)
            Rime.clear()
            Rime.setNineKey(line.nine)
            Rime.setOption("zh_hans", line.script == null)
            Rime.setOption("zh_hant_tw", line.script == "taiwan")
            Rime.setOption("zh_hant_hk", line.script == "hong_kong")
            Rime.setInput(line.input)
            val rawTexts = Rime.getCandidates(Candidates.CHINESE_LIMIT).map { it.text }
            val texts = if (line.context.isNotEmpty()) {
                Collocations.rerank(collocations, rawTexts, line.context, Collocations.LANG_ZH, { it })
            } else {
                rawTexts
            }
            val regional = when (line.script) {
                "taiwan" -> Regional.words(rimeShared.resolve("opencc/TWPhrases.txt"))
                "hong_kong" -> Regional.words(rimeShared.resolve("opencc/HKPhrases.txt"))
                else -> emptySet()
            }
            val shown = Regional.promote(
                Candidates.chinese(texts, Rime.getInput(), Candidates.emoji(emoji, Rime.getComposition()), Candidates.emojiPosition(MIXED_EMOJI_WEIGHT), line.eager && Candidates.emojiWhole(emoji, Rime.getComposition())),
                regional,
                if (line.script == "hong_kong") hongKongNames else emptySet(),
            ) { it >= 0 }.map { it.first }
            Rime.clear()
            EvalLists(finalShown = shown, rawShown = texts, poolShown = texts)
        }
        Mode.MIXED -> {
            useRules(line.fuzzy, correction = line.correction)
            Rime.clear()
            Rime.setNineKey(false)
            Rime.setOption("zh_hans", true)
            val c = core ?: checkNotNull(Core.open(rime = true, mozc, english, lexicon.path, collocations = collocationsFile?.path)) { "the coordinator did not open" }.also {
                core = it
                check(it.lexiconEntries > 0) { "the cross-language lexicon did not map" }
            }
            c.clear(++generation)
            c.options(++generation, Core.Options(japaneseFuzzy = JapaneseFuzzyRule.mask(line.japaneseFuzzy), pinyinCorrection = line.correction))
            c.context(++generation, line.context)
            var snapshot = checkNotNull(c.clear(++generation))
            for (key in line.input) snapshot = checkNotNull(c.key(++generation, key)) { "no snapshot for a key of ${line.id}" }
            val stage0Shown = if (snapshot.more) {
                assembleMixed(snapshot, line.input, line.eager)
            } else {
                null
            }
            if (snapshot.more) snapshot = checkNotNull(c.refine(generation)) { "no later stage for ${line.id}" }
            check(snapshot.generation == generation && snapshot.input == line.input) { "${line.id}: the snapshot answers another request" }
            val rawTexts = snapshot.candidates.map { it.text }
            val finalShown = assembleMixed(snapshot, line.input, line.eager)
            val crossByText = snapshot.candidates.associate { it.text to it.crossLanguage }
            val top1Cross = finalShown.firstOrNull()?.let { crossByText[it] == true } ?: false
            val matchedCand = snapshot.candidates.firstOrNull { it.text in line.expected }
            val expectedCross = matchedCand?.crossLanguage ?: ("p2j" in line.notes || "en2ja" in line.notes)
            c.clear(++generation)
            c.context(++generation, "")
            if (line.japaneseFuzzy.isNotEmpty()) c.options(++generation, Core.Options())
            EvalLists(
                finalShown = finalShown,
                stage0Shown = stage0Shown,
                rawShown = rawTexts,
                poolShown = rawTexts,
                top1Cross = top1Cross,
                expectedCross = expectedCross,
            )
        }
        Mode.JAPANESE -> {
            val segments = mozc.sessionConvert(line.input, incognito = false).orEmpty()
            val reading = segments.joinToString("") { it.reading }
            val predicted = if (reading.isEmpty()) emptyList() else mozc.predict(reading, incognito = false)
            Rime.clear()
            val c = core ?: checkNotNull(Core.open(rime = true, mozc, english, lexicon.path, collocations = collocationsFile?.path)) { "the coordinator did not open" }.also { core = it }
            c.clear(++generation)
            c.context(++generation, "")
            c.options(++generation, Core.Options(chinese = false, english = false, abbreviation = false, japaneseFuzzy = JapaneseFuzzyRule.mask(line.japaneseFuzzy)))
            val crossed = Candidates.japaneseCross(c.set(++generation, line.input)?.let { if (it.more) c.refine(generation) else it }, fuzzy = line.japaneseFuzzy.isNotEmpty())
            c.clear(++generation)
            c.context(++generation, "")
            c.options(++generation, Core.Options())
            val rawOwn = Candidates.japanese(segments, predicted)
            val own = if (line.context.isNotEmpty()) {
                Collocations.rerank(collocations, rawOwn, line.context, Collocations.LANG_JA, { it.text })
            } else {
                rawOwn
            }
            val merged = Candidates.japaneseWithCross(own, crossed, reading).map { it.text }
            val shown = Candidates.withEmoji(merged, Candidates.emoji(emoji, line.input), Candidates.emojiPosition(MIXED_EMOJI_WEIGHT), line.eager && Candidates.emojiWhole(emoji, line.input))
            EvalLists(finalShown = shown, rawShown = merged, poolShown = merged)
        }
        Mode.ENGLISH -> if (line.input.isEmpty() && line.context.isEmpty()) {
            EvalLists(emptyList())
        } else {
            val prev = line.context.trim().ifEmpty { null }
            val words = english.suggestions(line.input, previous = prev).map { it.word }
            val assembled = Candidates.english(line.input, words)
            val shown = Candidates.withEmoji(assembled, Candidates.emoji(emoji, line.input), Candidates.emojiPosition(MIXED_EMOJI_WEIGHT), line.eager && Candidates.emojiWhole(emoji, line.input))
            EvalLists(finalShown = shown, rawShown = assembled, poolShown = assembled)
        }
        Mode.PC -> EvalLists(emptyList())
    }

    /** Preserves distinct consumption ranges when inserting emoji and the typed input. */
    private fun assembleMixed(snapshot: Snapshot, rawInput: String, eager: Boolean): List<String> =
        Candidates.mixed(snapshot.candidates.map { it.text }, snapshot.input, Candidates.emoji(emoji, rawInput),
            Candidates.emojiPosition(MIXED_EMOJI_WEIGHT), eager && Candidates.emojiWhole(emoji, rawInput), snapshot.candidates).map { it.first }

    private fun useRules(rules: Set<FuzzyRule>, double: DoublePinyin? = null, correction: Boolean = true) {
        if (rules == rimeRules && double == rimeDouble && correction == rimeCorrection) return
        val text = Fuzzy.yaml(rules, double, correction)
        val user = tmp.resolve("rime-" + Fuzzy.hash(text).take(12))
        val fresh = !user.isDirectory
        user.mkdirs()
        if (text != null) user.resolve(Fuzzy.FILE).writeText(text)
        Rime.initialize(rimeShared.path, user.path)
        if (fresh && text != null) check(Rime.deploy()) { "librime did not deploy the rules ${rules.map { it.key }}: ${Rime.deployFailures()}" }
        Rime.setOption("zh_hans", true)
        rimeRules = rules
        rimeDouble = double
        rimeCorrection = correction
    }

    private companion object {
        const val MIXED_EMOJI_WEIGHT = 30
    }
}
