package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.PresetOption
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun MozillaAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ModeSectionLabel(UiText.get(R.string.ui_transport))
        MozillaChipRow(BaseModeCatalog.mozillaTransports, settings.mozillaTransport.takeIf { it.isNotBlank() } ?: "h2", enabled) { key ->
            onSave { it.copy(mozillaTransport = key) }
        }
        Text(
            UiText.get(R.string.ui_transport_guardian_http_2_http_3_ili_http_1_1_pr),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModeSectionLabel(UiText.get(R.string.ui_versiya_ip))
        MozillaChipRow(BaseModeCatalog.mozillaIpVersions, settings.mozillaIpVersion, enabled) { key ->
            onSave { it.copy(mozillaIpVersion = key) }
        }

        ModeSectionLabel(UiText.get(R.string.ui_parametry_tls))
        Text(UiText.get(R.string.ui_razdelenie_clienthello), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MozillaChipRow(BaseModeCatalog.mozillaHelloSplits, settings.mozillaHelloSplit, enabled) { key ->
            onSave { it.copy(mozillaHelloSplit = key) }
        }
        OutlinedTextField(
            value = settings.mozillaEdge,
            onValueChange = { v -> onSave { it.copy(mozillaEdge = v.trim().take(128)) } },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_edge_adres_serverov_ip_ili_cidr)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        ModeSectionLabel(UiText.get(R.string.ui_api_relay_i_ech))
        SwitchRow(
            title = UiText.get(R.string.ui_svoy_relay_dlya_api),
            checked = settings.mozillaApiRelayEnabled,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(mozillaApiRelayEnabled = v) } },
        )
        OutlinedTextField(
            value = settings.mozillaApiRelay,
            onValueChange = { v -> onSave { it.copy(mozillaApiRelay = v.trim().take(512)) } },
            enabled = enabled,
            label = { Text("URL relay (https://…)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(UiText.get(R.string.ui_ech_dlya_relay), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MozillaChipRow(BaseModeCatalog.mozillaEchModes, settings.mozillaApiRelayEch, enabled) { key ->
            onSave { it.copy(mozillaApiRelayEch = key) }
        }
        OutlinedTextField(
            value = settings.mozillaApiRelayEchConfig,
            onValueChange = { v -> onSave { it.copy(mozillaApiRelayEchConfig = v.trim().take(1024)) } },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_ech_imya_ili_klyuch_neobyazatelno)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        ModeSectionLabel(UiText.get(R.string.ui_vneshniy_server))
        SwitchRow(
            title = UiText.get(R.string.ui_ispolzovat_svoy_server),
            checked = settings.mozillaUpstreamProxyEnabled,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(mozillaUpstreamProxyEnabled = v) } },
        )
        MozillaChipRow(BaseModeCatalog.mozillaProxyTypes, settings.mozillaUpstreamProxyType, enabled) { key ->
            onSave { it.copy(mozillaUpstreamProxyType = key) }
        }
        OutlinedTextField(
            value = settings.mozillaUpstreamProxy,
            onValueChange = { v -> onSave { it.copy(mozillaUpstreamProxy = v.trim().take(253)) } },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_adres_servera_host_port)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = settings.mozillaUpstreamProxyUsername,
                onValueChange = { v -> onSave { it.copy(mozillaUpstreamProxyUsername = v.trim().take(255)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_login)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = settings.mozillaUpstreamProxyPassword,
                onValueChange = { v -> onSave { it.copy(mozillaUpstreamProxyPassword = v.take(255)) } },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_parol)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        ModeSectionLabel("DNS")
        MozillaDnsField(settings, enabled, onSave)
        SwitchRow(
            title = UiText.get(R.string.ui_sistemnyy_dns_kak_zapasnoy),
            checked = settings.mozillaDnsFallbackToSystem,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(mozillaDnsFallbackToSystem = v) } },
        )

        ModeSectionLabel(UiText.get(R.string.ui_balansirovschik_i_sessii))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MozillaNumberField(UiText.get(R.string.ui_soedineniy), settings.mozillaUpstreamConnections, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaUpstreamConnections = v.coerceIn(1, 16)) }
            }
            MozillaNumberField(UiText.get(R.string.ui_limit), settings.mozillaMaxConnections, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaMaxConnections = v.coerceIn(0, 4096)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MozillaNumberField(UiText.get(R.string.ui_son_min), settings.mozillaIdleSleepMinutes, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaIdleSleepMinutes = v.coerceIn(0, 1440)) }
            }
            MozillaNumberField(UiText.get(R.string.ui_porog), settings.mozillaSwitchThresholdPercent, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaSwitchThresholdPercent = v.coerceIn(1, 100)) }
            }
        }
        Text(
            UiText.get(R.string.ui_son_0_ne_zasypat_porog_dolya_kvoty_dlya_perehoda),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ModeSectionLabel(UiText.get(R.string.ui_sluzhebnoe))
        SwitchRow(
            title = UiText.get(R.string.ui_svoy_guardian_endpoint),
            checked = settings.mozillaGuardianEndpointCustom,
            enabled = enabled,
            onChange = { v ->
                onSave {
                    it.copy(
                        mozillaGuardianEndpointCustom = v,
                        mozillaGuardianEndpoint = if (v && it.mozillaGuardianEndpoint == "https://vpn.mozilla.org") "" else it.mozillaGuardianEndpoint,
                    )
                }
            },
        )
        if (settings.mozillaGuardianEndpointCustom) {
            OutlinedTextField(
                value = settings.mozillaGuardianEndpoint,
                onValueChange = { v -> onSave { it.copy(mozillaGuardianEndpoint = v.trim().take(253)) } },
                enabled = enabled,
                label = { Text("Guardian endpoint") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SwitchRow(
            title = UiText.get(R.string.ui_podrobnyy_zhurnal),
            checked = settings.mozillaVerbose,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(mozillaVerbose = v) } },
        )
    }
}

@Composable
internal fun MozillaChipRow(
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
            ProtocolChip(option.label, selected == option.key, enabled = enabled) {
                onSelect(option.key)
            }
        }
    }
}

@Composable
private fun MozillaNumberField(
    label: String,
    value: Int,
    enabled: Boolean,
    modifier: Modifier,
    onChange: (Int) -> Unit,
) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { raw ->
            val digits = raw.filter { it.isDigit() }.take(4)
            if (digits.isEmpty()) {
                onChange(0)
            } else {
                digits.toIntOrNull()?.let(onChange)
            }
        },
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun MozillaDnsField(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    var text by remember { mutableStateOf(settings.mozillaDnsServers.joinToString("\n")) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            val list = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(8)
            onSave { it.copy(mozillaDnsServers = list) }
        },
        enabled = enabled,
        label = { Text(UiText.get(R.string.ui_dns_servery_po_odnomu_v_stroke)) },
        singleLine = false,
        maxLines = 5,
        modifier = Modifier.fillMaxWidth(),
    )
}
