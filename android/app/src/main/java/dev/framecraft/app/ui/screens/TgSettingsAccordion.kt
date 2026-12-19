package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgSettingsAccordion(
    s: AppSettings,
    displayPort: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
) {
    var portText by remember(s.tgProxyPort) { mutableStateOf(s.tgProxyPort.toString()) }
    var bufferText by remember(s.tgProxyBufferKb) { mutableStateOf(s.tgProxyBufferKb.toString()) }
    var workersText by remember(s.tgProxyWorkers) { mutableStateOf(s.tgProxyWorkers) }
    var domainText by remember(s.tgProxyCfDomain) { mutableStateOf(s.tgProxyCfDomain) }

    TgAccordionHeader(
        title = "Настройки",
        summary = "порт $displayPort · ${if (s.tgProxyCf) "CF" else "напрямую"} · ${if (s.tgProxyTls) "TLS" else "без TLS"} · ${s.tgProxyFingerprint}",
        expanded = expanded,
        onToggle = onToggle,
    )
    if (!expanded) return

    TgGroupLabel("Сеть")
    TgSwitchRow("Cloudflare / Flowseal Anycast", "Вкл — облачный маршрут или Anycast; выкл — прямое соединение", s.tgProxyCf) { v ->
        onApply { it.copy(tgProxyCf = v) }
    }
    TgSwitchRow("Порт 80 (HTTP)", "Резервный HTTP-канал при ограничении TLS", s.tgProxyPort80) { v ->
        onApply { it.copy(tgProxyPort80 = v) }
    }
    OutlinedTextField(
        value = workersText,
        onValueChange = { v ->
            workersText = v
            onApply { it.copy(tgProxyWorkers = v) }
        },
        label = { Text("Свои Worker-домены (через запятую)") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    OutlinedTextField(
        value = domainText,
        onValueChange = { v ->
            domainText = v
            onApply { it.copy(tgProxyCfDomain = v) }
        },
        label = { Text("Свой домен Cloudflare") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    OutlinedTextField(
        value = portText,
        onValueChange = { value ->
            val digits = value.filter { it.isDigit() }.take(5)
            portText = digits
            val port = digits.toIntOrNull() ?: return@OutlinedTextField
            if (port in 1024..65535) onApply { it.copy(tgProxyPort = port) }
        },
        label = { Text("Порт (1024–65535)") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )

    TgGroupLabel("TLS")
    TgSwitchRow("TLS-обёртка", "Защищённое соединение вместо открытого", s.tgProxyTls) { v ->
        onApply { it.copy(tgProxyTls = v) }
    }
    TgSwitchRow("Split ClientHello", "Разделение стартового пакета TLS", s.tgProxySplit) { v ->
        onApply { it.copy(tgProxySplit = v) }
    }
    TgSwitchRow("Мусор в записях", "Случайное заполнение записей TLS", s.tgProxyPadding) { v ->
        onApply { it.copy(tgProxyPadding = v) }
    }
    TgSwitchRow("Split всех доменов", "Разделение для любых доменов, не только Telegram", s.tgProxySplitAll) { v ->
        onApply { it.copy(tgProxySplitAll = v) }
    }
    TgSwitchRow("Flowseal per-DC", "Резервные Anycast-домены по DC", s.tgProxyFlowseal) { v ->
        onApply { it.copy(tgProxyFlowseal = v) }
    }
    TgSwitchRow("TCP NoDelay", "Отключить алгоритм Нагла", s.tgProxyTcpNoDelay) { v ->
        onApply { it.copy(tgProxyTcpNoDelay = v) }
    }
    Text("Профиль TLS-отпечатка", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto", "chrome155", "chrome").forEach { fp ->
            ProtocolChip(fp, s.tgProxyFingerprint == fp, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyFingerprint = fp) }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("firefox", "safari").forEach { fp ->
            ProtocolChip(fp, s.tgProxyFingerprint == fp, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyFingerprint = fp) }
            }
        }
    }

    TgGroupLabel("Медиа")
    TgSwitchRow("Безопасное медиа", "Аккуратный handshake для звонков и медиа", s.tgProxySafeMedia) { v ->
        onApply { it.copy(tgProxySafeMedia = v) }
    }
    TgSwitchRow("CDN-полоса", "Разносить медиа по CDN-маршрутам", s.tgProxyCdnStripe) { v ->
        onApply { it.copy(tgProxyCdnStripe = v) }
    }
    TgSwitchRow("Энергосбережение", "Троттлинг дозвонов при слабой сети", s.tgProxyPowerSave) { v ->
        onApply { it.copy(tgProxyPowerSave = v) }
    }
    Text("Медиа-шлюз", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(0 to "Авто", 1 to "Flowseal 220", 2 to "Passthrough").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyMediaGateway == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyMediaGateway = id) }
            }
        }
    }
    OutlinedTextField(
        value = bufferText,
        onValueChange = { value ->
            val digits = value.filter { it.isDigit() }.take(4)
            bufferText = digits
            val kb = digits.toIntOrNull() ?: return@OutlinedTextField
            if (kb in 64..2048) onApply { it.copy(tgProxyBufferKb = kb) }
        },
        label = { Text("Буфер сокета, КБ (64–2048)") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
private fun TgGroupLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun TgAccordionHeader(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(top = 2.dp),
    ) {
        Icon(
            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Свернуть" else "Развернуть",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            HintText(summary, maxLines = 1)
        }
    }
}

@Composable
private fun TgSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            HintText(subtitle, maxLines = 2)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
