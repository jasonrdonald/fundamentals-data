package com.fundamentalanalysis.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fundamentalanalysis.app.domain.model.StockMetrics

/** Plain-language name of an NSE surveillance tag from the dataset ("ASM LT 1", "ESM 2", "IRP"). */
fun surveillanceName(tag: String): String {
    val parts = tag.split(" ")
    val stage = parts.last().toIntOrNull()?.let { ", stage $it" }.orEmpty()
    return when {
        tag.startsWith("ASM LT") -> "Long-term additional surveillance (ASM)$stage"
        tag.startsWith("ASM ST") -> "Short-term additional surveillance (ASM)$stage"
        tag.startsWith("GSM") -> "Graded surveillance (GSM)$stage"
        tag.startsWith("ESM") -> "Enhanced surveillance (ESM)$stage"
        tag == "IRP" -> "Insolvency resolution process (IRP)"
        else -> tag
    }
}

@Composable
private fun Marker(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(4.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
    }
}

/**
 * Small tags after a stock's symbol: F&O (has stock futures and options on NSE), F&O exit (its
 * derivatives are being withdrawn) and each NSE surveillance list it is on, in the error colour.
 */
@Composable
fun StockMarkers(metrics: StockMetrics?) {
    if (metrics == null) return
    val c = MaterialTheme.colorScheme
    if (metrics.fno == true) Marker(if (metrics.fnoExit) "F&O exit" else "F&O", c.secondaryContainer, c.onSecondaryContainer)
    metrics.surveillance.forEach { Marker(it, c.errorContainer, c.onErrorContainer) }
}

/** A stock's symbol followed by its [StockMarkers]; [suffix] is appended to the symbol (e.g. "  ✓ beat"). */
@Composable
fun StockSymbol(symbol: String, metrics: StockMetrics?, style: TextStyle = MaterialTheme.typography.titleSmall, suffix: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(symbol + suffix, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        StockMarkers(metrics)
    }
}
