package dev.unitt.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.NetworkCheck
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.unitt.app.BuildConfig
import dev.unitt.app.tor.TorRouter
import dev.unitt.app.tunnel.CoreState
import dev.unitt.app.ui.screens.formatUptime
import dev.unitt.app.ui.theme.UnittColors
import kotlin.math.max

/** Глобальная шапка: название, переключатель режима и полоса состояния. */
@Composable
fun AppTopBar(
    netMode: String,
    running: Boolean,
    core: CoreState,
    tor: TorRouter.State,
    torProgress: Int,
    speedBps: Float,
    probe: dev.unitt.app.tunnel.ProbeState,
    onModeChange: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "UnifiedTT",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "v" + BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = onOpenDiagnostics) {
                    Icon(
                        Icons.Rounded.NetworkCheck,
                        contentDescription = "Диагностика",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = "Настройки",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            NetModeSwitch(netMode, enabled = !running, onChange = onModeChange)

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
    probe: dev.unitt.app.tunnel.ProbeState,
    onOpenLogs: () -> Unit,
) {
    val isTor = netMode == "tor"
    val connected = core.connected
    val connecting = core.running && !connected
    val failed = core.error.isNotBlank() && !core.running

    val dotColor = when {
        connected -> UnittColors.connected
        failed -> MaterialTheme.colorScheme.error
        connecting -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val animatedDot by animateColorAsState(dotColor, label = "status_dot")
    val progress = if (isTor) {
        if (connected) 1f else if (torProgress >= 0) torProgress / 100f else 0f
    } else {
        when {
            connected -> 1f
            core.running -> 0.35f
            else -> 0f
        }
    }
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = spring(stiffness = 700f, dampingRatio = 0.8f),
        label = "status_progress",
    )

    val modeText = if (isTor) {
        val t = tor.transport.ifBlank { "Авто" }
        "Tor · $t" + if (tor.bridgeCount > 0) " (${tor.bridgeCount})" else ""
    } else {
        val carrier = core.activeCarrier.ifBlank { "turn" }.uppercase()
        "Turn · $carrier"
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

    Surface(
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        onClick = onOpenLogs,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(animatedDot, CircleShape),
                )
                Text(
                    stateText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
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
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** Мини-график: гаснет без данных, рисуется без сторонних библиотек. */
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

/** Локальный заголовок экрана для вкладок без глобальной шапки. */
@Composable
fun AppScreenHeader(
    title: String,
    subtitle: String = "",
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.invoke()
    }
}
