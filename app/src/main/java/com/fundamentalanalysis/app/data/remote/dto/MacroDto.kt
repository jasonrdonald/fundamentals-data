package com.fundamentalanalysis.app.data.remote.dto

import com.fundamentalanalysis.app.domain.model.MacroData
import com.fundamentalanalysis.app.domain.model.MacroFrequency
import com.fundamentalanalysis.app.domain.model.MacroIndicator
import com.fundamentalanalysis.app.domain.model.MacroPoint
import com.fundamentalanalysis.app.domain.model.MacroTransform
import com.fundamentalanalysis.app.domain.model.RateDecision
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** shared-data/macro/macro.json (tools/build_macro.py). */
@Serializable
data class MacroDto(
    val schemaVersion: Int = 1,
    val version: Int = 0,
    val generatedAt: String? = null,
    val asOf: String? = null,
    val failures: List<String> = emptyList(),
    val indicators: List<MacroIndicatorDto> = emptyList(),
)

@Serializable
data class MacroIndicatorDto(
    val id: String,
    val name: String,
    val short: String? = null,
    val unit: String = "",
    val frequency: String = "M",
    val transform: String = "change",
    val source: String = "",
    val sourceUrl: String? = null,
    val description: String = "",
    val upLabel: String? = null,
    val downLabel: String? = null,
    val flatLabel: String? = null,
    val dates: List<String> = emptyList(),
    val values: List<Double?> = emptyList(),
    val events: List<RateDecisionDto> = emptyList(),
)

@Serializable
data class RateDecisionDto(val date: String, val value: Double, val change: Double)

private fun date(s: String): LocalDate? = runCatching { LocalDate.parse(s) }.getOrNull()

fun MacroDto.toDomain(downloadedAtMillis: Long? = null, bytes: Long = 0): MacroData = MacroData(
    version = version,
    generatedAt = generatedAt,
    asOf = asOf,
    failures = failures,
    downloadedAtMillis = downloadedAtMillis,
    bytes = bytes,
    indicators = indicators.map { i ->
        MacroIndicator(
            id = i.id,
            name = i.name,
            short = i.short ?: i.name,
            unit = i.unit,
            frequency = if (i.frequency == "Q") MacroFrequency.QUARTERLY else MacroFrequency.MONTHLY,
            transform = MacroTransform.from(i.transform),
            source = i.source,
            sourceUrl = i.sourceUrl,
            description = i.description,
            upLabel = i.upLabel ?: "Rose",
            downLabel = i.downLabel ?: "Fell",
            flatLabel = i.flatLabel ?: "Unchanged",
            points = i.dates.zip(i.values).mapNotNull { (d, v) -> date(d)?.let { day -> v?.let { MacroPoint(day, it) } } },
            events = i.events.mapNotNull { e -> date(e.date)?.let { RateDecision(it, e.value, e.change) } },
        )
    },
)
