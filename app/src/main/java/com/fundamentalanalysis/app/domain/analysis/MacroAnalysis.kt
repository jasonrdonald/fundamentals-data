package com.fundamentalanalysis.app.domain.analysis

import com.fundamentalanalysis.app.domain.model.Bar
import com.fundamentalanalysis.app.domain.model.MacroFrequency
import com.fundamentalanalysis.app.domain.model.MacroIndicator
import com.fundamentalanalysis.app.domain.model.MacroTransform
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.sqrt

/** One period (month or quarter) with the indicator and the index lined up. */
data class MacroRow(
    /** First month of the period. */
    val period: YearMonth,
    /** Indicator value at the end of the period (last value published for it). */
    val level: Double,
    /** The indicator's move this period, per its [MacroTransform] (the level itself for LEVEL). */
    val move: Double?,
    /** Change in the level from the previous period (for LEVEL indicators: acceleration). */
    val delta: Double?,
    val indexClose: Double,
    /** Index return over the period, %. */
    val indexReturn: Double?,
)

/** Correlation of the indicator's move in period t with the index return in period t + [lag]. */
data class LagCorrelation(val lag: Int, val r: Double?, val n: Int)

/** Index returns in the periods the indicator rose, fell or stayed put. */
data class MoveBucket(
    val label: String,
    val periods: Int,
    /** Average index return in the same period, %. */
    val sameAvg: Double?,
    /** Average index return in the following period, %. */
    val nextAvg: Double?,
    /** Share of following periods in which the index rose, 0..1. */
    val nextUpShare: Double?,
)

enum class LeadLag { LEADS, COINCIDENT, LAGS, NONE }

data class MacroSummary(
    val frequency: MacroFrequency,
    val rows: List<MacroRow>,
    val lags: List<LagCorrelation>,
    /** The lag with the strongest correlation, when it clears [threshold]. */
    val best: LagCorrelation?,
    /** |r| a correlation must exceed to be unlikely by chance (about 95%, 1.96 / sqrt(n)). */
    val threshold: Double?,
    val relation: LeadLag,
    val buckets: List<MoveBucket>,
)

/**
 * Lines a macroeconomic indicator up with an index at the indicator's frequency and measures the
 * lead/lag relationship: the correlation between the indicator's move in one period and the index
 * return in the same period, the periods after (the indicator leads) and the periods before (the
 * index moves first, i.e. the market anticipates it).
 */
object MacroAnalysis {
    const val MAX_LAG = 4
    /** Fewest overlapping periods for a correlation to be reported. */
    const val MIN_PERIODS = 8

    fun periodOf(date: LocalDate, frequency: MacroFrequency): YearMonth {
        val month = (date.monthValue - 1) / frequency.months * frequency.months + 1
        return YearMonth.of(date.year, month)
    }

    /** Last value in each period. */
    fun byPeriod(points: List<Pair<LocalDate, Double>>, frequency: MacroFrequency): Map<YearMonth, Double> {
        val out = sortedMapOf<YearMonth, Double>()
        points.sortedBy { it.first }.forEach { (d, v) -> out[periodOf(d, frequency)] = v }
        return out
    }

    fun align(
        indicator: MacroIndicator,
        monthly: List<Bar>,
        frequency: MacroFrequency,
        from: YearMonth? = null,
    ): List<MacroRow> {
        val levels = byPeriod(indicator.points.map { it.date to it.value }, frequency)
        val closes = byPeriod(monthly.map { it.date to it.close }, frequency)
        val periods = levels.keys.intersect(closes.keys).sorted()
        return periods.mapNotNull { p ->
            val prev = p.minusMonths(frequency.months.toLong())
            val level = levels.getValue(p)
            val prevLevel = levels[prev]
            val close = closes.getValue(p)
            val prevClose = closes[prev]
            val move = when (indicator.transform) {
                MacroTransform.LEVEL -> level
                MacroTransform.CHANGE -> prevLevel?.let { level - it }
                MacroTransform.PCT_CHANGE -> prevLevel?.takeIf { it != 0.0 }?.let { (level / it - 1) * 100 }
            }
            MacroRow(
                period = p,
                level = level,
                move = move,
                delta = prevLevel?.let { level - it },
                indexClose = close,
                indexReturn = prevClose?.takeIf { it != 0.0 }?.let { (close / it - 1) * 100 },
            ).takeIf { from == null || p >= from }
        }
    }

