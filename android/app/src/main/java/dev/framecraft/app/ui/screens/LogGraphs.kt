package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.tunnel.ProbeState
import dev.framecraft.app.tunnel.TelemetryState
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.countryName
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.util.Locale
import kotlin.math.max

fun formatRate(bps: Long): String = when {
    bps >= 1_000_000 -> String.format(Locale.US, UiText.get(R.string.ui_1f_mb_s), bps / 1_000_000.0)
    bps >= 10_000 -> String.format(Locale.US, UiText.get(R.string.ui_0f_kb_s), bps / 1000.0)
    bps >= 1000 -> String.format(Locale.US, UiText.get(R.string.ui_1f_kb_s), bps / 1000.0)
    else -> UiText.get(R.string.ui_b_s, bps)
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
    val positive = (down + up).filter { it > 0f }.sorted()
    val p90 = positive.getOrNull(((positive.size - 1) * 9) / 10) ?: 0f
    val currentMax = max(telemetry.downBps, telemetry.upBps).toFloat()
    val chartMax = max(p90, currentMax * 1.2f).coerceAtLeast(1f)
    val pings = telemetry.pingHistory.mapNotNull { it.pingMs }
    val lastPing = pingMsLabel(probe.pingMs ?: pings.lastOrNull())
    val avgPing = if (pings.isEmpty()) "—" else UiText.get(R.string.ui_ms, pings.average().toLong())
    val bootstrap = telemetry.bootstrap
    val bootstrapLabel = bootstrap.lastOrNull()?.let { "$it%" } ?: "—"
    val totalRx = max(telemetry.base?.rxBytes ?: 0L, telemetry.sessionRxBytes)
    val totalTx = max(telemetry.base?.txBytes ?: 0L, telemetry.sessionTxBytes)

    AppSectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(UiText.get(R.string.ui_grafiki), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(
                            if (connected) FrameCraftColors.connected else colors.onSurfaceVariant,
                            CircleShape,
                        ),
                )
                Text(
                    if (connected) "Live" else UiText.get(R.string.ui_ozhidanie),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        if (probe.exitIp.isNotBlank() || probe.exitCountry.isNotBlank()) {
            val location = listOfNotNull(
                probe.exitIp.takeIf { it.isNotBlank() },
                probe.exitCountry.takeIf { it.isNotBlank() }?.let { code -> "$code · ${countryName(code)}" },
            ).joinToString(" · ")
            Text(
                location,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricReadout("↓", formatRate(telemetry.downBps), Modifier.weight(1f))
            MetricReadout("↑", formatRate(telemetry.upBps), Modifier.weight(1f))
            MetricReadout(UiText.get(R.string.ui_ping), lastPing, Modifier.weight(1f))
        }

        Surface(
            shape = AppShapes.lg,
            color = colors.surfaceVariant.copy(alpha = 0.35f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        UiText.get(R.string.ui_skorost),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        UiText.get(R.string.ui_maks, formatRate(peak)),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (down.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(70.dp), contentAlignment = Alignment.Center) {
                        Text(UiText.get(R.string.ui_net_dannyh), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                } else {
                    SpeedAreaChart(
                        down = down,
                        up = up,
                        maxValue = chartMax,
                        downColor = colors.onSurface,
                        upColor = colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().height(84.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DetailTile(
                label = UiText.get(R.string.ui_zaderzhka),
                value = lastPing,
                detail = UiText.get(R.string.ui_srednee, avgPing),
                modifier = Modifier.weight(1f),
            )
            if (bootstrap.isNotEmpty()) {
                DetailTile(
                    label = "Tor",
                    value = bootstrapLabel,
                    detail = UiText.get(R.string.ui_progress_podklyucheniya),
                    modifier = Modifier.weight(1f),
                )
            } else {
                DetailTile(
                    label = UiText.get(R.string.ui_trafik),
                    value = "↓ ${formatBaseBytes(totalRx)}",
                    detail = "↑ ${formatBaseBytes(totalTx)}",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DetailTile(label: String, value: String, detail: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = AppShapes.lg,
        color = colors.surfaceVariant.copy(alpha = 0.35f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                ),
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                maxLines = 1,
            )
            Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun MetricReadout(prefix: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(prefix, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun SpeedAreaChart(
    down: List<Float>,
    up: List<Float>,
    maxValue: Float,
    downColor: Color,
    upColor: Color,
    modifier: Modifier = Modifier,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Canvas(modifier) {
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
        if (down.size == 1) {
            val x = size.width / 2f
            val y = size.height - (down[0].coerceAtLeast(0f) / maxValue).coerceIn(0f, 1f) * (size.height - 2f) - 1f
            drawCircle(downColor, radius = 3.dp.toPx(), center = Offset(x, y))
        }
        val downPath = buildPath(down)
        if (down.size > 1) {
            val area = Path().apply {
                addPath(downPath)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, color = downColor.copy(alpha = 0.06f))
            drawPath(
                downPath,
                color = downColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        if (up.size > 1) {
            drawPath(
                buildPath(up),
                color = upColor,
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

private fun pingMsLabel(ms: Long?): String = when {
    ms == null || ms <= 0 -> "—"
    else -> UiText.get(R.string.ui_ms, ms)
}
