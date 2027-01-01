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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.PresetOption
import dev.framecraft.app.connect.PsiphonCatalog
import dev.framecraft.app.connect.PsiphonRegions
import dev.framecraft.app.connect.PsiphonService
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.Locale

@Composable
internal fun PsiphonModeSection(
    vm: AppViewModel,
    settings: AppSettings,
    running: Boolean,
    onStatus: (String) -> Unit,
) {
    val ui by PsiphonService.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val modeLabel = PsiphonCatalog.modes.firstOrNull { it.key == PsiphonCatalog.normalizeMode(settings.psiphonMode) }?.label ?: UiText.get(R.string.ui_avto)
        val region = PsiphonCatalog.normalizeRegion(settings.psiphonRegion)
        val regionText = if (region == PsiphonCatalog.REGION_AUTO) UiText.get(R.string.ui_avto) else PsiphonRegions.label(region)
        Text(
            UiText.get(R.string.ui_psiphon_region, modeLabel, regionText),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
        )
        val status = when {
            ui.connected -> UiText.get(R.string.ui_podklyuchen) +
                (if (ui.exitRegion.isNotBlank()) UiText.get(R.string.ui_vyhod, PsiphonRegions.label(ui.exitRegion)) else "") +
                (if (ui.protocol.isNotBlank()) " · ${ui.protocol}" else "")
            ui.starting -> UiText.get(R.string.ui_podklyuchenie)
            ui.error.isNotBlank() -> ui.error
            else -> UiText.get(R.string.ui_gotov_stupeni_podbirayutsya_avtomaticheski)
        }
        Text(
            status,
            style = MaterialTheme.typography.labelSmall,
            color = when {
                ui.connected -> MaterialTheme.colorScheme.primary
                ui.error.isNotBlank() -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 3,
        )
        Text(
            UiText.get(R.string.ui_poryadok_cdn_vse_protokoly_in_proxy_region_i_dns),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
    }
}

@Composable
internal fun PsiphonModeSettings(
    vm: AppViewModel,
    settings: AppSettings,
    enabled: Boolean,
) {
    val save: ((AppSettings) -> AppSettings) -> Unit = { update -> vm.updateSettings(update) }
    val ctx = LocalContext.current
    val regionCode = PsiphonCatalog.normalizeRegion(settings.psiphonRegion)
    val regionOptions = remember(regionCode) {
        val codes = PsiphonRegions.options(ctx).toMutableList()
        if (regionCode != PsiphonCatalog.REGION_AUTO && regionCode !in codes) codes.add(0, regionCode)
        listOf(PresetOption(PsiphonCatalog.REGION_AUTO, UiText.get(R.string.ui_avto))) +
            codes.map { code -> PresetOption(code, PsiphonRegions.label(code)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ModeSectionLabel(UiText.get(R.string.ui_rezhim_podklyucheniya))
        ChipRowPresets(
            options = PsiphonCatalog.modes,
            selected = PsiphonCatalog.normalizeMode(settings.psiphonMode),
            enabled = enabled,
        ) { key -> save { it.copy(psiphonMode = key) } }
        val mode = PsiphonCatalog.normalizeMode(settings.psiphonMode)
        Text(
            when (mode) {
                PsiphonCatalog.CDN -> UiText.get(R.string.ui_tolko_cdn_protokoly_cherez_uzly_akamai_fastly)
                PsiphonCatalog.DIRECT -> UiText.get(R.string.ui_pryamye_protokoly_bez_frontinga)
                PsiphonCatalog.INPROXY -> UiText.get(R.string.ui_rezervnyy_variant_peer_relay_cherez_drugie_ustro)
                else -> UiText.get(R.string.ui_avto_cdn_zatem_vse_protokoly_zatem_in_proxy)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
        ModeSectionLabel(UiText.get(R.string.ui_region_vyhoda))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            regionOptions.forEach { option ->
                ProtocolChip(
                    option.label,
                    PsiphonCatalog.normalizeRegion(settings.psiphonRegion) == option.key,
                    enabled = enabled,
                ) { save { it.copy(psiphonRegion = option.key) } }
            }
        }
        OutlinedTextField(
            value = if (PsiphonCatalog.normalizeRegion(settings.psiphonRegion) == PsiphonCatalog.REGION_AUTO) "" else settings.psiphonRegion,
            onValueChange = { value ->
                val clean = value.filter { it.isLetter() }.uppercase(Locale.ROOT).take(2)
                save { it.copy(psiphonRegion = clean.ifBlank { PsiphonCatalog.REGION_AUTO }) }
            },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_svoy_kod_strany_2_bukvy)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ModeSectionLabel(UiText.get(R.string.ui_dns_dlya_psiphon))
        ChipRowPresets(
            options = PsiphonCatalog.dnsPresets,
            selected = PsiphonCatalog.normalizeDnsPreset(settings.psiphonDnsPreset),
            enabled = enabled,
        ) { key -> save { it.copy(psiphonDnsPreset = key) } }
        if (PsiphonCatalog.normalizeDnsPreset(settings.psiphonDnsPreset) == PsiphonCatalog.DNS_CUSTOM) {
            OutlinedTextField(
                value = settings.psiphonDnsCustom,
                onValueChange = { value -> save { it.copy(psiphonDnsCustom = value.take(512)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_servery_ip_port_cherez_zapyatuyu)) },
                singleLine = false,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        PsiphonAdvancedSection(settings = settings, enabled = enabled, onSave = save)
    }
}

@Composable
internal fun ChipRowPresets(
    options: List<PresetOption>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            ProtocolChip(option.label, selected == option.key, enabled = enabled) { onSelect(option.key) }
        }
    }
}
