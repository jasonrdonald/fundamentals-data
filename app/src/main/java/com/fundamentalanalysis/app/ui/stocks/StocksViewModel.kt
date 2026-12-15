package com.fundamentalanalysis.app.ui.stocks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fundamentalanalysis.app.domain.analysis.HoldingFilter
import com.fundamentalanalysis.app.domain.analysis.PortfolioStocks
import com.fundamentalanalysis.app.domain.analysis.RankedStock
import com.fundamentalanalysis.app.domain.model.Position
import com.fundamentalanalysis.app.domain.analysis.SectorPerformance
import com.fundamentalanalysis.app.domain.analysis.StockReports
import com.fundamentalanalysis.app.domain.model.AnalyzedStock
import com.fundamentalanalysis.app.domain.model.Period
import com.fundamentalanalysis.app.domain.model.StockFactor
import com.fundamentalanalysis.app.domain.usecase.ObserveAnalyzedStocksUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import javax.inject.Inject

enum class StocksTab(val label: String, val component: com.fundamentalanalysis.app.domain.model.UiComponent) {
    SECTORS("Sectors", com.fundamentalanalysis.app.domain.model.UiComponent.STOCKS_SECTORS),
    RANKINGS("Rankings", com.fundamentalanalysis.app.domain.model.UiComponent.STOCKS_RANKINGS),
    DISTRIBUTION("Distribution", com.fundamentalanalysis.app.domain.model.UiComponent.STOCKS_DISTRIBUTION),
    ALL("All stocks", com.fundamentalanalysis.app.domain.model.UiComponent.STOCKS_ALL),
}

/** Periods offered above the tabs: they drive every tab's returns. */
val SECTOR_PERIODS = listOf(Period.M1, Period.M3, Period.M6, Period.YTD, Period.Y1, Period.Y3)

/** Sort orders of the All stocks tab; each has a natural direction (biggest / best / A to Z first). */
enum class StockSort(val label: String) {
    MARKET_CAP("Market cap"), VALUE("Value"), RETURN("Return"), DAY("1D"), PNL("P&L"), NAME("Name");

    companion object {
        val INDEX = listOf(MARKET_CAP, RETURN, DAY, NAME)
        val PORTFOLIO = listOf(VALUE, RETURN, DAY, PNL, NAME)
    }
}

/** [list] ordered by [key] (nulls last), biggest first or reversed; [name] orders A to Z. */
internal fun <T> sortRows(list: List<T>, sort: StockSort, reversed: Boolean, name: (T) -> String, key: (T) -> Double?): List<T> {
    if (sort == StockSort.NAME) return list.sortedBy(name).let { if (reversed) it.reversed() else it }
    val (known, unknown) = list.partition { key(it) != null }
    val ordered = known.sortedByDescending { key(it)!! }
    return (if (reversed) ordered.reversed() else ordered) + unknown.sortedBy(name)
}

val RANK_SIZES = listOf(10, 20, 30)

/** A stock universe: the constituents of one index. */
data class Universe(val symbol: String, val name: String, val size: Int)

data class StockSelection(
    val universe: String = "NIFTY 50",
    val tab: StocksTab = StocksTab.SECTORS,
    val period: Period = Period.Y1,
    val factor: StockFactor = StockFactor.MOMENTUM,
    val count: Int = 10,
    val top: Boolean = true,
    val query: String = "",
    /** Portfolio universe only: which holdings to analyse. */
    val holdings: HoldingFilter = HoldingFilter.ALL,
    /** All stocks tab: order, and whether it is reversed. Unavailable orders fall back to the first. */
    val sort: StockSort = StockSort.MARKET_CAP,
    val sortReversed: Boolean = false,
) : java.io.Serializable {
    fun sortFor(portfolio: Boolean): StockSort =
        (if (portfolio) StockSort.PORTFOLIO else StockSort.INDEX).let { if (sort in it) sort else it.first() }
}

