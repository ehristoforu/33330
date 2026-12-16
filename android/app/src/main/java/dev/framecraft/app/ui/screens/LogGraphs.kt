package dev.framecraft.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.tunnel.ProbeState
import dev.framecraft.app.tunnel.TelemetryState
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.util.Locale
import kotlin.math.max

fun formatRate(bps: Long): String = when {
    bps >= 1_000_000 -> String.format(Locale.US, "%.1f МБ/с", bps / 1_000_000.0)
    bps >= 10_000 -> String.format(Locale.US, "%.0f КБ/с", bps / 1000.0)
    bps >= 1000 -> String.format(Locale.US, "%.1f КБ/с", bps / 1000.0)
    else -> "$bps Б/с"
}

@Composable
fun LogGraphsCard(
    telemetry: TelemetryState,
    probe: ProbeState,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val down = telemetry.samples.map { it.downBps.toFloat() }
    val up = telemetry.samples.map { it.upBps.toFloat() }
    val peak = max(
        telemetry.samples.maxOfOrNull { max(it.downBps, it.upBps) } ?: 0L,
        max(telemetry.downBps, telemetry.upBps),
    ).coerceAtLeast(1L)
    val pings = telemetry.pingHistory.mapNotNull { it.pingMs }
    val lastPing = pingMsLabel(probe.pingMs ?: pings.lastOrNull())
    val avgPing = if (pings.isEmpty()) "—" else "${pings.average().toLong()} мс"
    val bootstrap = telemetry.bootstrap
    val bootstrapLabel = bootstrap.lastOrNull()?.let { "$it%" } ?: "—"

    AppSectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Графики", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(
                            if (connected) FrameCraftColors.connected else colors.onSurfaceVariant,
                            CircleShape,
                        ),
                )
                Text(
                    if (connected) "LIVE" else "ОЖИДАНИЕ",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (connected) FrameCraftColors.connected else colors.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricPill("↓", formatRate(telemetry.downBps), colors.primary, Modifier.weight(1f))
            MetricPill("↑", formatRate(telemetry.upBps), colors.secondary, Modifier.weight(1f))
            MetricPill("пинг", lastPing, colors.tertiary, Modifier.weight(1f))
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surface.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Скорость",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        "макс ${formatRate(peak)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (down.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(70.dp), contentAlignment = Alignment.Center) {
                        Text("Нет данных", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                } else {
                    SpeedAreaChart(
                        down = down,
                        up = up,
                        downColor = colors.primary,
                        upColor = colors.secondary,
                        modifier = Modifier.fillMaxWidth().height(70.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f),
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Задержка", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        Text(lastPing, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.tertiary)
                    }
                    MiniTrend(
                        values = pings.map { it.toFloat() },
                        color = colors.tertiary,
                        modifier = Modifier.fillMaxWidth().height(32.dp),
                    )
                    Text(
                        "среднее $avgPing",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f),
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            if (bootstrap.isNotEmpty()) "Bootstrap" else "Поток",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                        Text(
                            if (bootstrap.isNotEmpty()) bootstrapLabel else formatRate(telemetry.downBps),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = FrameCraftColors.connected,
                        )
                    }
                    MiniTrend(
                        values = if (bootstrap.isNotEmpty()) bootstrap.map { it.toFloat() } else down.takeLast(30),
                        color = FrameCraftColors.connected,
                        modifier = Modifier.fillMaxWidth().height(32.dp),
                    )
                    Text(
                        if (bootstrap.isNotEmpty()) "прогресс Tor" else "↓ последние ${down.takeLast(30).size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricPill(prefix: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.12f),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(prefix, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = color)
            Text(
                value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SpeedAreaChart(
    down: List<Float>,
    up: List<Float>,
    downColor: Color,
    upColor: Color,
    modifier: Modifier = Modifier,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Canvas(modifier) {
        val maxValue = max(
            down.maxOrNull() ?: 0f,
            up.maxOrNull() ?: 0f,
        ).coerceAtLeast(1f)
        repeat(3) { i ->
            val y = size.height * i / 2f
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        fun buildPath(values: List<Float>): Path {
            val path = Path()
            if (values.isEmpty()) return path
            val count = values.size
            values.forEachIndexed { i, raw ->
                val x = if (count > 1) size.width * i / (count - 1) else size.width / 2f
                val y = size.height - (raw.coerceAtLeast(0f) / maxValue).coerceIn(0f, 1f) * (size.height - 2f) - 1f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            return path
        }
        val downPath = buildPath(down)
        if (down.isNotEmpty()) {
            val area = Path().apply {
                addPath(downPath)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(
                area,
                brush = Brush.verticalGradient(
                    listOf(downColor.copy(alpha = 0.38f), downColor.copy(alpha = 0.02f)),
                ),
            )
            drawPath(
                downPath,
                color = downColor,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        if (up.isNotEmpty()) {
            drawPath(
                buildPath(up),
                color = upColor,
                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
private fun MiniTrend(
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
        val maxValue = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        val minValue = values.minOrNull()?.coerceAtMost(0f) ?: 0f
        val span = (maxValue - minValue).coerceAtLeast(1f)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = size.height - ((v - minValue) / span).coerceIn(0f, 1f) * (size.height - 4f) - 2f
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

private fun pingMsLabel(ms: Long?): String = when {
    ms == null || ms <= 0 -> "—"
    else -> "$ms мс"
}
