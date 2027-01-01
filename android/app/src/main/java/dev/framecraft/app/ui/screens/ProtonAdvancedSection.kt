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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.ProtonConfigBuilder
import dev.framecraft.app.connect.ProtonI1
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import kotlin.random.Random

private val junkOptions = listOf(
    "site" to UiText.get(R.string.ui_po_umolchaniyu),
    "boost" to UiText.get(R.string.ui_usilennyy),
    "custom" to UiText.get(R.string.ui_svoy),
    "off" to UiText.get(R.string.ui_vykl_d04c64),
)

@Composable
internal fun ProtonAdvancedSection(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(UiText.get(R.string.ui_parametry_podklyucheniya), style = MaterialTheme.typography.labelMedium)
        Text(UiText.get(R.string.ui_port), style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProtonConfigBuilder.ports.forEach { port ->
                ProtocolChip(port.toString(), ProtonConfigBuilder.effectivePort(settings) == port, enabled) {
                    onSave { it.copy(protonPort = port) }
                }
            }
        }
        Text(
            UiText.get(R.string.ui_rezervnye_porty_443_4500_500_1224_88_5060_51820),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = settings.protonMtu.toString(),
                onValueChange = { raw ->
                    raw.filter { it.isDigit() }.take(4).toIntOrNull()?.let { mtu ->
                        onSave { it.copy(protonMtu = mtu.coerceIn(576, 1500)) }
                    }
                },
                enabled = enabled,
                label = { Text("MTU") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            SwitchRow(
                title = "IPv6",
                checked = settings.protonIpv6,
                enabled = enabled,
                onChange = { v -> onSave { it.copy(protonIpv6 = v) } },
                modifier = Modifier.weight(1f),
            )
        }
        SwitchRow(
            title = UiText.get(R.string.ui_keepalive_25_s),
            checked = settings.protonKeepalive,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(protonKeepalive = v) } },
        )
        Text("AWG 3.1", style = MaterialTheme.typography.labelSmall)
        SwitchRow(
            title = UiText.get(R.string.ui_sluchaynye_dopolneniya_paketov),
            checked = settings.protonRandomTrailers,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(protonRandomTrailers = v) } },
        )
        SwitchRow(
            title = UiText.get(R.string.ui_otklyuchit_cookies),
            checked = settings.protonDisableCookies,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(protonDisableCookies = v) } },
        )
        Text(UiText.get(R.string.ui_razbienie_paketov), style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            junkOptions.forEach { (key, label) ->
                ProtocolChip(label, settings.protonJunkPreset == key, enabled) {
                    onSave { it.copy(protonJunkPreset = key) }
                }
            }
        }
        if (settings.protonJunkPreset == "custom") {
            JunkCustomRow(settings, enabled, onSave)
        }
        Text(UiText.get(R.string.ui_parametry_i1), style = MaterialTheme.typography.labelSmall)
        OutlinedTextField(
            value = settings.protonI1Domain,
            onValueChange = { v ->
                onSave { it.copy(protonI1Domain = v.trim().take(253), protonI1Packet = "") }
            },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_domen_dlya_i1)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_sluchaynyy_i1),
                onClick = {
                    onSave { it.copy(protonI1Packet = ProtonI1.randomPacket(), protonI1Domain = "") }
                },
                enabled = enabled,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_sbros_i1),
                onClick = { onSave { it.copy(protonI1Packet = "", protonI1Domain = "") } },
                enabled = enabled && (settings.protonI1Packet.isNotBlank() || settings.protonI1Domain.isNotBlank()),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun JunkCustomRow(
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            NumberField("Jc", settings.protonJc, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(protonJc = v) }
            }
            NumberField("Jmin", settings.protonJmin, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(protonJmin = v) }
            }
            NumberField("Jmax", settings.protonJmax, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(protonJmax = v) }
            }
        }
        AppSecondaryButton(
            text = UiText.get(R.string.ui_sluchayno),
            onClick = {
                val jc = Random.nextInt(1, 101)
                val jmin = Random.nextInt(1, 201)
                val jmax = Random.nextInt(jmin + 1, 202)
                onSave { it.copy(protonJunkPreset = "custom", protonJc = jc, protonJmin = jmin, protonJmax = jmax) }
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun NumberField(
    label: String,
    value: Int,
    enabled: Boolean,
    modifier: Modifier,
    onChange: (Int) -> Unit,
) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { raw ->
            raw.filter { it.isDigit() }.take(4).toIntOrNull()?.let { onChange(it) }
        },
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