/** Pseudo-universe for the imported portfolio's stock holdings. */
const val PORTFOLIO_UNIVERSE = "PORTFOLIO"

/** Every tracked stock (any index or the wishlist) with futures and options on NSE. */
const val FNO_UNIVERSE = "FNO"

data class StocksUiState(
    val loading: Boolean = true,
    val selection: StockSelection = StockSelection(),
    val benchmarkReturn: Double? = null,
    val totalOutperformers: Int = 0,
    val totalMeasured: Int = 0,
    val sectors: List<SectorPerformance> = emptyList(),
    val ranking: List<RankedStock> = emptyList(),
    val all: List<AnalyzedStock> = emptyList(),
    val universes: List<Universe> = emptyList(),
    /** Display name of the selected index (the benchmark). */
    val indexName: String = "",
    val universeSize: Int = 0,
    /** Spread of the selected period's returns across the index's stocks, vs a normal curve. */
    val distribution: com.fundamentalanalysis.app.domain.analysis.DistributionStats? = null,
    /** Return and z-score per stock for the distribution export and list. */
    val distributionRows: List<Pair<AnalyzedStock, Double>> = emptyList(),
    /** Who the stocks are judged against, e.g. "the Nifty 50" or "their own index". */
    val beatLabel: String = "",
    /** Reference return's name for the distribution, e.g. "Nifty 50". */
    val benchmarkName: String = "",
    /** Stock holdings in the portfolio (0 = no portfolio imported, no Portfolio chip). */
    val portfolioSize: Int = 0,
    val holdingCounts: Map<HoldingFilter, Int> = emptyMap(),
    /** Portfolio universe: the filtered holdings (search applied), largest first. */
    val holdings: List<Position> = emptyList(),
    /** Portfolio universe: filtered holdings with no market data (symbols), left out of the analysis tabs. */
    val leftOut: List<String> = emptyList(),
    /** Offline mode: holdings outside the dataset are not looked up online. */
    val offline: Boolean = false,
) {
    val isPortfolio: Boolean get() = selection.universe == PORTFOLIO_UNIVERSE
}

