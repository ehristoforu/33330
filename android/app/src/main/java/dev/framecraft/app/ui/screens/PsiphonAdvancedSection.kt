package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.PsiphonCatalog
import dev.framecraft.app.data.AppSettings

@Composable
internal fun PsiphonAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ModeSectionLabel("Расширенно")
        ChipRowPresets(
            options = PsiphonCatalog.deviceRegions,
            selected = PsiphonCatalog.normalizeDeviceRegion(settings.psiphonDeviceRegion),
            enabled = enabled,
        ) { key -> onSave { it.copy(psiphonDeviceRegion = key) } }
        OutlinedTextField(
            value = settings.psiphonCdnEdges,
            onValueChange = { value -> onSave { it.copy(psiphonCdnEdges = value.take(1024)) } },
            enabled = enabled,
            label = { Text("CDN-адреса (IP или CIDR через запятую)") },
            singleLine = false,
            maxLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.psiphonCdnSni,
            onValueChange = { value -> onSave { it.copy(psiphonCdnSni = value.take(512)) } },
            enabled = enabled,
            label = { Text("CDN SNI (необязательно)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.psiphonWorkerPool.toString(),
            onValueChange = { value ->
                val parsed = value.filter { it.isDigit() }.take(2).toIntOrNull() ?: 12
                onSave { it.copy(psiphonWorkerPool = parsed.coerceIn(4, 32)) }
            },
            enabled = enabled,
            label = { Text("Параллельных попыток (4–32)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchRow(
            title = "Через WARP (MASQUE)",
            checked = settings.psiphonViaWarp,
            enabled = enabled,
            onChange = { value -> onSave { it.copy(psiphonViaWarp = value) } },
        )
        OutlinedTextField(
            value = settings.psiphonUpstreamProxy,
            onValueChange = { value -> onSave { it.copy(psiphonUpstreamProxy = value.trim().take(253)) } },
            enabled = enabled && !settings.psiphonViaWarp,
            label = { Text("SOCKS5-прокси: host:port (необязательно)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            if (settings.psiphonViaWarp) {
                "Psiphon подключается поверх WARP через MASQUE (HTTP/3, при недоступности HTTP/2). Трафик идёт по TCP, ручной SOCKS5-прокси не используется."
            } else {
                "Свой SOCKS5-прокси ограничивает Psiphon TCP-протоколами. Для России по умолчанию используются российские DNS и DeviceRegion RU."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
        )
        SwitchRow(
            title = "Отключить удалённые tactics",
            checked = settings.psiphonDisableTactics,
            enabled = enabled,
            onChange = { value -> onSave { it.copy(psiphonDisableTactics = value) } },
        )
        SwitchRow(
            title = "In-proxy (peer relay) в авто-лестнице",
            checked = settings.psiphonInproxy,
            enabled = enabled,
            onChange = { value -> onSave { it.copy(psiphonInproxy = value) } },
        )
    }
}
