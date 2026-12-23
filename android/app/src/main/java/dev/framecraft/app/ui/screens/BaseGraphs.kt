package dev.framecraft.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.tunnel.TelemetryState
import dev.framecraft.app.ui.components.AppSectionCard

@Composable
fun BaseGraphsCard(
    telemetry: TelemetryState,
    modifier: Modifier = Modifier,
) {
    if (telemetry.base == null || telemetry.baseSamples.isEmpty()) return
    val samples = telemetry.baseSamples
    val active = samples.map { it.activeTcp.toFloat() }
    val dohDelta = deltas(samples.map { it.dnsDoh })
    val fallbackDelta = deltas(samples.map { it.dnsFallback })
    val dpiDelta = deltas(samples.map { it.cascadeFails + it.quicDropped })
    val colors = MaterialTheme.colorScheme
    AppSectionCard(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "Base · графики",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "окно ${samples.size} с",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SparkTile(
                title = "Активные TCP",
                value = "${samples.last().activeTcp}",
                values = active,
                color = colors.primary,
                modifier = Modifier.weight(1f),
            )
            SparkTile(
                title = "Сбои DPI / QUIC",
                value = "${samples.last().cascadeFails + samples.last().quicDropped}",
                values = dpiDelta,
                color = colors.tertiary,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SparkTile(
                title = "DNS DoH",
                value = "${samples.last().dnsDoh}",
                values = dohDelta,
                color = colors.primary,
                modifier = Modifier.weight(1f),
            )
            SparkTile(
                title = "DNS резерв UDP",
                value = "${samples.last().dnsFallback}",
                values = fallbackDelta,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun deltas(values: List<Long>): List<Float> {
    if (values.isEmpty()) return emptyList()
    val out = ArrayList<Float>(values.size)
    out += 0f
    for (i in 1 until values.size) {
        val diff = values[i] - values[i - 1]
        out += diff.coerceAtLeast(0L).toFloat()
    }
    return out
}

@Composable
private fun SparkTile(
    title: String,
    value: String,
    values: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.surface.copy(alpha = 0.65f),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = color)
            }
            Sparkline(
                values = values.takeLast(40),
                color = color,
                modifier = Modifier.fillMaxWidth().height(34.dp),
            )
        }
    }
}

@Composable
private fun Sparkline(
    values: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val emptyColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Canvas(modifier) {
        if (values.size < 2) {
            drawLine(emptyColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 1.5f)
            return@Canvas
        }
        val maxValue = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
        val path = Path()
        values.forEachIndexed { i, raw ->
            val x = size.width * i / (values.size - 1)
            val y = size.height - (raw.coerceAtLeast(0f) / maxValue).coerceIn(0f, 1f) * (size.height - 4f) - 2f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val area = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(area, color.copy(alpha = 0.18f))
        drawPath(path, color = color, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
