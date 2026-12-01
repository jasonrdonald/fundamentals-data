package com.fundamentalanalysis.app.ui.macro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fundamentalanalysis.app.di.DefaultDispatcher
import com.fundamentalanalysis.app.domain.analysis.MacroAnalysis
import com.fundamentalanalysis.app.domain.analysis.MacroRow
import com.fundamentalanalysis.app.domain.analysis.MacroSummary
import com.fundamentalanalysis.app.domain.model.IndexCategory
import com.fundamentalanalysis.app.domain.model.MacroData
import com.fundamentalanalysis.app.domain.model.MacroFrequency
import com.fundamentalanalysis.app.domain.model.MacroIndicator
import com.fundamentalanalysis.app.domain.model.MacroTransform
import com.fundamentalanalysis.app.domain.model.MarketIndex
import com.fundamentalanalysis.app.domain.repository.MacroRepository
import com.fundamentalanalysis.app.domain.repository.MarketRepository
import com.fundamentalanalysis.app.ui.components.ChartSeries
import com.fundamentalanalysis.app.ui.components.EmptyState
import com.fundamentalanalysis.app.ui.components.Fmt
import com.fundamentalanalysis.app.ui.components.GroupedBarChart
import com.fundamentalanalysis.app.ui.components.LineChart
import com.fundamentalanalysis.app.ui.components.LoadingState
import com.fundamentalanalysis.app.ui.components.ScreenScaffold
import com.fundamentalanalysis.app.ui.components.SectionCard
import com.fundamentalanalysis.app.ui.components.changeColor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.util.Locale
import javax.inject.Inject

enum class MacroWindow(val label: String, val years: Long?) { Y5("5Y", 5), Y10("10Y", 10), ALL("All", null) }

data class MacroSelection(
    val indicatorId: String? = null,
    val indexSymbol: String = "NIFTY 50",
    /** null: the indicator's own frequency. */
    val frequency: MacroFrequency? = null,
    val window: MacroWindow = MacroWindow.Y10,
)

data class IndexChoice(val symbol: String, val name: String)

data class MacroUiState(
    val loading: Boolean = true,
    val enabled: Boolean = false,
    val data: MacroData? = null,
    val indicator: MacroIndicator? = null,
    val indices: List<IndexChoice> = emptyList(),
    val index: IndexChoice? = null,
    val selection: MacroSelection = MacroSelection(),
    val frequency: MacroFrequency = MacroFrequency.MONTHLY,
    val summary: MacroSummary? = null,
    val reading: String? = null,
    /** First month of index history on the device (history may still be loading). */
    val indexFrom: YearMonth? = null,
)

@HiltViewModel
class MacroViewModel @Inject constructor(
    private val macro: MacroRepository,
    market: MarketRepository,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
) : ViewModel() {
    private val selection = MutableStateFlow(MacroSelection())
    private val busy = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = busy

    private val indices = market.observeIndices().map { list ->
        list.filter { it.category != IndexCategory.VOLATILITY && it.monthly.size >= 24 }
    }

    val state: StateFlow<MacroUiState> = combine(macro.observeEnabled(), macro.observeMacro(), indices, selection) { on, data, idx, sel ->
        build(on, data, idx, sel)
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MacroUiState())

    init {
        viewModelScope.launch { macro.refreshIfStale() }
    }

    fun selectIndicator(id: String) = selection.value.let { selection.value = it.copy(indicatorId = id, frequency = null) }
    fun selectIndex(symbol: String) = selection.value.let { selection.value = it.copy(indexSymbol = symbol) }
    fun selectFrequency(f: MacroFrequency) = selection.value.let { selection.value = it.copy(frequency = f) }
    fun selectWindow(w: MacroWindow) = selection.value.let { selection.value = it.copy(window = w) }

    fun refresh() {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            try { macro.refresh() } finally { busy.value = false }
        }
    }

    private fun build(on: Boolean, data: MacroData?, all: List<MarketIndex>, sel: MacroSelection): MacroUiState {
        val choices = all.map { IndexChoice(it.symbol, it.name) }
        if (!on || data == null) return MacroUiState(loading = false, enabled = on, data = data, indices = choices, selection = sel)
        val indicator = data.indicators.firstOrNull { it.id == sel.indicatorId } ?: data.indicators.firstOrNull()
        val index = all.firstOrNull { it.symbol == sel.indexSymbol } ?: all.firstOrNull()
        // GDP is only published quarterly; monthly would repeat each value three times.
        val frequency = if (indicator?.frequency == MacroFrequency.QUARTERLY && indicator.transform == MacroTransform.LEVEL) {
            MacroFrequency.QUARTERLY
        } else sel.frequency ?: indicator?.frequency ?: MacroFrequency.MONTHLY
        val now = YearMonth.now()
        val summary = if (indicator != null && index != null) {
            MacroAnalysis.analyze(
                indicator, index.monthly, frequency,
                from = sel.window.years?.let { now.minusYears(it) },
                incompleteFrom = now,
            )
        } else null
        return MacroUiState(
            loading = false,
            enabled = true,
            data = data,
            indicator = indicator,
            indices = choices,
            index = index?.let { IndexChoice(it.symbol, it.name) },
            selection = sel.copy(indicatorId = indicator?.id),
            frequency = frequency,
            summary = summary,
            reading = if (summary != null && indicator != null && index != null) MacroAnalysis.describe(summary, indicator, index.name) else null,
            indexFrom = index?.monthly?.firstOrNull()?.date?.let(YearMonth::from),
        )
    }
}

