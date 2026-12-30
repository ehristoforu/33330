package dev.framecraft.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.CountryLabels
import dev.framecraft.app.connect.ProtonCache
import dev.framecraft.app.connect.ProtonServer
import dev.framecraft.app.connect.ProtonService
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun ProtonModeSection(
    vm: AppViewModel,
    settings: AppSettings,
    running: Boolean,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by ProtonService.state.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var picker by remember { mutableStateOf(false) }
    val cache = ui.cache

    fun refresh() {
        if (running || ui.refreshing) return
        onStatus("Proton: обновление сервера…")
        scope.launch {
            val result = withContext(Dispatchers.IO) { ProtonService.refresh(ctx) }
            val message = result.fold(
                onSuccess = { "Proton: серверов ${it.servers.size}" },
                onFailure = { "Proton: ${it.message ?: "ошибка обновления"}" },
            )
            onStatus(message)
            vm.notify(message)
        }
    }

    LaunchedEffect(Unit) {
        ProtonService.sync(ctx)
        if (ProtonService.state.value.cache == null && !running) refresh()
    }
    LaunchedEffect(cache?.expiresAtMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val sessionText = when {
            cache == null || !cache.hasSession -> "Сессия не получена"
            cache.expiresAtMs > now -> "Сессия: ${formatRemaining(cache.expiresAtMs - now)}"
            else -> "Сессия истекла"
        }
        val servers = cache?.servers.orEmpty()
        val server = cache?.let { ProtonService.selectServer(it, settings) }
        val serverText = when {
            server != null && settings.protonServerId.isBlank() -> "Авто: ${server.displayName}"
            server != null -> "Сервер: ${server.displayName}"
            ui.refreshing -> "Загрузка серверов…"
            else -> "Серверы не загружены"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    serverText,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (server != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
                Text(
                    if (servers.isNotEmpty()) "$sessionText · серверов ${servers.size}" else sessionText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }
        if (ui.error.isNotBlank()) {
            Text(ui.error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 3)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = if (ui.refreshing) "Обновление…" else "Обновить",
                onClick = { refresh() },
                enabled = !running && !ui.refreshing,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Серверы",
                onClick = { picker = true },
                enabled = !running && cache != null,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (picker && cache != null) {
        ProtonServerDialog(
            cache = cache,
            settings = settings,
            onDismiss = { picker = false },
            onCountry = { country ->
                vm.updateSettings { it.copy(protonServerCountry = country, protonServerId = "") }
            },
            onPick = { server ->
                vm.updateSettings { it.copy(protonServerId = server.id) }
                picker = false
                onStatus("Proton: сервер ${server.displayName}")
            },
            onAuto = {
                vm.updateSettings { it.copy(protonServerId = "") }
                picker = false
                onStatus("Proton: авто-выбор сервера")
            },
        )
    }
}

@Composable
internal fun ProtonModeSettings(
    vm: AppViewModel,
    settings: AppSettings,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ModeSectionLabel("Протокол")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BaseModeCatalog.protonProtocols.forEach { option ->
                ProtocolChip(option.label, settings.protonProtocol == option.key, enabled = enabled) {
                    vm.updateSettings { it.copy(protonProtocol = option.key) }
                }
            }
        }
        Text(
            "Если протокол или порт не отвечает, пробуется следующий. Сессия и ключ клиента переиспользуются.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
        ProtonAdvancedSection(
            settings = settings,
            enabled = enabled,
            onSave = { update -> vm.updateSettings(update) },
        )
    }
}

@Composable
private fun ProtonServerDialog(
    cache: ProtonCache,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onCountry: (String) -> Unit,
    onPick: (ProtonServer) -> Unit,
    onAuto: () -> Unit,
) {
    val countries = remember(cache.servers) {
        cache.countries().sortedBy { CountryLabels.name(it).lowercase(Locale.ROOT) }
    }
    val countryCounts = remember(cache.servers) {
        cache.servers.groupingBy { it.exitCountry }.eachCount()
    }
    val country = settings.protonServerCountry.trim().uppercase(Locale.ROOT)
    val servers = remember(cache.servers, country) { cache.serversFor(country) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Серверы Proton", fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip("Все", country.isEmpty()) { onCountry("") }
                    countries.forEach { code ->
                        ProtocolChip("${CountryLabels.label(code)} (${countryCounts[code] ?: 0})", country == code) { onCountry(code) }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        ProtocolChip(
                            "Авто · лучший сервер",
                            settings.protonServerId.isBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onAuto,
                        )
                    }
                    items(servers, key = { it.id }) { server ->
                        ProtocolChip(
                            server.displayName,
                            settings.protonServerId == server.id,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onPick(server) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

private fun formatRemaining(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) + 999L) / 1000L
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val seconds = total % 60L
    return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
}
