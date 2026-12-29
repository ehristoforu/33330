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
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DnsCatalog
import dev.framecraft.app.connect.MasqueSmartDns
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.PresetOption
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        AppSwitch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}

@Composable
internal fun ModeSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun ModeAdvancedSettings(
    mode: String,
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
    awgProfile: ParsedVpnConfig? = null,
    onImportAwg: () -> Unit = {},
    onClearAwg: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mode == BaseModeCatalog.HYBRID) {
            ModeSectionLabel("Гибрид")
            SwitchRow(
                title = "Переход на WARP при сбое",
                checked = settings.hybridWarpFallback,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(hybridWarpFallback = v) } },
            )
            SwitchRow(
                title = "Выбранные сервисы через WARP",
                checked = settings.hybridWarpSplit,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(hybridWarpSplit = v) } },
            )
            if (settings.hybridWarpSplit) {
                SwitchRow(
                    title = "YouTube через WARP",
                    checked = settings.hybridYoutubeWarp,
                    enabled = enabled,
                    onChange = { v -> onSave { it.copy(hybridYoutubeWarp = v) } },
                )
                OutlinedTextField(
                    value = settings.hybridSplitDomains,
                    onValueChange = { v -> onSave { it.copy(hybridSplitDomains = v.take(1024)) } },
                    enabled = enabled,
                    label = { Text("Домены через WARP (через запятую)") },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = settings.hybridBypassDomains,
                    onValueChange = { v -> onSave { it.copy(hybridBypassDomains = v.take(1024)) } },
                    enabled = enabled,
                    label = { Text("Домены напрямую (через запятую)") },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.AUTOWARP || mode == BaseModeCatalog.HYBRID ||
            mode == BaseModeCatalog.MASQUE || mode == BaseModeCatalog.PROTON
        ) {
            ModeSectionLabel("Точка входа")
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
                    label = { Text(if (mode == BaseModeCatalog.MASQUE) "Адрес или IP:порт" else "Адрес: host:port") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.AETHER) {
            ModeSectionLabel("Протокол")
            ChipRow(BaseModeCatalog.aetherProtocols, BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol), enabled) { key ->
                onSave { it.copy(aetherProtocol = key) }
            }
            if (BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "gool" || BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "mim") {
                ModeSectionLabel("NAT64")
                ChipRow(BaseModeCatalog.aetherNat64, BaseModeCatalog.normalizeAetherNat64(settings.aetherNat64), enabled) { key ->
                    onSave { it.copy(aetherNat64 = key) }
                }
            }
            ModeSectionLabel("Сканирование")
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
        }
        if (mode == BaseModeCatalog.MASQUE) {
            ModeSectionLabel("Транспорт")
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
                title = "Умный DNS",
                checked = settings.masqueSmartDns,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(masqueSmartDns = v) } },
            )
            if (settings.masqueSmartDns) {
                ModeSectionLabel("DNS для выбранных сервисов")
                ChipRow(
                    DnsCatalog.smartProviders.map { PresetOption(it.key, it.label) } + PresetOption("custom", "Свой"),
                    DnsCatalog.normalizeSmart(settings.smartDnsProvider),
                    enabled,
                ) { key ->
                    onSave { it.copy(smartDnsProvider = key) }
                }
                if (DnsCatalog.normalizeSmart(settings.smartDnsProvider) == "custom") {
                    OutlinedTextField(
                        value = settings.smartDnsCustomUrl,
                        onValueChange = { v -> onSave { it.copy(smartDnsCustomUrl = v.trim().take(256)) } },
                        enabled = enabled,
                        label = { Text("DoH-адрес (https://...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ModeSectionLabel("Категории")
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
                    label = { Text("Свои домены (через запятую)") },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.BASE || mode == BaseModeCatalog.HYBRID) {
            ModeSectionLabel("Движок")
            SwitchRow(
                title = "Соединения параллельно",
                checked = settings.engineRaceGroups,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineRaceGroups = v) } },
            )
            SwitchRow(
                title = "Разделение DNS-ответов (HRR)",
                checked = settings.engineHrr,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineHrr = v) } },
            )
            SwitchRow(
                title = "Не использовать plaintext DNS",
                checked = settings.engineDnsNoFallback,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineDnsNoFallback = v) } },
            )
            OutlinedTextField(
                value = settings.engineYoutubeProxyIp,
                onValueChange = { v -> onSave { it.copy(engineYoutubeProxyIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text("IP для YouTube (необязательно)") },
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
                label = { Text("IP для игр (необязательно)") },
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
            ModeSectionLabel("Профиль трафика")
            ChipRow(BaseModeCatalog.junkPresets, settings.awgJunkPreset, enabled) { key ->
                onSave { it.copy(awgJunkPreset = key) }
            }
            ModeSectionLabel("Пакет I1")
            ChipRow(BaseModeCatalog.i1Presets, settings.awgI1Preset, enabled) { key ->
                onSave { it.copy(awgI1Preset = key) }
            }
            SwitchRow(
                title = "Фоновый подбор точек WARP",
                checked = settings.warpBackgroundScan,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(warpBackgroundScan = v) } },
            )
        }
        if (mode != BaseModeCatalog.AETHER) {
            ModeSectionLabel("DNS")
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