@Composable
fun MacroScreen(onBack: () -> Unit, onOpenData: () -> Unit, viewModel: MacroViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    ScreenScaffold(
        title = "Macro vs index",
        snackbarHostState = snackbar,
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
        actions = {
            if (state.enabled) {
                IconButton(onClick = viewModel::refresh, enabled = !refreshing) { Icon(Icons.Filled.Refresh, contentDescription = "Check for macro data update") }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loading -> LoadingState()
                !state.enabled -> OffState(onOpenData)
                state.data == null -> EmptyState(if (refreshing) "Downloading macro data…" else "Macro data is on but not downloaded yet. Tap refresh, or check the Data screen.")
                else -> MacroContent(state, viewModel)
            }
        }
    }
}

@Composable
private fun OffState(onOpenData: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Macroeconomic data is off", style = MaterialTheme.typography.titleMedium)
        Text(
            "Turn it on in Data management to download it and see how indicators line up with index returns.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        Button(onClick = onOpenData) { Text("Open Data management") }
    }
}

private fun periodLabel(p: YearMonth, f: MacroFrequency): String = when (f) {
    MacroFrequency.MONTHLY -> Fmt.month(p.atDay(1))
    MacroFrequency.QUARTERLY -> "Q${(p.monthValue - 1) / 3 + 1} '${"%02d".format(p.year % 100)}"
}

private fun value(v: Double?, i: MacroIndicator): String = when {
    v == null -> "—"
    i.unit == "%" -> "%.2f%%".format(Locale.US, v)
    i.unit == "₹" -> "₹%.2f".format(Locale.US, v)
    i.unit == "$" -> "$%.2f".format(Locale.US, v)
    else -> "%.2f".format(Locale.US, v)
}

private fun move(v: Double?, i: MacroIndicator): String = when {
    v == null -> "—"
    i.transform == MacroTransform.PCT_CHANGE -> "%+.1f%%".format(Locale.US, v)
    i.transform == MacroTransform.LEVEL -> "%.1f%%".format(Locale.US, v)
    i.unit == "%" -> "%+.0f bp".format(Locale.US, v * 100)
    else -> "%+.2f".format(Locale.US, v)
}

/** Index returns here are already in percent. */
private fun pct(v: Double?): String = if (v == null) "—" else "%+.2f%%".format(Locale.US, v)

private fun moveLabel(i: MacroIndicator): String = when (i.transform) {
    MacroTransform.PCT_CHANGE -> "% change"
    MacroTransform.LEVEL -> "value"
    MacroTransform.CHANGE -> "change"
}

@Composable
private fun MacroContent(state: MacroUiState, viewModel: MacroViewModel) {
    val data = state.data ?: return
    val indicator = state.indicator
    val summary = state.summary
    val f = state.frequency
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(data.indicators, key = { it.id }) { i ->
                    FilterChip(state.indicator?.id == i.id, onClick = { viewModel.selectIndicator(i.id) }, label = { Text(i.short) })
                }
            }
        }
        item { Controls(state, viewModel) }
        if (indicator == null || summary == null) {
            item { EmptyState("No index history to compare with yet.") }
            return@LazyColumn
        }
        item { IndicatorCard(indicator, state) }
        item { LeadLagCard(summary, indicator, state) }
        item { ChartsCard(summary, indicator, state) }
        item { BucketsCard(summary, indicator, state) }
        item { RecentCard(summary.rows, indicator, state) }
        item { MethodCard(f) }
    }
}

