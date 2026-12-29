package dev.framecraft.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.RiseupClient
import dev.framecraft.app.connect.VpnGateClient
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RiseupModeSection(
    settings: AppSettings,
    running: Boolean,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cache by remember { mutableStateOf(ModeSecrets.loadRiseupCache(ctx)) }
    var busy by remember { mutableStateOf(false) }
    val transport = BaseModeCatalog.riseupTransportLabel(settings.riseupTransport)
    val gatewayCount = remember(cache) {
        cache?.let { c ->
            runCatching {
                RiseupClient.parseEipService(c.eipJson).gateways.count { it.transports.isNotEmpty() }
            }.getOrDefault(0)
        } ?: 0
    }
    fun refresh() {
        if (running || busy) return
        busy = true
        onStatus("Riseup: загрузка профиля…")
        scope.launch {
            val result = withContext(Dispatchers.IO) { RiseupClient.ensure(ctx, force = true) }
            busy = false
            result.fold(
                onSuccess = { next ->
                    cache = next
                    val count = runCatching {
                        RiseupClient.parseEipService(next.eipJson).gateways.count { it.transports.isNotEmpty() }
                    }.getOrDefault(0)
                    onStatus("Riseup: шлюзов $count · транспорт $transport")
                },
                onFailure = { onStatus("Riseup: ${it.message ?: "не удалось загрузить"}") },
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (gatewayCount > 0) "Профиль готов · шлюзов $gatewayCount" else "Профиль загружается при подключении",
            style = MaterialTheme.typography.titleSmall,
            color = if (gatewayCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        Text(
            "Транспорт: $transport · сертификат выдаётся по API RiseupVPN",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        AppPrimaryButton(
            text = if (busy) "Загрузка…" else if (cache != null) "Обновить профиль" else "Подготовить профиль",
            onClick = { refresh() },
            enabled = !running && !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "RiseupVPN — бесплатный сервис на пожертвования, без гарантии скорости и доступности.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
    }
}

@Composable
internal fun VpnGateModeSection(
    settings: AppSettings,
    running: Boolean,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cache by remember { mutableStateOf(ModeSecrets.loadVpnGateCache(ctx)) }
    var busy by remember { mutableStateOf(false) }
    val sortLabel = BaseModeCatalog.vpngateSortLabel(settings.vpngateSort)
    val serverCount = remember(cache) {
        cache?.let { c -> runCatching { VpnGateClient.parseCsv(c.csv).size }.getOrDefault(0) } ?: 0
    }
    fun refresh() {
        if (running || busy) return
        busy = true
        onStatus("VPN Gate: загрузка списка…")
        scope.launch {
            val result = withContext(Dispatchers.IO) { VpnGateClient.ensure(ctx, force = true) }
            busy = false
            result.fold(
                onSuccess = { next ->
                    cache = next
                    val count = runCatching { VpnGateClient.parseCsv(next.csv).size }.getOrDefault(0)
                    onStatus("VPN Gate: серверов $count · сортировка $sortLabel")
                },
                onFailure = { onStatus("VPN Gate: ${it.message ?: "не удалось загрузить"}") },
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (serverCount > 0) "Список готов · серверов $serverCount" else "Список загружается при подключении",
            style = MaterialTheme.typography.titleSmall,
            color = if (serverCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        Text(
            "Сортировка: $sortLabel · OpenVPN напрямую",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        AppPrimaryButton(
            text = if (busy) "Загрузка…" else if (cache != null) "Обновить список" else "Загрузить список",
            onClick = { refresh() },
            enabled = !running && !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "VPN Gate — публичные волонтёрские серверы без гарантий приватности и доступности.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
    }
}

@Composable
internal fun FreeVpnModeSettings(
    vm: AppViewModel,
    mode: String,
    settings: AppSettings,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mode == BaseModeCatalog.RISEUP) {
            ModeSectionLabel("Транспорт")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BaseModeCatalog.riseupTransports.forEach { option ->
                    ProtocolChip(option.label, BaseModeCatalog.normalizeRiseupTransport(settings.riseupTransport) == option.key, enabled = enabled) {
                        vm.updateSettings { it.copy(riseupTransport = option.key) }
                    }
                }
            }
            Text(
                "Авто пробует OpenVPN UDP и TCP, затем obfs4. Напрямую — только OpenVPN.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        } else {
            ModeSectionLabel("Сортировка серверов")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BaseModeCatalog.vpngateSorts.forEach { option ->
                    ProtocolChip(option.label, BaseModeCatalog.normalizeVpngateSort(settings.vpngateSort) == option.key, enabled = enabled) {
                        vm.updateSettings { it.copy(vpngateSort = option.key) }
                    }
                }
            }
            Text(
                "Берутся первые серверы списка выбранной сортировки. Подключение только напрямую, без обфускации.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        }
    }
}
