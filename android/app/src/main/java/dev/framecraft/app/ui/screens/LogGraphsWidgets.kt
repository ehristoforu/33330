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

@Composable
internal fun DetailTile(label: String, value: String, detail: String, modifier: Modifier = Modifier) {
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
internal fun MetricReadout(prefix: String, value: String, modifier: Modifier = Modifier) {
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
internal fun SpeedAreaChart(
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