@Composable
private fun Controls(state: MacroUiState, viewModel: MacroViewModel) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Index", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(72.dp))
            Column {
                OutlinedButton(onClick = { open = true }) { Text(state.index?.name ?: "Choose index", maxLines = 1) }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    state.indices.forEach { c ->
                        DropdownMenuItem(text = { Text(c.name) }, onClick = { open = false; viewModel.selectIndex(c.symbol) })
                    }
                }
            }
        }
        val quarterlyOnly = state.indicator?.transform == MacroTransform.LEVEL && state.indicator.frequency == MacroFrequency.QUARTERLY
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Align", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(72.dp))
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                MacroFrequency.entries.forEachIndexed { i, freq ->
                    SegmentedButton(
                        selected = state.frequency == freq,
                        onClick = { viewModel.selectFrequency(freq) },
                        enabled = !(quarterlyOnly && freq == MacroFrequency.MONTHLY),
                        shape = SegmentedButtonDefaults.itemShape(i, MacroFrequency.entries.size),
                    ) { Text(freq.label, maxLines = 1) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Period", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(72.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MacroWindow.entries.forEach { w ->
                    FilterChip(state.selection.window == w, onClick = { viewModel.selectWindow(w) }, label = { Text(w.label) })
                }
            }
        }
    }
}

