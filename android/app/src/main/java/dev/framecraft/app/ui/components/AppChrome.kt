package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.tor.TorRouter
import dev.framecraft.app.tunnel.CoreState
import dev.framecraft.app.ui.screens.formatUptime
import dev.framecraft.app.ui.theme.FrameCraftColors
import kotlin.math.max

@Composable
fun AppTopBar(
    netMode: String,
    running: Boolean,
    core: CoreState,
    tor: TorRouter.State,
    torProgress: Int,
    speedBps: Float,
    probe: dev.framecraft.app.tunnel.ProbeState,
    tgOpen: Boolean,
    tgRunning: Boolean,
    tgBusy: Boolean,
    onModeChange: (String) -> Unit,
    onTgClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val headerShape = RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp)
    val headerBrush = Brush.verticalGradient(
        listOf(
            lerp(colors.surface, colors.primaryContainer, 0.34f),
            colors.surface,
        ),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(headerShape)
            .background(headerBrush)
            .border(1.dp, colors.primary.copy(alpha = 0.18f), headerShape),
    ) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Brush.linearGradient(listOf(colors.primary, colors.secondary))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("F", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black, color = colors.onPrimary)
                }
                Text(
                    "FrameCraft",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "v" + BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = "Настройки",
                        tint = colors.onSurfaceVariant,
                    )
                }
            }

            NetModeSwitch(
                mode = netMode,
                enabled = !running,
                tgOpen = tgOpen,
                tgRunning = tgRunning,
                tgBusy = tgBusy,
                onChange = onModeChange,
                onTgClick = onTgClick,
            )

            StatusStrip(core, netMode, tor, torProgress, speedBps, probe, onOpenLogs)
        }
    }
}

@Composable
fun StatusStrip(
    core: CoreState,
    netMode: String,
    tor: TorRouter.State,
    torProgress: Int,
    speedBps: Float,
    probe: dev.framecraft.app.tunnel.ProbeState,
    onOpenLogs: () -> Unit,
) {
    val isTor = netMode == "tor"
    val isBase = netMode == "base"
    val isDns = netMode == "dns"
    val connected = core.connected
    val connecting = core.running && !connected
    val failed = core.error.isNotBlank() && !core.running

    val dotColor = when {
        connected -> FrameCraftColors.connected
        failed -> MaterialTheme.colorScheme.error
        connecting -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val animatedDot by animateColorAsState(dotColor, label = "status_dot")
    val progress = when {
        isTor -> if (connected) 1f else if (torProgress >= 0) torProgress / 100f else 0f
        connected -> 1f
        core.running -> 0.35f
        else -> 0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = spring(stiffness = 700f, dampingRatio = 0.8f),
        label = "status_progress",
    )

    val modeText = when {
        isTor -> {
            val t = tor.transport.ifBlank { "Авто" }
            "Tor · $t" + if (tor.bridgeCount > 0) " (${tor.bridgeCount})" else ""
        }
        isBase -> "Base · локальный профиль"
        isDns -> "DNS · туннель"
        else -> {
            val carrier = core.activeCarrier.ifBlank { "turn" }.uppercase()
            "Turn · $carrier"
        }
    }

    val stateText = when {
        connected -> "Подключено"
        failed -> core.error
        connecting -> tor.message.ifBlank { "Подключение…" }
        else -> "Отключено"
    }
    val uptime = if (connected && core.connectedSinceMs > 0) {
        formatUptime(System.currentTimeMillis() - core.connectedSinceMs)
    } else {
        ""
    }

    val colors = MaterialTheme.colorScheme
    val stripColor = when {
        failed -> colors.errorContainer
        connected -> lerp(colors.primaryContainer, colors.surface, 0.25f)
        connecting -> lerp(colors.secondaryContainer, colors.surface, 0.25f)
        else -> colors.surfaceVariant.copy(alpha = 0.85f)
    }
    Surface(
        color = stripColor,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        onClick = onOpenLogs,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(animatedDot, CircleShape),
                )
                Text(
                    stateText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (failed) colors.onErrorContainer else colors.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (uptime.isNotBlank()) {
                    Text(
                        uptime,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Sparkline(
                    values = FloatArray(1) { speedBps },
                    modifier = Modifier
                        .width(64.dp)
                        .height(18.dp),
                )
            }
            Text(
                modeText,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            if (probe.hasResult || probe.running) {
                val flag = countryFlag(probe.exitCountry)
                val parts = listOfNotNull(
                    probe.exitIp.takeIf { it.isNotBlank() },
                    probe.exitCountry.takeIf { it.isNotBlank() }?.let { c -> "$flag $c".trim() },
                    probe.pingMs?.let { "$it мс" },
                    probe.downMbps?.let { "↓ %.1f Мбит/с".format(it) },
                )
                Text(
                    if (parts.isEmpty()) "Проверка соединения…" else parts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (connecting && animatedProgress > 0f) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .height(3.dp),
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
fun Sparkline(
    values: FloatArray,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val maxV = max(values.maxOrNull() ?: 0f, 1f)
        val step = if (values.size > 1) size.width / (values.size - 1) else size.width
        var prev = Offset(0f, size.height - values[0] / maxV * size.height)
        for (i in 1 until values.size) {
            val p = Offset(step * i, size.height - values[i] / maxV * size.height)
            drawLine(color, prev, p, strokeWidth = 2.2f, cap = StrokeCap.Round)
            prev = p
        }
        if (values.size == 1) {
            drawCircle(color, radius = 2.5f, center = Offset(size.width, size.height / 2))
        }
    }
}
