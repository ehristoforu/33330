package dev.framecraft.app.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.theme.FrameCraftColors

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
        active -> FrameCraftColors.connected
        error -> colors.error
        busy -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val transition = rememberInfiniteTransition(label = "dns_orb")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "dns_orb_spin",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Reverse),
        label = "dns_orb_pulse",
    )
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(74.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f
            val glow = if (busy || active) pulse else 0.6f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.34f * glow), accent.copy(alpha = 0.08f), Color.Transparent),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(
                color = accent.copy(alpha = 0.22f),
                radius = radius * 0.74f,
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.95f), accent.copy(alpha = 0.55f)),
                    center = center,
                    radius = radius * 0.55f,
                ),
                radius = radius * 0.52f,
                center = center,
            )
            rotate(degrees = spin, pivot = center) {
                drawArc(
                    color = accent,
                    startAngle = -40f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius * 0.82f, center.y - radius * 0.82f),
                    size = Size(radius * 1.64f, radius * 1.64f),
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = Color.White.copy(alpha = 0.55f),
                    startAngle = 140f,
                    sweepAngle = 60f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius * 0.82f, center.y - radius * 0.82f),
                    size = Size(radius * 1.64f, radius * 1.64f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            if (progress != null && progress > 0f) {
                drawArc(
                    color = accent.copy(alpha = 0.95f),
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(center.x - radius * 0.7f, center.y - radius * 0.7f),
                    size = Size(radius * 1.4f, radius * 1.4f),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Text(
            when {
                active -> "ON"
                busy -> "…"
                error -> "!"
                else -> "DNS"
            },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
    }
}