    fun pearson(xs: List<Double>, ys: List<Double>): Double? {
        val n = xs.size
        if (n < 3 || n != ys.size) return null
        val mx = xs.average()
        val my = ys.average()
        var sxy = 0.0
        var sxx = 0.0
        var syy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx
            val dy = ys[i] - my
            sxy += dx * dy
            sxx += dx * dx
            syy += dy * dy
        }
        if (sxx == 0.0 || syy == 0.0) return null
        return sxy / sqrt(sxx * syy)
    }

    /** r(move_t, indexReturn_{t+lag}) for lag in -[maxLag]..[maxLag]; periods must be consecutive. */
    fun crossCorrelation(rows: List<MacroRow>, frequency: MacroFrequency, maxLag: Int = MAX_LAG): List<LagCorrelation> {
        val returns = rows.mapNotNull { r -> r.indexReturn?.let { r.period to it } }.toMap()
        return (-maxLag..maxLag).map { lag ->
            val pairs = rows.mapNotNull { r ->
                val x = r.move ?: return@mapNotNull null
                val y = returns[r.period.plusMonths(lag.toLong() * frequency.months)] ?: return@mapNotNull null
                x to y
            }
            val r = if (pairs.size >= MIN_PERIODS) pearson(pairs.map { it.first }, pairs.map { it.second }) else null
            LagCorrelation(lag, r, pairs.size)
        }
    }

    fun buckets(rows: List<MacroRow>, indicator: MacroIndicator, frequency: MacroFrequency): List<MoveBucket> {
        val returns = rows.mapNotNull { r -> r.indexReturn?.let { r.period to it } }.toMap()
        // Rose / fell by the change in level (for GDP growth: growth picking up or slowing).
        val eps = 1e-9
        val groups = listOf(
            indicator.upLabel to rows.filter { (it.delta ?: return@filter false) > eps },
            indicator.downLabel to rows.filter { (it.delta ?: return@filter false) < -eps },
            indicator.flatLabel to rows.filter { it.delta != null && abs(it.delta) <= eps },
        )
        return groups.filter { it.second.isNotEmpty() }.map { (label, group) ->
            val same = group.mapNotNull { it.indexReturn }
            val next = group.mapNotNull { returns[it.period.plusMonths(frequency.months.toLong())] }
            MoveBucket(
                label = label,
                periods = group.size,
                sameAvg = same.takeIf { it.isNotEmpty() }?.average(),
                nextAvg = next.takeIf { it.isNotEmpty() }?.average(),
                nextUpShare = next.takeIf { it.isNotEmpty() }?.let { n -> n.count { it > 0 }.toDouble() / n.size },
            )
        }
    }

    fun analyze(
        indicator: MacroIndicator,
        monthly: List<Bar>,
        frequency: MacroFrequency,
        from: YearMonth? = null,
        /** Periods from this one on are left out of the statistics (incomplete, e.g. this month). */
        incompleteFrom: YearMonth? = null,
    ): MacroSummary {
        val rows = align(indicator, monthly, frequency, from)
        val complete = incompleteFrom?.let { cut -> rows.filter { it.period < periodOf(cut.atDay(1), frequency) } } ?: rows
        val lags = crossCorrelation(complete, frequency)
        val n = lags.firstOrNull { it.lag == 0 }?.n ?: 0
        val threshold = if (n >= MIN_PERIODS) 1.96 / sqrt(n.toDouble()) else null
        val strongest = lags.filter { it.r != null }.maxByOrNull { abs(it.r!!) }
        val best = strongest?.takeIf { s -> abs(s.r!!) > 1.96 / sqrt(s.n.toDouble()) }
        val relation = when {
            best == null -> LeadLag.NONE
            best.lag > 0 -> LeadLag.LEADS
            best.lag < 0 -> LeadLag.LAGS
            else -> LeadLag.COINCIDENT
        }
        return MacroSummary(frequency, rows, lags, best, threshold, relation, buckets(complete, indicator, frequency))
    }

    /** A plain-language reading of [summary]. */
    fun describe(summary: MacroSummary, indicator: MacroIndicator, indexName: String): String {
        val noun = summary.frequency.noun
        val best = summary.best
        val what = if (indicator.transform == MacroTransform.LEVEL) "higher ${indicator.short}" else "a rise in ${indicator.short}"
        fun direction(r: Double) = if (r > 0) "higher" else "lower"
        fun periods(k: Int) = if (abs(k) == 1) "1 $noun" else "${abs(k)} ${noun}s"
        val r = best?.r
        return when {
            best == null || r == null -> {
                val t = summary.threshold?.let { " (none beyond ±%.2f, which chance alone could produce)".format(it) }.orEmpty()
                "No clear lead or lag between ${indicator.short} and $indexName at a $noun-by-$noun level$t."
            }
            best.lag > 0 -> "${indicator.short} has tended to lead: $what lined up with $indexName ${direction(r)} " +
                "${periods(best.lag)} later (r = %+.2f, %d ${noun}s).".format(r, best.n)
            best.lag < 0 -> "$indexName has tended to move first: its return ${periods(best.lag)} earlier lined up with " +
                "$what (r = %+.2f, %d ${noun}s), as if the market priced it in ahead.".format(r, best.n)
            else -> "They have moved together: $what came with $indexName ${direction(r)} in the same $noun " +
                "(r = %+.2f, %d ${noun}s).".format(r, best.n)
        }
    }
}
