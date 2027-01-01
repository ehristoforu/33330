package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.DnsSubscription
import dev.framecraft.app.data.DnsSubscriptions
import dev.framecraft.app.dns.formatBytes as formatDnsBytes
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DnsSubscriptionsPanel(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val busy by vm.subscriptionBusy.collectAsStateWithLifecycle()
    var addOpen by remember { mutableStateOf(false) }
    val subscriptions = cfg.subscriptions
    val colors = MaterialTheme.colorScheme

    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    UiText.get(R.string.ui_dns_podpiski),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (subscriptions.isEmpty()) UiText.get(R.string.ui_net_dobavlennyh_podpisok)
                    else UiText.get(R.string.ui_podpisok_profiley, subscriptions.size, subscriptions.sumOf { it.profileIds.size }),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            IconButton(onClick = { addOpen = true }) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_podpisku), tint = colors.primary)
            }
        }
        AppPrimaryButton(
            text = UiText.get(R.string.ui_dobavit_podpisku),
            onClick = { addOpen = true },
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Filled.Add,
        )
    }

    subscriptions.forEach { sub ->
        DnsSubscriptionCard(
            sub = sub,
            busy = sub.id in busy,
            onRefresh = { vm.refreshDnsSubscription(sub.id) },
            onAuto = { enabled -> vm.setDnsSubscriptionAuto(sub.id, enabled) },
            onDelete = { vm.removeDnsSubscription(sub.id) },
        )
    }

    if (addOpen) {
        DnsSubscriptionDialog(
            onDismiss = { addOpen = false },
            onImport = { url, allowHttp, done -> vm.importDnsSubscription(url, allowHttp, done) },
        )
    }
}

@Composable
private fun DnsSubscriptionCard(
    sub: DnsSubscription,
    busy: Boolean,
    onRefresh: () -> Unit,
    onAuto: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    sub.name.ifBlank { UiText.get(R.string.ui_dns_podpiska) },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    DnsSubscriptions.maskUrl(sub.url),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onRefresh, enabled = !busy) {
                if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Filled.Refresh, contentDescription = UiText.get(R.string.ui_obnovit_podpisku), tint = colors.primary)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = UiText.get(R.string.ui_udalit_podpisku), tint = colors.error)
            }
        }
        val transport = if (sub.allowHttp) "HTTP" else "HTTPS"
        Text(
            UiText.get(R.string.ui_profiley_obnovleno_interval_ch, sub.profileIds.size, ageText(sub.updatedAtMs), sub.intervalHours, transport),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (sub.totalBytes > 0L) {
            val used = sub.usedBytes.coerceAtMost(sub.totalBytes)
            val fraction = (used.toFloat() / sub.totalBytes.toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp),
            )
            Text(
                UiText.get(R.string.ui_trafik_iz, formatDnsBytes(used), formatDnsBytes(sub.totalBytes)),
                style = MaterialTheme.typography.labelSmall,
                color = if (fraction > 0.9f) colors.error else colors.onSurfaceVariant,
            )
        } else if (sub.usedBytes > 0L) {
            Text(
                UiText.get(R.string.ui_trafik_950fdd, formatDnsBytes(sub.usedBytes)),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        if (sub.expiresAtMs > 0L) {
            val expired = sub.expiresAtMs < System.currentTimeMillis()
            Text(
                (if (expired) UiText.get(R.string.ui_srok_deystviya_istek) else UiText.get(R.string.ui_deystvuet_do)) + dateText(sub.expiresAtMs),
                style = MaterialTheme.typography.labelSmall,
                color = if (expired) colors.error else colors.onSurfaceVariant,
            )
        }
        if (sub.lastError.isNotBlank()) {
            Text(
                sub.lastError,
                style = MaterialTheme.typography.labelSmall,
                color = colors.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                UiText.get(R.string.ui_avtoobnovlenie),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            AppSwitch(checked = sub.autoUpdate, onCheckedChange = onAuto)
        }
    }
}

private fun dateText(ms: Long): String =
    runCatching { SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(ms)) }.getOrDefault("—")

private fun ageText(ms: Long): String {
    if (ms <= 0L) return UiText.get(R.string.ui_nikogda)
    val sec = (System.currentTimeMillis() - ms) / 1000
    return when {
        sec < 60 -> UiText.get(R.string.ui_tolko_chto)
        sec < 3600 -> UiText.get(R.string.ui_min_nazad, sec / 60)
        sec < 86_400 -> UiText.get(R.string.ui_ch_nazad, sec / 3600)
        else -> UiText.get(R.string.ui_dn_nazad, sec / 86_400)
    }
}
