package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        onStatus(UiText.get(R.string.ui_proton_obnovlenie_servera))
        scope.launch {
            val result = withContext(Dispatchers.IO) { ProtonService.refresh(ctx) }
            val message = result.fold(
                onSuccess = { UiText.get(R.string.ui_proton_serverov, it.servers.size) },
                onFailure = { "Proton: ${it.message ?: UiText.get(R.string.ui_oshibka_obnovleniya)}" },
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
            cache == null || !cache.hasSession -> UiText.get(R.string.ui_sessiya_ne_poluchena)
            cache.expiresAtMs > now -> UiText.get(R.string.ui_sessiya, formatRemaining(cache.expiresAtMs - now))
            else -> UiText.get(R.string.ui_sessiya_istekla)
        }
        val servers = cache?.servers.orEmpty()
        val server = cache?.let { ProtonService.selectServer(it, settings) }
        val serverText = when {
            server != null && settings.protonServerId.isBlank() -> UiText.get(R.string.ui_avto_e53e42, server.displayName)
            server != null -> UiText.get(R.string.ui_server_6aec67, server.displayName)
            ui.refreshing -> UiText.get(R.string.ui_zagruzka_serverov)
            else -> UiText.get(R.string.ui_servery_ne_zagruzheny)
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
                    if (servers.isNotEmpty()) UiText.get(R.string.ui_serverov_f25ed8, sessionText, servers.size) else sessionText,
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
                text = if (ui.refreshing) UiText.get(R.string.ui_obnovlenie) else UiText.get(R.string.ui_obnovit),
                onClick = { refresh() },
                enabled = !running && !ui.refreshing,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_servery),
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
                onStatus(UiText.get(R.string.ui_proton_server, server.displayName))
            },
            onAuto = {
                vm.updateSettings { it.copy(protonServerId = "") }
                picker = false
                onStatus(UiText.get(R.string.ui_proton_avto_vybor_servera))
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
        ModeSectionLabel(UiText.get(R.string.ui_protokol))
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
            UiText.get(R.string.ui_pri_otkaze_probuetsya_sleduyuschiy_protokol_ili),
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
        title = { Text(UiText.get(R.string.ui_servery_proton), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip(UiText.get(R.string.ui_vse), country.isEmpty()) { onCountry("") }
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
                            UiText.get(R.string.ui_avto_luchshiy_server),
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
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}

private fun formatRemaining(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) + 999L) / 1000L
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val seconds = total % 60L
    return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
}
