package dev.framecraft.app.ui.screens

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
        ModeSectionLabel("Транспорт")
        MozillaChipRow(BaseModeCatalog.mozillaTransports, settings.mozillaTransport.takeIf { it.isNotBlank() } ?: "h2", enabled) { key ->
            onSave { it.copy(mozillaTransport = key) }
        }
        Text(
            "Подключение к серверам Guardian: HTTP/2, HTTP/3 или HTTP/1.1. При сбое транспорт меняется на запасной.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModeSectionLabel("Версия IP")
        MozillaChipRow(BaseModeCatalog.mozillaIpVersions, settings.mozillaIpVersion, enabled) { key ->
            onSave { it.copy(mozillaIpVersion = key) }
        }

        ModeSectionLabel("Маскировка TLS")
        Text("Разделение ClientHello", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MozillaChipRow(BaseModeCatalog.mozillaHelloSplits, settings.mozillaHelloSplit, enabled) { key ->
            onSave { it.copy(mozillaHelloSplit = key) }
        }
        OutlinedTextField(
            value = settings.mozillaEdge,
            onValueChange = { v -> onSave { it.copy(mozillaEdge = v.trim().take(128)) } },
            enabled = enabled,
            label = { Text("Edge-адрес серверов (IP или CIDR)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        ModeSectionLabel("API relay и ECH")
        SwitchRow(
            title = "Свой relay для API",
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
        Text("ECH для relay", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MozillaChipRow(BaseModeCatalog.mozillaEchModes, settings.mozillaApiRelayEch, enabled) { key ->
            onSave { it.copy(mozillaApiRelayEch = key) }
        }
        OutlinedTextField(
            value = settings.mozillaApiRelayEchConfig,
            onValueChange = { v -> onSave { it.copy(mozillaApiRelayEchConfig = v.trim().take(1024)) } },
            enabled = enabled,
            label = { Text("ECH: имя или ключ (необязательно)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        ModeSectionLabel("Upstream-прокси")
        SwitchRow(
            title = "Идти через свой прокси",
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
            label = { Text("Адрес прокси host:port") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = settings.mozillaUpstreamProxyUsername,
                onValueChange = { v -> onSave { it.copy(mozillaUpstreamProxyUsername = v.trim().take(255)) } },
                enabled = enabled,
                label = { Text("Логин") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = settings.mozillaUpstreamProxyPassword,
                onValueChange = { v -> onSave { it.copy(mozillaUpstreamProxyPassword = v.take(255)) } },
                enabled = enabled,
                label = { Text("Пароль") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        ModeSectionLabel("DNS")
        MozillaDnsField(settings, enabled, onSave)
        SwitchRow(
            title = "Системный DNS как запасной",
            checked = settings.mozillaDnsFallbackToSystem,
            enabled = enabled,
            onChange = { v -> onSave { it.copy(mozillaDnsFallbackToSystem = v) } },
        )

        ModeSectionLabel("Балансировщик и сессии")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MozillaNumberField("Соединений", settings.mozillaUpstreamConnections, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaUpstreamConnections = v.coerceIn(1, 16)) }
            }
            MozillaNumberField("Лимит", settings.mozillaMaxConnections, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaMaxConnections = v.coerceIn(0, 4096)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MozillaNumberField("Сон, мин", settings.mozillaIdleSleepMinutes, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaIdleSleepMinutes = v.coerceIn(0, 1440)) }
            }
            MozillaNumberField("Порог, %", settings.mozillaSwitchThresholdPercent, enabled, Modifier.weight(1f)) { v ->
                onSave { it.copy(mozillaSwitchThresholdPercent = v.coerceIn(1, 100)) }
            }
        }
        Text(
            "Сон 0 — не засыпать. Порог — доля квоты аккаунта, после которой подключается следующий.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ModeSectionLabel("Служебное")
        OutlinedTextField(
            value = settings.mozillaGuardianEndpoint,
            onValueChange = { v -> onSave { it.copy(mozillaGuardianEndpoint = v.trim().take(253)) } },
            enabled = enabled,
            label = { Text("Guardian endpoint") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchRow(
            title = "Подробный журнал",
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
        label = { Text("DNS-серверы (по одному в строке)") },
        singleLine = false,
        maxLines = 5,
        modifier = Modifier.fillMaxWidth(),
    )
}