@Composable
private fun IndicatorCard(i: MacroIndicator, state: MacroUiState) {
    val latest = i.latest
    SectionCard(i.name, subtitle = "${i.source} · native frequency ${i.frequency.label.lowercase()}", modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(value(latest?.value, i), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "As of " + (latest?.date?.let { d ->
                if (i.transform == MacroTransform.LEVEL && i.frequency == MacroFrequency.QUARTERLY) "Q${(d.monthValue - 1) / 3 + 1} ${d.year}"
                else d.format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH))
            } ?: "—"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(i.description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        if (i.events.isNotEmpty()) {
            Text("Recent decisions", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            i.events.takeLast(6).reversed().forEach { e ->
                Row {
                    Text(Fmt.day(e.date), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(110.dp))
                    Text(value(e.value, i), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(70.dp))
                    Text(
                        (if (e.change > 0) i.upLabel else i.downLabel) + " " + move(e.change, i).removePrefix("+").removePrefix("-"),
                        style = MaterialTheme.typography.bodySmall,
                        color = changeColor(-e.change),
                    )
                }
            }
        }
    }
}

@Composable
private fun LeadLagCard(s: MacroSummary, i: MacroIndicator, state: MacroUiState) {
    val unit = if (s.frequency == MacroFrequency.QUARTERLY) "q" else "m"
    SectionCard(
        "Lead or lag?",
        subtitle = "Correlation of each ${s.frequency.noun}'s ${i.short} ${moveLabel(i)} with ${state.index?.name} returns, shifted",
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        state.reading?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
        val lags = s.lags
        GroupedBarChart(
            xLabels = lags.map { if (it.lag == 0) "0" else "%+d$unit".format(it.lag) },
            series = listOf(ChartSeries("r", lags.map { it.r })),
            valueFormatter = { "%+.2f".format(Locale.US, it) },
            colorBySign = true,
            height = 160.dp,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            "Right of 0: ${i.short} moved first and the index followed that many ${s.frequency.noun}s later. " +
                "Left of 0: the index moved first. " +
                (s.threshold?.let { "Bars beyond ±%.2f are unlikely to be chance (95%%).".format(Locale.US, it) } ?: "Too few periods to judge.") +
                " Correlation is not causation; one period can dominate.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun ChartsCard(s: MacroSummary, i: MacroIndicator, state: MacroUiState) {
    val rows = s.rows
    if (rows.size < 2) return
    val labels = rows.map { periodLabel(it.period, s.frequency) }
    SectionCard(
        "Side by side",
        subtitle = "${s.frequency.label} · ${labels.first()} to ${labels.last()} · same time axis",
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        Text(i.name, style = MaterialTheme.typography.titleSmall)
        LineChart(labels, listOf(ChartSeries(i.short, rows.map { it.level })), { value(it, i) }, includeZero = false, height = 140.dp)
        Text(state.index?.name ?: "Index", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
        LineChart(labels, listOf(ChartSeries("Close", rows.map { it.indexClose })), { Fmt.points(it) }, includeZero = false, height = 140.dp)
        Text("${state.index?.name ?: "Index"} return each ${s.frequency.noun}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
        GroupedBarChart(labels, listOf(ChartSeries("Return", rows.map { it.indexReturn })), { pct(it) }, colorBySign = true, height = 120.dp)
        state.indexFrom?.takeIf { from -> state.selection.window.years?.let { from > YearMonth.now().minusYears(it) } ?: true }?.let { from ->
            Text(
                "Index history on this device starts ${Fmt.month(from.atDay(1))}.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun BucketsCard(s: MacroSummary, i: MacroIndicator, state: MacroUiState) {
    if (s.buckets.isEmpty()) return
    val noun = s.frequency.noun
    SectionCard(
        "${state.index?.name} after ${i.short} moves",
        subtitle = "Average index return in ${noun}s when ${i.short} rose, fell or held",
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        Row {
            Header("", Modifier.weight(1.4f))
            Header("${noun}s", Modifier.weight(0.8f))
            Header("same", Modifier.weight(1f))
            Header("next", Modifier.weight(1f))
            Header("next up", Modifier.weight(1f))
        }
        s.buckets.forEach { b ->
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Row {
                Text(b.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1.4f))
                Text("${b.periods}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.8f), textAlign = TextAlign.End)
                Text(pct(b.sameAvg), style = MaterialTheme.typography.bodySmall, color = changeColor(b.sameAvg), modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                Text(pct(b.nextAvg), style = MaterialTheme.typography.bodySmall, color = changeColor(b.nextAvg), modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                Text(b.nextUpShare?.let { "%.0f%%".format(Locale.US, it * 100) } ?: "—", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
        Text(
            "Same: the index in the ${noun} of the move. Next: the ${noun} after. Next up: share of next ${noun}s the index rose." +
                if (i.transform == MacroTransform.LEVEL) " Rose/fell compares growth with the previous $noun." else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun Header(text: String, modifier: Modifier) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier, textAlign = if (text.isEmpty()) TextAlign.Start else TextAlign.End)
}

@Composable
private fun RecentCard(rows: List<MacroRow>, i: MacroIndicator, state: MacroUiState) {
    if (rows.isEmpty()) return
    val f = state.frequency
    SectionCard("Recent ${f.noun}s", subtitle = "* ${f.noun} to date, left out of the statistics", modifier = Modifier.padding(horizontal = 16.dp)) {
        Row {
            Header("", Modifier.weight(1f))
            Header(i.short, Modifier.weight(1f))
            Header(moveLabel(i), Modifier.weight(1f))
            Header(state.index?.name?.let(Fmt::shortName) ?: "Index", Modifier.weight(1f))
        }
        rows.takeLast(8).reversed().forEach { r ->
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Row {
                val toDate = r.period == MacroAnalysis.periodOf(java.time.LocalDate.now(), f)
                Text(periodLabel(r.period, f) + if (toDate) "*" else "", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(value(r.level, i), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                Text(move(r.move, i), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                Text(pct(r.indexReturn), style = MaterialTheme.typography.bodySmall, color = changeColor(r.indexReturn), modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun MethodCard(f: MacroFrequency) {
    SectionCard("How this is worked out", modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            "Each indicator is lined up with the index at its own pace: monthly for prices and yields, quarterly for the repo rate " +
                "(it changes every two months at most) and GDP (published quarterly); you can switch rates to monthly. Each ${f.noun} takes " +
                "the last value published for it and the index's last close. The move is the change (rates, in basis points), the % change " +
                "(USD/INR, crude) or the value (GDP growth). The current, unfinished ${f.noun} is left out of the statistics. GDP is dated by the " +
                "quarter it measures, though it is published about two months later, so a lead shorter than that could not have been traded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- Overview entry point

data class MacroEntryState(val enabled: Boolean = false, val data: MacroData? = null)

@HiltViewModel
class MacroEntryViewModel @Inject constructor(macro: MacroRepository) : ViewModel() {
    val state: StateFlow<MacroEntryState> = combine(macro.observeEnabled(), macro.observeMacro()) { on, d -> MacroEntryState(on, d) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MacroEntryState())
}

/** Overview card for the macro screen; [state] comes from [MacroEntryViewModel] (only shown when on). */
@Composable
fun MacroEntryCard(state: MacroEntryState, onOpen: () -> Unit) {
    val repo = state.data?.indicators?.firstOrNull { it.id == "repo_rate" }
    SectionCard("Macro vs index", subtitle = "Repo rate, bond yield, GDP, rupee and crude against index returns") {
        val line = listOfNotNull(
            repo?.latest?.let { "Repo ${value(it.value, repo)}" },
            state.data?.asOf?.let { "data through $it" },
        ).joinToString(" · ").ifEmpty { "Not downloaded yet" }
        Text(line, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onOpen, modifier = Modifier.padding(top = 4.dp)) { Text("Open lead/lag analysis") }
    }
}
