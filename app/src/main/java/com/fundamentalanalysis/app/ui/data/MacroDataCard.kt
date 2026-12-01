package com.fundamentalanalysis.app.ui.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fundamentalanalysis.app.domain.model.MacroData
import com.fundamentalanalysis.app.domain.model.MacroResult
import com.fundamentalanalysis.app.domain.repository.MacroRepository
import com.fundamentalanalysis.app.ui.components.Fmt
import com.fundamentalanalysis.app.ui.components.SectionCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MacroDataState(
    val enabled: Boolean = false,
    val data: MacroData? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class MacroDataViewModel @Inject constructor(
    private val macro: MacroRepository,
) : ViewModel() {
    private val busy = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    val state: StateFlow<MacroDataState> = combine(macro.observeEnabled(), macro.observeMacro(), busy, message) { on, data, b, m ->
        MacroDataState(on, data, b, m)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MacroDataState())

    fun setEnabled(enabled: Boolean) = run { macro.setEnabled(enabled) }
    fun refresh() = run { macro.refresh() }

    private fun run(action: suspend () -> MacroResult) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            message.value = null
            val result = try { action() } finally { busy.value = false }
            message.value = when (result) {
                is MacroResult.Updated -> "Downloaded macro data v${result.version}"
                MacroResult.UpToDate -> "Macro data is up to date"
                MacroResult.NotConfigured -> "No shared data source configured in this build"
                MacroResult.Removed -> "Macro data removed from this device"
                is MacroResult.Failed -> "Download failed: ${result.message}"
            }
        }
    }
}

/**
 * Opt-in switch for the macroeconomic data set (off by default). While it is off nothing is
 * downloaded and the macro screen is hidden; turning it off deletes the downloaded copy.
 */
@Composable
fun MacroDataCard(viewModel: MacroDataViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SectionCard("Macroeconomic data", subtitle = "Optional · separate download · off unless you turn it on") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Download macro indicators", style = MaterialTheme.typography.titleSmall)
                Text(
                    "RBI repo rate, 10-year G-sec yield, GDP growth, USD/INR and Brent crude, lined up against index returns " +
                        "to see which tends to lead or lag. About 25 KB, updated monthly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.enabled,
                onCheckedChange = viewModel::setEnabled,
                enabled = !state.busy,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        val data = state.data
        if (state.enabled) {
            Text(
                if (data != null) {
                    "v${data.version} · data through ${data.asOf ?: "—"} · ${Fmt.bytes(data.bytes)} · " +
                        "checked ${Fmt.dateTime(data.downloadedAtMillis)}" +
                        (if (data.failures.isNotEmpty()) " · last run kept previous data for ${data.failures.joinToString()}" else "")
                } else if (!state.busy) "Not downloaded yet" else "Downloading…",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                "Open it from the Overview screen (Macro vs index).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = viewModel::refresh, enabled = !state.busy) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                    Text(if (data == null) "Download now" else "Check for update", Modifier.padding(start = 8.dp))
                }
            }
        }
        state.message?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
