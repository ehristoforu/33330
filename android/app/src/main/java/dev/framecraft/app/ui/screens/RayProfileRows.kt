package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayPing
import dev.framecraft.app.xray.RayNodeCheckResult
import dev.framecraft.app.xray.RayPingResult
import dev.framecraft.app.xray.RaySubMeta
import dev.framecraft.app.xray.RaySubscription
import dev.framecraft.app.xray.XrayNode

internal fun rayNodeSelected(node: XrayNode, selectedFingerprint: String): Boolean {
    val wanted = selectedFingerprint.trim()
    if (wanted.isEmpty()) return false
    return node.fingerprint == wanted || node.originFingerprint == wanted
}

@Composable
internal fun RaySubscriptionRow(
    sub: RaySubscription,
    busy: Boolean,
    onEnabled: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val status = when {
        sub.error.isNotBlank() -> sub.error
        sub.lastOkMs > 0L -> "обновлено"
        else -> "ожидает обновления"
    }
    val quota = RaySubMeta.quotaText(sub.uploadBytes, sub.downloadBytes, sub.totalBytes)
    val expire = if (sub.expireAtMs > 0L) {
        java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault()).format(java.util.Date(sub.expireAtMs))
    } else ""
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwitchRow(
            title = sub.name,
            checked = sub.enabled,
            enabled = true,
            onChange = onEnabled,
        )
        Text(
            "${RayConfig.subscriptionGroupLabel(sub.group)} · узлов ${sub.nodeCount} · $status",
            style = MaterialTheme.typography.labelSmall,
            color = if (sub.error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (quota.isNotBlank() || expire.isNotBlank()) {
            Text(
                listOfNotNull(quota.takeIf { it.isNotBlank() }, expire.takeIf { it.isNotBlank() }?.let { "до $it" }).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = "Обновить",
                onClick = onRefresh,
                enabled = sub.enabled && !busy,
                height = 36.dp,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Изменить",
                onClick = onEdit,
                height = 36.dp,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Удалить",
                onClick = onRemove,
                height = 36.dp,
                toneError = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun RayNodeRow(
    node: XrayNode,
    ping: RayPingResult?,
    pinging: Boolean,
    selected: Boolean,
    selectable: Boolean,
    onClick: () -> Unit,
    onActions: (() -> Unit)? = null,
    pinned: Boolean = false,
) {
    val endpoint = RayPing.endpoint(node)
    val pingText = when {
        pinging && ping == null -> "…"
        ping?.latencyMs != null -> "${ping.latencyMs} мс"
        ping?.error != null -> "нет"
        else -> "—"
    }
    Surface(
        shape = AppShapes.lg,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable(enabled = selectable, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    RayPing.nodeName(node),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(node.protocol)
                        append(" · ")
                        append(RayConfig.engineLabel(node.engine))
                        if (endpoint != null) {
                            append(" · ")
                            append(endpoint.first)
                            append(':')
                            append(endpoint.second)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected || pinned) {
                Text(
                    when {
                        selected && pinned -> "Выбран · закреплён"
                        selected -> "Выбран"
                        else -> "Закреплён"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                pingText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onActions != null) {
                TextButton(onClick = onActions) {
                    Text("…", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun RayNodeInfoDialog(nodeName: String, result: RayNodeCheckResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Проверка узла") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(nodeName, style = MaterialTheme.typography.bodySmall)
                if (result.error.isNotBlank()) {
                    Text(result.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else {
                    if (result.latencyMs != null) Text("Задержка: ${result.latencyMs} мс", style = MaterialTheme.typography.bodySmall)
                    if (result.exitIp.isNotBlank()) {
                        val loc = if (result.country.isNotBlank()) " (${result.country})" else ""
                        Text("Выход: ${result.exitIp}$loc", style = MaterialTheme.typography.bodySmall)
                    }
                    if (result.downloadMbps > 0.0) {
                        Text("Загрузка: ${"%.1f".format(result.downloadMbps)} Мбит/с", style = MaterialTheme.typography.bodySmall)
                    }
                    if (result.exitIp.isNotBlank() && result.exitIp == result.directIp) {
                        Text(
                            "IP не изменился — проверьте утечку или работу прокси",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}

@Composable
internal fun RayNodeActionsDialog(
    node: XrayNode,
    manual: Boolean,
    pinned: Boolean,
    onSelect: () -> Unit,
    onPin: () -> Unit,
    onInfo: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(RayPing.nodeName(node)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (manual) {
                    TextButton(onClick = onSelect) { Text("Выбрать для ручного режима") }
                }
                TextButton(onClick = onPin) {
                    Text(if (pinned) "Открепить в автовыборе" else "Закрепить в автовыборе")
                }
                TextButton(onClick = onInfo) { Text("Проверить: задержка, выход, скорость") }
                TextButton(onClick = onShare) { Text("QR-код и ссылка узла") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}
