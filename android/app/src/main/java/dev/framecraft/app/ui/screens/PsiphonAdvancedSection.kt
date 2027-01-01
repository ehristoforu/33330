package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        ModeSectionLabel(UiText.get(R.string.ui_rasshirenno))
        ChipRowPresets(
            options = PsiphonCatalog.deviceRegions,
            selected = PsiphonCatalog.normalizeDeviceRegion(settings.psiphonDeviceRegion),
            enabled = enabled,
        ) { key -> onSave { it.copy(psiphonDeviceRegion = key) } }
        OutlinedTextField(
            value = settings.psiphonCdnEdges,
            onValueChange = { value -> onSave { it.copy(psiphonCdnEdges = value.take(1024)) } },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_cdn_adresa_ip_ili_cidr_cherez_zapyatuyu)) },
            singleLine = false,
            maxLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.psiphonCdnSni,
            onValueChange = { value -> onSave { it.copy(psiphonCdnSni = value.take(512)) } },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_cdn_sni_neobyazatelno)) },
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
            label = { Text(UiText.get(R.string.ui_parallelnyh_popytok_4_32)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.psiphonUpstreamProxy,
            onValueChange = { value -> onSave { it.copy(psiphonUpstreamProxy = value.trim().take(253)) } },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_socks5_server_host_port_neobyazatelno)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            UiText.get(R.string.ui_svoy_socks5_server_perevodit_psiphon_na_tcp_prot),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_otklyuchit_udalennye_tactics),
            checked = settings.psiphonDisableTactics,
            enabled = enabled,
            onChange = { value -> onSave { it.copy(psiphonDisableTactics = value) } },
        )
        SwitchRow(
            title = UiText.get(R.string.ui_in_proxy_peer_relay_v_avto_lestnitse),
            checked = settings.psiphonInproxy,
            enabled = enabled,
            onChange = { value -> onSave { it.copy(psiphonInproxy = value) } },
        )
    }
}
