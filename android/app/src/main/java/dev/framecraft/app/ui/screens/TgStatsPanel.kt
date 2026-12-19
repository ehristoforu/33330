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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.TgStatsPoint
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
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                    color = if (running && raw != null) colors.primary else colors.onSurfaceVariant,
                )
            }
            if (raw == null) {
                Text(
                    "Нет данных от сервиса",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    TgMiniChart(
                        modifier = Modifier.weight(1f),
                        title = "Скорость",
                        value = "↓ ${formatRate(latest?.downBps ?: 0.0)} · ↑ ${formatRate(latest?.upBps ?: 0.0)}",
                        series = listOf(samples.map { it.downBps.toFloat() }, samples.map { it.upBps.toFloat() }),
                        colors = listOf(colors.primary, colors.tertiary),
                    )
                    TgMiniChart(
                        modifier = Modifier.weight(1f),
                        title = "Соединения",
                        value = "${raw.active ?: latest?.active ?: 0L} · всего ${raw.total ?: latest?.total ?: 0L}",
                        series = listOf(samples.map { it.active.toFloat() }),
                        colors = listOf(colors.secondary),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    val rttSeries = samples.mapNotNull { it.rttMs?.toFloat() }
                    TgMiniChart(
                        modifier = Modifier.weight(1f),
                        title = "Задержка",
                        value = raw.rttMs?.let { String.format(Locale.US, "%.0f мс", it) } ?: "—",
                        series = listOf(rttSeries),
                        colors = listOf(colors.tertiary),
                    )
                    TgMiniChart(
                        modifier = Modifier.weight(1f),
                        title = "Ошибки",
                        value = "${raw.errors ?: latest?.errors ?: 0L}",
                        series = listOf(samples.map { it.errors.toFloat() }),
                        colors = listOf(colors.error),
                    )
                }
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
private fun TgMiniChart(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    series: List<List<Float>>,
    colors: List<Color>,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Canvas(modifier = Modifier.fillMaxWidth().height(42.dp)) {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas
            val padY = 3.dp.toPx()
            val usable = (height - padY * 2f).coerceAtLeast(1f)
            drawLine(gridColor, Offset(0f, height - padY), Offset(width, height - padY), strokeWidth = 1f)
            drawLine(gridColor, Offset(0f, padY), Offset(width, padY), strokeWidth = 1f)
            series.forEachIndexed { seriesIndex, data ->
                if (data.size < 2) return@forEachIndexed
                val minValue = data.minOrNull() ?: 0f
                val maxValue = data.maxOrNull() ?: 1f
                val span = maxValue - minValue
                val stepX = width / (data.size - 1).toFloat()
                val path = Path()
                data.forEachIndexed { index, raw ->
                    val v = if (raw.isFinite()) raw else 0f
                    val normalized = if (span > 0.0001f) ((v - minValue) / span).coerceIn(0f, 1f) else 0.5f
                    val x = index * stepX
                    val y = height - padY - normalized * usable
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path,
                    colors.getOrElse(seriesIndex) { Color.Gray },
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

private fun formatRate(bytesPerSecond: Double): String = when {
    bytesPerSecond >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f МБ/с", bytesPerSecond / (1024.0 * 1024.0))
    bytesPerSecond >= 1024.0 -> String.format(Locale.US, "%.1f КБ/с", bytesPerSecond / 1024.0)
    else -> String.format(Locale.US, "%.0f Б/с", bytesPerSecond)
}
