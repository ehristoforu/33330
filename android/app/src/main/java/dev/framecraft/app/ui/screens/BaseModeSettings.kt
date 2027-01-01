package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
            ModeSectionLabel(UiText.get(R.string.ui_gibrid))
            SwitchRow(
                title = UiText.get(R.string.ui_perehod_na_warp_pri_sboe),
                checked = settings.hybridWarpFallback,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(hybridWarpFallback = v) } },
            )
            SwitchRow(
                title = UiText.get(R.string.ui_vybrannye_servisy_cherez_warp),
                checked = settings.hybridWarpSplit,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(hybridWarpSplit = v) } },
            )
            if (settings.hybridWarpSplit) {
                SwitchRow(
                    title = UiText.get(R.string.ui_youtube_cherez_warp),
                    checked = settings.hybridYoutubeWarp,
                    enabled = enabled,
                    onChange = { v -> onSave { it.copy(hybridYoutubeWarp = v) } },
                )
                OutlinedTextField(
                    value = settings.hybridSplitDomains,
                    onValueChange = { v -> onSave { it.copy(hybridSplitDomains = v.take(1024)) } },
                    enabled = enabled,
                    label = { Text(UiText.get(R.string.ui_domeny_cherez_warp_cherez_zapyatuyu)) },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = settings.hybridBypassDomains,
                    onValueChange = { v -> onSave { it.copy(hybridBypassDomains = v.take(1024)) } },
                    enabled = enabled,
                    label = { Text(UiText.get(R.string.ui_domeny_napryamuyu_cherez_zapyatuyu)) },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode != BaseModeCatalog.BASE && mode != BaseModeCatalog.AUTO && mode != BaseModeCatalog.AETHER) {
            ModeSectionLabel(UiText.get(R.string.ui_tochka_vhoda))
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
                    label = { Text(if (mode == BaseModeCatalog.MASQUE) UiText.get(R.string.ui_adres_ili_ip_port) else UiText.get(R.string.ui_adres_host_port)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.AETHER) {
            ModeSectionLabel(UiText.get(R.string.ui_protokol))
            ChipRow(BaseModeCatalog.aetherProtocols, BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol), enabled) { key ->
                onSave { it.copy(aetherProtocol = key) }
            }
            if (BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "gool" || BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "mim") {
                ModeSectionLabel("NAT64")
                ChipRow(BaseModeCatalog.aetherNat64, BaseModeCatalog.normalizeAetherNat64(settings.aetherNat64), enabled) { key ->
                    onSave { it.copy(aetherNat64 = key) }
                }
            }
            ModeSectionLabel(UiText.get(R.string.ui_proverka_25baf6))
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
            ModeSectionLabel(UiText.get(R.string.ui_transport))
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
                label = { Text(UiText.get(R.string.ui_sni_neobyazatelno)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(
                title = UiText.get(R.string.ui_umnyy_dns),
                checked = settings.masqueSmartDns,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(masqueSmartDns = v) } },
            )
            if (settings.masqueSmartDns) {
                ModeSectionLabel(UiText.get(R.string.ui_dns_dlya_vybrannyh_servisov))
                ChipRow(
                    DnsCatalog.smartProviders.map { PresetOption(it.key, it.label) } + PresetOption("custom", UiText.get(R.string.ui_svoy)),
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
                        label = { Text(UiText.get(R.string.ui_doh_adres_https)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ModeSectionLabel(UiText.get(R.string.ui_kategorii))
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
                    label = { Text(UiText.get(R.string.ui_svoi_domeny_cherez_zapyatuyu)) },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (mode == BaseModeCatalog.BASE || mode == BaseModeCatalog.HYBRID) {
            ModeSectionLabel(UiText.get(R.string.ui_dvizhok))
            SwitchRow(
                title = UiText.get(R.string.ui_soedineniya_parallelno),
                checked = settings.engineRaceGroups,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineRaceGroups = v) } },
            )
            SwitchRow(
                title = UiText.get(R.string.ui_razdelenie_dns_otvetov_hrr),
                checked = settings.engineHrr,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineHrr = v) } },
            )
            SwitchRow(
                title = UiText.get(R.string.ui_ne_ispolzovat_plaintext_dns),
                checked = settings.engineDnsNoFallback,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(engineDnsNoFallback = v) } },
            )
            OutlinedTextField(
                value = settings.engineYoutubeProxyIp,
                onValueChange = { v -> onSave { it.copy(engineYoutubeProxyIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_ip_dlya_youtube_neobyazatelno)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.engineAiDnsIp,
                onValueChange = { v -> onSave { it.copy(engineAiDnsIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_ip_dlya_ai_servisov_neobyazatelno)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.engineGameDnsIp,
                onValueChange = { v -> onSave { it.copy(engineGameDnsIp = v.trim().take(64)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_ip_dlya_igr_neobyazatelno)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.engineDomainRules,
                onValueChange = { v -> onSave { it.copy(engineDomainRules = v.take(2048)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_pravila_domenov_example_com_direct_ili_warp)) },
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
            ModeSectionLabel(UiText.get(R.string.ui_profil_trafika))
            ChipRow(BaseModeCatalog.junkPresets, settings.awgJunkPreset, enabled) { key ->
                onSave { it.copy(awgJunkPreset = key) }
            }
            ModeSectionLabel(UiText.get(R.string.ui_paket_i1))
            ChipRow(BaseModeCatalog.i1Presets, settings.awgI1Preset, enabled) { key ->
                onSave { it.copy(awgI1Preset = key) }
            }
            SwitchRow(
                title = UiText.get(R.string.ui_fonovyy_podbor_tochek_warp),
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
                title = UiText.get(R.string.ui_tolko_ipv4),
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
