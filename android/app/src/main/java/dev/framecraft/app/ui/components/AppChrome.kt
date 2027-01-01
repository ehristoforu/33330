package dev.framecraft.app.ui.components
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.tor.TorRouter
import dev.framecraft.app.tunnel.CoreState
import dev.framecraft.app.ui.screens.formatRate
import dev.framecraft.app.ui.screens.formatUptime
import dev.framecraft.app.ui.LocalHaptics
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun AppTopBar(
    title: String,
    onOpenSettings: () -> Unit,
    showMark: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(72.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showMark) {
            FrameCraftMark(size = 28.dp)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        RoundIconButton(
            icon = Icons.Outlined.Settings,
            contentDescription = UiText.get(R.string.ui_nastroyki),
            onClick = onOpenSettings,
        )
    }
}

@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = AppSurfaces.inset(),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHaptics.current
    Surface(
        shape = AppShapes.full,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .size(44.dp)
            .pressScale(interaction, pressedScale = 1.06f)
            .clip(AppShapes.full)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics?.impact()
                    onClick()
                },
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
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
    val isRay = netMode == "ray" || netMode == "xray"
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
            val t = tor.transport.ifBlank { UiText.get(R.string.ui_avto) }
            "Tor · $t" + if (tor.bridgeCount > 0) " (${tor.bridgeCount})" else ""
        }
        isBase -> {
            val mode = BaseModeCatalog.normalize(baseMode)
            when (mode) {
                BaseModeCatalog.AETHER -> "Base · Aether"
                BaseModeCatalog.PSIPHON -> "Base · Psiphon"
                BaseModeCatalog.LANTERN -> "Base · Lantern"
                else -> UiText.get(R.string.ui_base_lokalnyy_profil)
            }
        }
        isRay -> "Ray · " + core.activeProvider.ifBlank { UiText.get(R.string.ui_avto) }
        isDns -> UiText.get(R.string.ui_dns_soedinenie)
        else -> {
            val carrier = core.activeCarrier.ifBlank { "turn" }
            "Turn · $carrier"
        }
    }
    val stateText = when {
        connected -> UiText.get(R.string.ui_podklyucheno)
        failed -> core.error
        connecting -> tor.message.ifBlank { UiText.get(R.string.ui_podklyuchenie) }
        else -> UiText.get(R.string.ui_otklyucheno)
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
        contentColor = if (failed) colors.onErrorContainer else colors.onSurface,
        shape = AppShapes.listGroup,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpenLogs,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusDot(color = animatedDot, pulse = connecting)
                Text(
                    stateText,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (failed) colors.onErrorContainer else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (uptime.isNotBlank()) {
                    Text(
                        uptime,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Text(
                modeText,
                style = MaterialTheme.typography.bodySmall,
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
                probe.pingMs?.let { UiText.get(R.string.ui_ms, it) },
                speedText,
            )
            if (probe.running || parts.isNotEmpty()) {
                Text(
                    if (parts.isEmpty()) UiText.get(R.string.ui_proverka_soedineniya) else parts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (connecting && animatedProgress > 0f) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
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
