package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgSettingsAccordion(
    s: AppSettings,
    displayPort: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
    onRotateSecret: () -> Unit = {},
) {
    var portText by remember(s.tgProxyPort) { mutableStateOf(s.tgProxyPort.toString()) }
    var workersText by remember(s.tgProxyWorkers) { mutableStateOf(s.tgProxyWorkers) }
    var domainText by remember(s.tgProxyCfDomain) { mutableStateOf(s.tgProxyCfDomain) }
    var dohUrl by remember(s.tgProxyDohUrl) { mutableStateOf(s.tgProxyDohUrl) }

    TgAccordionHeader(
        title = "Настройки",
        summary = "${if (s.tgProxyLan) "0.0.0.0" else "127.0.0.1"}:$displayPort · " +
            "${if (s.tgProxyHttp80) "HTTP 80" else if (s.tgProxyTls) "TLS" else "прямой"} · " +
            "${if (s.tgProxyCf) "CF" else "напрямую"} · ${s.tgProxyFingerprint}",
        expanded = expanded,
        onToggle = onToggle,
    )
    if (!expanded) return

    TgGroupLabel("Сеть")
    TgSwitchRow("Доступ из локальной сети", "Слушать 0.0.0.0 — подключение других устройств в сети", s.tgProxyLan) { v ->
        onApply { it.copy(tgProxyLan = v) }
    }
    TgSwitchRow("HTTP 80 транспорт", "Основной канал через порт 80: стабильнее для фото и видео", s.tgProxyHttp80) { v ->
        onApply { it.copy(tgProxyHttp80 = v) }
    }
    TgSwitchRow("TLS-обёртка", "Защищённое соединение вместо открытого (если HTTP 80 выключен)", s.tgProxyTls) { v ->
        onApply { it.copy(tgProxyTls = v) }
    }
    TgSwitchRow("Резерв HTTP 80", "Дополнительный HTTP-канал на случай недоступности TLS", s.tgProxyPort80) { v ->
        onApply { it.copy(tgProxyPort80 = v) }
    }
    TgSwitchRow("Cloudflare / Flowseal Anycast", "Вкл — облачный маршрут или Anycast; выкл — прямое соединение", s.tgProxyCf) { v ->
        onApply { it.copy(tgProxyCf = v) }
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
    Text(
        "DNS через DoH",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    listOf(
        "auto" to "Авто",
        "system" to "Системный",
        "cloudflare" to "Cloudflare",
        "google" to "Google",
    ).chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { (id, label) ->
                ProtocolChip(label, s.tgProxyDohMode == id, modifier = Modifier.weight(1f)) {
                    onTick()
                    onApply { it.copy(tgProxyDohMode = id) }
                }
            }
        }
    }
    listOf(
        "adguard" to "AdGuard",
        "quad9" to "Quad9",
        "yandex" to "Yandex",
        "comss" to "Comss",
    ).chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { (id, label) ->
                ProtocolChip(label, s.tgProxyDohMode == id, modifier = Modifier.weight(1f)) {
                    onTick()
                    onApply { it.copy(tgProxyDohMode = id) }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        ProtocolChip("Свой DoH", s.tgProxyDohMode == "custom", modifier = Modifier.weight(1f)) {
            onTick()
            onApply { it.copy(tgProxyDohMode = "custom") }
        }
    }
    if (s.tgProxyDohMode == "custom") {
        OutlinedTextField(
            value = dohUrl,
            onValueChange = { v ->
                dohUrl = v
                onApply { it.copy(tgProxyDohUrl = v.take(512)) }
            },
            label = { Text("URL DoH-сервера") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
    }

    TgSettingsEngineSection(s = s, onApply = onApply, onTick = onTick, onRotateSecret = onRotateSecret)
}
