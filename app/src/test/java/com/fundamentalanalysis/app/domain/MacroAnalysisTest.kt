package com.fundamentalanalysis.app.domain

import com.fundamentalanalysis.app.data.DatasetFiles
import com.fundamentalanalysis.app.data.macro.macroUrl
import com.fundamentalanalysis.app.data.remote.dto.MacroDto
import com.fundamentalanalysis.app.data.remote.dto.toDomain
import com.fundamentalanalysis.app.domain.analysis.LeadLag
import com.fundamentalanalysis.app.domain.analysis.MacroAnalysis
import com.fundamentalanalysis.app.domain.model.Bar
import com.fundamentalanalysis.app.domain.model.MacroFrequency
import com.fundamentalanalysis.app.domain.model.MacroIndicator
import com.fundamentalanalysis.app.domain.model.MacroPoint
import com.fundamentalanalysis.app.domain.model.MacroTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.sin

/** Lead/lag analysis of a macro indicator against an index, on synthetic series. */
class MacroAnalysisTest {
    private val start: YearMonth = YearMonth.of(2010, 1)

    private fun indicator(values: List<Double>, transform: MacroTransform = MacroTransform.CHANGE, frequency: MacroFrequency = MacroFrequency.MONTHLY) =
        MacroIndicator(
            id = "x", name = "Test rate", short = "Rate", unit = "%", frequency = frequency, transform = transform,
            source = "test", sourceUrl = null, description = "", upLabel = "Hike", downLabel = "Cut", flatLabel = "Hold",
            points = values.mapIndexed { i, v -> MacroPoint(start.plusMonths(i.toLong()).atDay(1), v) },
        )

    private fun bars(closes: List<Double>) = closes.mapIndexed { i, c ->
        val d: LocalDate = start.plusMonths(i.toLong()).atDay(1)
        Bar(d, c, c, c, c, null)
    }

    /** A wiggly but deterministic series of monthly moves. */
    private fun moves(n: Int) = (0 until n).map { sin(it * 1.7) + 0.5 * sin(it * 0.45) }

    private fun cumulative(start: Double, deltas: List<Double>) = deltas.runningFold(start) { acc, d -> acc + d }

    @Test fun `quarterly periods use the last value in the quarter`() {
        val q = MacroAnalysis.byPeriod(
            listOf(LocalDate.of(2024, 1, 1) to 1.0, LocalDate.of(2024, 3, 1) to 3.0, LocalDate.of(2024, 4, 1) to 4.0),
            MacroFrequency.QUARTERLY,
        )
        assertEquals(mapOf(YearMonth.of(2024, 1) to 3.0, YearMonth.of(2024, 4) to 4.0), q)
    }

    @Test fun `an indicator whose moves the index repeats two months later leads by two`() {
        val m = moves(80)
        val level = cumulative(5.0, m)                       // indicator level; move in month t = m[t-1]
        // index return in month t+2 = 2 * indicator move in month t
        val ret = List(level.size) { t -> if (t >= 3) 2.0 * m[t - 3] else 0.0 }
        val closes = ret.runningFold(1000.0) { c, r -> c * (1 + r / 100) }.drop(1)
        val s = MacroAnalysis.analyze(indicator(level), bars(closes), MacroFrequency.MONTHLY)
        assertEquals(LeadLag.LEADS, s.relation)
        assertEquals(2, s.best?.lag)
        assertTrue(s.best!!.r!! > 0.99)
        val text = MacroAnalysis.describe(s, indicator(level), "Nifty")
        assertTrue(text, text.contains("2 months later"))
    }

    @Test fun `an index that moves first shows a negative lag`() {
        val m = moves(80)
        val closes = m.runningFold(1000.0) { c, r -> c * (1 + r / 100) }.drop(1)
        // index return in month i = m[i]; indicator move in month k = -0.1 * m[k-1]: it follows the index one
        // month later, in the opposite direction (e.g. rates cut after a fall)
        val level = cumulative(6.0, m.map { -0.1 * it }).take(closes.size)
        val s = MacroAnalysis.analyze(indicator(level), bars(closes), MacroFrequency.MONTHLY)
        assertEquals(LeadLag.LAGS, s.relation)
        assertEquals(-1, s.best?.lag)
        assertTrue(s.best!!.r!! < -0.95)
    }

