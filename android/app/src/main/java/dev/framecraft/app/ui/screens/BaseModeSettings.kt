package dev.framecraft.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.MasqueSmartDns
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.PresetOption
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        AppSwitch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}

@Composable
internal fun ModeAdvancedSettings(
    mode: String,
    settings: AppSettings,
    enabled: Boolean,
    showAwg: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
    awgProfile: ParsedVpnConfig? = null,
    onImportAwg: () -> Unit = {},
    onClearAwg: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mode != BaseModeCatalog.BASE && mode != BaseModeCatalog.AUTO && mode != BaseModeCatalog.AETHER) {
            Text("Точка входа", style = MaterialTheme.typography.labelMedium)
            val endpoints = if (mode == BaseModeCatalog.MASQUE) {
                BaseModeCatalog.endpoints.filter { it.key == "auto" || it.key == "custom" }
            } else {
                BaseModeCatalog.endpoints
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                endpoints.forEach { ep ->
                    ProtocolChip(ep.label, settings.warpEndpointPreset == ep.key, enabled = enabled) {
                        val endpoint = if (ep.key == "custom") "" else ep.endpoint
                        onSave { it.copy(warpEndpointPreset = ep.key, customWarpEndpoint = endpoint) }
                    }
                }
            }
            if (settings.warpEndpointPreset == "custom") {
                OutlinedTextField(
                    value = settings.customWarpEndpoint,
                    onValueChange = { v -> onSave { it.copy(customWarpEndpoint = v.trim()) } },
                    enabled = enabled,
                    label = { Text(if (mode == BaseModeCatalog.MASQUE) "IPv4 или IPv4:443" else "host:port · 162.159.192.1:500") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.AETHER) {
            Text("Протокол", style = MaterialTheme.typography.labelMedium)
            ChipRow(BaseModeCatalog.aetherProtocols, BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol), enabled) { key ->
                onSave { it.copy(aetherProtocol = key) }
            }
            if (BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "gool" || BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "mim") {
                Text("NAT64", style = MaterialTheme.typography.labelMedium)
                ChipRow(BaseModeCatalog.aetherNat64, BaseModeCatalog.normalizeAetherNat64(settings.aetherNat64), enabled) { key ->
                    onSave { it.copy(aetherNat64 = key) }
                }
            }
            Text("Сканирование", style = MaterialTheme.typography.labelMedium)
            ChipRow(BaseModeCatalog.aetherScans, BaseModeCatalog.normalizeAetherScan(settings.aetherScan), enabled) { key ->
                onSave { it.copy(aetherScan = key) }
            }
            ExitCountriesSection(
                selectedRaw = settings.baseExitCountries,
                exclude = settings.baseExitCountriesExclude,
                checkSeconds = settings.baseExitCheckSeconds,
                enabled = enabled,
                onSave = { value -> onSave { it.copy(baseExitCountries = value) } },
                onExclude = { value -> onSave { it.copy(baseExitCountriesExclude = value) } },
                onCheckSeconds = { value -> onSave { it.copy(baseExitCheckSeconds = value) } },
            )
            HintText("gool + NAT64 даёт выход NL, GB, FI и US; остальные страны подбираются переподключением.", maxLines = 2)
        }
        if (mode == BaseModeCatalog.MASQUE) {
            Text("Транспорт", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                BaseModeCatalog.masqueTransports.forEach { t ->
                    ProtocolChip(t.label, settings.masqueTransport == t.key, enabled = enabled, modifier = Modifier.weight(1f)) {
                        onSave { it.copy(masqueTransport = t.key) }
                    }
                }
            }
            OutlinedTextField(
                value = settings.masqueSni,
                onValueChange = { v -> onSave { it.copy(masqueSni = v.trim()) } },
                enabled = enabled,
                label = { Text("SNI (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(
                title = "Умный DNS (Smart DNS)",
                checked = settings.masqueSmartDns,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(masqueSmartDns = v) } },
            )
            if (settings.masqueSmartDns) {
                Text("Категории Smart DNS", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val selected = MasqueSmartDns.selectedCategories(settings)
                    MasqueSmartDns.categories.forEach { cat ->
                        ProtocolChip(cat.label, cat.key in selected, enabled = enabled) {
                            onSave {
                                it.copy(masqueDnsCategories = MasqueSmartDns.toggleCategory(it.masqueDnsCategories, cat.key))
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = settings.masqueSmartDomains,
                    onValueChange = { v -> onSave { it.copy(masqueSmartDomains = v.take(1024)) } },
                    enabled = enabled,
                    label = { Text("Свои домены Smart DNS (через запятую)") },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.BASE || mode == BaseModeCatalog.HYBRID) {
            Text("Движок", style = MaterialTheme.typography.labelMedium)
            SwitchRow(
                title = "Гонка групп (Happy Eyeballs)",
                checked = settings.engineRaceGroups,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineRaceGroups = v) } },
            )
            SwitchRow(
                title = "HRR multi-record split",
                checked = settings.engineHrr,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineHrr = v) } },
            )
            SwitchRow(
                title = "DNS без plaintext fallback",
                checked = settings.engineDnsNoFallback,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineDnsNoFallback = v) } },
            )
            OutlinedTextField(
                value = settings.engineYoutubeProxyIp,
                onValueChange = { v -> onSave { it.copy(engineYoutubeProxyIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text("Быстрый YouTube IP (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.engineAiDnsIp,
                onValueChange = { v -> onSave { it.copy(engineAiDnsIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text("IP для AI-сервисов (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.engineGameDnsIp,
                onValueChange = { v -> onSave { it.copy(engineGameDnsIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text("IP для игровых сервисов (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.engineDomainRules,
                onValueChange = { v -> onSave { it.copy(engineDomainRules = v.take(2048)) } },
                enabled = enabled,
                label = { Text("Правила доменов: example.com=direct или =warp") },
                singleLine = false,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (mode == BaseModeCatalog.AUTOWARP || (mode == BaseModeCatalog.HYBRID && settings.hybridWarpSplit)) {
            AwgProfileSection(
                profile = awgProfile,
                enabled = enabled,
                onImport = onImportAwg,
                onClear = onClearAwg,
            )
        }
        if (showAwg && (mode == BaseModeCatalog.AUTOWARP || (mode == BaseModeCatalog.HYBRID && settings.hybridWarpSplit))) {
            Text("Обфускация", style = MaterialTheme.typography.labelMedium)
            ChipRow(BaseModeCatalog.junkPresets, settings.awgJunkPreset, enabled) { key ->
                onSave { it.copy(awgJunkPreset = key) }
            }
            Text("Пакет I1", style = MaterialTheme.typography.labelMedium)
            ChipRow(BaseModeCatalog.i1Presets, settings.awgI1Preset, enabled) { key ->
                onSave { it.copy(awgI1Preset = key) }
            }
        }
        if (mode != BaseModeCatalog.AETHER) {
            Text("DNS", style = MaterialTheme.typography.labelMedium)
            ChipRow(BaseModeCatalog.dnsPresets, settings.warpDnsPreset, enabled) { key ->
                onSave { it.copy(warpDnsPreset = key) }
            }
            SwitchRow(
                title = "Только IPv4",
                checked = settings.warpIpv4Only,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(warpIpv4Only = v) } },
            )
        }
        HintText("Изменения применяются при следующем подключении.", maxLines = 2)
    }
}

@Composable
private fun ChipRow(
    options: List<PresetOption>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { opt ->
            ProtocolChip(opt.label, selected == opt.key, enabled = enabled) { onSelect(opt.key) }
        }
    }
}
