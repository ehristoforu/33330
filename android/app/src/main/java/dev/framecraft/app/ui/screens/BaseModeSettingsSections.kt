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
internal fun HybridAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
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

@Composable
internal fun EndpointAdvancedSection(
    mode: String,
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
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

@Composable
internal fun EngineAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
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

@Composable
internal fun AwgAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    awgProfile: ParsedVpnConfig?,
    onImportAwg: () -> Unit,
    onClearAwg: () -> Unit,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    AwgProfileSection(
        profile = awgProfile,
        enabled = enabled,
        onImport = onImportAwg,
        onClear = onClearAwg,
    )
    ModeSectionLabel(UiText.get(R.string.ui_profil_trafika))
    ModeChipRow(BaseModeCatalog.junkPresets, settings.awgJunkPreset, enabled) { key ->
        onSave { it.copy(awgJunkPreset = key) }
    }
    ModeSectionLabel(UiText.get(R.string.ui_paket_i1))
    ModeChipRow(BaseModeCatalog.i1Presets, settings.awgI1Preset, enabled) { key ->
        onSave { it.copy(awgI1Preset = key) }
    }
    SwitchRow(
        title = UiText.get(R.string.ui_fonovyy_podbor_tochek_warp),
        checked = settings.warpBackgroundScan,
        enabled = enabled,
        onChange = { v -> onSave { it.copy(warpBackgroundScan = v) } },
    )
}

@Composable
internal fun DnsAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    ModeSectionLabel("DNS")
    ModeChipRow(BaseModeCatalog.dnsPresets, settings.warpDnsPreset, enabled) { key ->
        onSave { it.copy(warpDnsPreset = key) }
    }
    SwitchRow(
        title = UiText.get(R.string.ui_tolko_ipv4),
        checked = settings.warpIpv4Only,
        enabled = enabled,
        onChange = { v -> onSave { it.copy(warpIpv4Only = v) } },
    )
}

@Composable
internal fun ModeChipRow(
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
