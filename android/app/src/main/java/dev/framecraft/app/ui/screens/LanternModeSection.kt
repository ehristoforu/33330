package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.LanternCatalog
import dev.framecraft.app.connect.LanternService
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LanternModeSection(
    vm: AppViewModel,
    settings: AppSettings,
    running: Boolean,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by LanternService.state.collectAsStateWithLifecycle()
    var picker by remember { mutableStateOf(false) }

    fun refresh(measure: Boolean) {
        if (ui.starting || ui.pinging) return
        onStatus("Lantern: загрузка серверов…")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                if (measure) LanternService.ping(ctx) else LanternService.refresh(ctx)
            }
            val message = result.fold(
                onSuccess = { "Lantern: серверов ${it.servers.size}" },
                onFailure = { "Lantern: ${it.message ?: "ошибка"}" },
            )
            onStatus(message)
            vm.notify(message)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val snapshot = ui.snapshot
        val selectedTag = settings.lanternServerTag.trim()
        val selectedServer = snapshot?.servers?.firstOrNull { it.tag == selectedTag }
        val serverText = when {
            selectedTag.isBlank() && snapshot?.current?.isNotBlank() == true -> "Авто · ${snapshot?.current.orEmpty()}"
            selectedTag.isBlank() -> "Авто · лучший сервер"
            selectedServer != null -> selectedServer.let { LanternCatalog.serverLabel(it) }
            else -> "Сервер: $selectedTag"
        }
        val poolLabel = LanternCatalog.pools.firstOrNull { it.key == LanternCatalog.normalizePool(settings.lanternPool) }?.label ?: "Мир"
        val dnsLabel = LanternCatalog.dnsRegions.firstOrNull { it.key == LanternCatalog.normalizeDnsRegion(settings.lanternDnsRegion) }?.label ?: "Россия"
        Text(
            serverText,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
        )
        Text(
            "Пул: $poolLabel · DNS: $dnsLabel" + (if (snapshot != null) " · серверов ${snapshot.servers.size}" else ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        if (ui.error.isNotBlank()) {
            Text(
                ui.error,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppPrimaryButton(
                text = if (ui.starting) "Загрузка…" else "Обновить",
                onClick = { refresh(false) },
                enabled = !running && !ui.starting && !ui.pinging,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Серверы",
                onClick = {
                    picker = true
                    if (ui.snapshot == null && !ui.starting) refresh(false)
                },
                enabled = !running && !ui.starting,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (picker) {
        LanternServerDialog(
            snapshot = ui.snapshot,
            selectedTag = settings.lanternServerTag,
            loading = ui.starting || ui.pinging,
            pinging = ui.pinging,
            error = ui.error,
            onDismiss = { picker = false },
            onPing = { refresh(true) },
            onAuto = {
                vm.updateSettings { it.copy(lanternServerTag = "") }
                scope.launch {
                    val result = withContext(Dispatchers.IO) { LanternService.select("") }
                    val message = result.fold(
                        onSuccess = { "Lantern: авто-выбор сервера" },
                        onFailure = { "Lantern: ${it.message ?: "выбор не применён"}" },
                    )
                    onStatus(message)
                }
                picker = false
            },
            onPick = { server ->
                vm.updateSettings { it.copy(lanternServerTag = server.tag) }
                scope.launch {
                    val result = withContext(Dispatchers.IO) { LanternService.select(server.tag) }
                    val message = result.fold(
                        onSuccess = { "Lantern: ${LanternCatalog.serverLabel(server)}" },
                        onFailure = { "Lantern: ${it.message ?: "выбор не применён"}" },
                    )
                    onStatus(message)
                }
                picker = false
            },
        )
    }
}

@Composable
internal fun LanternModeSettings(
    vm: AppViewModel,
    settings: AppSettings,
    enabled: Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ModeSectionLabel("Пул серверов")
        ChipRowPresets(
            options = LanternCatalog.pools,
            selected = LanternCatalog.normalizePool(settings.lanternPool),
            enabled = enabled,
        ) { key ->
            vm.updateSettings { it.copy(lanternPool = key) }
            scope.launch {
                withContext(Dispatchers.IO) { LanternService.applyPool(ctx, key) }
            }
        }
        Text(
            "Пул применяется к движку при следующем подключении; переключение на лету очищает список серверов.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
        ModeSectionLabel("DNS движка")
        ChipRowPresets(
            options = LanternCatalog.dnsRegions,
            selected = LanternCatalog.normalizeDnsRegion(settings.lanternDnsRegion),
            enabled = enabled,
        ) { key -> vm.updateSettings { it.copy(lanternDnsRegion = key) } }
        if (LanternCatalog.normalizeDnsRegion(settings.lanternDnsRegion) == LanternCatalog.DNS_CUSTOM) {
            OutlinedTextField(
                value = settings.lanternLocale,
                onValueChange = { value -> vm.updateSettings { it.copy(lanternLocale = value.trim().take(35)) } },
                enabled = enabled,
                label = { Text("Локаль для DNS (например ru-RU)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            "Россия → Yandex DNS, Международный → Quad9, Иран → AliDNS. Авто определяет регион по SIM и часовому поясу.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
        if (settings.lanternServerTag.isNotBlank()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Выбран сервер: ${settings.lanternServerTag}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                ProtocolChip("Авто", false, enabled = enabled) {
                    vm.updateSettings { it.copy(lanternServerTag = "") }
                    scope.launch { withContext(Dispatchers.IO) { LanternService.select("") } }
                }
            }
        }
    }
}