@HiltViewModel
class StocksViewModel @Inject constructor(
    observeStocks: ObserveAnalyzedStocksUseCase,
    market: com.fundamentalanalysis.app.domain.repository.MarketRepository,
    observePortfolio: com.fundamentalanalysis.app.domain.usecase.ObservePortfolioUseCase,
    settings: com.fundamentalanalysis.app.domain.repository.SettingsRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val selection = savedState.getStateFlow(KEY, StockSelection())

    /**
     * The search box's text, held here and updated synchronously: the filtered list follows through
     * [selection] on a background thread, and feeding the box from that would put the cursor back
     * at the start on every keystroke.
     */
    var queryText by androidx.compose.runtime.mutableStateOf(selection.value.query)
        private set

    val state: StateFlow<StocksUiState> = combine(
        observeStocks(), observeStocks.sectors(), market.observeIndices(), selection,
        combine(observePortfolio(), settings.observeOfflineMode()) { p, offline -> p to offline },
    ) { allStocks, sectorStats, indices, sel, (portfolio, offline) ->
        val names = indices.associate { it.symbol to it.name } + (ObserveAnalyzedStocksUseCase.WISHLIST to ObserveAnalyzedStocksUseCase.WISHLIST_NAME)
        val positions = portfolio?.positions.orEmpty()
        val portfolioSize = PortfolioStocks.holdings(positions, HoldingFilter.ALL).size
        if (sel.universe == PORTFOLIO_UNIVERSE && portfolioSize > 0) {
            return@combine portfolioState(sel, positions, allStocks, names).copy(offline = offline)
        }
        val universes = universesOf(allStocks, names)
        val universe = universes.firstOrNull { it.symbol == sel.universe } ?: universes.firstOrNull()
        val fno = universe?.symbol == FNO_UNIVERSE
        val stocks = if (fno) fnoStocks(allStocks) else allStocks.filter { it.stock.indexSymbol == universe?.symbol }
        // Counts and averages come precomputed from the dataset; members are grouped locally for the lists.
        // F&O stocks span several indices: each is judged against its own index, worked out here.
        val sectors = if (fno) PortfolioStocks.sectors(stocks, sel.period) else StockReports.sectorPerformance(
            stocks, sel.period, sectorStats.filter { it.universe == universe?.symbol && it.period == sel.period },
        )
        val q = sel.query.trim()
        val benchName = if (fno) names["NIFTY 50"] ?: "NIFTY 50"
        else universe?.let { u -> ObserveAnalyzedStocksUseCase.benchmarkOf(u.symbol).let { names[it] ?: it } }.orEmpty()
        // The distribution's reference: the index's return, or the Nifty 50's for the mixed F&O list.
        val benchmark = if (fno) allStocks.firstOrNull { it.stock.indexSymbol == "NIFTY 50" }?.metrics?.benchmarkReturns?.get(sel.period)
        else stocks.firstNotNullOfOrNull { it.metrics.benchmarkReturns[sel.period] }
        val periodReturns = stocks.mapNotNull { s -> s.metrics.returns[sel.period]?.let { s to it } }
        StocksUiState(
            distribution = com.fundamentalanalysis.app.domain.analysis.Distributions.of(
                periodReturns.map { (s, r) -> s.symbol to r }, benchmark,
            ),
            distributionRows = periodReturns.sortedByDescending { it.second },
            loading = false,
            beatLabel = if (fno) "their own index" else "the " + benchName,
            benchmarkName = benchName,
            portfolioSize = portfolioSize,
            selection = sel.copy(universe = universe?.symbol ?: sel.universe),
            universes = universes,
            indexName = universe?.name.orEmpty(),
            universeSize = stocks.size,
            benchmarkReturn = if (fno) null else stocks.firstNotNullOfOrNull { it.metrics.benchmarkReturns[sel.period] },
            totalOutperformers = sectors.sumOf { it.outperformers },
            totalMeasured = sectors.sumOf { it.measured },
            sectors = sectors,
            ranking = StockReports.rank(stocks, sel.factor, sel.count, sel.top, sel.period),
            all = sortRows(
                stocks.filter { q.isEmpty() || it.symbol.contains(q, true) || it.stock.name.contains(q, true) || it.stock.industry.contains(q, true) },
                sel.sortFor(portfolio = false), sel.sortReversed, { it.symbol },
            ) { s ->
                when (sel.sortFor(portfolio = false)) {
                    StockSort.RETURN -> s.metrics.returns[sel.period]
                    StockSort.DAY -> s.metrics.change1d
                    else -> s.stock.marketCapCr
                }
            },
        )
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StocksUiState())

    /** The portfolio's stock holdings analysed like an index's constituents. */
    private fun portfolioState(
        sel: StockSelection,
        positions: List<Position>,
        allStocks: List<AnalyzedStock>,
        names: Map<String, String>,
    ): StocksUiState {
        val held = PortfolioStocks.holdings(positions, sel.holdings)
        val stocks = PortfolioStocks.analysed(held)
        // One index: compare with it. Several (or none): each stock with its own index, and the
        // distribution against the Nifty 50.
        // Wishlist stocks and stocks outside the dataset are measured against the Nifty 500.
        val single = stocks.map { ObserveAnalyzedStocksUseCase.benchmarkOf(it.stock.indexSymbol) }.distinct().singleOrNull()
        val refSymbol = single ?: "NIFTY 50"
        val refName = names[refSymbol] ?: refSymbol
        val benchmark = if (single != null) stocks.firstNotNullOfOrNull { it.metrics.benchmarkReturns[sel.period] }
        else allStocks.firstOrNull { it.stock.indexSymbol == refSymbol }?.metrics?.benchmarkReturns?.get(sel.period)
        val sectors = PortfolioStocks.sectors(stocks, sel.period)
        val periodReturns = stocks.mapNotNull { s -> s.metrics.returns[sel.period]?.let { s to it } }
        val q = sel.query.trim()
        return StocksUiState(
            loading = false,
            selection = sel,
            universes = universesOf(allStocks, names),
            indexName = "Portfolio" + if (sel.holdings == HoldingFilter.ALL) "" else " · ${sel.holdings.label}",
            universeSize = stocks.size,
            benchmarkReturn = if (single != null) benchmark else null,
            beatLabel = if (single != null) "the $refName" else "their own index",
            benchmarkName = refName,
            totalOutperformers = sectors.sumOf { it.outperformers },
            totalMeasured = sectors.sumOf { it.measured },
            sectors = sectors,
            ranking = StockReports.rank(stocks, sel.factor, sel.count, sel.top, sel.period),
            distribution = com.fundamentalanalysis.app.domain.analysis.Distributions.of(periodReturns.map { (s, r) -> s.symbol to r }, benchmark),
            distributionRows = periodReturns.sortedByDescending { it.second },
            all = stocks,
            portfolioSize = PortfolioStocks.holdings(positions, HoldingFilter.ALL).size,
            holdingCounts = PortfolioStocks.counts(positions),
            holdings = sortRows(
                held.filter {
                    q.isEmpty() || it.symbol.contains(q, true) || it.sector.contains(q, true) ||
                        it.tracked?.stock?.name?.contains(q, true) == true
                },
                sel.sortFor(portfolio = true), sel.sortReversed, { it.symbol },
            ) { p ->
                when (sel.sortFor(portfolio = true)) {
                    StockSort.RETURN -> p.tracked?.metrics?.returns?.get(sel.period)
                    StockSort.DAY -> p.tracked?.metrics?.change1d
                    StockSort.PNL -> p.pnlPct
                    else -> p.value
                }
            },
            leftOut = held.filter { it.tracked == null }.map { it.symbol },
        )
    }

    private fun universesOf(allStocks: List<AnalyzedStock>, names: Map<String, String>): List<Universe> {
        val order = ObserveAnalyzedStocksUseCase.UNIVERSE_ORDER
        val indices = allStocks.groupBy { it.stock.indexSymbol }
            .map { (symbol, members) -> Universe(symbol, names[symbol] ?: symbol, members.size) }
            .sortedBy { order.indexOf(it.symbol).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        // Shown only once the dataset carries F&O markers.
        val fno = fnoStocks(allStocks).size
        return if (fno > 0) indices + Universe(FNO_UNIVERSE, "F&O", fno) else indices
    }

    /** Tracked stocks in NSE's F&O segment, once each (a symbol is in one list only, but be safe). */
    private fun fnoStocks(allStocks: List<AnalyzedStock>): List<AnalyzedStock> =
        allStocks.filter { it.metrics.fno == true }.distinctBy { it.symbol }

    private fun update(change: (StockSelection) -> StockSelection) {
        savedState[KEY] = change(selection.value)
    }

    fun onUniverse(symbol: String) = update { it.copy(universe = symbol) }
    fun onTab(tab: StocksTab) = update { it.copy(tab = tab) }
    fun onPeriod(period: Period) = update { it.copy(period = period) }
    fun onFactor(factor: StockFactor) = update { it.copy(factor = factor) }
    fun onCount(count: Int) = update { it.copy(count = count) }
    fun onTop(top: Boolean) = update { it.copy(top = top) }
    fun onQuery(query: String) {
        queryText = query
        update { it.copy(query = query) }
    }
    fun onSort(sort: StockSort) = update { s ->
        // Tapping the selected order flips its direction.
        if (s.sortFor(s.universe == PORTFOLIO_UNIVERSE) == sort) s.copy(sortReversed = !s.sortReversed) else s.copy(sort = sort, sortReversed = false)
    }
    fun onHoldings(filter: HoldingFilter) = update { it.copy(holdings = filter) }

    private companion object {
        const val KEY = "stock_selection"
    }
}
