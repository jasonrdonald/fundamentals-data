package com.fundamentalanalysis.app.data

import com.fundamentalanalysis.app.data.portfolio.PortfolioBackupParser
import com.fundamentalanalysis.app.data.portfolio.toRows
import com.fundamentalanalysis.app.domain.model.CostSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** Costs taken from a full backup's computed section (synthetic data only). */
class ComputedCostTest {
    private val json = DatasetFiles.json

    private fun backup(computed: String, actions: String = "[]") = """
        {"app":"superapp-portfolio","version":1,"exportedAt":"2026-12-18T00:00:00Z",
         "brokerAccounts":[
           {"id":"acc-h","name":"HDFC Securities","broker":"HDFC Securities","kind":"stock","currency":"INR","clientId":"AB1234"},
           {"id":"acc-c","name":"Coins","broker":"Coins","kind":"crypto","currency":"INR","clientId":"X1"}],
         "trades":[
           {"id":"t1","accountId":"acc-h","symbol":"ALPHA","isin":"INE000000001","date":"2020-01-10","side":"buy","qty":10,"price":100}],
         "brokerHoldings":[{"id":"acc-h","asOf":"2026-11-01","rows":[
           {"symbol":"ALPHA","isin":"INE000000001","kind":"stock","qty":20,"avg":0,"close":150},
           {"symbol":"GAMMA","isin":"INE000000003","kind":"stock","qty":5,"avg":0,"close":40},
           {"symbol":"DELTA","isin":"INE000000004","kind":"stock","qty":8,"avg":0,"close":10},
           {"symbol":"OMEGA","isin":"INE000000009","kind":"stock","qty":3,"avg":250,"close":300}]}],
         "portfolioActions":$actions,
         "computed":$computed}
    """.trimIndent()

    private val computed = """
        {"isComputed":true,"generatedAt":"2026-12-18T00:00:00Z","accounts":[
          {"accountId":"acc-h","holdings":[
            {"symbol":"ALPHA","held":true,"qty":20,"avg":55.5,"cost":1110},
            {"symbol":"GAMMA","held":true,"qty":5,"avg":12,"cost":60},
            {"symbol":"DELTA","held":true,"qty":6,"avg":9,"cost":54},
            {"symbol":"OMEGA","held":true,"qty":3,"avg":999,"cost":2997}]},
          {"accountId":"acc-c","holdings":[{"symbol":"BTC","held":true,"qty":1,"avg":1,"cost":1}]}]}
    """.trimIndent()

    @Test fun `holdings without a broker cost take the computed cost`() {
        val rows = PortfolioBackupParser.parse(json, backup(computed), null).toRows(0).holdings.associateBy { it.symbol }
        // ALPHA's trades only trace 10 of 20 shares; the computed cost covers all of them.
        assertEquals(CostSource.COMPUTED.name, rows.getValue("ALPHA").costSource)
        assertEquals(55.5, rows.getValue("ALPHA").avgPrice, 1e-9)
        assertEquals(20.0, rows.getValue("ALPHA").costedQty!!, 1e-9)
        assertEquals(CostSource.COMPUTED.name, rows.getValue("GAMMA").costSource)
        assertEquals(12.0, rows.getValue("GAMMA").avgPrice, 1e-9)
    }

    @Test fun `a computed cost for a different quantity is not used`() {
        val delta = PortfolioBackupParser.parse(json, backup(computed), null).toRows(0).holdings.single { it.symbol == "DELTA" }
        assertEquals(CostSource.UNKNOWN.name, delta.costSource)
    }

    @Test fun `the broker's own average still wins`() {
        val omega = PortfolioBackupParser.parse(json, backup(computed), null).toRows(0).holdings.single { it.symbol == "OMEGA" }
        assertEquals(CostSource.BROKER.name, omega.costSource)
        assertEquals(250.0, omega.avgPrice, 1e-9)
    }

    @Test fun `without a computed section costs are rebuilt from trades`() {
        val alpha = PortfolioBackupParser.parse(json, backup("null"), null).toRows(0).holdings.single { it.symbol == "ALPHA" }
        assertEquals(CostSource.PARTIAL.name, alpha.costSource)
        assertEquals(100.0, alpha.avgPrice, 1e-9)
        assertEquals(10.0, alpha.costedQty!!, 1e-9)
    }

    @Test fun `a section not flagged as computed is ignored`() {
        val unflagged = computed.replace("\"isComputed\":true", "\"isComputed\":false")
        val alpha = PortfolioBackupParser.parse(json, backup(unflagged), null).toRows(0).holdings.single { it.symbol == "ALPHA" }
        assertEquals(CostSource.PARTIAL.name, alpha.costSource)
    }

    @Test fun `preview counts computed costs and keeps only the user's own actions`() {
        val actions = """[
          {"id":"a1","accountId":"acc-h","type":"allot","symbol":"GAMMA","date":"2021-01-01","qty":5,"price":12,"issue":"transfer","direction":"in"},
          {"id":"a2","accountId":"acc-h","type":"split","symbol":"ALPHA","date":"2022-01-01","qty":10,"computed":true},
          {"id":"a3","accountId":"acc-h","type":"allot","symbol":"ALPHA","date":"2023-01-01","qty":5,"price":20,"direction":"in","computed":true}]"""
        val parsed = PortfolioBackupParser.parse(json, backup(computed, actions), null)
        val h = parsed.preview.included.single()
        assertEquals(2, h.computedCosts)
        assertEquals(1, h.actions)
        assertEquals(listOf("a1"), parsed.backup.portfolioActions.map { it.id })
        // Accounts that aren't imported don't keep their computed holdings either.
        assertEquals(listOf("acc-h"), parsed.backup.computed!!.accounts.map { it.accountId })
    }
}
