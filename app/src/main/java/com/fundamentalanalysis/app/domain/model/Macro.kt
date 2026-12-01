package com.fundamentalanalysis.app.domain.model

import java.time.LocalDate

/** How often an indicator is lined up against index returns. */
enum class MacroFrequency(val label: String, val months: Int, val noun: String) {
    MONTHLY("Monthly", 1, "month"),
    QUARTERLY("Quarterly", 3, "quarter"),
}

/** How a period's move in the indicator is measured. */
enum class MacroTransform {
    /** Difference in the indicator's own unit (percentage points for rates). */
    CHANGE,
    /** Percent change (prices such as USD/INR or crude). */
    PCT_CHANGE,
    /** The value itself (already a growth rate, e.g. GDP growth). */
    LEVEL;

    companion object {
        fun from(value: String?): MacroTransform = when (value) {
            "pctChange" -> PCT_CHANGE
            "level" -> LEVEL
            else -> CHANGE
        }
    }
}

data class MacroPoint(val date: LocalDate, val value: Double)

/** A change in a policy rate: the new [value] and the [change] from the previous one. */
data class RateDecision(val date: LocalDate, val value: Double, val change: Double)

data class MacroIndicator(
    val id: String,
    val name: String,
    val short: String,
    val unit: String,
    /** The frequency it is best read at (it may be published more often). */
    val frequency: MacroFrequency,
    val transform: MacroTransform,
    val source: String,
    val sourceUrl: String?,
    val description: String,
    /** Labels for a period in which the indicator rose, fell or did not move ("Hike", "Cut", …). */
    val upLabel: String = "Rose",
    val downLabel: String = "Fell",
    val flatLabel: String = "Unchanged",
    /** Oldest first; dated the first day of the month (or quarter) it belongs to. */
    val points: List<MacroPoint>,
    val events: List<RateDecision> = emptyList(),
) {
    val latest: MacroPoint? get() = points.lastOrNull()
}

/** The optional macroeconomic data set, as stored on this device. */
data class MacroData(
    val version: Int,
    val generatedAt: String?,
    val asOf: String?,
    val indicators: List<MacroIndicator>,
    val failures: List<String> = emptyList(),
    val downloadedAtMillis: Long? = null,
    val bytes: Long = 0,
)

sealed interface MacroResult {
    data class Updated(val version: Int) : MacroResult
    data object UpToDate : MacroResult
    data object NotConfigured : MacroResult
    data object Removed : MacroResult
    data class Failed(val message: String) : MacroResult
}
