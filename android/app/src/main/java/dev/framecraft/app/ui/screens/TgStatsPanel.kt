package dev.framecraft.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.TgStatsPoint
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.base.TgStatsRaw
import java.util.Locale

@Composable
internal fun TgStatsPanel(
    samples: List<TgStatsPoint>,
    raw: TgStatsRaw?,
    running: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val latest = samples.lastOrNull()
    Surface(
        color = colors.surfaceVariant.copy(alpha = 0.35f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = AppShapes.lg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Статистика",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (running && raw != null) "обновляется" else "ожидание",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (raw == null) {
                Text(
                    "Нет данных от сервиса",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Metric("Скорость", "↓ ${formatRate(latest?.downBps ?: 0.0)} ↑ ${formatRate(latest?.upBps ?: 0.0)}", Modifier.weight(1f))
                    Metric("Соединения", "${raw.active ?: latest?.active ?: 0L} / ${raw.total ?: latest?.total ?: 0L}", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Metric("Задержка", raw.rttMs?.let { String.format(Locale.US, "%.0f мс", it) } ?: "—", Modifier.weight(1f))
                    Metric("Ошибки", "${raw.errors ?: latest?.errors ?: 0L}", Modifier.weight(1f))
                }
                TgSpeedChart(samples = samples, modifier = Modifier.fillMaxWidth().height(64.dp))
                val extras = buildList {
                    if (raw.domain.isNotBlank()) add("edge ${raw.domain}")
                    val ready = raw.warmReady
                    val target = raw.warmTarget
                    if (ready != null && target != null && target > 0) add("пул $ready/$target")
                    raw.successPct?.let { add(String.format(Locale.US, "успех %.0f%%", it)) }
                }
                if (extras.isNotEmpty()) {
                    Text(
                        extras.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        Text(
            value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TgSpeedChart(samples: List<TgStatsPoint>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant.copy(alpha = 0.45f)
    Canvas(modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas
        drawLine(gridColor, Offset(0f, height), Offset(width, height), strokeWidth = 1f)
        drawLine(gridColor, Offset(0f, 0f), Offset(width, 0f), strokeWidth = 1f)
        val down = samples.map { it.downBps.toFloat() }
        if (down.size < 2) return@Canvas
        val maxValue = (down.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val path = Path()
        down.forEachIndexed { index, raw ->
            val v = if (raw.isFinite()) raw else 0f
            val x = width * index / (down.size - 1)
            val y = height - (v.coerceAtLeast(0f) / maxValue).coerceIn(0f, 1f) * (height - 8f) - 4f
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, colors.onSurface, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun formatRate(bytesPerSecond: Double): String = when {
    bytesPerSecond >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f МБ/с", bytesPerSecond / (1024.0 * 1024.0))
    bytesPerSecond >= 1024.0 -> String.format(Locale.US, "%.1f КБ/с", bytesPerSecond / 1024.0)
    else -> String.format(Locale.US, "%.0f Б/с", bytesPerSecond)
}
