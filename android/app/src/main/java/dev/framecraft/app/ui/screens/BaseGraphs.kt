package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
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
    val colors = MaterialTheme.colorScheme
    val last = samples.last()
    val dnsTotal = last.dnsDoh + last.dnsFallback
    val failures = last.cascadeFails + last.quicDropped
    AppSectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                UiText.get(R.string.ui_aktivnost_tcp),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                UiText.get(R.string.ui_okno_s, samples.size),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.onSurfaceVariant,
            )
        }
        ActiveChart(values = active, modifier = Modifier.fillMaxWidth().height(72.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Readout(UiText.get(R.string.ui_aktivnye_tcp), "${last.activeTcp}", Modifier.weight(1f))
            Readout(UiText.get(R.string.ui_dns_zaprosy), if (dnsTotal > 0) "$dnsTotal" else "—", Modifier.weight(1f))
            if (failures > 0) Readout(UiText.get(R.string.ui_sboi), "$failures", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Readout(title: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        Text(
            value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
        )
    }
}

@Composable
private fun ActiveChart(values: List<Float>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant.copy(alpha = 0.35f)
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val maxValue = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
        repeat(3) { i ->
            val y = size.height * i / 2f
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        fun point(i: Int, raw: Float): Offset {
            val x = if (values.size > 1) size.width * i / (values.size - 1) else size.width / 2f
            val y = size.height - (raw.coerceAtLeast(0f) / maxValue).coerceIn(0f, 1f) * (size.height - 8f) - 4f
            return Offset(x, y)
        }
        if (values.size == 1) {
            drawCircle(colors.onSurface, radius = 3.dp.toPx(), center = point(0, values[0]))
            return@Canvas
        }
        val path = Path()
        values.forEachIndexed { i, raw ->
            val p = point(i, raw)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        val area = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(area, color = colors.onSurface.copy(alpha = 0.06f))
        drawPath(path, color = colors.onSurface, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
