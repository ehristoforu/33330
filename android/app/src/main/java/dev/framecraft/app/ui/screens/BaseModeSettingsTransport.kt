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
internal fun AetherAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    ModeSectionLabel(UiText.get(R.string.ui_protokol))
    ModeChipRow(BaseModeCatalog.aetherProtocols, BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol), enabled) { key ->
        onSave { it.copy(aetherProtocol = key) }
    }
    if (BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "gool" || BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol) == "mim") {
        ModeSectionLabel("NAT64")
        ModeChipRow(BaseModeCatalog.aetherNat64, BaseModeCatalog.normalizeAetherNat64(settings.aetherNat64), enabled) { key ->
            onSave { it.copy(aetherNat64 = key) }
        }
    }
    ModeSectionLabel(UiText.get(R.string.ui_proverka_25baf6))
    ModeChipRow(BaseModeCatalog.aetherScans, BaseModeCatalog.normalizeAetherScan(settings.aetherScan), enabled) { key ->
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

@Composable
internal fun MasqueAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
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
        ModeChipRow(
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
