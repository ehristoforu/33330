package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.tor.TorRouter
import dev.framecraft.app.tunnel.CoreState
import dev.framecraft.app.ui.screens.formatRate
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.screens.formatUptime
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun AppTopBar(
    netMode: String,
    baseMode: String,
    running: Boolean,
    core: CoreState,
    tor: TorRouter.State,
    torProgress: Int,
    speedBps: Float,
    upSpeedBps: Float,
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
    Surface(
        color = AppSurfaces.page(),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FrameCraftMark(size = 28.dp)
                Text(
                    "FrameCraft",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "v" + BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    color = colors.onSurfaceVariant,
                )
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Outlined.Settings,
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

            StatusStrip(core, netMode, baseMode, tor, torProgress, speedBps, upSpeedBps, probe, onOpenLogs)
        }
    }
}

@Composable
fun StatusStrip(
    core: CoreState,
    netMode: String,
    baseMode: String,
    tor: TorRouter.State,
    torProgress: Int,
    speedBps: Float,
    upSpeedBps: Float,
    probe: dev.framecraft.app.tunnel.ProbeState,
    onOpenLogs: () -> Unit,
) {
    val isTor = netMode == "tor"
    val isBase = netMode == "base"
    val isRay = netMode == "xray"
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
        isBase -> if (BaseModeCatalog.normalize(baseMode) == BaseModeCatalog.AETHER) "Base · Aether" else "Base · локальный профиль"
        isRay -> "Ray · " + core.activeProvider.ifBlank { "Авто" }
        isDns -> "DNS · туннель"
        else -> {
            val carrier = core.activeCarrier.ifBlank { "turn" }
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
    val stripColor = if (failed) colors.errorContainer else AppSurfaces.card()
    Surface(
        color = stripColor,
        shape = AppShapes.lg,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpenLogs,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusDot(color = animatedDot, pulse = connecting)
                Text(
                    stateText,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (failed) colors.onErrorContainer else colors.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (uptime.isNotBlank()) {
                    Text(
                        uptime,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Text(
                modeText,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            val speedText = if (connected && (speedBps > 0f || upSpeedBps > 0f)) {
                "↓ ${formatRate(speedBps.toLong())} · ↑ ${formatRate(upSpeedBps.toLong())}"
            } else {
                null
            }
            val parts = listOfNotNull(
                probe.exitIp.takeIf { it.isNotBlank() },
                probe.exitCountry.takeIf { it.isNotBlank() },
                probe.pingMs?.let { "$it мс" },
                speedText,
            )
            if (probe.running || parts.isNotEmpty()) {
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
                        .height(2.dp),
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color, pulse: Boolean) {
    val scale = if (pulse) {
        val transition = rememberInfiniteTransition(label = "status_pulse")
        val animated by transition.animateFloat(
            initialValue = 0.82f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "status_pulse_scale",
        )
        animated
    } else {
        1f
    }
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(color, CircleShape),
    )
}