    @Test fun `unrelated series report no lead or lag`() {
        val level = cumulative(5.0, List(60) { if (it % 2 == 0) 0.25 else -0.25 })
        val closes = List(level.size) { 1000.0 + it * 10.0 }   // steady drift; returns barely vary
        val s = MacroAnalysis.analyze(indicator(level), bars(closes), MacroFrequency.MONTHLY)
        assertEquals(LeadLag.NONE, s.relation)
        assertNull(s.best)
        assertTrue(MacroAnalysis.describe(s, indicator(level), "Nifty").startsWith("No clear lead or lag"))
    }

    @Test fun `buckets average the index after hikes, cuts and holds`() {
        // Quarterly: rate 6, hike to 6.5, hold, cut to 6.0; index up 10%, down 5%, up 2%, up 4%.
        val rate = listOf(6.0, 6.0, 6.0, 6.5, 6.5, 6.5, 6.5, 6.5, 6.5, 6.0, 6.0, 6.0, 6.0, 6.0, 6.0)
        val qCloses = listOf(100.0, 110.0, 104.5, 106.59, 110.8536)
        val closes = qCloses.flatMap { listOf(it, it, it) }
        val s = MacroAnalysis.analyze(indicator(rate, frequency = MacroFrequency.QUARTERLY), bars(closes), MacroFrequency.QUARTERLY)
        val byLabel = s.buckets.associateBy { it.label }
        assertEquals(1, byLabel.getValue("Hike").periods)
        assertEquals(10.0, byLabel.getValue("Hike").sameAvg!!, 1e-9)
        assertEquals(-5.0, byLabel.getValue("Hike").nextAvg!!, 1e-9)
        assertEquals(0.0, byLabel.getValue("Hike").nextUpShare!!, 1e-9)
        assertEquals(2.0, byLabel.getValue("Cut").sameAvg!!, 1e-6)
        assertEquals(2, byLabel.getValue("Hold").periods)
    }

    @Test fun `the unfinished period is left out of the statistics but kept for charts`() {
        val level = cumulative(5.0, moves(30))
        val closes = List(level.size) { 1000.0 + it }
        val s = MacroAnalysis.analyze(indicator(level), bars(closes), MacroFrequency.MONTHLY, incompleteFrom = start.plusMonths(30))
        assertEquals(31, s.rows.size)
        assertEquals(29, s.lags.first { it.lag == 0 }.n)   // 30 complete months, the first has no move
    }

    @Test fun `percent-change indicators measure moves in percent`() {
        val rows = MacroAnalysis.align(indicator(listOf(80.0, 84.0), MacroTransform.PCT_CHANGE), bars(listOf(100.0, 100.0)), MacroFrequency.MONTHLY)
        assertEquals(5.0, rows.last().move!!, 1e-9)
    }

    @Test fun `macro json is read and the url sits next to the dataset`() {
        val dto = DatasetFiles.json.decodeFromString(
            MacroDto.serializer(),
            """{"version":3,"asOf":"2026-11-01","indicators":[{"id":"repo_rate","name":"RBI repo rate","short":"Repo","unit":"%",
               "frequency":"Q","transform":"change","upLabel":"Hike","dates":["2026-10-01","2026-11-01"],"values":[5.5,null],
               "events":[{"date":"2026-10-07","value":5.5,"change":0.25}],"future":1}]}""",
        )
        val data = dto.toDomain()
        val repo = data.indicators.single()
        assertEquals(3, data.version)
        assertEquals(MacroFrequency.QUARTERLY, repo.frequency)
        assertEquals(listOf(5.5), repo.points.map { it.value })
        assertEquals(0.25, repo.events.single().change, 1e-9)
        assertEquals(
            "https://example.org/data/shared-data/macro/macro.json",
            macroUrl("https://example.org/data/shared-data/v5/manifest.json"),
        )
        assertNull(macroUrl(""))
    }
}
