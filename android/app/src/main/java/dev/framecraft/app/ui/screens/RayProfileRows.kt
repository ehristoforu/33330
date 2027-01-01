package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.components.AppSwitch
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
    var showActions by remember { mutableStateOf(false) }
    val status = when {
        sub.error.isNotBlank() -> sub.error
        sub.lastOkMs > 0L -> UiText.get(R.string.ui_obnovleno)
        else -> UiText.get(R.string.ui_ozhidaet_obnovleniya)
    }
    val quota = RaySubMeta.quotaText(sub.uploadBytes, sub.downloadBytes, sub.totalBytes)
    val expire = if (sub.expireAtMs > 0L) {
        java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault()).format(java.util.Date(sub.expireAtMs))
    } else ""
    val meta = listOfNotNull(
        RayConfig.subscriptionGroupLabel(sub.group),
        UiText.get(R.string.ui_uzlov, sub.nodeCount),
        status,
        quota.takeIf { it.isNotBlank() },
        expire.takeIf { it.isNotBlank() }?.let { UiText.get(R.string.ui_do_ff687c, it) },
    ).joinToString(" · ")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                sub.name,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AppSwitch(checked = sub.enabled, enabled = true, onCheckedChange = onEnabled)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                meta,
                style = MaterialTheme.typography.labelSmall,
                color = if (sub.error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { showActions = true }) { Text("…") }
        }
    }
    if (showActions) {
        AlertDialog(
            onDismissRequest = { showActions = false },
            title = { Text(sub.name, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = sub.enabled && !busy,
                        onClick = { showActions = false; onRefresh() },
                    ) { Text(UiText.get(R.string.ui_obnovit)) }
                    TextButton(onClick = { showActions = false; onEdit() }) { Text(UiText.get(R.string.ui_izmenit)) }
                    TextButton(onClick = { showActions = false; onRemove() }) { Text(UiText.get(R.string.ui_udalit)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showActions = false }) { Text(UiText.get(R.string.ui_zakryt)) }
            },
        )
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
        ping?.latencyMs != null -> UiText.get(R.string.ui_ms, ping.latencyMs)
        ping?.error?.isNotBlank() == true -> ping?.error.orEmpty().take(16)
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
                        selected && pinned -> UiText.get(R.string.ui_vybran_zakreplen)
                        selected -> UiText.get(R.string.ui_vybran)
                        else -> UiText.get(R.string.ui_zakreplen)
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
        title = { Text(UiText.get(R.string.ui_proverka_uzla)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(nodeName, style = MaterialTheme.typography.bodySmall)
                if (result.error.isNotBlank()) {
                    Text(result.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else {
                    if (result.latencyMs != null) Text(UiText.get(R.string.ui_zaderzhka_ms, result.latencyMs), style = MaterialTheme.typography.bodySmall)
                    if (result.exitIp.isNotBlank()) {
                        val loc = if (result.country.isNotBlank()) " (${result.country})" else ""
                        Text(UiText.get(R.string.ui_vyhod_e46e50, result.exitIp, loc), style = MaterialTheme.typography.bodySmall)
                    }
                    if (result.downloadMbps > 0.0) {
                        Text(UiText.get(R.string.ui_zagruzka_mbit_s, "%.1f".format(result.downloadMbps)), style = MaterialTheme.typography.bodySmall)
                    }
                    if (result.exitIp.isNotBlank() && result.exitIp == result.directIp) {
                        Text(
                            UiText.get(R.string.ui_ip_ne_izmenilsya_proverte_utechku_ili_rabotu_ser),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) }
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
                    TextButton(onClick = onSelect) { Text(UiText.get(R.string.ui_vybrat_dlya_ruchnogo_rezhima)) }
                }
                TextButton(onClick = onPin) {
                    Text(if (pinned) UiText.get(R.string.ui_otkrepit_v_avtovybore) else UiText.get(R.string.ui_zakrepit_v_avtovybore))
                }
                TextButton(onClick = onInfo) { Text(UiText.get(R.string.ui_proverit_zaderzhka_vyhod_skorost)) }
                TextButton(onClick = onShare) { Text(UiText.get(R.string.ui_qr_kod_i_ssylka_uzla)) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) }
        },
    )
}
