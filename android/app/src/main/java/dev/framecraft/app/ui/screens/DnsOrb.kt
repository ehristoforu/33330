package dev.framecraft.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun DnsOrb(
    active: Boolean,
    busy: Boolean,
    error: Boolean,
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val accent = when {
        active -> colors.onSurface
        error -> colors.error
        busy -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(72.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f
            drawCircle(
                color = colors.outlineVariant,
                radius = radius - 2.dp.toPx(),
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            if (progress != null && progress > 0f) {
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(center.x - radius + 2.dp.toPx(), center.y - radius + 2.dp.toPx()),
                    size = Size((radius - 2.dp.toPx()) * 2f, (radius - 2.dp.toPx()) * 2f),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            } else if (active) {
                drawCircle(color = accent, radius = 3.dp.toPx(), center = center)
            }
        }
        if (!active) {
            Text(
                when {
                    busy -> "…"
                    error -> "ERR"
                    else -> "DNS"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.Medium,
                color = accent,
            )
        }
    }
}
